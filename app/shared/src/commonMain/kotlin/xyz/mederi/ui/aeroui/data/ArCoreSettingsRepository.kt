package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ChatGptAuthState
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.AppInfo
import xyz.mederi.platformInfo
import xyz.mederi.ui.aeroui.settings.ArSettingsSystem
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArRemoteServerState
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArTunnelState
import xyz.mederi.ui.aeroui.theme.ArThemeMode

private val DefaultSidebarUncollapsed: StateFlow<Boolean> = MutableStateFlow(false)
private val DefaultNoLastSession: StateFlow<String?> = MutableStateFlow(null)

/**
 * 设备级偏好源（主题 / 语言）。
 *
 * AGENTS.md §5.7：theme / language 属 AppState（宿主设备级偏好），不归 AiCore（服务端状态）。
 * 本接口把 ArUI 数据层与具体 AppState 实现隔离（测试可换内存实现）：
 * - 读侧：StateFlow，与 AppState.theme / language / selectedProjectId 同源；
 *   lastProjectId：上次打开项目（设备级偏好，恢复上次工作区用）；
 * - 写侧：suspend 回调，失败以异常上抛，由仓储包装为 Result（禁止崩溃、禁止静默伪装成功）。
 */
internal interface ArAppPreferencesSource {
    val theme: StateFlow<ArThemeMode>
    val language: StateFlow<String>
    /** 上次打开项目（设备级偏好，恢复上次工作区用；null = 无记录） */
    val lastProjectId: StateFlow<String?>

    /** 上次打开会话（设备级偏好，恢复上次会话用；null = 无记录）。默认实现：常量 null + 写入显式失败。 */
    val lastSessionId: StateFlow<String?> get() = DefaultNoLastSession
    suspend fun setLastSessionId(sessionId: String?) {
        throw UnsupportedOperationException("Last session preferences require the real host")
    }

    /** 左侧手风琴是否手动收起（设备级偏好）。默认实现：常量未收起 + 写入显式失败。 */
    val leftSidebarCollapsed: StateFlow<Boolean> get() = DefaultSidebarUncollapsed
    val rightSidebarCollapsed: StateFlow<Boolean> get() = DefaultSidebarUncollapsed
    suspend fun setLeftSidebarCollapsed(collapsed: Boolean) {
        throw UnsupportedOperationException("Sidebar collapse preferences require the real host")
    }
    suspend fun setRightSidebarCollapsed(collapsed: Boolean) {
        throw UnsupportedOperationException("Sidebar collapse preferences require the real host")
    }

    suspend fun setTheme(theme: ArThemeMode)
    suspend fun setLanguage(language: String)
    /** 记录上次打开项目（null = 清除记录） */
    suspend fun setLastProjectId(projectId: String?)
}

/**
 * 设置域真实适配器：把 ArUI 的供应商设置从 Fake 数据源切到真实 [AiCore] 契约。
 *
 * - providers / builtinPresets 直接来自 [AiCore.providers] / [AiCore.builtinPresets]（契约模型，零映射）；
 * - sandboxStatuses / sandboxes 为本地投影：契约无沙箱批量流，由 [getSandboxStatus] / [updateSandboxSettings]
 *   成功后更新并随 [observeSettings] 发出（首版初始为空 map，按项目懒填充）；
 * - agents / agentConcurrency 为本地投影：订阅 observeSettings 时懒加载一次 + 写侧成功后重拉刷新；
 * - 设备级偏好（theme / language）走 [appPreferences]，不进 AiCore（AGENTS.md §5.7）；
 * - 远程遥控走 [remoteHost] 宿主能力：读侧 combine 进 observeSettings，写侧转调宿主回调；
 *   null = 平台不支持，读侧 supported=false、写侧 Result.failure（不伪装成功）；
 * - dismissNotification 首版占位返回 success（通知不来自真实数据源）；
 * - 19 个供应商方法与沙盒方法同签名直通 [AiCore]：返回什么就透传什么（成功/失败），不吞错、不伪装成功。
 */
