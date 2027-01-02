package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.StateFlow
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.*
import xyz.mederi.core.contract.models.*
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArRemoteServerState
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArTunnelState
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/**
 * 远程遥控宿主能力（desktop = AppState hooks；wasm/移动端不注入 = null）。
 *
 * 读侧全部为 StateFlow，写侧 suspend 回调抛异常由仓储包装 Result（不吞错、不伪装成功）。
 * [supported] = 宿主确实注入了 hooks；未注入时仓储直接给 false 快照，UI 不显示假开关。
 */
internal interface ArRemoteControlSource {
    val enabled: StateFlow<Boolean>
    val password: StateFlow<String>
    val apiToken: StateFlow<String>
    val tunnelToken: StateFlow<String>
    val domain: StateFlow<String>
    val port: StateFlow<Int>
    val localAddress: StateFlow<String?>
    val cloudflaredInstalled: StateFlow<Boolean>
    val supported: StateFlow<Boolean>
    val serverState: StateFlow<ArRemoteServerState>
    val tunnelState: StateFlow<ArTunnelState>

    suspend fun setEnabled(enabled: Boolean, password: String?)
    suspend fun setPort(port: Int)
    suspend fun setApiToken(token: String)
    suspend fun setTunnelToken(token: String)
    suspend fun setDomain(domain: String)
    suspend fun startTunnel()
    suspend fun stopTunnel()
    /** 失败态重试 server（用当前已保存密码）。 */
    suspend fun retryServer()
}

/** ArUI 两侧手风琴的手动收起标记（true = 用户手动收起；默认两侧都未收起）。 */
data class ArSidebarCollapsed(val left: Boolean = false, val right: Boolean = false)

interface ArSettingsRepository {
    fun observeSettings(): Flow<ArSettingsData>

    /** 软件工作目录观察流（真实现透传 AiCore；null = 未设置/宿主不支持）。 */
    fun observeWorkingDirectory(): Flow<String?>

    /** 软件工作目录写入（真实现透传 AiCore；失败经 Result 上抛，由 UI 呈现，不吞错）。 */
    suspend fun setWorkingDirectory(path: String): Result<Unit>

    /** 旧版单根布局残留提示（仅桌面宿主可达；遥控端 false）。 */
    suspend fun legacyDataDirectoryHint(): Boolean

    suspend fun setTheme(theme: ArThemeMode): Result<Unit>
    suspend fun setLanguage(language: String): Result<Unit>
    /** ArUI 两侧手风琴手动收起标记（设备级偏好，跨重启保留）。默认实现：两侧都未收起。 */
    fun observeSidebarCollapsed(): Flow<ArSidebarCollapsed> = flowOf(ArSidebarCollapsed())

    /** 写入手动收起标记。默认实现显式失败（不静默伪装成功），真实宿主覆写。 */
    suspend fun setSidebarCollapsed(collapsed: ArSidebarCollapsed): Result<Unit> =
        Result.failure(UnsupportedOperationException("Sidebar collapse preferences require the real host"))
    suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig>
    suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig>
    suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit>
    suspend fun deleteProvider(providerId: String): Result<Unit>
    suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Result<Unit>
    suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean = false): Result<ApiKeyOption>
    suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit>
    suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit>
    suspend fun addProviderModel(providerId: String, providerModelId: String, name: String, supportsThinking: Boolean = false, supportsImages: Boolean = false, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String> = emptyList(), isEnabled: Boolean = true): Result<Unit>
    suspend fun updateProviderModel(providerId: String, modelId: String, name: String? = null, supportsThinking: Boolean? = null, supportsImages: Boolean? = null, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String>? = null, isEnabled: Boolean? = null, optimizeForRequestCount: Boolean? = null): Result<Unit>
    suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit>
    suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean): Result<Unit>
    suspend fun refreshProviderModels(providerId: String): Result<List<String>>
    suspend fun autoSetupProviderModels(providerId: String): Result<Int>
    suspend fun startChatGptLogin(providerId: String? = null): Result<ChatGptAuthState>
    suspend fun disconnectChatGpt(providerId: String): Result<Unit>
    suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit>
    suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit>
    /**
     * 会话级子代理配置：[Core已有] 对应 AiCore.listSessionSubagentConfigs（仅 EXECUTOR/RESEARCHER 两角色）。
     * 默认不支持（与 AiCore 契约默认一致）——Fake 继承此默认；真实实现 [ArCoreSettingsRepository] 覆写直通 core。
     */
    suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> =
        Result.failure(UnsupportedOperationException("Session subagent settings require the real AiCore"))
    /** 会话级角色覆盖写入；input = null 表示清除该角色覆盖（恢复继承全局默认）。 */
    suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session subagent settings require the real AiCore"))
    /** 会话级并发上限读；未覆盖时返回全局值 + usesDefault = true。 */
    suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> =
        Result.failure(UnsupportedOperationException("Session subagent settings require the real AiCore"))
    /** 会话级并发写；input = null 表示清除会话覆盖（恢复继承全局默认）。 */
    suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session subagent settings require the real AiCore"))
    suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings>
    /**
     * 读取指定项目的沙盒设置（[Core已有] 对应 `AiCore.getSandboxSettings`，读侧回填）。
     * 成功后由 Core 适配器回填 [observeSettings] 的 sandboxes 投影，使会话顶栏沙盒档反映 core 真值。
     */
    suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings>
    suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo>
    suspend fun saveRemoteSettings(remote: ArRemoteSettingsData): Result<Unit>
    /** 失败态重试启动遥控 server（宿主 retryServer）；无宿主诚实失败，不伪装成功。 */
    suspend fun retryRemoteServer(): Result<Unit> =
        Result.failure(IllegalStateException("Remote control not supported on this platform"))
    suspend fun dismissNotification(id: String): Result<Unit>
}
