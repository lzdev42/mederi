package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import compose.icons.FeatherIcons
import compose.icons.feathericons.Minus
import compose.icons.feathericons.Plus
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_agents_assistant_only
import mederi.app.shared.generated.resources.ar_agents_key_missing
import mederi.app.shared.generated.resources.input_default_tag
import mederi.app.shared.generated.resources.settings_agents_apikey_inherit
import mederi.app.shared.generated.resources.settings_agents_apikey_label
import mederi.app.shared.generated.resources.settings_agents_apikey_rotate
import mederi.app.shared.generated.resources.settings_agents_concurrency_desc
import mederi.app.shared.generated.resources.settings_agents_concurrency_label
import mederi.app.shared.generated.resources.settings_agents_concurrency_title
import mederi.app.shared.generated.resources.settings_agents_defaults_notice
import mederi.app.shared.generated.resources.settings_agents_effective_desc
import mederi.app.shared.generated.resources.settings_agents_empty
import mederi.app.shared.generated.resources.settings_agents_inherit
import mederi.app.shared.generated.resources.settings_agents_inherit_reasoning
import mederi.app.shared.generated.resources.settings_agents_model_label
import mederi.app.shared.generated.resources.settings_agents_reasoning_label
import mederi.app.shared.generated.resources.settings_agents_reset
import mederi.app.shared.generated.resources.settings_stepper_decrease
import mederi.app.shared.generated.resources.settings_stepper_increase
import mederi.app.shared.generated.resources.subagent_role_browser_brain
import mederi.app.shared.generated.resources.subagent_role_browser_operator
import mederi.app.shared.generated.resources.subagent_role_executor
import mederi.app.shared.generated.resources.subagent_role_researcher
import mederi.app.shared.generated.resources.subagent_role_worker
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.API_KEY_ROTATION_ID
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatReasoningLevelLabel

