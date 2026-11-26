package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.chatgpt_catalog_action
import mederi.app.shared.generated.resources.chatgpt_catalog_description
import mederi.app.shared.generated.resources.chatgpt_provider_name
import mederi.app.shared.generated.resources.provider_api_key
import mederi.app.shared.generated.resources.provider_catalog_manage
import mederi.app.shared.generated.resources.provider_catalog_search
import mederi.app.shared.generated.resources.provider_catalog_select
import mederi.app.shared.generated.resources.provider_catalog_title
import mederi.app.shared.generated.resources.provider_custom_entry
import mederi.app.shared.generated.resources.provider_preset_back
import mederi.app.shared.generated.resources.provider_search_empty
import mederi.app.shared.generated.resources.settings_panel_builtin_base_url_hint
import mederi.app.shared.generated.resources.settings_panel_done
import mederi.app.shared.generated.resources.settings_panel_save_connect
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

private sealed interface ArProviderAddStep {
    data object Catalog : ArProviderAddStep
    data object Custom : ArProviderAddStep
    data class Preset(val name: String) : ArProviderAddStep
    data class ManagePreset(val name: String) : ArProviderAddStep
}

@Composable
internal fun ArProviderAddFlow(
    providers: List<ProviderConfig>,
    builtinPresets: List<String>,
    onDismiss: () -> Unit,
    onSelectProvider: (String) -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
) {
    var step by remember { mutableStateOf<ArProviderAddStep>(ArProviderAddStep.Catalog) }
    var query by remember { mutableStateOf("") }
    val backToCatalog = { step = ArProviderAddStep.Catalog }
    val colors = LocalArColors.current
    when (val screen = step) {
        ArProviderAddStep.Catalog -> {
            val prefix = query.trim()
            val chatGptLabel = stringResource(Res.string.chatgpt_provider_name)
            val configuredChatGpt = providers.firstOrNull { it.isChatGptOAuth }
            val presets = builtinPresets.distinct().filter {
                !it.equals(chatGptLabel, ignoreCase = true) && it.contains(prefix, ignoreCase = true)
            }
            val matchesChatGpt = chatGptLabel.contains(prefix, ignoreCase = true)
            ArSettingsForm(
                title = stringResource(Res.string.provider_catalog_title),
                onDismiss = onDismiss,
                onConfirm = onDismiss,
                confirmLabel = stringResource(Res.string.settings_panel_done),
            ) {
                ArSettingsField(query, { query = it }, stringResource(Res.string.provider_catalog_search))
                ArSurface(Modifier.fillMaxWidth()) {
                    Column {
                        if (matchesChatGpt) {
                            ArProviderChoice(
                                chatGptLabel,
                                stringResource(Res.string.chatgpt_catalog_description),
                                stringResource(
                                    if (configuredChatGpt == null) Res.string.chatgpt_catalog_action else Res.string.provider_catalog_manage
                                ),
                            ) {
                                if (configuredChatGpt == null) onCommand(ArSettingsCommand.SetChatGptConnected(null, true))
                                else onSelectProvider(configuredChatGpt.id)
                            }
                            if (presets.isNotEmpty()) HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                        }
                        presets.forEachIndexed { index, preset ->
                            if (index > 0) HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                            val configured = configuredPreset(providers, preset)
                            ArProviderChoice(
                                preset, null,
                                stringResource(if (configured.isEmpty()) Res.string.provider_catalog_select else Res.string.provider_catalog_manage),
                            ) {
                                when (configured.size) {
                                    0 -> step = ArProviderAddStep.Preset(preset)
                                    1 -> onSelectProvider(configured.single().id)
                                    else -> step = ArProviderAddStep.ManagePreset(preset)
                                }
                            }
                        }
                        if (!matchesChatGpt && presets.isEmpty()) {
                            ArSettingsRow(stringResource(Res.string.provider_search_empty))
                        }
                    }
                }
                ArProviderButton(stringResource(Res.string.provider_custom_entry)) { step = ArProviderAddStep.Custom }
            }
        }
        ArProviderAddStep.Custom -> ArProviderConnectionForm(
            provider = null,
            onDismiss = backToCatalog,
            onCommand = onCommand,
            cancelLabel = stringResource(Res.string.provider_preset_back),
        )
        is ArProviderAddStep.Preset -> {
            var apiKey by remember(screen.name) { mutableStateOf("") }
            ArSettingsForm(
                title = screen.name,
                onDismiss = backToCatalog,
                onConfirm = { onCommand(ArSettingsCommand.AddBuiltinProvider(screen.name, apiKey.trim())) },
                canConfirm = apiKey.isNotBlank(),
                confirmLabel = stringResource(Res.string.settings_panel_save_connect),
                cancelLabel = stringResource(Res.string.provider_preset_back),
            ) {
                Text(
                    stringResource(Res.string.settings_panel_builtin_base_url_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                ArSettingsField(apiKey, { apiKey = it }, stringResource(Res.string.provider_api_key), secret = true)
            }
        }
        is ArProviderAddStep.ManagePreset -> ArSettingsForm(
            title = screen.name,
            onDismiss = backToCatalog,
            onConfirm = onDismiss,
            confirmLabel = stringResource(Res.string.settings_panel_done),
            cancelLabel = stringResource(Res.string.provider_preset_back),
        ) {
            configuredPreset(providers, screen.name).forEach { provider ->
                ArProviderChoice(provider.name, provider.baseUrl, null) { onSelectProvider(provider.id) }
            }
        }
    }
}

private fun configuredPreset(providers: List<ProviderConfig>, name: String): List<ProviderConfig> =
    providers.filter { it.type == ProviderType.Builtin && it.name.equals(name, ignoreCase = true) }
