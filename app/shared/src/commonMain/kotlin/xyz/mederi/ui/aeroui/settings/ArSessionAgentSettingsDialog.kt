package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Minus
import compose.icons.feathericons.Plus
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_agents_key_missing
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_session_agents_title
import mederi.app.shared.generated.resources.input_default_tag
import mederi.app.shared.generated.resources.settings_agents_apikey_inherit
import mederi.app.shared.generated.resources.settings_agents_apikey_label
import mederi.app.shared.generated.resources.settings_agents_apikey_rotate
import mederi.app.shared.generated.resources.settings_agents_concurrency_desc
import mederi.app.shared.generated.resources.settings_agents_concurrency_label
import mederi.app.shared.generated.resources.settings_agents_concurrency_title
import mederi.app.shared.generated.resources.settings_agents_effective_desc
import mederi.app.shared.generated.resources.settings_agents_empty
import mederi.app.shared.generated.resources.settings_agents_inherit
import mederi.app.shared.generated.resources.settings_agents_inherit_reasoning
import mederi.app.shared.generated.resources.settings_agents_load_failed
import mederi.app.shared.generated.resources.settings_agents_loading
import mederi.app.shared.generated.resources.settings_agents_model_label
import mederi.app.shared.generated.resources.settings_agents_reasoning_label
import mederi.app.shared.generated.resources.settings_agents_reset
import mederi.app.shared.generated.resources.settings_agents_restore_default
import mederi.app.shared.generated.resources.settings_agents_retry
import mederi.app.shared.generated.resources.settings_agents_roles
import mederi.app.shared.generated.resources.settings_agents_save_failed
import mederi.app.shared.generated.resources.settings_agents_saving
import mederi.app.shared.generated.resources.settings_agents_save_failed
import mederi.app.shared.generated.resources.settings_agents_session_notice
import mederi.app.shared.generated.resources.settings_panel_not_set
import mederi.app.shared.generated.resources.settings_stepper_decrease
import mederi.app.shared.generated.resources.settings_stepper_increase
import mederi.app.shared.generated.resources.subagent_role_executor
import mederi.app.shared.generated.resources.subagent_role_researcher
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.API_KEY_ROTATION_ID
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.mvi.ArSessionAgentDialogState
import xyz.mederi.ui.aeroui.mvi.UiMessage
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatReasoningLevelLabel

/**
 * 会话子代理设置弹窗（概览「子 Agent」行齿轮入口）——语义对齐旧 UI
 * [SessionAgentSettingsDialog] + [AgentSettingsContent]（会话版）：
 *
 * - 仅 EXECUTOR / RESEARCHER 两角色（core 会话级白名单）；
 * - 配置快照只由回读填充：加载失败不造默认值，global 置 null 不允许沿用旧值继续覆盖；
 * - 单角色三字段一次全量提交，保存中（savingRole）拒绝下一次写；
 * - 并发 1-16；已存 >16 只能减不能加；恢复默认 = null input 清会话覆盖；
 * - 角色两种恢复：恢复继承（空输入全量重置，!isInheriting 显示）/
 *   恢复系统默认（null input 清会话覆盖，!usesDefault 显示）。
 */