@Composable
internal fun ArAgentSettings(
    data: ArSettingsData,
    onCommand: (ArSettingsCommand) -> Unit,
    parentModel: ModelOption? = null,
) {
    val count = data.agentConcurrency
    ArSettingsGroup(stringResource(Res.string.settings_agents_concurrency_title)) {
        ArSettingsRow(stringResource(Res.string.settings_agents_concurrency_label), stringResource(Res.string.settings_agents_concurrency_desc)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (count > 1) {
                    ArIconButton(
                        icon = FeatherIcons.Minus,
                        onClick = { onCommand(ArSettingsCommand.SetAgentConcurrency(count - 1)) },
                        contentDescription = stringResource(Res.string.settings_stepper_decrease),
                    )
                }
                Text(count.toString(), color = LocalArColors.current.textPrimary)
                if (count < 16) {
                    ArIconButton(
                        icon = FeatherIcons.Plus,
                        onClick = { onCommand(ArSettingsCommand.SetAgentConcurrency(count + 1)) },
                        contentDescription = stringResource(Res.string.settings_stepper_increase),
                    )
                }
            }
        }
    }
    ArSettingDetail(stringResource(Res.string.settings_agents_defaults_notice))
    val models = data.providers.flatMap { it.models }
    if (data.agents.isEmpty()) ArSettingDetail(stringResource(Res.string.settings_agents_empty))
    data.agents.forEach { agent ->
        key(agent.role) {
            val chosenModel = models.find { it.id == agent.modelId }
            val effectiveModel = chosenModel ?: parentModel
            val provider = effectiveModel?.let { model -> data.providers.find { entry -> entry.models.any { it.id == model.id } } }
            val keys = provider?.apiKeys.orEmpty().filterNot { it.id == API_KEY_ROTATION_ID }
            val modelChoices = data.providers.flatMap { configuredProvider ->
                configuredProvider.models
                    .filter { it.isEnabled || it.id == agent.modelId }
                    .map { SettingChoice<String?>(it.id, it.name, configuredProvider.name) }
            }
            val roleName = when (agent.role) {
                "EXECUTOR" -> stringResource(Res.string.subagent_role_executor)
                "RESEARCHER" -> stringResource(Res.string.subagent_role_researcher)
                "WORKER" -> stringResource(Res.string.subagent_role_worker)
                "BROWSER_OPERATOR" -> stringResource(Res.string.subagent_role_browser_operator)
                "BROWSER_BRAIN" -> stringResource(Res.string.subagent_role_browser_brain)
                else -> agent.displayName
            }
            // WORKER 仅用于助理模式执行任务（工作模式不启动），描述固定为助理模式说明而非 core 元数据
            val roleDescription = if (agent.role == "WORKER") {
                stringResource(Res.string.ar_agents_assistant_only)
            } else {
                agent.description.takeIf(String::isNotBlank)
            }
            ArSettingsGroup(roleName) {
                ArSettingsRow(
                    title = stringResource(Res.string.settings_agents_model_label),
                    description = if (agent.modelId == null && parentModel != null) {
                        stringResource(Res.string.settings_agents_effective_desc, parentModel.name)
                    } else {
                        roleDescription
                    },
                ) {
                    ArSettingChoiceMenu(
                        selectedValue = agent.modelId,
                        choices = listOf(SettingChoice<String?>(null, stringResource(Res.string.settings_agents_inherit))) + modelChoices,
                        missingLabel = agent.modelName ?: agent.modelId,
                    ) { onCommand(ArSettingsCommand.SetAgent(agent.role, UpdateSubagentConfigInput(modelId = it))) }
                }
                val levels = effectiveModel?.takeIf { it.supportsThinking }?.reasoningLevels.orEmpty()
                if (levels.isNotEmpty() || agent.reasoningLevel != null) {
                    val reasoningChoices = buildList<SettingChoice<String?>> {
                        add(SettingChoice<String?>(null, stringResource(Res.string.settings_agents_inherit_reasoning)))
                        for (level in levels) add(SettingChoice(level, formatReasoningLevelLabel(level)))
                    }
                    ArSettingsRow(stringResource(Res.string.settings_agents_reasoning_label)) {
                        ArSettingChoiceMenu(agent.reasoningLevel, reasoningChoices, agent.reasoningLevel) {
                            onCommand(ArSettingsCommand.SetAgent(agent.role, agent.withConfig(reasoning = it)))
                        }
                    }
                }
                if (keys.isNotEmpty() || agent.apiKeyId != null) {
                    val defaultText = stringResource(Res.string.input_default_tag)
                    val keyChoices = buildList<SettingChoice<String?>> {
                        add(SettingChoice<String?>(null, stringResource(Res.string.settings_agents_apikey_inherit)))
                        if (keys.size > 1) add(SettingChoice(API_KEY_ROTATION_ID, stringResource(Res.string.settings_agents_apikey_rotate)))
                        keys.forEach { credential ->
                            val detail = listOfNotNull(credential.maskedValue, defaultText.takeIf { credential.isDefault })
                                .joinToString(" · ")
                            add(SettingChoice(credential.id, credential.name, detail))
                        }
                    }
                    ArSettingsRow(stringResource(Res.string.settings_agents_apikey_label)) {
                        ArSettingChoiceMenu(agent.apiKeyId, keyChoices, agent.apiKeyId?.let { stringResource(Res.string.ar_agents_key_missing, it) }) {
                            onCommand(ArSettingsCommand.SetAgent(agent.role, agent.withConfig(apiKeyId = it)))
                        }
                    }
                }
                if (agent.modelId != null || agent.reasoningLevel != null || agent.apiKeyId != null) {
                    ArSettingsRow(stringResource(Res.string.settings_agents_reset)) {
                        ArButton(
                            text = stringResource(Res.string.settings_agents_reset),
                            onClick = { onCommand(ArSettingsCommand.SetAgent(agent.role, UpdateSubagentConfigInput())) },
                            variant = ArButtonVariant.GHOST,
                        )
                    }
                }
            }
        }
    }
}

private fun SubagentConfigItem.withConfig(reasoning: String? = reasoningLevel, apiKeyId: String? = this.apiKeyId) =
    UpdateSubagentConfigInput(modelId = modelId, reasoningLevel = reasoning, apiKeyId = apiKeyId)
