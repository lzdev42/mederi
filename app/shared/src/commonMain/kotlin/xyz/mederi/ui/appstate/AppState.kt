package xyz.mederi.ui.appstate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.BuiltinAgents
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.TerminalManager
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.contract.preferences.PreferencesStore
import xyz.mederi.ui.DebugLog
import xyz.mederi.ui.common.UiMessage
import xyz.mederi.theme.AppLanguage
import xyz.mederi.theme.AppThemeMode
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.err_generic
import mederi.app.shared.generated.resources.remote_unsupported
import mederi.app.shared.generated.resources.tunnel_not_installed_msg
import mederi.app.shared.generated.resources.settings_tunnel_token_storage_failed

/** 内嵌遥控 server 启动结果。 */
sealed interface RemoteStartResult {
    /** 启动成功；[port] 为实际监听端口；[portFallback] 为 true 表示请求端口被占用、已由 OS 另配端口 */
    data class Started(val port: Int, val portFallback: Boolean = false) : RemoteStartResult
    /** 启动失败（含换端口重试仍失败） */
    data class Failed(val reason: String) : RemoteStartResult
}

/** 遥控 server UI 状态（设置页遥控卡片据此展示）。 */
sealed interface RemoteServerUiState {
    /** 关闭或未启动 */
    data object Idle : RemoteServerUiState
    /** 正在启动中 */
    data object Starting : RemoteServerUiState
    /** 运行中；[portFallback] 为 true 表示"上次用的端口被占用，已自动改用该端口" */
    data class Running(val port: Int, val portFallback: Boolean = false) : RemoteServerUiState
    /** 启动失败 */
    data class Failed(val reason: UiMessage) : RemoteServerUiState
}

/** Cloudflare 隧道启动结果。 */
sealed interface TunnelStartResult {
    /** 隧道已启动；[url] 为隧道公网地址（从 cloudflared config.yml 解析，解析不到为 null） */
    data class Started(val url: String?) : TunnelStartResult
    /** 本机未安装 cloudflared */
    data object NotInstalled : TunnelStartResult
    /** 启动失败 */
    data class Failed(val reason: String) : TunnelStartResult
    data class ConfigurationFailed(val reason: UiMessage) : TunnelStartResult
}

/** Cloudflare 隧道 UI 状态。 */
sealed interface TunnelUiState {
    /** 未启动 */
    data object Idle : TunnelUiState
    /** 启动中 */
    data object Starting : TunnelUiState
    /** 运行中；[url] 为隧道公网地址（可为 null，解析不到时由 UI 提示看 cloudflared 日志） */
    data class Running(val url: String?) : TunnelUiState
    /** 失败；[notInstalled] 为 true 表示本机未装 cloudflared */
    data class Failed(val reason: UiMessage, val notInstalled: Boolean = false) : TunnelUiState
}

/**
 * 远程遥控开关钩子：由宿主注入实现（desktop = 内嵌 server 的启停 + cloudflared 隧道；其他端 null）。
 * commonMain 设置页只依赖此接口，不感知 server/ktor/pty4j。
 */
interface RemoteControlHooks {
    suspend fun start(port: Int, password: String?): RemoteStartResult
    fun stop()
    val isRunning: Boolean

    /** 本机局域网地址（site-local IPv4）；拿不到返回 null */
    val localAddress: String?

    /** 探测本机是否已安装 cloudflared */
    fun isCloudflaredInstalled(): Boolean

    /** 使用实际监听端口启动隧道。提供 [apiToken] 时按 [domain] 同步 Cloudflare 配置，否则使用连接器 [token]。 */
    suspend fun startTunnel(port: Int, token: String, domain: String?, apiToken: String?): TunnelStartResult

    /** 停止隧道 */
    fun stopTunnel()
}