@Composable
internal fun ArSessionAgentSettingsDialog(
    state: ArSessionAgentDialogState?,
    providers: List<ProviderConfig>,
    parentModel: ModelOption?,
    onSetConcurrency: (Int) -> Unit,
    onRestoreConcurrencyDefault: () -> Unit,
    onReloadConfigs: () -> Unit,
    onReloadGlobal: () -> Unit,
    onSetRole: (role: String, input: xyz.mederi.core.contract.models.UpdateSubagentConfigInput) -> Unit,
    onSetModel: (role: String, modelId: String?) -> Unit,
    onRestoreRoleDefault: (role: String) -> Unit,
    onClose: () -> Unit,
) {
    if (state == null) return
    val colors = LocalArColors.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.72f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(ArDimens.RadiusModal))
                .background(colors.bgSurface),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                // 标题行 + 关闭
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.ar_session_agents_title),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_common_cancel),
                        size = 20.dp
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(Res.string.settings_agents_session_notice),
                    fontSize = 11.sp,
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // ── 并发上限（会话覆盖） ──
                    ArSettingsGroup(stringResource(Res.string.settings_agents_concurrency_title)) {
                        ArSettingsRow(
                            stringResource(Res.string.settings_agents_concurrency_label),
                            stringResource(Res.string.settings_agents_concurrency_desc)
                        ) {
                            val global = state.global
                            if (state.loadingGlobal) {
                                Text(stringResource(Res.string.settings_agents_loading), fontSize = 11.sp, color = colors.textMuted)
                            } else if (global != null) {
                                SessionConcurrencyStepper(
                                    value = global.maxConcurrentAgents,
                                    enabled = state.concurrencyEnabled,
                                    onSet = onSetConcurrency,
                                )
                            }
                        }
                        if (!state.loadingGlobal && state.global?.usesDefault == false) {
                            ArSettingsRow(stringResource(Res.string.settings_agents_restore_default)) {
                                ArButton(
                                    text = stringResource(Res.string.settings_agents_restore_default),
                                    onClick = onRestoreConcurrencyDefault,
                                    variant = ArButtonVariant.GHOST,
                                )
                            }
                        }
                    }
                    state.globalError?.let { message ->
                        DialogErrorBoard(message, onReloadGlobal)
                    }

                    // ── 角色配置 ──
                    Text(
                        text = stringResource(Res.string.settings_agents_roles),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    if (state.loadingConfigs) {
                        Text(stringResource(Res.string.settings_agents_loading), fontSize = 11.sp, color = colors.textMuted)
                    }
                    state.configsError?.let { message ->
                        DialogErrorBoard(message, onReloadConfigs)
                    }
                    if (state.configsReady && state.agents.isEmpty()) {
                        Text(stringResource(Res.string.settings_agents_empty), fontSize = 11.sp, color = colors.textMuted)
                    }
                    state.agents.forEach { agent ->
                        key(agent.role) {
                            SessionRoleCard(
                                agent = agent,
                                providers = providers,
                                parentModel = parentModel,
                                enabled = state.rolesEnabled,
                                saving = state.savingRole == agent.role,
                                onSetRole = onSetRole,
                                onSetModel = onSetModel,
                                onRestoreRoleDefault = onRestoreRoleDefault,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 错误板：显式展示 + 重试（不吞错、不伪装成功）。 */
@Composable
private fun DialogErrorBoard(message: UiMessage, onRetry: () -> Unit) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ArDimens.RadiusMd))
            .background(colors.redTint)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(message.key, *message.args.toTypedArray()),
            fontSize = 11.sp,
            color = colors.red,
        )
        ArButton(
            text = stringResource(Res.string.settings_agents_retry),
            onClick = onRetry,
            variant = ArButtonVariant.GHOST,
        )
    }
}

/** 并发步进（1-16；已存 >16 只减不加——守卫在 VM，此处仅隐藏越界方向的按钮）。 */
@Composable
private fun SessionConcurrencyStepper(value: Int, enabled: Boolean, onSet: (Int) -> Unit) {
    val colors = LocalArColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (value > 1) {
            ArIconButton(
                icon = FeatherIcons.Minus,
                onClick = { if (enabled) onSet(value - 1) },
                contentDescription = stringResource(Res.string.settings_stepper_decrease),
            )
        }
        Text(value.toString(), color = colors.textPrimary)
        if (value < 16) {
            ArIconButton(
                icon = FeatherIcons.Plus,
                onClick = { if (enabled) onSet(value + 1) },
                contentDescription = stringResource(Res.string.settings_stepper_increase),
            )
        }
    }
}

