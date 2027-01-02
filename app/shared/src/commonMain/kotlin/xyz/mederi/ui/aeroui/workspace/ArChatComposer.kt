package xyz.mederi.ui.aeroui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import kotlinx.coroutines.launch
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.File
import compose.icons.feathericons.Folder
import compose.icons.feathericons.GitBranch
import compose.icons.feathericons.Image
import compose.icons.feathericons.Settings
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
import mederi.app.shared.generated.resources.ar_composer_attach_image
import mederi.app.shared.generated.resources.ar_composer_placeholder_assistant
import mederi.app.shared.generated.resources.ar_composer_placeholder_work
import mederi.app.shared.generated.resources.ar_composer_remove_attachment
import mederi.app.shared.generated.resources.ar_composer_sandbox_controlled
import mederi.app.shared.generated.resources.ar_composer_sandbox_custom
import mederi.app.shared.generated.resources.ar_composer_sandbox_full
import mederi.app.shared.generated.resources.ar_composer_skill_trigger
import mederi.app.shared.generated.resources.ar_popup_api_key_default
import mederi.app.shared.generated.resources.ar_rollback_cancel
import mederi.app.shared.generated.resources.ar_rollback_editing
import mederi.app.shared.generated.resources.ar_rollback_failed
import mederi.app.shared.generated.resources.ar_rollback_hint
import mederi.app.shared.generated.resources.ar_rollback_submit
import mederi.app.shared.generated.resources.ar_rollback_submitting
import mederi.app.shared.generated.resources.image_stripped_notice
import mederi.app.shared.generated.resources.input_attach_text
import mederi.app.shared.generated.resources.input_image_unsupported
import mederi.app.shared.generated.resources.input_pending_image_thumbnail
import mederi.app.shared.generated.resources.input_pasted_text_n
import mederi.app.shared.generated.resources.input_remove_image
import mederi.app.shared.generated.resources.input_remove_text
import mederi.app.shared.generated.resources.input_select_model
import mederi.app.shared.generated.resources.input_text_meta
import mederi.app.shared.generated.resources.input_text_n
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.InkImage
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.ui.DebugLog
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArApiKeyDropdownPopup
import xyz.mederi.ui.aeroui.components.ArApprovalDropdownPopup
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMediaTarget
import xyz.mederi.ui.aeroui.components.ArMediaViewerDialog
import xyz.mederi.ui.aeroui.components.ArMenuItem
import xyz.mederi.ui.aeroui.components.ArModelReasoningPicker
import xyz.mederi.ui.aeroui.components.ArSandboxDropdownPopup
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.arReasoningDisplayLabel
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.util.ClipboardImage
import xyz.mederi.util.PlatformClipboard
import xyz.mederi.util.PromptComposer
import xyz.mederi.util.clearPlatformPasteHandler
import xyz.mederi.util.platformPickImageFiles
import xyz.mederi.util.platformPickTextFile
import xyz.mederi.util.setPlatformPasteHandler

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
    onBranchChipClick: () -> Unit,
    onSelectSandbox: (String) -> Unit,
    /** 助理模式沙盒档（per-project "assistant"，与工作模式 currentSandbox 分离） */
    assistantSandbox: String = "controlled",
    onSelectAssistantSandbox: (String) -> Unit = {},
    onSelectApproval: (String) -> Unit,
    /**
     * 模型 + 推理档位一起应用（合并选择器确认时回调）。
     * [reasoning] 为 null = 该模型没有推理档位（清空档位，发送侧按关闭处理）。
     */
    onConfirmModelReasoning: (modelId: String, reasoning: String?) -> Unit,
    isRunning: Boolean = false,
    onStop: () -> Unit = {},
    isAssistantMode: Boolean = false,
    placeholder: String? = null,
    inputMinHeight: Dp = 52.dp,
    modifier: Modifier = Modifier,
    rollbackDraft: ArRollbackDraft? = null,
    onCancelRollback: () -> Unit = {},
    models: List<ModelOption> = emptyList(),
    /** 供应商 ID → 显示名映射（模型下拉分组头用；空 = 回落分组键本身）。 */
    providerNames: Map<String, String> = emptyMap(),
    /**
     * 模型 ID → 该模型可用推理档位（[xyz.mederi.core.contract.models.ReasoningMenu.derive] 推导结果）。
     * 缺项 / 空列表 = 该模型没有推理档位（选择器右列显示「不支持」）。
     */
    reasoningMenus: Map<String, List<String>> = emptyMap(),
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
    // ── 真实剪贴板粘贴 / 结构化附件（图片 + 粘贴大文本）──
    pendingImages: List<ImageAttachment> = emptyList(),
    pendingPastedTexts: List<PastedTextAttachment> = emptyList(),
    /** 当前模型图片输入能力（唯一派生真理源）；false 时隐藏图片按钮 + 门禁提示。 */
    modelSupportsImages: Boolean = true,
    /** 「模型不支持图片已剔除」一次性提示（非 null 时展示提示条）。 */
    imageStrippedNotice: String? = null,
    /** 图片按钮 / Ctrl·Cmd+V 读到剪贴板图片后上抛（UI 分发 AttachImage 意图）。 */
    onAttachImage: (ClipboardImage) -> Unit = {},
    onRemoveImage: (String) -> Unit = {},
    /** 粘贴大文本按钮 / Ctrl·Cmd+V 读到长文本后上抛（UI 分发 AttachPastedText 意图）。 */
    onAttachPastedText: (String) -> Unit = {},
    onRemovePastedText: (String) -> Unit = {},
    onDismissImageStrippedNotice: () -> Unit = {},
    /** 可注入剪贴板读取器（默认 [DefaultArComposerClipboard] 委托 [PlatformClipboard]；测试注入固定值）。 */
    clipboard: ArComposerClipboard = DefaultArComposerClipboard,
) {
    val colors = LocalArColors.current
    var isExpanded by remember { mutableStateOf(false) }
    val animatedMinHeight by animateDpAsState(
        targetValue = if (isExpanded) 120.dp else inputMinHeight,
        animationSpec = tween(180),
        label = "composer-min-height",
    )

    var isApiKeyOpen by remember { mutableStateOf(false) }
    var isModelReasoningOpen by remember { mutableStateOf(false) }
    var isAssistantSandboxOpen by remember { mutableStateOf(false) }

    // 剪贴板异步读取（按钮点击）协程作用域
    val clipboardScope = rememberCoroutineScope()
    val shape = RoundedCornerShape(ArDimens.RadiusLg)
    val isSubmittingRollback = rollbackDraft?.submitting == true
    val hasStructuredAttachments = pendingImages.isNotEmpty() || pendingPastedTexts.isNotEmpty()
    // 待发送图片缩略图点击 → 打开 ArMediaViewer 全屏预览（复用 ArMarkdown 的模态媒体浏览器）
    var mediaTarget by remember { mutableStateOf<ArMediaTarget?>(null) }
    val isSendEnabled = (value.isNotBlank() || attachments.isNotEmpty() || hasStructuredAttachments) &&
        !isSubmittingRollback && (rollbackDraft == null || !isRunning)
    // 内部维护与外部 value 同步的 TextFieldValue（保留光标/选区）：
    // Shift+Enter 需要在当前光标位置插入换行，且避免 BasicTextField 在 Desktop 平台
    // 对 Shift+Enter 直接插 \n 的行为差异；外部 value 变化且不等于内部文本时重置到末尾（与
    // Compose 官方 String 重载 BasicTextField 的内部同步策略一致），对外签名保持 String 不变
    var textFieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (value != textFieldValue.text) {
        textFieldValue = TextFieldValue(value, TextRange(value.length))
    }
    val rollbackFocus = remember { FocusRequester() }
    LaunchedEffect(rollbackDraft?.targetMessageId) {
        if (rollbackDraft != null && !rollbackDraft.submitting) rollbackFocus.requestFocus()
    }

    // 合并 Chip 文案：供应商 · 模型 · 档位（供应商名缺失只显示后两段；无推理档位时省略档位段）
    val currentModelOption = remember(currentModel, models) {
        models.firstOrNull {
            it.id == currentModel || it.providerModelId == currentModel || it.name == currentModel
        }
    }
    val mergedModelLabel = remember(currentModel, currentReasoning, currentModelOption, providerNames) {
        val providerLabel = currentModelOption?.provider?.let { providerNames[it] ?: it }
        listOf(providerLabel, currentModelOption?.name ?: currentModel)
            .filterNotNull()
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }

    // 助理模式沙盒档位标签（复用工作模式 i18n key：full → 完全访问 / controlled → 权限受控）
    val assistantSandboxLabel = when (assistantSandbox) {
        "full" -> stringResource(Res.string.ar_composer_sandbox_full)
        "controlled" -> stringResource(Res.string.ar_composer_sandbox_controlled)
        else -> stringResource(Res.string.ar_composer_sandbox_custom, assistantSandbox)
    }

    // 退出动画期间保留最后一份数据，防止缩回时内容瞬间消失
    var lastRollbackDraft by remember { mutableStateOf(rollbackDraft) }
    if (rollbackDraft != null) lastRollbackDraft = rollbackDraft

    var lastAttachments by remember { mutableStateOf(attachments) }
    if (attachments.isNotEmpty()) lastAttachments = attachments

    // paste 桥回调由 document 监听器长期持有，用 rememberUpdatedState 避免捕获过期回调/状态
    val latestOnAttachImage by rememberUpdatedState(onAttachImage)
    val latestOnAttachPastedText by rememberUpdatedState(onAttachPastedText)
    val latestIsSubmittingRollback by rememberUpdatedState(isSubmittingRollback)
    DisposableEffect(Unit) {
        val registered = setPlatformPasteHandler { images, text ->
            when (val action = resolvePasteAction(images, text, latestIsSubmittingRollback)) {
                is ComposerPasteAction.AttachImages -> {
                    action.images.forEach(latestOnAttachImage)
                    true
                }
                is ComposerPasteAction.AttachText -> {
                    latestOnAttachPastedText(action.text)
                    true
                }
                ComposerPasteAction.Fallback -> false
            }
        }
        onDispose { if (registered) clearPlatformPasteHandler() }
    }

    // Ctrl/Cmd+V 真实剪贴板粘贴：图片优先入列（模型不支持图片时仍入列、发送剔除放行），
    // 长文本卡片化（AttachPastedText）；短文本不拦截（返回 false，交给平台原生粘贴）
    fun handlePaste(): Boolean {
        if (isSubmittingRollback) return false
        val image = clipboard.getImage()
        if (image != null) {
            onAttachImage(image)
            return true
        }
        val pasted = clipboard.getText() ?: return false
        if (pasted.isEmpty()) return false
        if (PromptComposer.isLargeText(pasted)) {
            onAttachPastedText(pasted)
            return true
        }
        // 短文本：不消费事件，BasicTextField 走平台原生粘贴（保留各平台粘贴行为一致性）
        return false
    }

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
                    onBranchChipClick = onBranchChipClick,
                    onSelectSandbox = onSelectSandbox,
                    onSelectApproval = onSelectApproval,
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 3. 待发送附件插槽（剪贴板图片缩略图 + 粘贴大文本卡片 + 文件附件，独立垂直展开/收起）
            val hasStructuredAttachments = pendingImages.isNotEmpty() || pendingPastedTexts.isNotEmpty()
            ArComposerSectionVisibility(
                visible = (attachments.isNotEmpty() || hasStructuredAttachments) && rollbackDraft == null,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (pendingImages.isNotEmpty() || pendingPastedTexts.isNotEmpty()) {
                        ArComposerStructuredAttachments(
                            pendingImages = pendingImages,
                            pendingPastedTexts = pendingPastedTexts,
                            modelSupportsImages = modelSupportsImages,
                            onRemoveImage = onRemoveImage,
                            onRemovePastedText = onRemovePastedText,
                            onPreviewImage = { img -> mediaTarget = ArMediaTarget.Image(img.base64DataUrl, img.name) },
                        )
                    }
                    if (lastAttachments.isNotEmpty()) {
                        ArComposerAttachmentsRow(
                            attachments = lastAttachments,
                            onRemoveAttachment = onRemoveAttachment,
                        )
                    }
                }
            }

            // 3b. 「模型不支持图片，图片已从发送内容中剔除」一次性提示条
            ArComposerSectionVisibility(
                visible = imageStrippedNotice != null,
            ) {
                ArImageStrippedNotice(
                    modelName = imageStrippedNotice.orEmpty(),
                    onDismiss = onDismissImageStrippedNotice,
                )
            }

            // 4. /skill 提示列表插槽（独立垂直展开/收起）
            ArComposerSectionVisibility(
                visible = showSkillSuggestions,
            ) {
                ArComposerSkillMenu(
                    skills = skills,
                    onInsertSkill = onInsertSkill,
                )
            }

            // 5. 多行自适应输入区（minHeight 动画与布局高度逐帧同步）
            BasicTextField(
                value = textFieldValue,
                onValueChange = { newValue ->
                    textFieldValue = newValue
                    onValueChange(newValue.text)
                },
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
                        if (rollbackDraft != null) Modifier.focusRequester(rollbackFocus) else Modifier
                    )
                    // 捕获阶段（onPreviewKeyEvent）在 BasicTextField 消费回车之前统一拦截：
                    // 裸回车发送并消费事件（阻止 BasicTextField 插入 \n），
                    // Shift/Alt+回车在当前光标选区精准插入换行（避免不同 Desktop 平台行为差异）
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val isEnter = keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter
                        when {
                            rollbackDraft != null && keyEvent.key == Key.Escape -> {
                                if (!isSubmittingRollback) onCancelRollback()
                                true
                            }
                            isEnter && (keyEvent.isShiftPressed || keyEvent.isAltPressed) -> {
                                val sel = textFieldValue.selection
                                val newText = textFieldValue.text.substring(0, sel.min) +
                                    "\n" + textFieldValue.text.substring(sel.max)
                                textFieldValue = TextFieldValue(newText, TextRange(sel.min + 1))
                                onValueChange(newText)
                                true
                            }
                            // 纯回车发送（回滚态额外保留 Ctrl/Meta+Enter 提交兼容）；无论可否发送均消费，
                            // 空输入按回车也不插入换行
                            isEnter && (rollbackDraft != null ||
                                (!keyEvent.isCtrlPressed && !keyEvent.isMetaPressed)) -> {
                                if (isSendEnabled) onSend()
                                true
                            }
                            // Ctrl/Cmd+V 真实剪贴板粘贴（图片/长文本卡片化、短文本入框）
                            keyEvent.key == Key.V && (keyEvent.isCtrlPressed || keyEvent.isMetaPressed) -> {
                                handlePaste()
                            }
                            else -> false
                        }
                    },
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
                            // 空串 = 无显式 key（切模型联动回落 / 供应商无 key）：显示层回落「默认密钥」文案
                            text = currentApiKeyLabel.ifBlank { stringResource(Res.string.ar_popup_api_key_default) },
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

                // 助理模式沙盒选择器（复用工作模式 ArSandboxDropdownPopup；仅「权限受控 / 完全访问」两档，无网络访问）
                if (isAssistantMode) {
                    Box {
                        ArChip(
                            leadingIcon = FeatherIcons.Shield,
                            text = assistantSandboxLabel,
                            hasDropdown = true,
                            onClick = { if (!isSubmittingRollback) isAssistantSandboxOpen = !isAssistantSandboxOpen },
                        )
                        ArSandboxDropdownPopup(
                            isOpen = isAssistantSandboxOpen && !isSubmittingRollback,
                            currentSandbox = assistantSandbox,
                            onSelectSandbox = onSelectAssistantSandbox,
                            onClose = { isAssistantSandboxOpen = false },
                        )
                    }
                }

                // 模型 + 推理合并选择器（用户 2026-12-14 确认）：Chip 显示「供应商 · 模型 · 档位」，
                // 点开左列选模型、右列选该模型推理档位；点档位 = 两者一起应用并关闭。
                val reasoningLabel = currentModelOption
                    ?.let { reasoningMenus[it.id].orEmpty() }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { menu ->
                        // 显示与选择器预览同口径：当前档位不在新菜单内（配置变更/旧会话）→ 显示默认档
                        val effective = menu.firstOrNull { it.equals(currentReasoning, ignoreCase = true) }
                            ?: ReasoningMenu.resolve(null, menu)
                        effective?.let { arReasoningDisplayLabel(it) }
                    }
                Box {
                    val modelFallbackLabel = stringResource(Res.string.input_select_model)
                    ArChip(
                        leadingIcon = FeatherIcons.Cpu,
                        text = listOfNotNull(
                            mergedModelLabel.takeIf { it.isNotBlank() } ?: modelFallbackLabel,
                            reasoningLabel,
                        ).filter { it.isNotBlank() }.joinToString(" · "),
                        hasDropdown = true,
                        onClick = { if (!isSubmittingRollback) isModelReasoningOpen = !isModelReasoningOpen }
                    )
                    ArModelReasoningPicker(
                        isOpen = isModelReasoningOpen && !isSubmittingRollback,
                        currentModel = currentModel,
                        currentReasoning = currentReasoning,
                        models = models,
                        providerNames = providerNames,
                        reasoningMenus = reasoningMenus,
                        onConfirm = { modelId, reasoning -> onConfirmModelReasoning(modelId, reasoning) },
                        onClose = { isModelReasoningOpen = false }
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
                        // 文本附件按钮（回形针）：桌面读剪贴板文本卡片化，wasm 走原生文件选择器（AttachPastedText；
                        // 短文本同样卡片化，与 Ctrl/Cmd+V 仅长文本卡片化形成互补入口）
                        ArIconButton(
                            icon = FeatherIcons.Paperclip,
                            onClick = {
                                if (!isSubmittingRollback) {
                                    clipboardScope.launch {
                                        val pasted = clipboard.pickTextFile()
                                        if (!pasted.isNullOrBlank()) onAttachPastedText(pasted)
                                        else DebugLog.event("UI", "text picker: no selection (cancel or unavailable)")
                                    }
                                }
                            },
                            contentDescription = stringResource(Res.string.input_attach_text),
                            size = ArControlSize.M)
                        // 图片按钮：桌面读剪贴板图片、wasm 走原生图片选择器上抛（模型不支持图片时隐藏；入列后发送剔除放行）
                        if (modelSupportsImages) {
                            ArIconButton(
                                icon = FeatherIcons.Image,
                                onClick = {
                                    if (!isSubmittingRollback) {
                                        clipboardScope.launch {
                                            val images = clipboard.pickImageFiles()
                                            if (images.isNotEmpty()) images.forEach(onAttachImage)
                                            else DebugLog.event("UI", "image picker: no selection (cancel or unavailable)")
                                        }
                                    }
                                },
                                contentDescription = stringResource(Res.string.ar_composer_attach_image),
                                size = ArControlSize.M)
                        }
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

    mediaTarget?.let { target ->
        ArMediaViewerDialog(target, sessionKey = null, onDismiss = { mediaTarget = null })
    }
}

/** 统一动态插槽的垂直展开/收起动效，从底部向上生长 */
@Composable
private fun ArComposerSectionVisibility(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(180), expandFrom = Alignment.Bottom) + fadeIn(tween(140)),
        exit = shrinkVertically(tween(150), shrinkTowards = Alignment.Bottom) + fadeOut(tween(120)),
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
    onBranchChipClick: () -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
) {
    var isSandboxOpen by remember { mutableStateOf(false) }
    var isApprovalOpen by remember { mutableStateOf(false) }

    val sandboxLabel = when (currentSandbox) {
        "full" -> stringResource(Res.string.ar_composer_sandbox_full)
        "controlled" -> stringResource(Res.string.ar_composer_sandbox_controlled)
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
            ArChip(
                leadingIcon = FeatherIcons.GitBranch,
                text = currentBranch,
                hasDropdown = false,
                modifier = Modifier.testTag("ar-composer-branch-chip"),
                onClick = { if (!disabled) onBranchChipClick() },
            )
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

/**
 * 剪贴板可读器：图片 + 文本。默认 [DefaultArComposerClipboard] 委托 [PlatformClipboard]（真实系统剪贴板）；
 * 测试注入固定值（如 `ArComposerClipboard(getImage = { fixed }, getText = { fixedText }, ...)`）。
 */
open class ArComposerClipboard(
    val getImage: () -> ClipboardImage? = { null },
    val getText: () -> String? = { null },
    val getImageAsync: suspend () -> ClipboardImage? = { null },
    val getTextAsync: suspend () -> String? = { null },
) {
    /**
     * 平台文件选择器：选图片文件。默认实现先走原剪贴板路径（桌面行为零变化），
     * 为空再落平台文件选择器通道（wasm 转调浏览器原生选择器；jvm 为空列表）。
     */
    open suspend fun pickImageFiles(): List<ClipboardImage> =
        getImageAsync()?.let(::listOf) ?: platformPickImageFiles()

    /** 平台文件选择器：选文本文件读取内容；同样先剪贴板后通道。 */
    open suspend fun pickTextFile(): String? =
        getTextAsync() ?: platformPickTextFile()
}

/** 真实系统剪贴板读取器（[PlatformClipboard] 直通；测试场景以 [ArComposerClipboard] 注入固定值替换）。 */
object DefaultArComposerClipboard : ArComposerClipboard(
    getImage = PlatformClipboard::getImage,
    getText = PlatformClipboard::getText,
    getImageAsync = PlatformClipboard::getImageAsync,
    getTextAsync = PlatformClipboard::getTextAsync,
)

/** wasm paste 桥的纯决策逻辑：回滚态不消费、图片优先、长文本卡片化、短文本/空内容回落原生。 */
internal sealed interface ComposerPasteAction {
    data class AttachImages(val images: List<ClipboardImage>) : ComposerPasteAction
    data class AttachText(val text: String) : ComposerPasteAction
    data object Fallback : ComposerPasteAction
}

internal fun resolvePasteAction(
    images: List<ClipboardImage>,
    text: String?,
    isSubmitting: Boolean,
): ComposerPasteAction = when {
    isSubmitting -> ComposerPasteAction.Fallback
    images.isNotEmpty() -> ComposerPasteAction.AttachImages(images)
    !text.isNullOrEmpty() && PromptComposer.isLargeText(text) -> ComposerPasteAction.AttachText(text)
    else -> ComposerPasteAction.Fallback
}

/**
 * 结构化待发送附件行：剪贴板图片缩略图（InkImage 直传 base64 data URI）+ 粘贴大文本卡片，
 * 右上角浮动微型删除按钮；末尾附图片门禁内联提示（挂了图片但当前模型不支持时）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArComposerStructuredAttachments(
    pendingImages: List<ImageAttachment>,
    pendingPastedTexts: List<PastedTextAttachment>,
    modelSupportsImages: Boolean,
    onRemoveImage: (String) -> Unit,
    onRemovePastedText: (String) -> Unit,
    onPreviewImage: (ImageAttachment) -> Unit,
) {
    val colors = LocalArColors.current
    // 语义描述文本须在 composable 上下文预取（semantics 非 composable lambda）
    val imageThumbDesc = stringResource(Res.string.input_pending_image_thumbnail)
    val removeImageDesc = stringResource(Res.string.input_remove_image)
    val removeTextDesc = stringResource(Res.string.input_remove_text)
    Column(modifier = Modifier.fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pendingImages.forEach { img ->
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.bgSubtle)
                        .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(8.dp)),
                ) {
                    InkImage(
                        model = img.base64DataUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { onPreviewImage(img) }
                            .semantics { contentDescription = imageThumbDesc },
                    )
                    // 右上角浮动微型删除按钮
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(colors.bgSurfaceStrong.copy(alpha = 0.94f))
                            .clickable { onRemoveImage(img.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = FeatherIcons.X,
                            contentDescription = removeImageDesc,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }

            pendingPastedTexts.forEach { item ->
                Box(
                    modifier = Modifier
                        .height(56.dp)
                        .widthIn(min = 150.dp, max = 220.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.bgSubtle)
                        .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(end = 16.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = FeatherIcons.File,
                                contentDescription = null,
                                tint = colors.amber,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = stringResource(Res.string.input_text_n, item.index),
                                color = colors.textPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = stringResource(Res.string.input_text_meta, item.lineCount, item.charCount),
                            color = colors.textMuted,
                            fontSize = 10.sp,
                            maxLines = 1,
                        )
                    }
                    // 右上角浮动微型删除按钮
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(colors.bgSurfaceStrong.copy(alpha = 0.94f))
                            .clickable { onRemovePastedText(item.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = FeatherIcons.X,
                            contentDescription = stringResource(Res.string.input_remove_text),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
            }
        }

        // 图片门禁内联提示：挂了图片但当前模型不支持（如切换模型后），发送将剔除图片
        if (pendingImages.isNotEmpty() && !modelSupportsImages) {
            Text(
                text = stringResource(Res.string.input_image_unsupported),
                color = colors.amber,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
}

/** 「模型「%s」不支持图片，图片已从发送内容中剔除」一次性提示条（可关闭）。 */
@Composable
private fun ArImageStrippedNotice(
    modelName: String,
    onDismiss: () -> Unit,
) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.amberTint)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = FeatherIcons.Image,
            contentDescription = null,
            tint = colors.amber,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = stringResource(Res.string.image_stripped_notice, modelName),
            color = colors.textPrimary,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = FeatherIcons.X,
            contentDescription = stringResource(Res.string.ar_rollback_cancel),
            tint = colors.textMuted,
            modifier = Modifier.size(12.dp).clickable(onClick = onDismiss),
        )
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