internal class ArCoreSettingsRepository(
    private val aiCore: AiCore,
    private val appPreferences: ArAppPreferencesSource,
    private val remoteHost: ArRemoteControlSource? = null,
) : ArSettingsRepository {

    /** 按项目沙箱状态投影：[getSandboxStatus] 成功后更新（契约无批量流，本地缓存最新值）。 */
    private val sandboxStatuses = MutableStateFlow<Map<String, SandboxStatusInfo>>(emptyMap())

    /** 按项目沙盒设置投影：[updateSandboxSettings] 成功后更新（契约无批量流，本地缓存最新值）。 */
    private val sandboxes = MutableStateFlow<Map<String, SandboxSettings>>(emptyMap())

    /** 全局子代理角色配置投影：订阅时懒加载 + 写侧成功后重拉（契约无事件流，对齐 sandboxes 投影模式）。 */
    private val agents = MutableStateFlow<List<SubagentConfigItem>>(emptyList())

    /** 全局子代理并发上限投影：同 [agents]；首值 2 = core DEFAULT_MAX_CONCURRENT。 */
    private val agentConcurrency = MutableStateFlow(2)

    override fun observeSettings(): Flow<ArSettingsData> =
        combine(
            aiCore.providers,
            appPreferences.theme,
            appPreferences.language,
            sandboxStatuses,
        ) { providers, theme, language, statuses ->
            ArSettingsData(
                providers = providers,
                builtinPresets = aiCore.builtinPresets,
                theme = theme,
                language = language,
                sandboxStatuses = statuses,
            )
        }
            .combine(processStatsPolling) { data, system -> data.copy(system = system) }
            .combine(sandboxes) { data, current -> data.copy(sandboxes = current) }
            .combine(agents) { data, current -> data.copy(agents = current) }
            .combine(agentConcurrency) { data, count -> data.copy(agentConcurrency = count) }
            .combine(observeRemote()) { data, remote -> data.copy(remote = remote) }
            // 订阅时懒加载一次全局子代理配置（suspend 拉取 → 本地投影；失败保持当前值，写后重拉补偿）
            .onStart { refreshSubagentProjection() }

    /**
     * 远程域读侧：宿主流分两组 combine（一次上游变化只发一帧完整快照，避免中间态闪烁）。
     * 无宿主 = 平台不支持，恒发单帧 supported=false（不伪造 enabled/serverState）。
     */
    private fun observeRemote(): Flow<ArRemoteSettingsData> {
        val host = remoteHost ?: return flowOf(ArRemoteSettingsData(supported = false))
        val identity = combine(
            host.enabled, host.password, host.apiToken, host.tunnelToken, host.domain,
        ) { enabled, password, apiToken, tunnelToken, domain ->
            RemoteFields(enabled, password, apiToken, tunnelToken, domain)
        }
        val hostInfo = combine(
            host.port, host.localAddress, host.cloudflaredInstalled, host.supported,
        ) { port, localAddress, cloudflaredInstalled, supported ->
            RemoteExtras(port, localAddress, cloudflaredInstalled, supported)
        }
        return combine(identity, hostInfo) { fields, extras ->
            fields.copy(
                port = extras.port, localAddress = extras.localAddress,
                cloudflaredInstalled = extras.cloudflaredInstalled, supported = extras.supported,
            )
        }
            .combine(host.serverState) { fields, server -> fields.withServer(server) }
            .combine(host.tunnelState) { fields, tunnel ->
                fields.toData(tunnel = tunnel)
            }
    }

    /** observeRemote 的中间投影；仅用于把多流合并成一帧完整快照，不对外暴露。 */
    private data class RemoteFields(
        val enabled: Boolean = false,
        val password: String = "",
        val apiToken: String = "",
        val tunnelToken: String = "",
        val domain: String = "",
        val port: Int = 0,
        val localAddress: String? = null,
        val cloudflaredInstalled: Boolean = false,
        val supported: Boolean = false,
        val server: ArRemoteServerState = ArRemoteServerState.Idle,
    ) {
        fun withServer(server: ArRemoteServerState) = copy(server = server)

        fun toData(tunnel: ArTunnelState) = ArRemoteSettingsData(
            enabled = enabled,
            password = password,
            apiToken = apiToken,
            tunnelToken = tunnelToken,
            domain = domain,
            lanAddress = localAddress,
            tunnelRunning = tunnel is ArTunnelState.Running,
            publicUrl = (tunnel as? ArTunnelState.Running)?.url,
            supported = supported,
            serverState = server,
            port = port,
            tunnel = tunnel,
            cloudflaredInstalled = cloudflaredInstalled,
        )
    }

    /** observeRemote 的宿主信息中间投影（与身份字段并行 combine）。 */
    private data class RemoteExtras(
        val port: Int,
        val localAddress: String?,
        val cloudflaredInstalled: Boolean,
        val supported: Boolean,
    )

    /** 工作目录与旧数据残留提示均为契约透传：真理源在 core settings / 宿主配置根，仓储不缓存副本。 */
    override fun observeWorkingDirectory(): Flow<String?> = aiCore.observeWorkingDirectory()

    override suspend fun setWorkingDirectory(path: String): Result<Unit> = aiCore.setWorkingDirectory(path)

    override suspend fun legacyDataDirectoryHint(): Boolean = aiCore.legacyDataDirectoryHint()

    /**
     * 拉取全局子代理配置写入本地投影（[agents] / [agentConcurrency]）。
     * 读侧失败保持当前投影值（首次为空列表 / 默认 2）不吞错、不伪装成功：由写后重拉与下次订阅补偿。
     */
    private suspend fun refreshSubagentProjection() {
        aiCore.listSubagentConfigs().onSuccess { agents.value = it }
        aiCore.getSubagentGlobalSettings().onSuccess { agentConcurrency.value = it.maxConcurrentAgents }
    }

    /**
     * 进程资源监测流（TopBar 系统摘要 + 设置页系统信息数据源）。
     *
     * - 契约注释（AiCore.getProcessStats）建议 UI 以 500ms~1s 轮询——这里取 1s，仅在有订阅者时运行（Flow 冷流天性）；
     * - 失败按无数据显示（system = null，TopBar 隐藏摘要文本），不重试风暴、不崩溃；
     * - 版本/平台/运行时等静态字段经 expect/actual 的平台信息源获取（commonMain 内零 java.*）。
     */
    private val processStatsPolling: Flow<ArSettingsSystem?> = flow {
        while (currentCoroutineContext().isActive) {
            val stats = aiCore.getProcessStats().getOrNull()
            emit(
                stats?.let {
                    val platform = platformInfo()
                    ArSettingsSystem(
                        version = AppInfo.VERSION,
                        platform = "${platform.osName} · ${platform.arch}",
                        runtime = platform.osVersion,
                        configDirectory = aiCore.configDir ?: "-",
                        preferencesPath = "~/.mederi/preferences.json",
                        physicalMemoryRssMb = ((it.rssBytes ?: 0L) / (1024L * 1024L)).toInt(),
                        jvmHeapUsedMb = (it.heapUsedBytes / (1024L * 1024L)).toInt(),
                        jvmHeapMaxMb = ((it.heapMaxBytes ?: 0L).let { max -> if (max > 0) max else 0L } / (1024L * 1024L)).toInt(),
                    )
                }
            )
            delay(1_000)
        }
    }

    // ── 设备级偏好（转发 [appPreferences]，不进 AiCore；回调异常经 Result 上抛，不崩溃） ──

    override suspend fun setTheme(theme: ArThemeMode): Result<Unit> =
        runCatching { appPreferences.setTheme(theme) }

    override suspend fun setLanguage(language: String): Result<Unit> =
        runCatching { appPreferences.setLanguage(language) }

    override fun observeSidebarCollapsed(): Flow<ArSidebarCollapsed> =
        combine(appPreferences.leftSidebarCollapsed, appPreferences.rightSidebarCollapsed) { left, right ->
            ArSidebarCollapsed(left, right)
        }

    override suspend fun setSidebarCollapsed(collapsed: ArSidebarCollapsed): Result<Unit> = runCatching {
        appPreferences.setLeftSidebarCollapsed(collapsed.left)
        appPreferences.setRightSidebarCollapsed(collapsed.right)
    }

    /** 上次打开项目：读侧转发 [appPreferences.lastProjectId]（AppState 设备级偏好同源，StateFlow 本身即 Flow）。 */
    fun observeLastProjectId(): Flow<String?> = appPreferences.lastProjectId

    /**
     * 记录上次打开项目：转发 [appPreferences.setLastProjectId]，回调异常经 Result 上抛，不崩溃；
     * 调用方可忽略失败（偏好写失败不阻断切项目）。
     */
    suspend fun setLastProjectId(projectId: String?): Result<Unit> =
        runCatching { appPreferences.setLastProjectId(projectId) }

    /** 上次打开会话：读侧转发 [appPreferences.lastSessionId]（AppState 设备级偏好同源）。 */
    fun observeLastSessionId(): Flow<String?> = appPreferences.lastSessionId

    /** 记录上次打开会话（null = 清除记录）；回调异常经 Result 上抛，不崩溃。 */
    suspend fun setLastSessionId(sessionId: String?): Result<Unit> =
        runCatching { appPreferences.setLastSessionId(sessionId) }

    // ── 供应商域（与 AiCore 同签名直通，透传返回） ──

    override suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig> =
        aiCore.createCustomProvider(input)

    override suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig> =
        aiCore.addBuiltinProvider(name, apiKey)

    override suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit> =
        aiCore.configureProvider(providerId, input)

    override suspend fun deleteProvider(providerId: String): Result<Unit> =
        aiCore.deleteProvider(providerId)

    override suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Result<Unit> =
        aiCore.setProviderRetrySetting(providerId, autoRetryEnabled, retryMaxDelaySeconds)

    override suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean): Result<ApiKeyOption> =
        aiCore.addProviderApiKey(providerId, name, key, isDefault)

    override suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit> =
        aiCore.deleteProviderApiKey(providerId, keyId)

    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit> =
        aiCore.setDefaultProviderApiKey(providerId, keyId)

    override suspend fun addProviderModel(
        providerId: String, providerModelId: String, name: String, supportsThinking: Boolean, supportsImages: Boolean,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>, isEnabled: Boolean,
    ): Result<Unit> = aiCore.addProviderModel(
        providerId, providerModelId, name, supportsThinking, supportsImages, contextWindow, maxTokens, reasoningLevels, isEnabled,
    )

    override suspend fun updateProviderModel(
        providerId: String, modelId: String, name: String?, supportsThinking: Boolean?, supportsImages: Boolean?,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?,
    ): Result<Unit> = aiCore.updateProviderModel(
        providerId, modelId, name, supportsThinking, supportsImages, contextWindow, maxTokens, reasoningLevels, isEnabled, optimizeForRequestCount,
    )

    override suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit> =
        aiCore.deleteProviderModel(providerId, modelId)

    /**
     * 批量开关供应商全部模型：取 [AiCore.providers] 当前快照，循环调用单模型契约 [AiCore.setModelEnabled]。
     * 首个失败即返回该失败（fail-fast），不假装成功。
     */
    override suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean): Result<Unit> {
        val provider = aiCore.providers.value.firstOrNull { it.id == providerId }
            ?: return Result.failure(IllegalArgumentException("Provider not found: $providerId"))
        for (model in provider.models) {
            aiCore.setModelEnabled(providerId, model.id, enabled).onFailure { return Result.failure(it) }
        }
        return Result.success(Unit)
    }

    override suspend fun refreshProviderModels(providerId: String): Result<List<String>> =
        aiCore.refreshProviderModels(providerId)

    override suspend fun autoSetupProviderModels(providerId: String): Result<Int> =
        aiCore.autoSetupProviderModels(providerId)

    override suspend fun startChatGptLogin(providerId: String?): Result<ChatGptAuthState> =
        aiCore.startChatGptLogin(providerId)

    override suspend fun disconnectChatGpt(providerId: String): Result<Unit> =
        aiCore.disconnectChatGpt(providerId)

    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit> =
        aiCore.updateSubagentConfig(role, input).onSuccess { refreshSubagentProjection() }

    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> =
        aiCore.updateSubagentGlobalSettings(input).onSuccess { refreshSubagentProjection() }

    // ── 会话级子代理设置（直通 AiCore；仅 EXECUTOR/RESEARCHER，null input = 清除覆盖恢复默认） ──

    override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> =
        aiCore.listSessionSubagentConfigs(conversationId)

    override suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> =
        aiCore.updateSessionSubagentConfig(conversationId, role, input)

    override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> =
        aiCore.getSessionSubagentGlobalSettings(conversationId)

    override suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> =
        aiCore.updateSessionSubagentGlobalSettings(conversationId, input)

    // ── 沙盒（直通 AiCore，成功后刷新本地投影供 observeSettings 使用） ──

    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> =
        aiCore.updateSandboxSettings(projectId, settings).onSuccess { saved ->
            sandboxes.value = sandboxes.value + (projectId to saved)
        }

    /**
     * 读取沙盒设置：直通透传 [AiCore.getSandboxSettings]，成功后回填 [sandboxes] 投影
     * （供 [observeSettings] 读侧使用，使切工作区后 currentSandbox 反映 core 真值；不吞错、不伪装成功）。
     */
    override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
        aiCore.getSandboxSettings(projectId).onSuccess { settings ->
            sandboxes.value = sandboxes.value + (projectId to settings)
        }

    override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> =
        aiCore.getSandboxStatus(projectId).onSuccess { status ->
            sandboxStatuses.value = sandboxStatuses.value + (projectId to status)
        }

    // ── 宿主能力（远程设置走宿主真回调；无宿主诚实失败） ──

    /**
     * 远程设置写侧：按字段差异转调宿主，避免无关保存重复重启 server。
     * 任一回调异常都经 [runCatching] 包装为 Result.failure，由 UI 呈现，不吞错、不伪装成功。
     */
    override suspend fun saveRemoteSettings(remote: ArRemoteSettingsData): Result<Unit> {
        val host = remoteHost
            ?: return Result.failure(IllegalStateException("Remote control not supported on this platform"))
        return runCatching {
            if (remote.enabled != host.enabled.value || remote.password != host.password.value) {
                host.setEnabled(remote.enabled, remote.password)
            }
            if (remote.port != host.port.value) host.setPort(remote.port)
            if (remote.apiToken != host.apiToken.value) host.setApiToken(remote.apiToken)
            if (remote.tunnelToken != host.tunnelToken.value) host.setTunnelToken(remote.tunnelToken)
            if (remote.domain != host.domain.value) host.setDomain(remote.domain)
            if (remote.tunnelRunning) host.startTunnel() else host.stopTunnel()
        }
    }

    /** 失败态重试：直接转调宿主 retryServer（AppState.startRemoteControl），无宿主诚实失败。 */
    override suspend fun retryRemoteServer(): Result<Unit> {
        val host = remoteHost
            ?: return Result.failure(IllegalStateException("Remote control not supported on this platform"))
        return runCatching { host.retryServer() }
    }

    /** 关闭通知：首版通知不来自真实数据源（Fake 演示能力），直接返回 success。 */
    override suspend fun dismissNotification(id: String): Result<Unit> = Result.success(Unit)
}
