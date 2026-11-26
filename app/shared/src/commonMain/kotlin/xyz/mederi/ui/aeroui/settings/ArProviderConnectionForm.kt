package xyz.mederi.ui.aeroui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.cancel
import mederi.app.shared.generated.resources.settings_panel_api_key_secret_label
import mederi.app.shared.generated.resources.settings_panel_base_url_label
import mederi.app.shared.generated.resources.settings_panel_create_custom_title
import mederi.app.shared.generated.resources.settings_panel_protocol_type
import mederi.app.shared.generated.resources.settings_panel_provider_name_label
import mederi.app.shared.generated.resources.settings_panel_reasoning_optional_hint
import mederi.app.shared.generated.resources.settings_panel_reasoning_optional_title
import mederi.app.shared.generated.resources.settings_panel_save_connect
import mederi.app.shared.generated.resources.settings_panel_save_reconnect
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.dto.ReasoningConfigInput
import xyz.mederi.core.contract.models.ProtocolType
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ReasoningLevels
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatReasoningLevelLabel

@Composable
internal fun ArProviderConnectionForm(
    provider: ProviderConfig?,
    onDismiss: () -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
    cancelLabel: String = stringResource(Res.string.cancel),
) {
    var name by remember(provider?.id, provider?.name) { mutableStateOf(provider?.name.orEmpty()) }
    var endpoint by remember(provider?.id, provider?.baseUrl) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var apiKey by remember(provider?.id) { mutableStateOf("") }
    var protocol by remember(provider?.id, provider?.protocolType) { mutableStateOf(provider?.protocolType ?: ProtocolType.DEFAULT) }
    var reasoning by remember(provider?.id, provider?.reasoningLevels) { mutableStateOf(provider?.reasoningLevels.orEmpty()) }
    var showingReasoning by remember(provider?.id, provider?.reasoningLevels) { mutableStateOf(reasoning.isNotEmpty()) }

    val canEditEndpoint = provider == null || provider.supportsBaseUrl
    val validEndpoint = !canEditEndpoint || validProviderEndpoint(endpoint)
    val validReasoning = reasoning.values.filterNotNull().filter(String::isNotBlank).all {
        runCatching { Json.parseToJsonElement(it) }.getOrNull() is JsonObject
    }

    ArSettingsForm(
        title = if (provider == null) stringResource(Res.string.settings_panel_create_custom_title) else provider.name,
        onDismiss = onDismiss,
        onConfirm = {
            val config = ReasoningConfigInput(reasoning.mapValues { (_, value) -> value?.trim()?.takeIf(String::isNotEmpty) })
            onCommand(
                if (provider == null) {
                    ArSettingsCommand.CreateProvider(
                        CreateCustomProviderInput(
                            name = name.trim(),
                            baseUrl = endpoint.trim(),
                            apiKey = apiKey.trim().takeIf(String::isNotEmpty),
                            type = protocol,
                            reasoningParameter = config,
                        )
                    )
                } else {
                    ArSettingsCommand.ConfigureProvider(
                        provider.id,
                        ProviderUpdateInput(
                            name = name.trim(),
                            baseUrl = endpoint.trim().takeIf { canEditEndpoint },
                            enabled = true,
                            reasoningParameter = config,
                        )
                    )
                }
            )
        },
        canConfirm = name.isNotBlank() && validEndpoint && validReasoning,
        confirmLabel = stringResource(
            if (provider == null) Res.string.settings_panel_save_connect else Res.string.settings_panel_save_reconnect
        ),
        cancelLabel = cancelLabel,
    ) {
        ArSettingsField(name, { name = it }, stringResource(Res.string.settings_panel_provider_name_label))
        if (provider == null) {
            Text(
                stringResource(Res.string.settings_panel_protocol_type),
                style = MaterialTheme.typography.labelMedium,
                color = LocalArColors.current.textSecondary,
            )
            ArProviderActions {
                ProtocolType.ALL.forEach { choice ->
                    ArButton(
                        text = choice.displayName,
                        onClick = { protocol = choice },
                        variant = if (choice == protocol) ArButtonVariant.PRIMARY else ArButtonVariant.OUTLINE,
                    )
                }
            }
        }
        if (canEditEndpoint) {
            ArSettingsField(endpoint, { endpoint = it }, stringResource(Res.string.settings_panel_base_url_label))
        }
        if (provider == null) {
            ArSettingsField(apiKey, { apiKey = it }, stringResource(Res.string.settings_panel_api_key_secret_label), secret = true)
        }
        ArProviderToggle(stringResource(Res.string.settings_panel_reasoning_optional_title), showingReasoning) { showingReasoning = it }
        if (showingReasoning) {
            Text(
                stringResource(Res.string.settings_panel_reasoning_optional_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalArColors.current.textSecondary,
            )
            ReasoningLevels.ORDER.forEach { level ->
                ArSettingsField(reasoning[level].orEmpty(), { reasoning = reasoning + (level to it) }, formatReasoningLevelLabel(level))
            }
        }
    }
}

private fun validProviderEndpoint(value: String): Boolean {
    val endpoint = value.trim()
    val scheme = endpoint.substringBefore("://", "")
    val host = endpoint.substringAfter("://", "").substringBefore('/')
    return (scheme.equals("https", ignoreCase = true) || scheme.equals("http", ignoreCase = true)) &&
        host.isNotBlank() && endpoint.none(Char::isWhitespace)
}