/** 单角色会话卡：三字段（模型/推理/Key）全量提交 + 两种恢复（继承重置 / 恢复系统默认）。 */
@Composable
private fun SessionRoleCard(
    agent: SubagentConfigItem,
    providers: List<ProviderConfig>,
    parentModel: ModelOption?,
    enabled: Boolean,
    saving: Boolean,
    onSetRole: (role: String, input: xyz.mederi.core.contract.models.UpdateSubagentConfigInput) -> Unit,
    onSetModel: (role: String, modelId: String?) -> Unit,
    onRestoreRoleDefault: (role: String) -> Unit,
) {
    val colors = LocalArColors.current
    val roleName = when (agent.role) {
        "EXECUTOR" -> stringResource(Res.string.subagent_role_executor)
        "RESEARCHER" -> stringResource(Res.string.subagent_role_researcher)
        else -> agent.displayName
    }
    val models = providers.flatMap { it.models }
    val chosenModel = models.find { it.id == agent.modelId }
    // 与 Core 的模型删除回落一致；仍展示配置 ID，不伪装为继承
    val effectiveModel = chosenModel ?: parentModel
    val provider = effectiveModel?.let { model -> providers.find { entry -> entry.models.any { it.id == model.id } } }
    val keys = provider?.apiKeys.orEmpty().filterNot { it.id == API_KEY_ROTATION_ID }
    val modelChoices = providers.flatMap { configuredProvider ->
        configuredProvider.models
            .filter { it.isEnabled || it.id == agent.modelId }
            .map { SettingChoice<String?>(it.id, it.name, configuredProvider.name) }
    }
    ArSettingsGroup(roleName) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = roleName,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            if (saving) {
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.settings_agents_saving), fontSize = 10.sp, color = colors.textMuted)
            }
        }
        if (agent.description.isNotBlank()) {
            Text(agent.description, fontSize = 10.sp, color = colors.textMuted)
        }
        ArSettingsRow(
            title = stringResource(Res.string.settings_agents_model_label),
            description = if (agent.modelId == null) {
                stringResource(Res.string.settings_agents_effective_desc, parentModel?.name ?: stringResource(Res.string.settings_panel_not_set))
            } else {
                null
            },
        ) {
            // 模型切换走 onSetModel（VM 侧保留合法推理档），不在 UI 推导
            ArSettingChoiceMenu(
                selectedValue = agent.modelId,
                choices = listOf(SettingChoice<String?>(null, stringResource(Res.string.settings_agents_inherit))) + modelChoices,
                missingLabel = agent.modelName ?: agent.modelId,
            ) { selectedId -> onSetModel(agent.role, selectedId) }
        }
        val levels = effectiveModel?.takeIf { it.supportsThinking }?.reasoningLevels.orEmpty()
        if (levels.isNotEmpty()) {
            val reasoningChoices = buildList<SettingChoice<String?>> {
                add(SettingChoice<String?>(null, stringResource(Res.string.settings_agents_inherit_reasoning)))
                for (level in levels) add(SettingChoice(level, formatReasoningLevelLabel(level)))
            }
            ArSettingsRow(stringResource(Res.string.settings_agents_reasoning_label)) {
                ArSettingChoiceMenu(agent.reasoningLevel, reasoningChoices, agent.reasoningLevel) {
                    onSetRole(agent.role, xyz.mederi.core.contract.models.UpdateSubagentConfigInput(agent.modelId, it, agent.apiKeyId))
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
            // Key 失效（配置的 keyId 已不在供应商 key 列表）：显示失效文案，不裸显 ID
            val keyLabel = when {
                agent.apiKeyId == null -> null
                agent.apiKeyId == API_KEY_ROTATION_ID -> stringResource(Res.string.settings_agents_apikey_rotate)
                else -> keys.find { it.id == agent.apiKeyId }?.name
                    ?: stringResource(Res.string.ar_agents_key_missing, agent.apiKeyId)
            }
            ArSettingsRow(stringResource(Res.string.settings_agents_apikey_label)) {
                ArSettingChoiceMenu(agent.apiKeyId, keyChoices, keyLabel) {
                    onSetRole(agent.role, xyz.mederi.core.contract.models.UpdateSubagentConfigInput(agent.modelId, agent.reasoningLevel, it))
                }
            }
        }
        // 恢复继承：空输入全量重置（!isInheriting 时显示）
        if (!agent.isInheriting) {
            ArSettingsRow(stringResource(Res.string.settings_agents_reset)) {
                ArButton(
                    text = stringResource(Res.string.settings_agents_reset),
                    onClick = { onSetModel(agent.role, null) },
                    variant = ArButtonVariant.GHOST,
                )
            }
        }
        // 恢复系统默认：null input 清会话覆盖（!usesDefault 时显示）
        if (!agent.usesDefault) {
            ArSettingsRow(stringResource(Res.string.settings_agents_restore_default)) {
                ArButton(
                    text = stringResource(Res.string.settings_agents_restore_default),
                    onClick = { onRestoreRoleDefault(agent.role) },
                    variant = ArButtonVariant.GHOST,
                )
            }
        }
    }
}
