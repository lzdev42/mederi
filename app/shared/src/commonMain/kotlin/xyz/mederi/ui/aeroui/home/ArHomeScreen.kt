package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.debounce
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Layers
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Search
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_clear
import mederi.app.shared.generated.resources.ar_common_search
import mederi.app.shared.generated.resources.ar_home_empty_chat
import mederi.app.shared.generated.resources.ar_home_empty_work
import mederi.app.shared.generated.resources.ar_home_enter_session
import mederi.app.shared.generated.resources.ar_home_footer_quote
import mederi.app.shared.generated.resources.ar_home_logo_desc
import mederi.app.shared.generated.resources.ar_home_modal_eyebrow_chat
import mederi.app.shared.generated.resources.ar_home_modal_eyebrow_work
import mederi.app.shared.generated.resources.ar_home_modal_title_chat
import mederi.app.shared.generated.resources.ar_home_modal_title_work
import mederi.app.shared.generated.resources.ar_home_placeholder_chat
import mederi.app.shared.generated.resources.ar_home_placeholder_work
import mederi.app.shared.generated.resources.ar_home_recent_sessions
import mederi.app.shared.generated.resources.ar_home_search_empty
import mederi.app.shared.generated.resources.ar_home_search_no_match
import mederi.app.shared.generated.resources.ar_home_search_sessions_placeholder
import mederi.app.shared.generated.resources.ar_home_session_main_meta
import mederi.app.shared.generated.resources.ar_home_session_side_meta
import mederi.app.shared.generated.resources.ar_home_session_work_meta
import mederi.app.shared.generated.resources.ar_home_project_sessions_count
import mederi.app.shared.generated.resources.ar_home_all_sessions_by_project
import mederi.app.shared.generated.resources.ar_home_subtitle_chat
import mederi.app.shared.generated.resources.ar_home_subtitle_work
import mederi.app.shared.generated.resources.ar_home_title_chat
import mederi.app.shared.generated.resources.ar_home_title_work
import mederi.app.shared.generated.resources.ar_home_view_all_count
import mederi.app.shared.generated.resources.ar_home_view_all_desc
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArReasoningOptionKeys
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import xyz.mederi.ui.aeroui.workspace.ArComposerClipboard
import xyz.mederi.ui.aeroui.workspace.DefaultArComposerClipboard
import xyz.mederi.util.ClipboardImage

/**
 * Aero UI 默认首页（助理模式 vs 工作模式）
 *
 * 遵循交互设计规范：
 * 1. 首页两种情况：软件刚启动（无对话态）/ 新建会话（切回首页等待输入首条消息）；
 * 2. 居中核心对话框：
 *    - 助理模式：精简模式（隐藏目录、分支、沙盒、审批标签）；
 *    - 工作模式：全功能模式（支持直接在首页切换目录/工作区、切换 Git 分支、切换沙盒及计划审批）；
 * 3. 对话框下方常驻展示「最近会话」列表（工作模式跨项目展示「[项目名] · 相对时间」），
 *    并支持点击「全部」弹窗浏览/搜索全部历史会话（工作模式按项目分组、组可展开）；
 * 4. 在首页时不展示左侧面板，点击任意会话或输入发送进入具体会话后，才展示左侧面板。
 */
