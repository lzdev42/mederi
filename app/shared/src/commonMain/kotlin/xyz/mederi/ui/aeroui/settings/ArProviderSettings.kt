package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.AddApiKeyInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.dto.SetProviderRetryInput
import xyz.mederi.core.contract.dto.UpdateModelInput
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.ArSwitch
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatReasoningLevelLabel

@Composable
internal fun ArProviderSettings(
    providers: List<ProviderConfig>,
    selectedProviderId: String?,
    onSelectProvider: (String?) -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
    builtinPresets: List<String>,
) {
    val provider = providers.firstOrNull { it.id == selectedProviderId }
    var query by remember { mutableStateOf("") }
    var addingProvider by remember { mutableStateOf(false) }

    if (provider == null) {
        ArProviderList(providers, query, { query = it }, { addingProvider = true }, onSelectProvider)
    } else {
        key(provider.id) { ArProviderDetail(provider, { onSelectProvider(null) }, onCommand) }
    }

    if (addingProvider) {
        ArProviderAddFlow(
            providers = providers,
            builtinPresets = builtinPresets,
            onDismiss = { addingProvider = false },
            onSelectProvider = {
                addingProvider = false
                onSelectProvider(it)
            },
            onCommand = {
                addingProvider = false
                onCommand(it)
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArProviderList(
    providers: List<ProviderConfig>,
    query: String,
    onQueryChange: (String) -> Unit,
    onAdd: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val filter = query.trim()
    val matches = providers.filter { provider ->
        provider.name.contains(filter, ignoreCase = true) ||
            provider.baseUrl.orEmpty().contains(filter, ignoreCase = true) ||
            provider.protocolType.displayName.contains(filter, ignoreCase = true)
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ArSettingsField(query, onQueryChange, stringResource(Res.string.provider_manage_search), Modifier.weight(1f))
            ArButton(onClick = onAdd, leadingIcon = FeatherIcons.Plus, text = stringResource(Res.string.settings_panel_add_provider))
        }
        when {
            providers.isEmpty() -> ArSettingsGroup(stringResource(Res.string.provider_manage_empty)) {
                ArSettingsRow(stringResource(Res.string.provider_manage_empty_hint))
            }
            matches.isEmpty() -> ArSettingsGroup(stringResource(Res.string.provider_search_empty)) {
                ArSettingsRow(stringResource(Res.string.provider_show_all)) {
                    ArButton(
                        onClick = { onQueryChange("") },
                        variant = ArButtonVariant.GHOST,
                        text = stringResource(Res.string.provider_search_clear),
                    )
                }
            }
            else -> ArSurface(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                LazyColumn {
                    itemsIndexed(matches, key = { _, item -> item.id }) { index, item ->
                        if (index > 0) HorizontalDivider(thickness = ArDimens.BorderThin, color = LocalArColors.current.borderSubtle)
                        val status = when {
                            item.isChatGptOAuth && item.isConnected -> stringResource(Res.string.chatgpt_connected)
                            item.isChatGptOAuth -> stringResource(Res.string.chatgpt_signed_out)
                            item.supportsApiKey -> stringResource(Res.string.ar_settings_provider_keys_count, item.apiKeys.size)
                            item.isConnected -> stringResource(Res.string.settings_panel_connected)
                            else -> stringResource(Res.string.settings_panel_disconnected)
                        }
                        ArProviderChoice(
                            title = item.name,
                            supporting = item.baseUrl ?: item.protocolType.displayName,
                            status = status,
                            onClick = { onSelect(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArProviderDetail(provider: ProviderConfig, onBack: () -> Unit, onCommand: (ArSettingsCommand) -> Unit) {
    var editOpen by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<ArProviderConfirmation?>(null) }
    val editLabel = stringResource(Res.string.settings_panel_edit)
    val disconnectLabel = stringResource(Res.string.settings_panel_disconnect)
    val deleteProviderLabel = stringResource(Res.string.settings_panel_delete_provider_title)
    val deleteProviderPrompt = stringResource(Res.string.settings_panel_delete_provider_message, provider.name)

    ArButton(
        onClick = onBack,
        variant = ArButtonVariant.GHOST,
        leadingIcon = FeatherIcons.ArrowLeft,
        text = stringResource(Res.string.settings_panel_back_list),
    )
    ArSettingsGroup(title = provider.name) {
        ArSettingsRow(
            title = provider.protocolType.displayName,
            description = provider.baseUrl,
        ) {
            ArBadge(text = stringResource(
                if (provider.isConnected) Res.string.settings_panel_connected else Res.string.settings_panel_disconnected
            ))
        }
        if (!provider.isChatGptOAuth) {
            if (provider.reasoningLevels.isNotEmpty()) {
                val levels = provider.reasoningLevels.keys
                val labels = levels.map { formatReasoningLevelLabel(it) }
                ArSettingsRow(stringResource(Res.string.settings_panel_reasoning_optional_title), labels.joinToString(" · "))
            }
            ArProviderActions {
                ArProviderButton(editLabel, onClick = { editOpen = true })
                if (provider.isConnected) {
                    ArProviderButton(disconnectLabel) {
                        confirmation = ArProviderConfirmation(
                            disconnectLabel,
                            provider.name,
                            ArSettingsCommand.ConfigureProvider(provider.id, ProviderUpdateInput(enabled = false)),
                        )
                    }
                }
                if (provider.type == ProviderType.Custom) {
                    ArProviderButton(deleteProviderLabel) {
                        confirmation = ArProviderConfirmation(
                            deleteProviderLabel, deleteProviderPrompt, ArSettingsCommand.DeleteProvider(provider.id),
                        )
                    }
                }
            }
        }
    }

    if (provider.isChatGptOAuth) {
        ArSettingsGroup(stringResource(Res.string.chatgpt_account_connection)) {
            ArSettingsRow(
                stringResource(Res.string.chatgpt_plan_label),
                stringResource(if (provider.isConnected) Res.string.chatgpt_usage_unavailable else Res.string.chatgpt_signed_out),
            ) {
                ArProviderButton(stringResource(if (provider.isConnected) Res.string.chatgpt_sign_out else Res.string.chatgpt_reconnect)) {
                    onCommand(ArSettingsCommand.SetChatGptConnected(provider.id, !provider.isConnected))
                }
            }
        }
    } else if (provider.supportsApiKey) {
        ArProviderKeys(provider, onCommand)
    }
    ArProviderRetry(provider, onCommand)
    ArProviderModels(provider, onCommand)

    if (editOpen) {
        ArProviderConnectionForm(
            provider = provider,
            onDismiss = { editOpen = false },
            onCommand = {
                editOpen = false
                onCommand(it)
            },
        )
    }
    ArProviderConfirm(confirmation, { confirmation = null }, onCommand)
}

@Composable
private fun ArProviderKeys(provider: ProviderConfig, onCommand: (ArSettingsCommand) -> Unit) {
    var addOpen by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<ArProviderConfirmation?>(null) }
    val deleteTitle = stringResource(Res.string.settings_panel_confirm_delete)
    val default = stringResource(Res.string.input_default_key)
    ArSettingsGroup(
        title = stringResource(Res.string.settings_panel_manage_keys_title),
        action = {
            ArProviderButton(stringResource(Res.string.settings_panel_add_key), onClick = { addOpen = true })
        },
    ) {
        if (provider.apiKeys.isEmpty()) ArSettingsRow(stringResource(Res.string.settings_panel_no_keys))
        provider.apiKeys.forEach { apiKey ->
            key(apiKey.id) {
                val details = if (apiKey.isDefault) "$default · ${apiKey.maskedValue}" else apiKey.maskedValue
                ArSettingsRow(apiKey.name, details) {
                    ArProviderActions {
                        if (!apiKey.isDefault) {
                            ArProviderButton(stringResource(Res.string.settings_panel_set_default)) {
                                onCommand(ArSettingsCommand.SetDefaultKey(provider.id, apiKey.id))
                            }
                        }
                        ArProviderButton(stringResource(Res.string.settings_panel_delete)) {
                            confirmation = ArProviderConfirmation(
                                deleteTitle, apiKey.name, ArSettingsCommand.DeleteKey(provider.id, apiKey.id),
                            )
                        }
                    }
                }
            }
        }
    }
    if (addOpen) ArProviderAddKeyForm(provider, { addOpen = false }) {
        addOpen = false
        onCommand(it)
    }
    ArProviderConfirm(confirmation, { confirmation = null }, onCommand)
}

@Composable
private fun ArProviderAddKeyForm(
    provider: ProviderConfig,
    onDismiss: () -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
) {
    var alias by remember(provider.id) { mutableStateOf("") }
    var secret by remember(provider.id) { mutableStateOf("") }
    var isDefault by remember(provider.id, provider.apiKeys.isEmpty()) { mutableStateOf(provider.apiKeys.isEmpty()) }
    ArSettingsForm(
        title = stringResource(Res.string.settings_panel_add_key_title),
        onDismiss = onDismiss,
        confirmLabel = stringResource(Res.string.settings_panel_save_key),
        canConfirm = alias.isNotBlank() && secret.isNotBlank() &&
            provider.apiKeys.none { it.name.equals(alias.trim(), ignoreCase = true) },
        onConfirm = {
            onCommand(ArSettingsCommand.AddKey(provider.id, AddApiKeyInput(alias.trim(), secret.trim(), isDefault)))
        },
    ) {
        ArSettingsField(alias, { alias = it }, stringResource(Res.string.settings_panel_key_alias))
        ArSettingsField(secret, { secret = it }, stringResource(Res.string.provider_api_key), secret = true)
        ArProviderToggle(stringResource(Res.string.settings_panel_set_default_key), isDefault) { isDefault = it }
    }
}

@Composable
private fun ArProviderRetry(provider: ProviderConfig, onCommand: (ArSettingsCommand) -> Unit) {
    var autoRetry by remember(provider.autoRetryEnabled) { mutableStateOf(provider.autoRetryEnabled) }
    var delay by remember(provider.retryMaxDelaySeconds) { mutableStateOf(provider.retryMaxDelaySeconds?.toString().orEmpty()) }
    val valid = delay.isEmpty() || delay.toIntOrNull() != null
    val saved = provider.retryMaxDelaySeconds
    val current = when {
        !provider.autoRetryEnabled -> stringResource(Res.string.provider_retry_disabled)
        saved == null -> stringResource(Res.string.provider_retry_default)
        saved == 0 -> stringResource(Res.string.provider_retry_immediate)
        else -> stringResource(Res.string.provider_retry_range, saved)
    }

    ArSettingsGroup(
        title = stringResource(Res.string.provider_retry_label),
        action = {
            ArProviderButton(
                label = stringResource(Res.string.provider_retry_save),
                enabled = valid && (autoRetry != provider.autoRetryEnabled || delay.toIntOrNull() != saved),
            ) { onCommand(ArSettingsCommand.SetProviderRetry(provider.id, SetProviderRetryInput(autoRetry, delay.toIntOrNull()))) }
        },
    ) {
        ArProviderToggle(stringResource(Res.string.provider_auto_retry_label), autoRetry) { autoRetry = it }
        if (autoRetry) {
            ArSettingsField(delay, { delay = it.filter(Char::isDigit) }, stringResource(Res.string.provider_retry_delay_label))
            Text(
                stringResource(if (valid) Res.string.provider_retry_hint else Res.string.provider_retry_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = LocalArColors.current.textSecondary,
            )
        }
        Text(
            stringResource(Res.string.provider_retry_current, current),
            style = MaterialTheme.typography.bodySmall,
            color = LocalArColors.current.textSecondary,
        )
    }
}

private enum class ArProviderModelFilter { ALL, ENABLED, THINKING, IMAGES, FREE }

@Composable
private fun ArProviderModels(provider: ProviderConfig, onCommand: (ArSettingsCommand) -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ArProviderModelFilter.ALL) }
    var addOpen by remember { mutableStateOf(false) }
    var editedModel by remember { mutableStateOf<ModelOption?>(null) }
    var confirmation by remember { mutableStateOf<ArProviderConfirmation?>(null) }
    val filtered = provider.models.filter { model ->
        val matchesQuery = model.name.contains(query.trim(), ignoreCase = true) ||
            model.providerModelId.contains(query.trim(), ignoreCase = true)
        matchesQuery && when (filter) {
            ArProviderModelFilter.ALL -> true
            ArProviderModelFilter.ENABLED -> model.isEnabled
            ArProviderModelFilter.THINKING -> model.supportsThinking
            ArProviderModelFilter.IMAGES -> model.supportsImagesOverride ?: model.supportsImages
            ArProviderModelFilter.FREE -> model.inputPricePerMillion == 0.0 && model.outputPricePerMillion == 0.0
        }
    }
    val autoSetupLabel = stringResource(Res.string.settings_panel_auto_setup)
    val overrideManualLabel = stringResource(Res.string.settings_provider_override_manual)
    val autoSetupMessage = stringResource(Res.string.auto_setup_confirm_message)
    val deleteLabel = stringResource(Res.string.settings_panel_confirm_delete)

    ArSettingsGroup(
        title = stringResource(Res.string.ar_settings_provider_models),
        action = { ArProviderButton(stringResource(Res.string.settings_panel_add_model), onClick = { addOpen = true }) },
    ) {
        ArSettingsField(query, { query = it }, stringResource(Res.string.settings_panel_search_models))
        ArProviderActions {
            ArProviderModelFilter.entries.forEach { option ->
                val label = when (option) {
                    ArProviderModelFilter.ALL -> stringResource(Res.string.settings_filter_all_count, provider.models.size)
                    ArProviderModelFilter.ENABLED -> stringResource(Res.string.settings_filter_enabled_count, provider.models.count { it.isEnabled })
                    ArProviderModelFilter.THINKING -> stringResource(Res.string.settings_filter_reasoning)
                    ArProviderModelFilter.IMAGES -> stringResource(Res.string.settings_filter_image)
                    ArProviderModelFilter.FREE -> stringResource(Res.string.settings_filter_free)
                }
                ArButton(
                    text = label,
                    onClick = { filter = option },
                    variant = if (filter == option) ArButtonVariant.PRIMARY else ArButtonVariant.GHOST,
                )
            }
        }
        ArProviderActions {
            ArProviderButton(stringResource(Res.string.settings_panel_show_all), enabled = provider.models.any { !it.isEnabled }) {
                onCommand(ArSettingsCommand.SetModelsEnabled(provider.id, true))
            }
            ArProviderButton(stringResource(Res.string.settings_panel_hide_all), enabled = provider.models.any { it.isEnabled }) {
                onCommand(ArSettingsCommand.SetModelsEnabled(provider.id, false))
            }
            ArProviderButton(stringResource(Res.string.settings_panel_refresh_models)) {
                onCommand(ArSettingsCommand.SyncModels(provider.id))
            }
            Text(
                overrideManualLabel,
                style = MaterialTheme.typography.bodySmall,
                color = LocalArColors.current.textSecondary,
            )
            ArSwitch(
                checked = provider.metadataOverridesManual,
                onCheckedChange = {
                    onCommand(ArSettingsCommand.SetMetadataOverridesManual(provider.id, it))
                },
                modifier = Modifier.semantics { contentDescription = overrideManualLabel },
            )
            ArProviderButton(autoSetupLabel) {
                confirmation = ArProviderConfirmation(
                    autoSetupLabel,
                    autoSetupMessage,
                    ArSettingsCommand.SyncModels(provider.id, autoSetup = true),
                )
            }
        }
        if (filtered.isEmpty()) ArSettingsRow(stringResource(Res.string.settings_panel_no_matching_models))
        filtered.forEach { model ->
            key(model.id) {
                val context = model.contextWindow?.let { stringResource(Res.string.settings_panel_spec_context, it.toString()) }
                val output = model.maxTokens?.let { stringResource(Res.string.settings_panel_spec_output, it.toString()) }
                val image = if (model.supportsImagesOverride ?: model.supportsImages)
                    stringResource(Res.string.settings_panel_capability_image) else null
                val thinking = if (model.supportsThinking)
                    stringResource(Res.string.settings_panel_capability_thinking) else null
                val free = if (model.inputPricePerMillion == 0.0 && model.outputPricePerMillion == 0.0)
                    stringResource(Res.string.settings_panel_badge_free) else null
                ArSettingsRow(model.name, listOfNotNull(model.providerModelId, context, output, image, thinking, free).joinToString(" · ")) {
                    ArProviderActions {
                        val enableLabel = stringResource(if (model.isEnabled) Res.string.provider_model_disable else Res.string.provider_model_enable)
                        ArSwitch(
                            checked = model.isEnabled,
                            onCheckedChange = {
                                onCommand(ArSettingsCommand.EditModel(provider.id, model.id, UpdateModelInput(isEnabled = it)))
                            },
                            modifier = Modifier.semantics { contentDescription = enableLabel },
                        )
                        ArProviderButton(stringResource(Res.string.settings_panel_edit), onClick = { editedModel = model })
                        ArProviderButton(stringResource(Res.string.settings_panel_delete)) {
                            confirmation = ArProviderConfirmation(
                                deleteLabel, model.name, ArSettingsCommand.DeleteModel(provider.id, model.id),
                            )
                        }
                    }
                }
            }
        }
    }
    if (addOpen || editedModel != null) {
        val close = { addOpen = false; editedModel = null }
        ArProviderModelForm(provider.id, editedModel, close) {
            close()
            onCommand(it)
        }
    }
    ArProviderConfirm(confirmation, { confirmation = null }, onCommand)
}

internal data class ArProviderConfirmation(val title: String, val message: String, val command: ArSettingsCommand)

@Composable
private fun ArProviderConfirm(
    confirmation: ArProviderConfirmation?,
    onDismiss: () -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
) {
    if (confirmation == null) return
    ArSettingsForm(confirmation.title, onDismiss, {
        onDismiss()
        onCommand(confirmation.command)
    }) { Text(confirmation.message, style = MaterialTheme.typography.bodySmall, color = LocalArColors.current.textSecondary) }
}
