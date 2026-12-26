package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Immutable
import xyz.mederi.core.bridge.BuiltinAgents
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.AddApiKeyInput
import xyz.mederi.core.contract.dto.AddModelInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.dto.SetProviderRetryInput
import xyz.mederi.core.contract.dto.UpdateModelInput
import xyz.mederi.core.contract.models.AgentMode
import xyz.mederi.core.contract.models.AgentOption
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.UiMessage
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArThemeMode

internal fun ExecutionPermissionMode.toArSandbox() = if (this == ExecutionPermissionMode.FULL_ACCESS) "full" else "controlled"

internal fun String.toExecutionPermissionMode() =
    if (this == "full") ExecutionPermissionMode.FULL_ACCESS else ExecutionPermissionMode.NEEDS_APPROVAL

/**
 * ArUI 计划审批档位（"auto"/"manual"）→ Core [AgentOption]（写侧）。
 *
 * 随会话设置 / 首条消息下发，杜绝 `agent = null` 被 Core 兜底为 AUTONOMOUS 静默重置人工审批态：
 * `"manual"`（忽略大小写）→ APPROVAL，其余（"auto" / null / 未知）→ AUTONOMOUS。
 * 取值来自 [BuiltinAgents] 唯一真理源预设（无自定义 Agent，Agent 仅由 AgentMode 单维度区分）。
 */
internal fun String?.toCoreAgentOption(): AgentOption {
    val mode = if (this.equals("manual", ignoreCase = true)) AgentMode.APPROVAL else AgentMode.AUTONOMOUS
    return BuiltinAgents.ALL.first { it.mode == mode }
}

/**
 * Core 会话审批档位（[Conversation.agent] 存 [AgentMode] 名称，或 ArUI "auto"/"manual"）→ ArUI 档位（"auto"/"manual"）（读侧）。
 *
 * `"APPROVAL"`/`"approval"`/`"manual"` → "manual"；`"AUTONOMOUS"`/`"autonomous"`/`"auto"` → "auto"；
 * null / 未知 → null（保持 [ArSessionItem.planApprovalMode] 可空诚实，不硬编造）。
 */
internal fun String?.toArPlanApproval(): String? = when {
    this == null -> null
    this.equals("APPROVAL", ignoreCase = true) || this.equals("manual", ignoreCase = true) -> "manual"
    this.equals("AUTONOMOUS", ignoreCase = true) || this.equals("auto", ignoreCase = true) -> "auto"
    else -> null
}

enum class ArSettingsTab { GENERAL, PROVIDERS, AGENTS, SANDBOX, REMOTE, SYSTEM }

@Immutable
data class ArSettingsSystem(
    val version: String,
    val platform: String,
    val runtime: String,
    val configDirectory: String,
    val preferencesPath: String,
    val physicalMemoryRssMb: Int,
    val jvmHeapUsedMb: Int,
    val jvmHeapMaxMb: Int,
)

enum class ArTopBarNotificationKind { MESSAGE, MODELS_REFRESHED }

@Immutable
data class ArTopBarNotification(
    val id: String,
    val message: String,
    val kind: ArTopBarNotificationKind = ArTopBarNotificationKind.MESSAGE,
)

@Immutable
data class ArRemoteSettingsData(
    val enabled: Boolean = false,
    val password: String = "",
    val apiToken: String = "",
    val tunnelToken: String = "",
    val domain: String = "",
    val lanAddress: String? = null,
    val tunnelRunning: Boolean = false,
    val publicUrl: String? = null,
    val supported: Boolean = true,
    /** 宿主 server 真状态（ArUI 自有映射，不依赖老 UI 的 RemoteServerUiState）。 */
    val serverState: ArRemoteServerState = ArRemoteServerState.Idle,
    /** 宿主实际监听端口（0 = 宿主未提供/未启动）。 */
    val port: Int = 0,
    /** 宿主隧道真状态（保留 tunnelRunning/publicUrl 既有字段语义，不破坏老调用点）。 */
    val tunnel: ArTunnelState = ArTunnelState.Idle,
    /** 本机是否探测到 cloudflared（隧道能否启动的诚实前提）。 */
    val cloudflaredInstalled: Boolean = false,
)

/** 远程 server 状态的 ArUI 映射：失败原因原样携带 [UiMessage]，UI 侧用 stringResource 渲染。 */
@Immutable
sealed interface ArRemoteServerState {
    data object Idle : ArRemoteServerState
    data object Starting : ArRemoteServerState
    data class Running(val port: Int, val portFallback: Boolean = false) : ArRemoteServerState
    data class Failed(val reason: UiMessage) : ArRemoteServerState
}