@Composable
fun ArHomeScreen(
    appMode: ArAppMode,
    workspaces: List<ArWorkspaceItem>,
    currentWorkspace: ArWorkspaceItem,
    assistantSessions: List<ArSessionItem>,
    /** 工作模式「最近会话」（跨项目，按更新时间倒序前 3 条，数据层已派生；条目携带 projectName） */
    recentSessions: List<ArSessionItem>,
    /** 工作模式「全部会话」弹窗数据源（跨项目全量，按更新时间倒序，条目携带 projectName） */
    allWorkSessions: List<ArSessionItem>,
    currentBranch: String,
    currentSandbox: String,
    currentPlanApproval: String,
    currentModel: String,
    currentReasoning: String,
    onSubmitPrompt: (String) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onWorkspaceChipClick: () -> Unit,
    onSelectBranch: (String) -> Unit,
    onSelectSandbox: (String) -> Unit,
    onSelectApproval: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectReasoning: (String) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    draftText: String? = null,
    onDraftChange: ((String) -> Unit)? = null,
    /** 首页草稿冲刷落库：350ms 防抖 / 离开屏幕 dispose 时发当前输入（Reducer 条件写 homeDraft，MVI 唯一真理源）。 */
    onPersistHomeDraft: (String) -> Unit = {},
    models: List<ModelOption> = emptyList(),
    providerNames: Map<String, String> = emptyMap(),
    reasoningOptions: List<String> = ArReasoningOptionKeys,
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
    reducedMotion: Boolean = false,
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
) {
    val colors = LocalArColors.current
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
    val isChat = appMode == ArAppMode.CHAT

    // 当前模式对应的会话全集与最近列表
    // 助理域仍为单工作区 Fake；工作域为跨项目全量（数据层已排序，不在此重排）
    val activeSessions = if (isChat) assistantSessions else allWorkSessions
    val recentList = if (isChat) assistantSessions.take(3) else recentSessions
    var isAllSessionsModalOpen by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(containerColor)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            item {
                Spacer(modifier = Modifier.height(36.dp))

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
                        onSelectBranch = onSelectBranch,
                        onSelectSandbox = onSelectSandbox,
                        onSelectApproval = onSelectApproval,
                        onSelectModel = onSelectModel,
                        onSelectReasoning = onSelectReasoning,
                        isAssistantMode = isChat,
                        placeholder = stringResource(if (isChat) Res.string.ar_home_placeholder_chat else Res.string.ar_home_placeholder_work),
                        inputMinHeight = 68.dp,
                        modifier = Modifier.fillMaxWidth(),
                        models = models,
                        providerNames = providerNames,
                        reasoningOptions = reasoningOptions,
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
                        reducedMotion = reducedMotion,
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

                    Spacer(modifier = Modifier.height(36.dp))

                    // 4. 下方最近会话列表（含「全部」按钮）
                    ArRecentSessionsSection(
                        sessions = recentList,
                        totalSessionCount = activeSessions.size,
                        isAssistant = isChat,
                        onSelectSession = onSelectSession,
                        onViewAllClick = { isAllSessionsModalOpen = true }
                    )

                    Spacer(modifier = Modifier.height(44.dp))

                    // 5. 底部注脚
                    Text(
                        text = stringResource(Res.string.ar_home_footer_quote),
                        fontSize = 11.sp,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }

        // 6. 「全部会话」全量浏览/搜索模态窗
        ArAllSessionsModal(
            isOpen = isAllSessionsModalOpen,
            title = stringResource(if (isChat) Res.string.ar_home_modal_title_chat else Res.string.ar_home_modal_title_work),
            sessions = activeSessions,
            isAssistant = isChat,
            onSelectSession = onSelectSession,
            onClose = { isAllSessionsModalOpen = false }
        )
    }
}

/**
 * 首页下方最近会话区域
 */
@Composable
private fun ArRecentSessionsSection(
    sessions: List<ArSessionItem>,
    totalSessionCount: Int,
    isAssistant: Boolean,
    onSelectSession: (ArSessionItem) -> Unit,
    onViewAllClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(Res.string.ar_home_recent_sessions),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted,
                letterSpacing = 0.6.sp
            )

            if (totalSessionCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onViewAllClick)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(Res.string.ar_home_view_all_count, totalSessionCount),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.accentStrong
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Icon(
                        imageVector = FeatherIcons.ChevronRight,
                        contentDescription = stringResource(Res.string.ar_home_view_all_desc),
                        tint = colors.accentStrong,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (sessions.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sessions.forEach { session ->
                    ArRecentSessionCard(
                        session = session,
                        isAssistant = isAssistant,
                        onClick = { onSelectSession(session) }
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(if (isAssistant) Res.string.ar_home_empty_chat else Res.string.ar_home_empty_work),
                    fontSize = 11.5.sp,
                    color = colors.textMuted
                )
            }
        }
    }
}

