package xyz.mederi.ui.aeroui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.settings_panel_add
import mederi.app.shared.generated.resources.settings_panel_add_model_title
import mederi.app.shared.generated.resources.settings_panel_billed_per_request
import mederi.app.shared.generated.resources.settings_panel_billed_per_request_hint
import mederi.app.shared.generated.resources.settings_panel_context_window
import mederi.app.shared.generated.resources.settings_panel_display_name
import mederi.app.shared.generated.resources.settings_panel_edit_model_title
import mederi.app.shared.generated.resources.settings_panel_fetched_edit_hint
import mederi.app.shared.generated.resources.settings_panel_max_output
import mederi.app.shared.generated.resources.settings_panel_model_id_label
import mederi.app.shared.generated.resources.settings_panel_save_config
import mederi.app.shared.generated.resources.settings_panel_support_images
import mederi.app.shared.generated.resources.settings_panel_support_thinking
import mederi.app.shared.generated.resources.settings_panel_thinking_levels_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.AddModelInput
import xyz.mederi.core.contract.dto.UpdateModelInput
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ModelOrigin
import xyz.mederi.core.contract.models.ReasoningLevels
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatReasoningLevelLabel

@Composable
internal fun ArProviderModelForm(
    providerId: String,
    model: ModelOption?,
    onDismiss: () -> Unit,
    onCommand: (ArSettingsCommand) -> Unit,
) {
    var id by remember(model?.id) { mutableStateOf(model?.providerModelId.orEmpty()) }
    var name by remember(model?.id) { mutableStateOf(model?.name.orEmpty()) }
    var window by remember(model?.id) { mutableStateOf(model?.contextWindow?.toString().orEmpty()) }
    var output by remember(model?.id) { mutableStateOf(model?.maxTokens?.toString().orEmpty()) }
    var images by remember(model?.id) { mutableStateOf(model?.supportsImagesOverride ?: model?.supportsImages ?: false) }
    var thinking by remember(model?.id) { mutableStateOf(model?.supportsThinking == true) }
    var perRequest by remember(model?.id) { mutableStateOf(model?.optimizeForRequestCount == true) }
    var levels by remember(model?.id) { mutableStateOf(model?.reasoningLevels?.toSet() ?: ReasoningLevels.SELECTABLE.toSet()) }

    val colors = LocalArColors.current
    ArSettingsForm(
        title = if (model == null) stringResource(Res.string.settings_panel_add_model_title)
        else stringResource(Res.string.settings_panel_edit_model_title, model.name),
        onDismiss = onDismiss,
        onConfirm = {
            val enabledLevels = if (thinking) ReasoningLevels.SELECTABLE.filter { it in levels } else emptyList()
            val label = name.trim().ifBlank { id.trim() }
            val context = window.toIntOrNull()
            val maximum = output.toIntOrNull()
            onCommand(
                if (model == null) ArSettingsCommand.AddModel(
                    providerId, AddModelInput(id.trim(), label, thinking, images, context, maximum, enabledLevels),
                ) else ArSettingsCommand.EditModel(
                    providerId, model.id,
                    UpdateModelInput(
                        name = label,
                        supportsThinking = thinking,
                        supportsImages = images,
                        contextWindow = context,
                        maxTokens = maximum,
                        reasoningLevels = enabledLevels,
                        optimizeForRequestCount = perRequest,
                    ),
                )
            )
        },
        canConfirm = id.isNotBlank() && positiveOrEmpty(window) && positiveOrEmpty(output),
        confirmLabel = stringResource(if (model == null) Res.string.settings_panel_add else Res.string.settings_panel_save_config),
    ) {
        if (model?.origin == ModelOrigin.FETCHED) {
            Text(
                stringResource(Res.string.settings_panel_fetched_edit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        if (model == null) ArSettingsField(id, { id = it }, stringResource(Res.string.settings_panel_model_id_label))
        ArSettingsField(name, { name = it }, stringResource(Res.string.settings_panel_display_name))
        ArSettingsField(window, { window = it.filter(Char::isDigit) }, stringResource(Res.string.settings_panel_context_window))
        ArSettingsField(output, { output = it.filter(Char::isDigit) }, stringResource(Res.string.settings_panel_max_output))
        ArProviderToggle(stringResource(Res.string.settings_panel_support_images), images) { images = it }
        ArProviderToggle(stringResource(Res.string.settings_panel_support_thinking), thinking) { thinking = it }
        if (thinking) {
            Text(
                stringResource(Res.string.settings_panel_thinking_levels_title),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            ArProviderActions {
                ReasoningLevels.SELECTABLE.forEach { level ->
                    ArButton(
                        text = formatReasoningLevelLabel(level),
                        onClick = { levels = if (level in levels) levels - level else levels + level },
                        variant = if (level in levels) ArButtonVariant.PRIMARY else ArButtonVariant.OUTLINE,
                    )
                }
            }
        }
        if (model != null) {
            ArProviderToggle(stringResource(Res.string.settings_panel_billed_per_request), perRequest) { perRequest = it }
            Text(
                stringResource(Res.string.settings_panel_billed_per_request_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

private fun positiveOrEmpty(value: String): Boolean = value.isEmpty() || (value.toIntOrNull()?.let { it > 0 } == true)
