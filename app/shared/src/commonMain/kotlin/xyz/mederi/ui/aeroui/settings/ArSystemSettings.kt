package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Composable
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_system_heap_value
import mederi.app.shared.generated.resources.ar_settings_system_physical_memory
import mederi.app.shared.generated.resources.ar_settings_system_physical_memory_value
import mederi.app.shared.generated.resources.ar_settings_system_runtime
import mederi.app.shared.generated.resources.ar_settings_usage_empty
import mederi.app.shared.generated.resources.ar_settings_usage_refresh
import mederi.app.shared.generated.resources.ar_settings_usage_requests
import mederi.app.shared.generated.resources.ar_settings_usage_title
import mederi.app.shared.generated.resources.error_report_client_platform
import mederi.app.shared.generated.resources.settings_system_config_dir
import mederi.app.shared.generated.resources.settings_system_prefs_file
import mederi.app.shared.generated.resources.settings_system_title
import mederi.app.shared.generated.resources.settings_system_version
import mederi.app.shared.generated.resources.sysinfo_heap
import mederi.app.shared.generated.resources.sysinfo_resources
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant

@Composable
internal fun ArSystemSettings(
    system: ArSettingsSystem,
    usageStatistics: UsageStatistics? = null,
    onRefreshUsage: () -> Unit = {},
) {
    ArSettingsGroup(stringResource(Res.string.settings_system_title)) {
        ArCopyableSettingRow(stringResource(Res.string.settings_system_version), system.version)
        ArSettingsRow(stringResource(Res.string.error_report_client_platform), system.platform)
        ArSettingsRow(stringResource(Res.string.ar_settings_system_runtime), system.runtime)
        ArCopyableSettingRow(stringResource(Res.string.settings_system_config_dir), system.configDirectory)
        ArCopyableSettingRow(stringResource(Res.string.settings_system_prefs_file), system.preferencesPath)
    }
    ArSettingsGroup(stringResource(Res.string.sysinfo_resources)) {
        ArSettingsRow(
            stringResource(Res.string.ar_settings_system_physical_memory),
            stringResource(Res.string.ar_settings_system_physical_memory_value, system.physicalMemoryRssMb),
        )
        ArSettingsRow(
            stringResource(Res.string.sysinfo_heap),
            stringResource(Res.string.ar_settings_system_heap_value, system.jvmHeapUsedMb, system.jvmHeapMaxMb),
        )
    }
    ArSettingsGroup(stringResource(Res.string.ar_settings_usage_title)) {
        ArSettingsRow(
            title = stringResource(Res.string.ar_settings_usage_title),
            description = usageStatistics?.let { stats ->
                stringResource(Res.string.ar_settings_usage_requests, stats.totalRequests)
            } ?: stringResource(Res.string.ar_settings_usage_empty),
        ) {
            ArButton(
                text = stringResource(Res.string.ar_settings_usage_refresh),
                variant = ArButtonVariant.OUTLINE,
                onClick = onRefreshUsage,
            )
        }
        usageStatistics?.groups.orEmpty().forEach { group ->
            val title = listOfNotNull(group.providerName ?: group.providerId, group.modelName ?: group.modelId)
                .joinToString(" · ")
                .ifBlank { "-" }
            val detail = listOfNotNull(
                group.apiKeyName ?: group.apiKeyId,
                group.inputTokens?.let { "in:${it / 1000}k" },
                group.outputTokens?.let { "out:${it / 1000}k" },
                group.estimate?.let { "\$${((it * 100).toInt() / 100.0)}" },
            ).joinToString(" · ")
            ArSettingsRow(title, detail.ifBlank { "-" })
        }
    }
}