/**
 * 首页最近会话卡片
 */
@Composable
private fun ArRecentSessionCard(
    session: ArSessionItem,
    isAssistant: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = false,
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        selectedBg = colors.bgSurfaceStrong,
        hoverBg = colors.bgSurface,
        unselectedBg = colors.bgSurfaceStrong,
        selectedBorderColor = colors.borderStrong,
        unselectedBorderColor = colors.borderSubtle,
        borderWidth = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                if (isAssistant) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (session.type == ArSessionType.ASSISTANT_MAIN) colors.accentTint else colors.bgSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = FeatherIcons.MessageSquare,
                            contentDescription = null,
                            tint = if (session.type == ArSessionType.ASSISTANT_MAIN) colors.accentStrong else colors.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (session.isRunning) colors.dotWorking else colors.dotIdle)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = arSessionDisplayTitle(session.title),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isAssistant) {
                            if (session.type == ArSessionType.ASSISTANT_MAIN) {
                                stringResource(Res.string.ar_home_session_main_meta, session.updatedAt)
                            } else {
                                stringResource(Res.string.ar_home_session_side_meta, session.updatedAt)
                            }
                        } else {
                            // 跨项目展示「[项目名] · 相对时间」；projectName 为 null 时诚实显示 "-"
                            stringResource(Res.string.ar_home_session_work_meta, session.projectName ?: "-", session.updatedAt)
                        },
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (session.hasUnread || session.isRunning) {
                    Box(
                        modifier = Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(colors.activeDot)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }

                Icon(
                    imageVector = FeatherIcons.ChevronRight,
                    contentDescription = stringResource(Res.string.ar_home_enter_session),
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * 浏览/检索全部历史会话模态弹窗
 *
 * 工作模式：按项目分组（组头行可点击展开/收起，默认全部收起），组间按组内最新会话时间倒序；
 * 助理模式：保持平铺列表。搜索命中会话标题或项目名，搜索态自动展开所有匹配组。
 */
@Composable
private fun ArAllSessionsModal(
    isOpen: Boolean,
    title: String,
    sessions: List<ArSessionItem>,
    isAssistant: Boolean,
    onSelectSession: (ArSessionItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!isOpen) return
    val colors = LocalArColors.current
    var searchQuery by remember { mutableStateOf("") }
    // 已展开的项目名集合（默认全部收起，用户主动展开；数据变化时重开弹窗场景少，重置可接受）
    var expandedProjects by remember { mutableStateOf(setOf<String>()) }

    // 搜索：标题或项目名命中（按项目名搜索可找到该项目会话）
    val filteredSessions = remember(sessions, searchQuery) {
        if (searchQuery.isBlank()) sessions
        else sessions.filter {
            it.title.contains(searchQuery.trim(), ignoreCase = true) ||
                (it.projectName?.contains(searchQuery.trim(), ignoreCase = true) ?: false)
        }
    }

    // 工作模式按项目分组（projectName 为 null 诚实显示 "-"），组间按组内最新会话时间倒序
    // （输入已按 updatedAtMillis 倒序，组内第一条即最新）；助理域保持平铺不分组
    val projectGroups = remember(filteredSessions) {
        if (isAssistant) emptyList()
        else {
            filteredSessions
                .groupBy { it.projectName ?: "-" }
                .toList()
                .sortedByDescending { (projectName, groupSessions) -> groupSessions.firstOrNull()?.updatedAtMillis ?: 0L }
        }
    }
    val isSearching = searchQuery.isNotBlank()

    // 搜索态忽略收起态：有匹配的组直接展开显示
    val modalEntries = remember(projectGroups, expandedProjects, isSearching) {
        buildList {
            projectGroups.forEach { (projectName, groupSessions) ->
                val expanded = isSearching || projectName in expandedProjects
                add(ArModalProjectHeaderEntry(projectName, groupSessions.size, expanded))
                if (expanded) groupSessions.forEach { add(ArModalSessionEntry(it)) }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.72f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(ArDimens.RadiusModal))
                .background(colors.bgSurfaceStrong)
                .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(ArDimens.RadiusModal))
                .clickable(enabled = false) {}
                .padding(20.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 顶栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(if (isAssistant) Res.string.ar_home_modal_eyebrow_chat else Res.string.ar_home_modal_eyebrow_work),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        size = 28.dp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )

                if (!isAssistant) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(Res.string.ar_home_all_sessions_by_project),
                        fontSize = 11.sp,
                        color = colors.textMuted
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 搜索框
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.bgSurface)
                        .border(1.dp, colors.borderSubtle, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = FeatherIcons.Search,
                        contentDescription = stringResource(Res.string.ar_common_search),
                        tint = colors.textMuted,
                        modifier = Modifier.size(14.dp)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.ar_home_search_sessions_placeholder),
                                fontSize = 12.5.sp,
                                color = colors.textMuted
                            )
                        }

                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.accentStrong),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ar-all-sessions-search")
                        )
                    }

                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = FeatherIcons.X,
                            contentDescription = stringResource(Res.string.ar_common_clear),
                            tint = colors.textMuted,
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .clickable { searchQuery = "" }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 会话列表
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isAssistant) {
                        // 助理域：保持平铺列表
                        items(filteredSessions, key = { it.id }) { item ->
                            ArRecentSessionCard(
                                session = item,
                                isAssistant = isAssistant,
                                onClick = {
                                    onSelectSession(item)
                                    onClose()
                                }
                            )
                        }
                    } else {
                        // 工作域：项目头行 + 展开后的该项目会话
                        items(modalEntries, key = { it.key }) { entry ->
                            when (entry) {
                                is ArModalProjectHeaderEntry -> ArProjectGroupHeader(
                                    projectName = entry.projectName,
                                    sessionCount = entry.sessionCount,
                                    expanded = entry.expanded,
                                    onToggle = {
                                        expandedProjects = if (entry.expanded) {
                                            expandedProjects - entry.projectName
                                        } else {
                                            expandedProjects + entry.projectName
                                        }
                                    }
                                )
                                is ArModalSessionEntry -> ArRecentSessionCard(
                                    session = entry.session,
                                    isAssistant = isAssistant,
                                    onClick = {
                                        onSelectSession(entry.session)
                                        onClose()
                                    }
                                )
                            }
                        }
                    }

                    if (if (isAssistant) filteredSessions.isEmpty() else modalEntries.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(if (searchQuery.isNotBlank()) Res.string.ar_home_search_no_match else Res.string.ar_home_search_empty),
                                    fontSize = 12.sp,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 「全部会话」弹窗 LazyColumn 渲染项（项目头行 / 会话卡片） */
private sealed interface ArModalListEntry {
    val key: String
}

private data class ArModalProjectHeaderEntry(
    val projectName: String,
    val sessionCount: Int,
    val expanded: Boolean,
) : ArModalListEntry {
    override val key: String get() = "project:$projectName"
}

private data class ArModalSessionEntry(val session: ArSessionItem) : ArModalListEntry {
    override val key: String get() = "session:${session.id}"
}

/**
 * 「全部会话」弹窗项目分组头行（点击切换展开/收起，箭头随展开态旋转）
 */
@Composable
private fun ArProjectGroupHeader(
    projectName: String,
    sessionCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.bgSurface)
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = FeatherIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier
                .size(14.dp)
                .graphicsLayer { rotationZ = if (expanded) 90f else 0f }
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = projectName,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = stringResource(Res.string.ar_home_project_sessions_count, sessionCount),
            fontSize = 11.sp,
            color = colors.textMuted
        )
    }
}