/** 隧道状态的 ArUI 映射：与 server 同理，不把老 UI 状态类型漏进 ArUI 数据层。 */
@Immutable
sealed interface ArTunnelState {
    data object Idle : ArTunnelState
    data object Starting : ArTunnelState
    data class Running(val url: String?) : ArTunnelState
    data class Failed(val reason: UiMessage, val notInstalled: Boolean = false) : ArTunnelState
}

@Immutable
data class ArSettingsData(
    val providers: List<ProviderConfig> = emptyList(),
    val builtinPresets: List<String> = emptyList(),
    val agents: List<SubagentConfigItem> = emptyList(),
    val agentConcurrency: Int = 2,
    val theme: ArThemeMode = ArThemeMode.DARK,
    val language: String = "",
    val reducedMotion: Boolean = false,
    val sandboxes: Map<String, SandboxSettings> = emptyMap(),
    val sandboxStatuses: Map<String, SandboxStatusInfo> = emptyMap(),
    val remote: ArRemoteSettingsData = ArRemoteSettingsData(),
    val system: ArSettingsSystem? = null,
    val notification: ArTopBarNotification? = null,
    /** 软件级工作目录（null = 未设置；用户手动选定后持久化于 ~/.mederi 指针文件） */
    val workingDirectory: String? = null,
)

@Immutable
data class ArSettingsScreenState(
    val tab: ArSettingsTab?,
    val data: ArSettingsData,
    val providerId: String? = null,
    val sandboxProjectId: String? = null,
    val saveFailed: Boolean = false,
    val themeMode: ArThemeMode = ArThemeMode.DARK,
    val workspaces: List<ArWorkspaceItem> = emptyList(),
    val currentWorkspace: ArWorkspaceItem,
    val currentModel: String = "",
    val workingDirectory: String? = null,
    val legacyDataDirectoryHint: Boolean = false,
    val usageStatistics: UsageStatistics? = null,
)

sealed interface ArSettingsCommand {
    data class SetTheme(val theme: ArThemeMode) : ArSettingsCommand
    data class SetLanguage(val language: String) : ArSettingsCommand
    data class SetReducedMotion(val enabled: Boolean) : ArSettingsCommand
    data class CreateProvider(val input: CreateCustomProviderInput) : ArSettingsCommand
    data class AddBuiltinProvider(val name: String, val apiKey: String) : ArSettingsCommand
    data class ConfigureProvider(val providerId: String, val input: ProviderUpdateInput) : ArSettingsCommand
    data class DeleteProvider(val providerId: String) : ArSettingsCommand
    data class SetProviderRetry(val providerId: String, val input: SetProviderRetryInput) : ArSettingsCommand
    data class AddKey(val providerId: String, val input: AddApiKeyInput) : ArSettingsCommand
    data class DeleteKey(val providerId: String, val keyId: String) : ArSettingsCommand
    data class SetDefaultKey(val providerId: String, val keyId: String) : ArSettingsCommand
    data class AddModel(val providerId: String, val input: AddModelInput) : ArSettingsCommand
    data class EditModel(val providerId: String, val modelId: String, val input: UpdateModelInput) : ArSettingsCommand
    data class DeleteModel(val providerId: String, val modelId: String) : ArSettingsCommand
    data class SetModelsEnabled(val providerId: String, val enabled: Boolean) : ArSettingsCommand
    /** 用户是否允许「刷新模型」覆盖存量手动元数据；经 configureProvider 落库。 */
    data class SetMetadataOverridesManual(val providerId: String, val enabled: Boolean) : ArSettingsCommand
    data class SyncModels(val providerId: String, val autoSetup: Boolean = false) : ArSettingsCommand
    data class SetChatGptConnected(val providerId: String?, val connected: Boolean) : ArSettingsCommand
    data class SetAgent(val role: String, val input: UpdateSubagentConfigInput) : ArSettingsCommand
    data class SetAgentConcurrency(val count: Int) : ArSettingsCommand
    data class SaveSandbox(val projectId: String, val settings: SandboxSettings) : ArSettingsCommand
    data class RefreshSandbox(val projectId: String) : ArSettingsCommand
    data class SaveRemote(val remote: ArRemoteSettingsData) : ArSettingsCommand
    /** 失败态重试遥控 server（宿主 retryServer，用当前已保存密码）。 */
    data object RetryRemote : ArSettingsCommand
}
