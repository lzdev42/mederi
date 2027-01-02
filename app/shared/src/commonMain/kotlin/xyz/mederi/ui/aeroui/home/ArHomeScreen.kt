package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Layers
import kotlinx.coroutines.flow.debounce
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_home_logo_desc
import mederi.app.shared.generated.resources.ar_home_placeholder_chat
import mederi.app.shared.generated.resources.ar_home_placeholder_work
import mederi.app.shared.generated.resources.ar_home_subtitle_chat
import mederi.app.shared.generated.resources.ar_home_subtitle_work
import mederi.app.shared.generated.resources.ar_home_title_chat
import mederi.app.shared.generated.resources.ar_home_title_work
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArSessionArchiveConfirmModal
import xyz.mederi.ui.aeroui.components.ArSessionDeleteConfirmModal
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArAccordionScrim
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import xyz.mederi.ui.aeroui.workspace.ArComposerClipboard
import xyz.mederi.ui.aeroui.workspace.ArShellAccordionGap
import xyz.mederi.ui.aeroui.workspace.ArShellLayout
import xyz.mederi.ui.aeroui.workspace.DefaultArComposerClipboard
import xyz.mederi.ui.aeroui.workspace.computeArShellGeometry
import xyz.mederi.util.ClipboardImage

/**
 * Aero UI 默认首页（助理模式 vs 工作模式）
 *
 * 遵循交互设计规范：
 * 1. 首页两种情况：软件刚启动（无对话态）/ 新建会话（切回首页等待输入首条消息）；
 * 2. 主区居中展示 logo、标题与核心输入框：
 *    - 助理模式：精简模式（隐藏目录、分支、沙盒、审批标签）；
 *    - 工作模式：全功能模式（支持直接在首页切换目录/工作区、切换 Git 分支、切换沙盒及计划审批）；
 * 3. 历史会话入口为左侧与工作台同款的左栏手风琴（覆盖浮层，左侧留白 ≥ 左栏宽 360 + 10 时显示；
 *    手动收起后不出，除非留白够时点边沿展开标签恢复）；主区内容在内容容器内水平居中，
 *    宽取 min(780, 内容容器宽)；主区无最近会话列表、无全部会话弹窗、无搜索框；
 * 4. 发送首条消息或点选左栏会话后进入具体会话工作台。
 */