class AppState(
    val aiCore: AiCore,
    private val preferences: PreferencesStore,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** 偏好存储暴露（概览浮动窗等基础设施层持久化用；普通写侧 action 仍建议走上方封装方法） */
    val preferencesStore: PreferencesStore get() = preferences

    /** 宿主启动后注入；null = 平台不支持遥控（UI 提示走 remote_unsupported 资源） */
    var remoteControl: RemoteControlHooks? = null
        private set

    /** 宿主是否注入了遥控 hooks（null = 平台不支持；ArUI 数据层据此诚实暴露 supported=false）。 */
    private val _remoteControlSupported = MutableStateFlow(false)
    val remoteControlSupported: StateFlow<Boolean> = _remoteControlSupported.asStateFlow()

    /** 宿主注入遥控能力（desktop main 用；赋值与 supported 流同步翻转，禁止外部直接写 hooks）。 */
    fun installRemoteControl(hooks: RemoteControlHooks?) {
        remoteControl = hooks
        _remoteControlSupported.value = hooks != null
    }

    /** 宿主启动后注入；null = 当前端无本地终端（wasm/移动端为遥控端，后续接远程 WS 客户端） */
    var terminalManager: TerminalManager? = null

    /** 宿主启动后注入；null = 当前端不渲染内置浏览器（遥控/wasm 端为 null，见 canRenderJcef） */
    var uiBrowserHost: xyz.mederi.ui.common.UiBrowserHost? by mutableStateOf(null)

    /** 宿主启动后注入；null = 当前端无本地文件树（遥控端文件不在本地）。供本地文件文本读取使用。 */
    var fileTreeProvider: xyz.mederi.ui.common.ProjectFileTreeProvider? = null

    /** 是否可渲染内置 JCEF 浏览器（仅 desktop + 已注入宿主时为 true；遥控端/wasm 恒 false） */
    val canRenderJcef: Boolean get() = uiBrowserHost != null

    /** Skill 状态唯一真理源：概览面板、Skill 市场等全局共享 */
    val skillStore: SkillStore = SkillStore(aiCore, scope)

    /** MCP 服务状态唯一真理源：概览面板、MCP 市场等全局共享 */
    val mcpStore: McpStore = McpStore(aiCore, scope)

    /** 项目执行权限的共享表现投影：输入区与项目设置不可各存配置副本。 */



    // ───── A. 引擎侧 alias(直接 forward;零缓存) ─────
    val isReady: StateFlow<Boolean> get() = aiCore.isReady
    val projects: StateFlow<List<Project>> get() = aiCore.projects
    val providers: StateFlow<List<ProviderConfig>> get() = aiCore.providers
    val availableModels: StateFlow<List<ModelOption>> get() = aiCore.availableModels
    val availableAgents: StateFlow<List<AgentOption>> get() = aiCore.availableAgents

    // ───── B. UI 全局偏好(MutableStateFlow 内部;StateFlow 对外) ─────
    private val _theme = MutableStateFlow(AppThemeMode.DARK)
    val theme: StateFlow<AppThemeMode> = _theme.asStateFlow()

    /** 界面语言（唯一真理源）。App.kt 观察并喂给 LocalAppLocale / AppEnvironment 生效。 */
    private val _language = MutableStateFlow(AppLanguage.SYSTEM)
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    /** 左侧边栏是否常驻固定（false = 自动隐藏，鼠标悬浮/把手呼出；true = 常驻分栏） */
    private val _leftSidebarPinned = MutableStateFlow(false)
    val leftSidebarPinned: StateFlow<Boolean> = _leftSidebarPinned.asStateFlow()

    /** 左侧边栏宽度（大屏拖拽改宽，设备本地偏好，默认 245dp） */
    private val _leftSidebarWidth = MutableStateFlow(245)
    val leftSidebarWidth: StateFlow<Int> = _leftSidebarWidth.asStateFlow()

    /** ArUI 左侧手风琴是否被用户手动收起（设备级偏好，默认 false = 未收起） */
    private val _arLeftSidebarCollapsed = MutableStateFlow(false)
    val arLeftSidebarCollapsed: StateFlow<Boolean> = _arLeftSidebarCollapsed.asStateFlow()

    /** ArUI 右侧手风琴是否被用户手动收起（设备级偏好，默认 false = 未收起） */
    private val _arRightSidebarCollapsed = MutableStateFlow(false)
    val arRightSidebarCollapsed: StateFlow<Boolean> = _arRightSidebarCollapsed.asStateFlow()

    /** 远程遥控开关状态（desktop 内嵌 server）；启停执行由 [remoteControl] hooks 完成 */
    private val _remoteControlEnabled = MutableStateFlow(false)
    val remoteControlEnabled: StateFlow<Boolean> = _remoteControlEnabled.asStateFlow()

    /** 遥控鉴权密码（空串/null = 无鉴权） */
    private val _remoteControlPassword = MutableStateFlow<String?>(null)
    val remoteControlPassword: StateFlow<String?> = _remoteControlPassword.asStateFlow()

    /** 遥控监听端口（上次成功启动后的实际端口，启动时优先用它，被占用则自动换端口） */
    private val _remotePort = MutableStateFlow(8081)
    val remotePort: StateFlow<Int> = _remotePort.asStateFlow()

    /** 遥控 server 运行状态（含端口回退提示），UI 据此展示 */
    private val _remoteServerState = MutableStateFlow<RemoteServerUiState>(RemoteServerUiState.Idle)
    val remoteServerState: StateFlow<RemoteServerUiState> = _remoteServerState.asStateFlow()

    /** Cloudflare 隧道状态（未启动 / 启动中 / 运行中(地址) / 失败） */
    private val _tunnelState = MutableStateFlow<TunnelUiState>(TunnelUiState.Idle)
    val tunnelState: StateFlow<TunnelUiState> = _tunnelState.asStateFlow()

    /** Cloudflare 隧道 token（dashboard 创建隧道后复制的连接器 token） */
    private val _tunnelToken = MutableStateFlow("")
    val tunnelToken: StateFlow<String> = _tunnelToken.asStateFlow()

    private val _tunnelApiToken = MutableStateFlow("")
    val tunnelApiToken: StateFlow<String> = _tunnelApiToken.asStateFlow()
    private val managedTunnelEnabled = MutableStateFlow(false)
    private var tunnelStartJob: Job? = null
    private val tunnelStartMutex = Mutex()

    /** 隧道公网域名。 */
    private val _tunnelDomain = MutableStateFlow("")
    val tunnelDomain: StateFlow<String> = _tunnelDomain.asStateFlow()

    /** 自动压缩触发阈值百分比（默认 20；写状态 + 持久化 + 透传 core 即时生效） */
    private val _compactionThresholdPercent = MutableStateFlow(20)
    val compactionThresholdPercent: StateFlow<Int> = _compactionThresholdPercent.asStateFlow()

    private val _selectedProjectId = MutableStateFlow<String?>(null)
    val selectedProjectId: StateFlow<String?> = _selectedProjectId.asStateFlow()

    private val _selectedConversationId = MutableStateFlow<String?>(null)
    val selectedConversationId: StateFlow<String?> = _selectedConversationId.asStateFlow()

    private val _selectedModel = MutableStateFlow<ModelOption?>(null)
    val selectedModel: StateFlow<ModelOption?> = _selectedModel.asStateFlow()

    private val _selectedAgentId = MutableStateFlow<String?>(null)
    val selectedAgentId: StateFlow<String?> = _selectedAgentId.asStateFlow()


    private val _modelReasoningLevels = MutableStateFlow<Map<String, String>>(emptyMap())
    val modelReasoningLevels: StateFlow<Map<String, String>> = _modelReasoningLevels.asStateFlow()

    /** 供应商 → 该供应商选定的 API Key ID（providerId -> apiKeyId）。按供应商记忆，跨重启恢复；缺省 = 用默认 key。 */
    private val _selectedApiKeyIds = MutableStateFlow<Map<String, String>>(emptyMap())
    val selectedApiKeyIds: StateFlow<Map<String, String>> = _selectedApiKeyIds.asStateFlow()

    /** 当前选中的执行策略（AUTONOMOUS/APPROVAL），由选中 Agent 派生；无选择时回退 AUTONOMOUS */
    val selectedAgentMode: StateFlow<AgentMode> =
        combine(_selectedAgentId, availableAgents) { agentId, agents ->
            val list = agents.ifEmpty { BuiltinAgents.ALL }
            list.find { it.id == agentId }?.mode ?: AgentMode.AUTONOMOUS
        }.stateIn(scope, SharingStarted.Eagerly, AgentMode.AUTONOMOUS)

    /** 进程真实资源占用（CPU、内存堆与 RSS），由后台协程以 1s 周期轮询 [AiCore.getProcessStats] */
    private val _processStats = MutableStateFlow<ProcessStats?>(null)
    val processStats: StateFlow<ProcessStats?> = _processStats.asStateFlow()

    init {
        // 轮询进程资源占用（1秒一次，失败静默跳过）
        scope.launch {
            while (isActive) {
                aiCore.getProcessStats().getOrNull()?.let { stats ->
                    _processStats.value = stats
                }
                delay(1000)
            }
        }

        // 观察可用模型列表：自愈机制（列表重建后重指向同款新实例，保持 supportsImages / reasoningLevels 等字段与最新状态同步）
        scope.launch {
            availableModels.collect { models ->
                val current = _selectedModel.value ?: return@collect
                val matched = models.find { it.id == current.id && it.provider == current.provider }
                    ?: models.find { it.id == current.id }
                if (matched != null && matched !== current) {
                    _selectedModel.value = matched
                }
            }
        }
    }

    // ───── C. 写侧 action(同步更新内部值 + 异步持久化) ─────

    /** 尚未落盘的持久化写数量（含排队中），退出前用 [flushPreferences] 等待归零。 */
    private val pendingWriteCount = MutableStateFlow(0)

    /** 写侧 action 共用：值非空 -> putString，为空 -> remove（异步持久化，不阻塞 UI）。 */
    private fun <T> persist(key: String, value: T?, encode: (T) -> String) {
        pendingWriteCount.update { it + 1 }
        scope.launch {
            try {
                if (value != null) preferences.putString(key, encode(value))
                else preferences.remove(key)
            } finally {
                pendingWriteCount.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    /**
     * 同步落盘：应用退出前调用，等待所有已启动的持久化写完成（带 2s 兜底超时）。
     * 避免用户在最后一次选择后立刻关闭窗口导致偏好丢失。
     */
    suspend fun flushPreferences() {
        withTimeoutOrNull(2_000) { pendingWriteCount.first { it == 0 } }
    }

    private val flushCallbacks = mutableListOf<suspend () -> Unit>()

    /** 注册程序关闭时的 flush 回调（如 VM 保存草稿到会话）。 */
    fun registerFlushCallback(callback: suspend () -> Unit) {
        flushCallbacks.add(callback)
    }

    /** 注销程序关闭时的 flush 回调（幂等；屏幕 DisposableEffect 清理，防重注册 / 回调长期持有已销毁 VM）。 */
    fun deregisterFlushCallback(callback: suspend () -> Unit) {
        flushCallbacks.remove(callback)
    }

    /** 程序关闭前同步 flush：先跑所有注册的 flush 回调（compose state 等），再等待偏好写盘完成。 */
    suspend fun flushAll() {
        flushCallbacks.forEach { runCatching { it() } }
        flushPreferences()
    }

    fun setTheme(value: AppThemeMode) {
        _theme.value = value
        persist("app.theme", value) { it.name }
    }

    /** 切换界面语言（设置页-通用调用）。写状态 + 持久化；生效链路在 App.kt → AppEnvironment。 */
    fun setLanguage(value: AppLanguage) {
        _language.value = value
        persist("app.language", value) { it.name }
    }

    /** 切换左侧边栏常驻固定状态（写状态 + 持久化） */
    fun setLeftSidebarPinned(value: Boolean) {
        _leftSidebarPinned.value = value
        persist("ui.sidebar.pinned", value) { it.toString() }
    }

    fun setArLeftSidebarCollapsed(value: Boolean) {
        _arLeftSidebarCollapsed.value = value
        persist("ui.aeroui.leftSidebarCollapsed", value) { it.toString() }
    }

    fun setArRightSidebarCollapsed(value: Boolean) {
        _arRightSidebarCollapsed.value = value
        persist("ui.aeroui.rightSidebarCollapsed", value) { it.toString() }
    }

    /** 设置左侧边栏宽度（钳制 200-500，写状态 + 持久化） */
    fun setLeftSidebarWidth(value: Int) {
        val clamped = value.coerceIn(200, 500)
        _leftSidebarWidth.value = clamped
        persist("ui.sidebar.width", clamped) { it.toString() }
    }

    /** 设置自动压缩触发阈值百分比（30-95，写状态 + 持久化 + 透传 core 即时生效） */
    fun setCompactionThreshold(value: Int) {
        val clamped = value.coerceIn(10, 95)
        _compactionThresholdPercent.value = clamped
        persist("app.compaction.threshold", clamped) { it.toString() }
        scope.launch { aiCore.setCompactionThresholdPercent(clamped) }
    }

    /**
     * 远程遥控开关（设置页调用）。只写状态 + 持久化；
     * server 启停由 [startRemoteControl]/[stopRemoteControl] 执行（异步拿结果）。
     * 已 Running 且密码变化 → 先 stop 再 start（新密码即时生效；enabled 流保持 true 不触发宿主 collector 重入）。
     */
    fun setRemoteControl(enabled: Boolean, password: String?) {
        val newPassword = password?.takeIf { it.isNotBlank() }
        val restartWithNewPassword = enabled &&
            _remoteServerState.value is RemoteServerUiState.Running &&
            _remoteControlPassword.value != newPassword
        _remoteControlEnabled.value = enabled
        _remoteControlPassword.value = newPassword
        persist("remote.enabled", enabled) { it.toString() }
        persist("remote.password", newPassword) { it }
        if (!enabled) {
            stopRemoteControl()
        } else if (restartWithNewPassword) {
            // startRemoteControl 幂等守卫会跳过 Starting/Running：必须先 stop 置 Idle 再 start。
            stopRemoteControl()
            startRemoteControl()
        } else {
            startRemoteControl()
        }
    }

    /**
     * 修改遥控监听端口（写状态 + 持久化）。非法端口直接忽略，不钳制、不落盘、不静默改成默认值。
     * 服务正在运行时先 stop 再 start，让新端口立即生效（必须按此顺序，start 自带幂等守卫）。
     */
    fun setRemotePort(port: Int) {
        if (port !in 1..65535) {
            DebugLog.info("remote", "Ignoring invalid remote port: $port")
            return
        }
        val running = _remoteControlEnabled.value && _remoteServerState.value is RemoteServerUiState.Running
        _remotePort.value = port
        persist("remote.port", port) { it.toString() }
        if (running) {
            stopRemoteControl()
            startRemoteControl()
        }
    }

    /** 启动遥控 server：用已保存端口起，占用则自动换端口；结果回写 [remoteServerState] 并保存实际端口。 */
    fun startRemoteControl() {
        val hooks = remoteControl ?: run { _remoteServerState.value = RemoteServerUiState.Failed(UiMessage(Res.string.remote_unsupported)) ; return }
        val current = _remoteServerState.value
        if (current is RemoteServerUiState.Starting || current is RemoteServerUiState.Running) return
        _remoteServerState.value = RemoteServerUiState.Starting
        scope.launch {
            val result = hooks.start(_remotePort.value, _remoteControlPassword.value)
            _remoteServerState.value = when (result) {
                is RemoteStartResult.Started -> {
                    if (result.port != _remotePort.value) {
                        _remotePort.value = result.port
                        persist("remote.port", result.port) { it.toString() }
                    }
                    RemoteServerUiState.Running(result.port, result.portFallback)
                }
                is RemoteStartResult.Failed -> {
                    hooks.stop()
                    RemoteServerUiState.Failed(UiMessage(Res.string.err_generic, listOf(result.reason)))
                }
            }
            if (_remoteControlEnabled.value && managedTunnelEnabled.value && _tunnelApiToken.value.isNotBlank()) {
                startTunnel()
            }
        }
    }

    /** 停止遥控 server。 */
    fun stopRemoteControl() {
        pauseTunnel()
        remoteControl?.stop()
        _remoteServerState.value = RemoteServerUiState.Idle
    }

    /** 启动 Cloudflare 隧道（仅当遥控 server 运行时可启动）；结果回写 [tunnelState]。 */
    fun startTunnel() {
        val hooks = remoteControl ?: return
        val server = remoteServerState.value as? RemoteServerUiState.Running ?: return
        val tunnel = _tunnelState.value
        if (tunnel is TunnelUiState.Starting || tunnel is TunnelUiState.Running) return
        val token = _tunnelToken.value
        val apiToken = _tunnelApiToken.value.trim().takeIf { it.isNotEmpty() }
        val domain = _tunnelDomain.value.takeIf { it.isNotBlank() }
        if (!_tunnelState.compareAndSet(tunnel, TunnelUiState.Starting)) return
        tunnelStartJob = scope.launch {
            tunnelStartMutex.withLock {
                val result = try {
                    if (preferences.getString("tunnel.apiToken") != apiToken) {
                        if (apiToken == null) preferences.remove("tunnel.apiToken")
                        else preferences.putString("tunnel.apiToken", apiToken)
                    }
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    TunnelStartResult.ConfigurationFailed(UiMessage(Res.string.settings_tunnel_token_storage_failed))
                } ?: hooks.startTunnel(server.port, token, domain, apiToken)
                if (!isActive) return@withLock
                _tunnelState.value = when (result) {
                    is TunnelStartResult.Started -> {
                        if (apiToken != null && !managedTunnelEnabled.value) {
                            managedTunnelEnabled.value = true
                            persist("tunnel.managedEnabled", true) { it.toString() }
                        }
                        TunnelUiState.Running(result.url)
                    }
                    is TunnelStartResult.NotInstalled -> TunnelUiState.Failed(UiMessage(Res.string.tunnel_not_installed_msg), notInstalled = true)
                    is TunnelStartResult.Failed -> TunnelUiState.Failed(UiMessage(Res.string.err_generic, listOf(result.reason)))
                    is TunnelStartResult.ConfigurationFailed -> TunnelUiState.Failed(result.reason)
                }
            }
        }
    }

    /** 停止隧道。 */
    fun stopTunnel() {
        managedTunnelEnabled.value = false
        persist("tunnel.managedEnabled", false) { it.toString() }
        pauseTunnel()
    }

    private fun pauseTunnel() {
        tunnelStartJob?.cancel()
        remoteControl?.stopTunnel()
        _tunnelState.value = TunnelUiState.Idle
    }

    fun setTunnelApiToken(token: String) {
        _tunnelApiToken.value = token
    }

    /** 设置隧道 token（写状态 + 持久化；空白清除持久化）。 */
    fun setTunnelToken(token: String) {
        _tunnelToken.value = token
        persist("tunnel.token", token.takeIf { it.isNotBlank() }) { it }
    }

    /** 设置隧道公网域名（写状态 + 持久化；空白清除持久化）。 */
    fun setTunnelDomain(domain: String) {
        _tunnelDomain.value = domain
        persist("tunnel.domain", domain.takeIf { it.isNotBlank() }) { it }
    }

    fun selectProject(id: String?) {
        _selectedProjectId.value = id
        persist("workspace.lastProjectId", id) { it }
    }

    fun selectConversation(id: String?) {
        _selectedConversationId.value = id
        persist("workspace.lastConversationId", id) { it }
    }

    /**
     * 级联清理:外部(AiCore)删除一个项目成功后调用一次。
     * 这是**唯一**允许偏好与引擎状态对齐的地方,ViewModel **不要**各自手写清理。
     * 内部动作:
     *   - 若 selectedProjectId == projectId → 自动切到 projects.value.firstOrNull()?.id,null 时清空
     *   - 若 selectedConversationId 属于被删项目 → 清空(因为 conversation 已不存在)
     *   - 清理 workspace.lastProjectId / workspace.lastConversationId(若它们指向被删)
     */
    fun handleProjectDeleted(projectId: String) {
        val deletedProjectConversations = projects.value
            .find { it.id == projectId }
            ?.conversations
            ?.map { it.id }
            .orEmpty()
        deletedProjectConversations.forEach { convId ->
            uiBrowserHost?.closeSession(convId)
        }
        if (_selectedConversationId.value in deletedProjectConversations || _selectedProjectId.value == projectId) {
            selectConversation(null)
        }
        if (_selectedProjectId.value == projectId) {
            val next = projects.value.firstOrNull { it.id != projectId }?.id
            selectProject(next)
        }
        scope.launch {
            pendingWriteCount.update { it + 1 }
            try {
                if (preferences.getString("workspace.lastProjectId") == projectId) {
                    preferences.remove("workspace.lastProjectId")
                    preferences.remove("workspace.lastConversationId")
                }
            } finally {
                pendingWriteCount.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    /**
     * 会话删除后的状态对齐：被删会话如果处于当前选中状态，则清空选中；同时清理持久化偏好。
     */
    fun handleConversationDeleted(conversationId: String) {
        uiBrowserHost?.closeSession(conversationId)
        if (_selectedConversationId.value == conversationId) {
            selectConversation(null)
        }
        scope.launch {
            pendingWriteCount.update { it + 1 }
            try {
                if (preferences.getString("workspace.lastConversationId") == conversationId) {
                    preferences.remove("workspace.lastConversationId")
                }
            } finally {
                pendingWriteCount.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    fun selectModel(m: ModelOption?) {
        // selectedModel 为当前活跃会话设置的内存镜像，不入偏好文件：
        // 由会话设置同步，写库前先调此处。
        _selectedModel.value = m
    }

    fun getModelReasoningLevel(modelId: String): String? = _modelReasoningLevels.value[modelId]

    fun setModelReasoningLevel(modelId: String, level: String?) {
        // 推理档位为当前活跃会话设置的内存镜像（effectiveThinkingLevel 唯一推导链输入）：
        // 由会话设置同步，写库前先调此处。
        _modelReasoningLevels.update { current ->
            if (level != null) current + (modelId to level) else current - modelId
        }
    }

    /** 该供应商选定的 API Key ID；null = 用默认 key。 */
    fun getApiKeyId(providerId: String): String? = _selectedApiKeyIds.value[providerId]

    /** 选定该供应商的 API Key（唯一入口）；apiKeyId 为 null 表示用默认 key。按供应商记忆（仅内存，由会话快照设置）。 */
    fun selectApiKey(providerId: String, apiKeyId: String?) {
        _selectedApiKeyIds.update { current ->
            if (apiKeyId != null) current + (providerId to apiKeyId) else current - providerId
        }
    }

    fun selectAgent(id: String?) {
        // selectedAgentId 为当前活跃会话设置的内存镜像，不入偏好文件：
        // 由会话设置同步，写库前先调此处。
        DebugLog.info("AppState", "selectAgent: requestedId=$id, oldAgentId=${_selectedAgentId.value}")
        _selectedAgentId.value = id
    }

    /**
     * 按执行策略（AUTONOMOUS / APPROVAL）切换 Agent。
     */
    fun selectAgentMode(mode: AgentMode) {
        val agents = availableAgents.value.ifEmpty { BuiltinAgents.ALL }
        val currentAgent = agents.find { it.id == _selectedAgentId.value }
        val targetAgent = agents.find { it.mode == mode }
            ?: BuiltinAgents.ALL.find { it.mode == mode }
        DebugLog.info("AppState", "selectAgentMode: requested=$mode, currentAgentId=${currentAgent?.id}, targetAgentId=${targetAgent?.id}")
        selectAgent(targetAgent?.id)
    }

    // ───── D. 启动 hydration ─────

    suspend fun hydrate() {
        _theme.value = AppThemeMode.fromString(preferences.getString("app.theme"))
        _language.value = AppLanguage.fromString(preferences.getString("app.language"))
        _leftSidebarPinned.value = preferences.getBoolean("ui.sidebar.pinned", false)
        _leftSidebarWidth.value = preferences.getString("ui.sidebar.width")?.toIntOrNull() ?: 245
        _arLeftSidebarCollapsed.value = preferences.getBoolean("ui.aeroui.leftSidebarCollapsed", false)
        _arRightSidebarCollapsed.value = preferences.getBoolean("ui.aeroui.rightSidebarCollapsed", false)

        _remoteControlPassword.value = preferences.getString("remote.password")
        _remotePort.value = preferences.getString("remote.port")?.toIntOrNull() ?: 8081

        _tunnelToken.value = preferences.getString("tunnel.token") ?: ""
        try {
            _tunnelApiToken.value = preferences.getString("tunnel.apiToken").orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _tunnelState.value = TunnelUiState.Failed(UiMessage(Res.string.settings_tunnel_token_storage_failed))
        }
        managedTunnelEnabled.value = preferences.getBoolean("tunnel.managedEnabled")
        _tunnelDomain.value = preferences.getString("tunnel.domain") ?: ""
        _remoteControlEnabled.value = preferences.getBoolean("remote.enabled")

        _compactionThresholdPercent.value = preferences.getString("app.compaction.threshold")?.toIntOrNull() ?: 20

        _selectedProjectId.value = preferences.getString("workspace.lastProjectId")
        _selectedConversationId.value = preferences.getString("workspace.lastConversationId")

        // 把持久化的阈值同步给 core（重启后 core 也用持久化的值）
        scope.launch { aiCore.setCompactionThresholdPercent(_compactionThresholdPercent.value) }
    }
}

val LocalAppState = staticCompositionLocalOf<AppState> {
    error("AppState not provided. Wrap your App root with CompositionLocalProvider(LocalAppState provides ...)")
}
