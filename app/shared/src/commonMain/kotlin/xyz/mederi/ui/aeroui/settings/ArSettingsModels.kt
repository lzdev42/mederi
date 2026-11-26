package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.AddApiKeyInput
import xyz.mederi.core.contract.dto.AddModelInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.dto.SetProviderRetryInput
import xyz.mederi.core.contract.dto.UpdateModelInput
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArThemeMode

internal fun ExecutionPermissionMode.toArSandbox() = if (this == ExecutionPermissionMode.FULL_ACCESS) "full" else "controlled"

internal fun String.toExecutionPermissionMode() =
    if (this == "full") ExecutionPermissionMode.FULL_ACCESS else ExecutionPermissionMode.NEEDS_APPROVAL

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
)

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
    val workingDirectory: String = "~",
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
    data class SyncModels(val providerId: String, val autoSetup: Boolean = false) : ArSettingsCommand
    data class SetChatGptConnected(val providerId: String?, val connected: Boolean) : ArSettingsCommand
    data class SetAgent(val role: String, val input: UpdateSubagentConfigInput) : ArSettingsCommand
    data class SetAgentConcurrency(val count: Int) : ArSettingsCommand
    data class SaveSandbox(val projectId: String, val settings: SandboxSettings) : ArSettingsCommand
    data class RefreshSandbox(val projectId: String) : ArSettingsCommand
    data class SaveRemote(val remote: ArRemoteSettingsData) : ArSettingsCommand
}