@Composable
fun ArHomeScreen(
    listMode: ArAppMode,
    workspaces: List<ArWorkspaceItem>,
    currentWorkspace: ArWorkspaceItem,
    assistantSessions: List<ArSessionItem>,
    /** 工作模式左栏手风琴数据源（跨项目全量，按更新时间倒序，条目携带 projectName） */
    allWorkSessions: List<ArSessionItem>,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    onSubmitPrompt: (String) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onWorkspaceChipClick: () -> Unit,
    onBranchChipClick: () -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
    onConfirmModelReasoning: (modelId: String, reasoning: String?) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    draftText: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    /** 首页草稿冲刷落库：350ms 防抖 / 离开屏幕 dispose 时发当前输入（Reducer 条件写 homeDraft，MVI 唯一真理源）。 */
    onPersistHomeDraft: (String) -> Unit = {},
    models: List<ModelOption> = emptyList(),
    providerNames: Map<String, String> = emptyMap(),
    reasoningMenus: Map<String, List<String>> = emptyMap(),
    apiKeys: List<ApiKeyOption> = emptyList(),
    currentApiKeyId: String? = null,
    currentApiKeyLabel: String = currentWorkspace.apiKey,
    onSelectApiKey: (String?) -> Unit = {},
    attachments: List<FileAttachment> = emptyList(),
    availableFiles: List<String> = emptyList(),
    skills: List<ArSkillItem> = emptyList(),
    onAddAttachment: (FileAttachment) -> Unit = {},
    onRemoveAttachment: (Int) -> Unit = {},
    /** /skill 插入（name, baseText）：baseText 携带当前本地输入全文（已剥 /skill 前缀），防本地未持久化文本被丢弃 */
    onInsertSkill: (String, String) -> Unit = { _, _ -> },
    // ── 真实剪贴板粘贴 / 结构化附件（图片 + 粘贴大文本）──
    pendingImages: List<ImageAttachment> = emptyList(),
    pendingPastedTexts: List<PastedTextAttachment> = emptyList(),
    /** 当前模型图片输入能力（唯一派生真理源）；false 时隐藏图片按钮 + 门禁提示。 */
    modelSupportsImages: Boolean = true,
    /** 「模型不支持图片已剔除」一次性提示（非 null 时展示提示条）。 */
    imageStrippedNotice: String? = null,
    onAttachImage: (ClipboardImage) -> Unit = {},
    onRemoveImage: (String) -> Unit = {},
    onAttachPastedText: (String) -> Unit = {},
    onRemovePastedText: (String) -> Unit = {},
    onDismissImageStrippedNotice: () -> Unit = {},
    /** 可注入剪贴板读取器（默认真实系统剪贴板；测试注入固定值） */
    clipboard: ArComposerClipboard = DefaultArComposerClipboard,
    currentSession: ArSessionItem? = null,
    onCreateWorkSession: () -> Unit = {},
    onCreateSideChat: () -> Unit = {},
    onRenameSession: (ArSessionItem, String) -> Unit = { _, _ -> },
    onDeleteSession: (ArSessionItem) -> Unit = {},
    onEnsureMainChat: () -> Unit = {},
    onSwitchMode: (ArAppMode) -> Unit = {},
    isLeftPaneVisible: Boolean = true,
    onToggleLeftPane: () -> Unit = {},
    railFooter: @Composable () -> Unit = {},
    archivedSessions: List<ArSessionItem> = emptyList(),
    onTogglePinSession: (ArSessionItem) -> Unit = {},
    onArchiveSession: (ArSessionItem) -> Unit = {},
    onRestoreArchivedSession: (ArSessionItem) -> Unit = {},
) {
    val colors = LocalArColors.current
    // 删除会话确认弹窗：待确认会话（null = 弹窗关闭）。瞬态交互留 Composable 局部态，不进 MVI。
    var pendingDeleteSession by remember { mutableStateOf<ArSessionItem?>(null) }
    // 归档会话确认弹窗：待确认会话（null = 弹窗关闭）；恢复归档不确认，直接回调宿主。
    var pendingArchiveSession by remember { mutableStateOf<ArSessionItem?>(null) }
    // ST1R 草稿本地化：首页输入为 UI 本地态（首组合以 MVI 草稿 homeDraft 为初始种子）；
    // 每次击键不再走 onDraftChange/MVI（零状态发射），MVI 草稿仅作初始种子与 /skill 插入的回流源。
    var localInputText by remember { mutableStateOf(draftText.orEmpty()) }
    var lastCommitted by remember { mutableStateOf(draftText.orEmpty()) }
    val latestInputRef = remember { arrayOf(draftText.orEmpty()) }
    val lastCommittedRef = remember { arrayOf(draftText.orEmpty()) }
    val activeInputText: String = localInputText
    val setInputText: (String) -> Unit = { text ->
        localInputText = text
        latestInputRef[0] = text
    }
    // /skill 插入经 Reducer 写 homeDraft（MVI 草稿外部变更）：回流同步到本地，输入框即时反映
    LaunchedEffect(draftText) {
        val synced = draftText.orEmpty()
        if (synced != lastCommitted) {
            localInputText = synced
            lastCommitted = synced
            latestInputRef[0] = synced
            lastCommittedRef[0] = synced
        }
    }
    // ST1：首页草稿 350ms 防抖冲刷 PersistHomeDraft（MVI homeDraft）；
    // dispose（进会话 / 关窗离开首页）时未提交输入立即冲刷，返回首页不再丢字。
    LaunchedEffect(Unit) {
        snapshotFlow { localInputText }
            .debounce(350L)
            .collect { text ->
                if (text != lastCommittedRef[0]) {
                    lastCommittedRef[0] = text
                    lastCommitted = text
                    onPersistHomeDraft(text)
                }
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (latestInputRef[0] != lastCommittedRef[0]) {
                lastCommittedRef[0] = latestInputRef[0]
                onPersistHomeDraft(latestInputRef[0])
            }
        }
    }
    val isChat = listMode == ArAppMode.CHAT

    val homeMainContent: @Composable () -> Unit = {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            item {
                Column(
                    modifier = Modifier
                        .widthIn(max = ArDimens.ContentMaxWidth)
                        .fillMaxWidth(0.92f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // 1. 顶部 Hero 标志
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(ArDimens.RadiusLg))
                            .background(colors.accentTint)
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(ArDimens.RadiusLg)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = FeatherIcons.Layers,
                            contentDescription = stringResource(Res.string.ar_home_logo_desc),
                            tint = colors.accentStrong,
                            modifier = Modifier.size(34.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // 2. 标题文案
                    Text(
                        text = stringResource(if (isChat) Res.string.ar_home_title_chat else Res.string.ar_home_title_work),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        letterSpacing = (-0.5).sp
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = stringResource(if (isChat) Res.string.ar_home_subtitle_chat else Res.string.ar_home_subtitle_work),
                        fontSize = 12.5.sp,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(28.dp))

                    // 3. 首页输入框（助理模式为精简模式，工作模式为全功能模式）
                    ArChatComposer(
                        workspace = currentWorkspace,
                        currentBranch = currentBranch,
                        currentSandbox = currentSandbox,
                        currentPlanApproval = currentPlanApproval,
                        currentModel = currentModel,
                        currentReasoning = currentReasoning,
                        value = activeInputText,
                        onValueChange = setInputText,
                        onSend = {
                            if (activeInputText.isNotBlank() || attachments.isNotEmpty() ||
                                pendingImages.isNotEmpty() || pendingPastedTexts.isNotEmpty()
                            ) {
                                onSubmitPrompt(activeInputText)
                                setInputText("")
                                lastCommitted = ""
                                lastCommittedRef[0] = ""
                            }
                        },
                        onWorkspaceChipClick = onWorkspaceChipClick,
                        onBranchChipClick = onBranchChipClick,
                        onSelectSandbox = onSelectSandbox,
                        onSelectApproval = onSelectApproval,
                        onConfirmModelReasoning = onConfirmModelReasoning,
                        isAssistantMode = isChat,
                        placeholder = stringResource(if (isChat) Res.string.ar_home_placeholder_chat else Res.string.ar_home_placeholder_work),
                        inputMinHeight = 68.dp,
                        modifier = Modifier.fillMaxWidth(),
                        models = models,
                        providerNames = providerNames,
                        reasoningMenus = reasoningMenus,
                        apiKeys = apiKeys,
                        currentApiKeyId = currentApiKeyId,
                        currentApiKeyLabel = currentApiKeyLabel,
                        onSelectApiKey = onSelectApiKey,
                        attachments = attachments,
                        availableFiles = availableFiles,
                        skills = skills,
                        onAddAttachment = onAddAttachment,
                        onRemoveAttachment = onRemoveAttachment,
                        onInsertSkill = { name ->
                            val base = activeInputText
                            val baseText = if (base.trimEnd().endsWith("/skill")) base.trimEnd().removeSuffix("/skill") else base
                            onInsertSkill(name, baseText)
                        },
                        pendingImages = pendingImages,
                        pendingPastedTexts = pendingPastedTexts,
                        modelSupportsImages = modelSupportsImages,
                        imageStrippedNotice = imageStrippedNotice,
                        onAttachImage = onAttachImage,
                        onRemoveImage = onRemoveImage,
                        onAttachPastedText = onAttachPastedText,
                        onRemovePastedText = onRemovePastedText,
                        onDismissImageStrippedNotice = onDismissImageStrippedNotice,
                        clipboard = clipboard,
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
    ) {
        val screenWidth = maxWidth
        // 左栏临时浮层（窄屏留白不足时由边沿展开标签打开；仅当前界面会话有效，不持久化）
        var leftOverlay by remember { mutableStateOf(false) }
        val homeSideMargin = computeArShellGeometry(
            windowWidth = screenWidth,
            conversationMaxWidth = ArDimens.ContentMaxWidth,
        ).sideMargin
        val leftAutoAllowed = homeSideMargin >= ArDimens.ProjectPaneWidth + ArShellAccordionGap
        val leftOverlayActive = leftOverlay && !leftAutoAllowed
        // 留白变够后清掉临时浮层状态：窗口再缩窄时左栏按自动规则隐去，不会自己弹出来
        LaunchedEffect(leftAutoAllowed) {
            if (leftOverlay && leftAutoAllowed) leftOverlay = false
        }
        val homeGeometry = computeArShellGeometry(
            windowWidth = screenWidth,
            conversationMaxWidth = ArDimens.ContentMaxWidth,
            leftManualCollapsed = !isLeftPaneVisible,
            leftOverlay = leftOverlayActive,
        )

        ArShellLayout(
            geometry = homeGeometry,
            leftAccordionWidth = ArDimens.ProjectPaneWidth,
            modifier = Modifier.fillMaxSize(),
            scrim = {
                ArAccordionScrim(onDismiss = { leftOverlay = false })
            },
            leftAccordion = {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .testTag("ar-home-left-rail"),
                ) {
                    ArLeftSessionRail(
                        listMode = listMode,
                        workspaceName = currentWorkspace.name,
                        currentWorkspaceId = currentWorkspace.id,
                        workSessions = allWorkSessions,
                        assistantSessions = assistantSessions,
                        currentSession = currentSession,
                        onSelectSession = onSelectSession,
                        onCreateWorkSession = onCreateWorkSession,
                        onCreateSideChat = onCreateSideChat,
                        onRenameSession = onRenameSession,
                        onDeleteSession = { pendingDeleteSession = it },
                        archivedSessions = archivedSessions,
                        onTogglePin = onTogglePinSession,
                        onArchive = { pendingArchiveSession = it },
                        onRestoreArchived = onRestoreArchivedSession,
                        onEnsureMainChat = onEnsureMainChat,
                        onSelectListMode = onSwitchMode,
                        onCollapse = {
                            if (leftOverlayActive) {
                                leftOverlay = false
                            } else {
                                onToggleLeftPane()
                            }
                        },
                        modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                        footer = railFooter,
                    )
                }
            },
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ar-home-content-column"),
                ) {
                    homeMainContent()
                }
            },
        )

        if (!homeGeometry.leftAccordionVisible) {
            ArLeftPaneExpandTab(
                onClick = {
                    if (leftAutoAllowed) {
                        onToggleLeftPane()
                    } else {
                        leftOverlay = true
                    }
                },
                modifier = Modifier.align(Alignment.TopStart).offset(y = 14.dp),
            )
        }

        // 会话删除二次确认：确认才回调宿主删除（左栏槽仅 360dp，弹窗必须挂全屏宿主）
        ArSessionDeleteConfirmModal(
            session = pendingDeleteSession,
            onConfirm = { onDeleteSession(it) },
            onClose = { pendingDeleteSession = null },
        )
        // 会话归档二次确认：确认才回调宿主归档（恢复归档不经确认，直接执行）
        ArSessionArchiveConfirmModal(
            session = pendingArchiveSession,
            onConfirm = { onArchiveSession(it) },
            onClose = { pendingArchiveSession = null },
        )
    }
}
