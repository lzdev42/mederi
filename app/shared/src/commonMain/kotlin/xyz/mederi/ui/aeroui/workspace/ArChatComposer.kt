package xyz.mederi.ui.aeroui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.File
import compose.icons.feathericons.Folder
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.Image
import compose.icons.feathericons.Key
import compose.icons.feathericons.Maximize2
import compose.icons.feathericons.Minimize2
import compose.icons.feathericons.Paperclip
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Sliders
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_collapse
import mederi.app.shared.generated.resources.ar_common_expand
import mederi.app.shared.generated.resources.ar_composer_approval_auto
import mederi.app.shared.generated.resources.ar_composer_approval_custom
import mederi.app.shared.generated.resources.ar_composer_approval_manual
import mederi.app.shared.generated.resources.ar_composer_attach_file
import mederi.app.shared.generated.resources.ar_composer_attach_image
import mederi.app.shared.generated.resources.ar_composer_attach_sample_file
import mederi.app.shared.generated.resources.ar_composer_placeholder_assistant
import mederi.app.shared.generated.resources.ar_composer_placeholder_work
import mederi.app.shared.generated.resources.ar_composer_reasoning
import mederi.app.shared.generated.resources.ar_composer_remove_attachment
import mederi.app.shared.generated.resources.ar_composer_sandbox_controlled
import mederi.app.shared.generated.resources.ar_composer_sandbox_custom
import mederi.app.shared.generated.resources.ar_composer_sandbox_full
import mederi.app.shared.generated.resources.ar_composer_sandbox_network
import mederi.app.shared.generated.resources.ar_composer_skill_trigger
import mederi.app.shared.generated.resources.ar_rollback_cancel
import mederi.app.shared.generated.resources.ar_rollback_editing
import mederi.app.shared.generated.resources.ar_rollback_failed
import mederi.app.shared.generated.resources.ar_rollback_hint
import mederi.app.shared.generated.resources.ar_rollback_submit
import mederi.app.shared.generated.resources.ar_rollback_submitting
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArApiKeyDropdownPopup
import xyz.mederi.ui.aeroui.components.ArApprovalDropdownPopup
import xyz.mederi.ui.aeroui.components.ArBranchDropdownPopup
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMenuItem
import xyz.mederi.ui.aeroui.components.ArModelDropdownPopup
import xyz.mederi.ui.aeroui.components.ArReasoningDropdownPopup
import xyz.mederi.ui.aeroui.components.ArReasoningOptionKeys
import xyz.mederi.ui.aeroui.components.ArSandboxDropdownPopup
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.arReasoningDisplayLabel
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 对话底部输入框
 *
 * 结构约束：外层容器只负责表面装饰，不做整体 `animateContentSize` 裁剪；
 * 所有可变高度由各自内部区块通过布局动画独立撑开，保证底排操作栏锚定底边不跳动。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArChatComposer(
    workspace: ArWorkspaceItem,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onWorkspaceChipClick: () -> Unit,
    onSelectBranch: (String) -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectReasoning: (String) -> Unit,
    isRunning: Boolean = false,
    onStop: () -> Unit = {},
    isAssistantMode: Boolean = false,
    placeholder: String? = null,
    inputMinHeight: Dp = 52.dp,
    modifier: Modifier = Modifier,
    rollbackDraft: ArRollbackDraft? = null,
    onCancelRollback: () -> Unit = {},
    models: List<ModelOption> = emptyList(),
    reasoningOptions: List<String> = ArReasoningOptionKeys,
    apiKeys: List<ApiKeyOption> = emptyList(),
    currentApiKeyId: String? = null,
    currentApiKeyLabel: String = workspace.apiKey,
    onSelectApiKey: (String?) -> Unit = {},
    attachments: List<FileAttachment> = emptyList(),
    availableFiles: List<String> = emptyList(),
    skills: List<ArSkillItem> = emptyList(),
    onAddAttachment: (FileAttachment) -> Unit = {},
    onRemoveAttachment: (Int) -> Unit = {},
    onInsertSkill: (String) -> Unit = {},
    reducedMotion: Boolean = false,
) {
    val colors = LocalArColors.current
    var isExpanded by remember { mutableStateOf(false) }
    val animatedMinHeight by animateDpAsState(
        targetValue = if (isExpanded) 120.dp else inputMinHeight,
        animationSpec = if (reducedMotion) snap() else tween(180),
        label = "composer-min-height",
    )

    var isApiKeyOpen by remember { mutableStateOf(false) }
    var isModelOpen by remember { mutableStateOf(false) }
    var isReasoningOpen by remember { mutableStateOf(false) }
    var isFileAttachOpen by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(ArDimens.RadiusLg)
    val isSubmittingRollback = rollbackDraft?.submitting == true
    val isSendEnabled = (value.isNotBlank() || attachments.isNotEmpty()) &&
        !isSubmittingRollback && (rollbackDraft == null || !isRunning)
    val rollbackFocus = remember { FocusRequester() }
    LaunchedEffect(rollbackDraft?.targetMessageId) {
        if (rollbackDraft != null && !rollbackDraft.submitting) rollbackFocus.requestFocus()
    }

    val modelDisplayLabel = remember(currentModel, models) {
        models.firstOrNull {
            it.id == currentModel || it.providerModelId == currentModel || it.name == currentModel
        }?.name ?: currentModel
    }

    // 退出动画期间保留最后一份数据，防止缩回时内容瞬间消失
    var lastRollbackDraft by remember { mutableStateOf(rollbackDraft) }
    if (rollbackDraft != null) lastRollbackDraft = rollbackDraft

    var lastAttachments by remember { mutableStateOf(attachments) }
    if (attachments.isNotEmpty()) lastAttachments = attachments

    val showSkillSuggestions = rollbackDraft == null &&
        skills.isNotEmpty() &&
        value.trimEnd().endsWith("/skill")

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.bgInput)
            .border(ArDimens.BorderThin, colors.borderStrong, shape)
            .padding(10.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. 回滚编辑提示插槽（独立垂直展开/收起）
            ArComposerSectionVisibility(
                visible = rollbackDraft != null,
                reducedMotion = reducedMotion,
            ) {
                lastRollbackDraft?.let { draft ->
                    Box(modifier = Modifier.padding(bottom = ArDimens.SpacingSm)) {
                        ArRollbackEditorBanner(draft, onCancelRollback)
                    }
                }
            }

            // 2. 顶部芯片行 - 助理模式下隐藏
            if (!isAssistantMode) {
                ArComposerTopChipsRow(
                    workspace = workspace,
                    currentBranch = currentBranch,
                    currentSandbox = currentSandbox,
                    currentPlanApproval = currentPlanApproval,
                    disabled = isSubmittingRollback,
                    onWorkspaceChipClick = onWorkspaceChipClick,
                    onSelectBranch = onSelectBranch,
                    onSelectSandbox = onSelectSandbox,
                    onSelectApproval = onSelectApproval,
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 3. 待发送附件插槽（独立垂直展开/收起）
            ArComposerSectionVisibility(
                visible = attachments.isNotEmpty() && rollbackDraft == null,
                reducedMotion = reducedMotion,
            ) {
                ArComposerAttachmentsRow(
                    attachments = if (attachments.isNotEmpty()) attachments else lastAttachments,
                    onRemoveAttachment = onRemoveAttachment,
                )
            }

            // 4. /skill 提示列表插槽（独立垂直展开/收起）
            ArComposerSectionVisibility(
                visible = showSkillSuggestions,
                reducedMotion = reducedMotion,
            ) {
                ArComposerSkillMenu(
                    skills = skills,
                    onInsertSkill = onInsertSkill,
                )
            }

            // 5. 多行自适应输入区（minHeight 动画与布局高度逐帧同步）
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = !isSubmittingRollback,
                textStyle = TextStyle(
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = animatedMinHeight, max = 240.dp)
                    .then(
                        if (rollbackDraft != null) {
                            Modifier.focusRequester(rollbackFocus).onPreviewKeyEvent { keyEvent ->
                                when {
                                    keyEvent.key == Key.Escape -> {
                                        if (keyEvent.type == KeyEventType.KeyDown && !isSubmittingRollback) {
                                            onCancelRollback()
                                        }
                                        true
                                    }
                                    keyEvent.key == Key.Enter && (keyEvent.isMetaPressed || keyEvent.isCtrlPressed) -> {
                                        if (keyEvent.type == KeyEventType.KeyDown && isSendEnabled) onSend()
                                        true
                                    }
                                    else -> false
                                }
                            }
                        } else {
                            Modifier.onKeyEvent { keyEvent ->
                                if (keyEvent.key == Key.Enter && !keyEvent.isShiftPressed &&
                                    keyEvent.type == KeyEventType.KeyDown && isSendEnabled
                                ) {
                                    onSend()
                                    true
                                } else false
                            }
                        }
                    ),
                decorationBox = { innerTextField ->
                    Box(modifier = Modifier.fillMaxWidth()) {
                        if (value.isEmpty() && rollbackDraft == null) {
                            Text(
                                text = placeholder ?: stringResource(
                                    if (isAssistantMode) Res.string.ar_composer_placeholder_assistant
                                    else Res.string.ar_composer_placeholder_work
                                ),
                                color = colors.textMuted,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            )
                        }
                        innerTextField()
                    }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))

            // 6. 底部固定操作与配置栏
            val configChips: @Composable () -> Unit = {
                if (!isAssistantMode) {
                    Box {
                        ArChip(
                            leadingIcon = FeatherIcons.Key,
                            text = currentApiKeyLabel,
                            hasDropdown = apiKeys.isNotEmpty(),
                            onClick = { if (!isSubmittingRollback) isApiKeyOpen = !isApiKeyOpen }
                        )
                        ArApiKeyDropdownPopup(
                            isOpen = isApiKeyOpen && !isSubmittingRollback,
                            apiKeys = apiKeys,
                            currentApiKeyId = currentApiKeyId,
                            onSelectApiKey = onSelectApiKey,
                            onClose = { isApiKeyOpen = false },
                        )
                    }
                }

                Box {
                    ArChip(
                        leadingIcon = FeatherIcons.Cpu,
                        text = modelDisplayLabel,
                        hasDropdown = true,
                        onClick = { if (!isSubmittingRollback) isModelOpen = !isModelOpen }
                    )
                    ArModelDropdownPopup(
                        isOpen = isModelOpen && !isSubmittingRollback,
                        currentModel = currentModel,
                        models = models,
                        onSelectModel = onSelectModel,
                        onClose = { isModelOpen = false }
                    )
                }

                Box {
                    ArChip(
                        leadingIcon = FeatherIcons.Sliders,
                        text = stringResource(Res.string.ar_composer_reasoning, arReasoningDisplayLabel(currentReasoning)),
                        hasDropdown = true,
                        onClick = { if (!isSubmittingRollback) isReasoningOpen = !isReasoningOpen }
                    )
                    ArReasoningDropdownPopup(
                        isOpen = isReasoningOpen && !isSubmittingRollback,
                        currentReasoning = currentReasoning,
                        options = reasoningOptions,
                        onSelectReasoning = onSelectReasoning,
                        onClose = { isReasoningOpen = false }
                    )
                }

                ArChip(
                    leadingIcon = if (isExpanded) FeatherIcons.Minimize2 else FeatherIcons.Maximize2,
                    text = stringResource(if (isExpanded) Res.string.ar_common_collapse else Res.string.ar_common_expand),
                    hasDropdown = false,
                    onClick = { if (!isSubmittingRollback) isExpanded = !isExpanded }
                )
            }

            if (rollbackDraft != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    configChips()
                    ArButton(
                        onClick = onSend,
                        enabled = isSendEnabled,
                        text = stringResource(
                            if (isSubmittingRollback) Res.string.ar_rollback_submitting else Res.string.ar_rollback_submit,
                        ),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box {
                            ArIconButton(
                                icon = FeatherIcons.Paperclip,
                                onClick = { isFileAttachOpen = !isFileAttachOpen },
                                contentDescription = stringResource(Res.string.ar_composer_attach_file),
                                size = 28.dp,
                            )
                            DropdownMenu(
                                expanded = isFileAttachOpen,
                                onDismissRequest = { isFileAttachOpen = false },
                                offset = DpOffset(0.dp, 6.dp),
                                modifier = Modifier
                                    .widthIn(min = 180.dp, max = 260.dp)
                                    .background(colors.bgSurfaceStrong),
                                shape = RoundedCornerShape(12.dp),
                                containerColor = colors.bgSurfaceStrong,
                                border = BorderStroke(1.dp, colors.borderStrong),
                            ) {
                                Text(
                                    text = stringResource(Res.string.ar_composer_attach_sample_file),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textMuted,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                )
                                val candidateFiles = availableFiles.ifEmpty { listOf("README.md", "docs/resources.md") }
                                candidateFiles.forEach { filePath ->
                                    ArMenuItem(
                                        isSelected = false,
                                        onClick = {
                                            isFileAttachOpen = false
                                            onAddAttachment(
                                                FileAttachment(
                                                    name = filePath,
                                                    mimeType = "text/plain",
                                                    bytes = filePath.encodeToByteArray(),
                                                )
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                    ) {
                                        Icon(FeatherIcons.File, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(12.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(filePath, fontSize = 11.5.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        ArIconButton(
                            icon = FeatherIcons.Image,
                            onClick = {
                                val nextIndex = attachments.count { it.mimeType.startsWith("image/") } + 1
                                onAddAttachment(
                                    FileAttachment(
                                        name = "screenshot-$nextIndex.png",
                                        mimeType = "image/png",
                                        bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                                    )
                                )
                            },
                            contentDescription = stringResource(Res.string.ar_composer_attach_image),
                            size = 28.dp,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        configChips()
                        ArSendStopButton(isSendEnabled, isRunning, onSend, onStop)
                    }
                }
            }
        }
    }
}

/** 统一动态插槽的垂直展开/收起动效，从底部向上生长并尊重减弱动效设置 */
@Composable
private fun ArComposerSectionVisibility(
    visible: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (reducedMotion) EnterTransition.None else {
            expandVertically(tween(180), expandFrom = Alignment.Bottom) + fadeIn(tween(140))
        },
        exit = if (reducedMotion) ExitTransition.None else {
            shrinkVertically(tween(150), shrinkTowards = Alignment.Bottom) + fadeOut(tween(120))
        },
    ) {
        content()
    }
}

@Composable
private fun ArComposerTopChipsRow(
    workspace: ArWorkspaceItem,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    disabled: Boolean,
    onWorkspaceChipClick: () -> Unit,
    onSelectBranch: (String) -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
) {
    var isBranchOpen by remember { mutableStateOf(false) }
    var isSandboxOpen by remember { mutableStateOf(false) }
    var isApprovalOpen by remember { mutableStateOf(false) }

    val sandboxLabel = when (currentSandbox) {
        "full" -> stringResource(Res.string.ar_composer_sandbox_full)
        "controlled" -> stringResource(Res.string.ar_composer_sandbox_controlled)
        "network" -> stringResource(Res.string.ar_composer_sandbox_network)
        else -> stringResource(Res.string.ar_composer_sandbox_custom, currentSandbox)
    }

    val approvalLabel = when (currentPlanApproval) {
        "auto" -> stringResource(Res.string.ar_composer_approval_auto)
        "manual" -> stringResource(Res.string.ar_composer_approval_manual)
        else -> stringResource(Res.string.ar_composer_approval_custom, currentPlanApproval)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ArChip(
                leadingIcon = FeatherIcons.Folder,
                text = workspace.name,
                hasDropdown = true,
                onClick = { if (!disabled) onWorkspaceChipClick() },
            )
            Box {
                ArChip(
                    leadingIcon = FeatherIcons.GitBranch,
                    text = currentBranch,
                    hasDropdown = true,
                    onClick = { if (!disabled) isBranchOpen = !isBranchOpen },
                )
                ArBranchDropdownPopup(
                    isOpen = isBranchOpen && !disabled,
                    branches = workspace.branches.ifEmpty { listOf(currentBranch) },
                    currentBranch = currentBranch,
                    onSelectBranch = onSelectBranch,
                    onClose = { isBranchOpen = false },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                ArChip(
                    leadingIcon = FeatherIcons.Shield,
                    text = sandboxLabel,
                    hasDropdown = true,
                    onClick = { if (!disabled) isSandboxOpen = !isSandboxOpen },
                )
                ArSandboxDropdownPopup(
                    isOpen = isSandboxOpen && !disabled,
                    currentSandbox = currentSandbox,
                    onSelectSandbox = onSelectSandbox,
                    onClose = { isSandboxOpen = false },
                )
            }
            Box {
                ArChip(
                    leadingIcon = FeatherIcons.CheckCircle,
                    text = approvalLabel,
                    hasDropdown = true,
                    onClick = { if (!disabled) isApprovalOpen = !isApprovalOpen },
                )
                ArApprovalDropdownPopup(
                    isOpen = isApprovalOpen && !disabled,
                    currentApproval = currentPlanApproval,
                    onSelectApproval = onSelectApproval,
                    onClose = { isApprovalOpen = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArComposerAttachmentsRow(
    attachments: List<FileAttachment>,
    onRemoveAttachment: (Int) -> Unit,
) {
    val colors = LocalArColors.current
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        attachments.forEachIndexed { index, attachment ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.bgSubtle)
                    .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (attachment.mimeType.startsWith("image/")) FeatherIcons.Image else FeatherIcons.File,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = attachment.name,
                    fontSize = 11.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = FeatherIcons.X,
                    contentDescription = stringResource(Res.string.ar_composer_remove_attachment),
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(12.dp)
                        .clickable { onRemoveAttachment(index) },
                )
            }
        }
    }
}

@Composable
private fun ArComposerSkillMenu(
    skills: List<ArSkillItem>,
    onInsertSkill: (String) -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.bgSurfaceStrong)
            .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(8.dp))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(Res.string.ar_composer_skill_trigger),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
        skills.forEach { skill ->
            ArMenuItem(
                isSelected = false,
                onClick = { onInsertSkill(skill.name) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(skill.name, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text(skill.desc, fontSize = 10.sp, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ArRollbackEditorBanner(draft: ArRollbackDraft, onCancel: () -> Unit) {
    val colors = LocalArColors.current
    ArSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        color = colors.bgSubtle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingSm),
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                Text(
                    stringResource(Res.string.ar_rollback_editing),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                )
                Text(
                    stringResource(Res.string.ar_rollback_hint),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                )
                if (draft.failed) {
                    Text(
                        stringResource(Res.string.ar_rollback_failed),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = colors.red,
                        fontSize = 11.sp,
                    )
                }
            }
            ArButton(
                onClick = onCancel,
                enabled = !draft.submitting,
                variant = ArButtonVariant.OUTLINE,
                text = stringResource(Res.string.ar_rollback_cancel),
            )
        }
    }
}
