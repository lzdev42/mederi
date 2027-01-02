package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Archive
import compose.icons.feathericons.ArrowDown
import compose.icons.feathericons.ArrowUp
import compose.icons.feathericons.Check
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Plus
import compose.icons.feathericons.RotateCcw
import compose.icons.feathericons.Star
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_common_done
import mederi.app.shared.generated.resources.ar_home_project_sessions_count
import mederi.app.shared.generated.resources.ar_left_new_session
import mederi.app.shared.generated.resources.ar_left_sessions_empty
import mederi.app.shared.generated.resources.ar_session_recent_title
import mederi.app.shared.generated.resources.ar_settings_topbar_assistant
import mederi.app.shared.generated.resources.ar_settings_topbar_work
import mederi.app.shared.generated.resources.ar_workspace_collapse_left
import mederi.app.shared.generated.resources.ar_workspace_expand_left
import mederi.app.shared.generated.resources.ar_session_delete
import mederi.app.shared.generated.resources.ar_session_just_now
import mederi.app.shared.generated.resources.ar_session_main_chat
import mederi.app.shared.generated.resources.ar_session_new_side_chat
import mederi.app.shared.generated.resources.ar_session_rename
import mederi.app.shared.generated.resources.ar_side_chat_empty
import mederi.app.shared.generated.resources.ar_side_chat_section
import mederi.app.shared.generated.resources.ar_worktree_archived_title
import mederi.app.shared.generated.resources.ar_worktree_archive_session
import mederi.app.shared.generated.resources.ar_worktree_pin
import mederi.app.shared.generated.resources.ar_worktree_restore_session
import mederi.app.shared.generated.resources.ar_worktree_unpin
import mederi.app.shared.generated.resources.sidebar_recent_conversations
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionState
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.components.ArTextField
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.components.drawRunningSweep
import xyz.mederi.ui.aeroui.components.runningSweepProgress
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 两模式共用的左栏外壳：顶部模式切换 + 新建入口 + 按模式切换的会话列表。
 *
 * - 工作模式：跨项目会话按项目分组手风琴，当前项目组默认展开、其余默认收起；
 * - 助理模式：主聊置顶 + 「旁聊」分组与旁聊行；
 * - 两模式均无搜索框；重命名/删除仅在当前行选中或悬停时显现。
 */
@Composable
fun ArLeftSessionRail(
    listMode: ArAppMode,
    workspaceName: String,
    currentWorkspaceId: String,
    workSessions: List<ArSessionItem>,
    assistantSessions: List<ArSessionItem>,
    currentSession: ArSessionItem?,
    onSelectSession: (ArSessionItem) -> Unit,
    onCreateWorkSession: () -> Unit,
    onCreateSideChat: () -> Unit,
    onRenameSession: (ArSessionItem, String) -> Unit,
    onDeleteSession: (ArSessionItem) -> Unit,
    archivedSessions: List<ArSessionItem> = emptyList(),
    onTogglePin: (ArSessionItem) -> Unit = {},
    onArchive: (ArSessionItem) -> Unit = {},
    onRestoreArchived: (ArSessionItem) -> Unit = {},
    onEnsureMainChat: () -> Unit,
    onSelectListMode: (ArAppMode) -> Unit,
    onCollapse: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    footer: @Composable () -> Unit = {},
) {
    val colors = LocalArColors.current
    var renamingSessionId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    // 用户显式切换过的项目组覆盖值；未覆盖时当前项目组展开、其余收起。
    val expandedOverrides = remember { mutableStateMapOf<String, Boolean>() }

    val newButtonLabel = stringResource(
        if (listMode == ArAppMode.AGENT) Res.string.ar_left_new_session else Res.string.ar_session_new_side_chat
    )
    val mainChatTitle = stringResource(Res.string.ar_session_main_chat)
    val justNowLabel = stringResource(Res.string.ar_session_just_now)
    val recentTitle = stringResource(Res.string.sidebar_recent_conversations)
    val workTag = stringResource(Res.string.ar_settings_topbar_work)
    val assistantTag = stringResource(Res.string.ar_settings_topbar_assistant)
    // 「最近会话」取工作 + 助理两类真实会话按更新时间倒序的前 5 条；空列表不渲染整块
    val recentSessions = (workSessions + assistantSessions)
        .sortedByDescending { it.updatedAtMillis }
        .take(5)
    var recentExpanded by remember { mutableStateOf(true) }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(ArDimens.ProjectPaneWidth)
            .background(colors.bgPanel),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ArLeftModeTabs(
                        selectedMode = listMode,
                        onModeSelect = onSelectListMode,
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .testTag("ar-left-mode-segment"),
                    )
                }
                if (onCollapse != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onCollapse)
                            .testTag("ar-left-collapse"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = FeatherIcons.ChevronLeft,
                            contentDescription = stringResource(Res.string.ar_workspace_collapse_left),
                            tint = LocalArColors.current.textSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(ArDimens.RadiusMd))
                    .background(colors.bgSubtle)
                    .clickable(
                        onClick = {
                            if (listMode == ArAppMode.AGENT) onCreateWorkSession() else onCreateSideChat()
                        },
                    )
                    .testTag("ar-left-new-session")
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = FeatherIcons.Plus,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = newButtonLabel,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentStrong,
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("ar-left-session-list"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            ) {
                if (recentSessions.isNotEmpty()) {
                    item(key = "ar-left-recent-header") {
                        ArLeftProjectHeader(
                            projectId = "recent",
                            groupName = recentTitle,
                            sessionCount = recentSessions.size,
                            isCurrent = true,
                            isExpanded = recentExpanded,
                            onToggle = { recentExpanded = !recentExpanded },
                            testTag = "ar-left-recent-header",
                        )
                    }
                    if (recentExpanded) {
                        recentSessions.forEach { session ->
                            item(key = "recent-${session.id}") {
                                val tag = when (session.type) {
                                    ArSessionType.WORK -> workTag
                                    ArSessionType.ASSISTANT_MAIN, ArSessionType.ASSISTANT_SIDE -> assistantTag
                                }
                                ArLeftSessionRow(
                                    session = session,
                                    displayTitle = stringResource(Res.string.ar_session_recent_title, tag, arSessionDisplayTitle(session.title)),
                                    isSelected = session.id == currentSession?.id,
                                    isRenaming = renamingSessionId == session.id,
                                    renameDraft = renameDraft,
                                    onRenameDraftChange = { renameDraft = it },
                                    onStartRename = {
                                        renamingSessionId = session.id
                                        renameDraft = session.title
                                    },
                                    onConfirmRename = {
                                        if (renameDraft.isNotBlank()) onRenameSession(session, renameDraft.trim())
                                        renamingSessionId = null
                                    },
                                    onCancelRename = { renamingSessionId = null },
                                    onDelete = { onDeleteSession(session) },
                                    onClick = { onSelectSession(session) },
                                    onTogglePin = if (session.type == ArSessionType.WORK) {
                                        { onTogglePin(session) }
                                    } else null,
                                    onArchive = if (session.type == ArSessionType.WORK) {
                                        { onArchive(session) }
                                    } else null,
                                    modifier = Modifier.testTag("ar-left-recent-row-${session.id}"),
                                )
                            }
                        }
                    }
                }
                if (listMode == ArAppMode.AGENT) {
                    workAccordion(
                        workSessions = workSessions,
                        workspaceName = workspaceName,
                        currentWorkspaceId = currentWorkspaceId,
                        currentSession = currentSession,
                        expandedOverrides = expandedOverrides,
                        renamingSessionId = renamingSessionId,
                        renameDraft = renameDraft,
                        onStartRename = { session ->
                            renamingSessionId = session.id
                            renameDraft = session.title
                        },
                        onRenameDraftChange = { renameDraft = it },
                        onConfirmRename = { session ->
                            if (renameDraft.isNotBlank()) onRenameSession(session, renameDraft.trim())
                            renamingSessionId = null
                        },
                        onCancelRename = { renamingSessionId = null },
                        onDeleteSession = onDeleteSession,
                        onSelectSession = onSelectSession,
                        onTogglePin = onTogglePin,
                        onArchive = onArchive,
                    )
                } else {
                    assistantList(
                        assistantSessions = assistantSessions,
                        mainChatTitle = mainChatTitle,
                        justNowLabel = justNowLabel,
                        currentSession = currentSession,
                        renamingSessionId = renamingSessionId,
                        renameDraft = renameDraft,
                        onStartRename = { session ->
                            renamingSessionId = session.id
                            renameDraft = session.title
                        },
                        onRenameDraftChange = { renameDraft = it },
                        onConfirmRename = { session ->
                            if (renameDraft.isNotBlank()) onRenameSession(session, renameDraft.trim())
                            renamingSessionId = null
                        },
                        onCancelRename = { renamingSessionId = null },
                        onDeleteSession = onDeleteSession,
                        onSelectSession = onSelectSession,
                        onEnsureMainChat = onEnsureMainChat,
                    )
                }
                if (archivedSessions.isNotEmpty()) {
                    item(key = "ar-rail-archived") {
                        var archivedExpanded by remember { mutableStateOf(false) }
                        val colors = LocalArColors.current
                        val archivedTitle = stringResource(Res.string.ar_worktree_archived_title)
                        val restoreLabel = stringResource(Res.string.ar_worktree_restore_session)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ar-rail-archived"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(36.dp)
                                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                    .clickable { archivedExpanded = !archivedExpanded }
                                    .testTag("ar-rail-archived-toggle")
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = FeatherIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .graphicsLayer { rotationZ = if (archivedExpanded) 90f else 0f },
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = archivedTitle,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = archivedSessions.size.toString(),
                                    fontSize = 11.sp,
                                    color = colors.textMuted,
                                    modifier = Modifier.testTag("ar-rail-archived-count"),
                                )
                            }
                            if (archivedExpanded) {
                                archivedSessions.forEach { session ->
                                    // 已归档会话：点行可打开回看（VM SelectSession 兜底归档列表），右侧按钮恢复
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(34.dp)
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = arSessionDisplayTitle(session.title),
                                            fontSize = 12.5.sp,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                                .clickable { onSelectSession(session) }
                                                .testTag("ar-rail-archived-row-${session.id}"),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { onRestoreArchived(session) }
                                                .testTag("ar-rail-restore-${session.id}"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = FeatherIcons.RotateCcw,
                                                contentDescription = restoreLabel,
                                                tint = colors.textMuted,
                                                modifier = Modifier.size(13.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            footer()
        }
    }
}

/** 左栏收起时贴在窗口左边沿的展开标签（工作台与首页共用）。 */
@Composable
fun ArLeftPaneExpandTab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalArColors.current
    Box(
        modifier = modifier
            .size(width = 20.dp, height = 32.dp)
            .clip(RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
            .background(colors.bgSurfaceStrong)
            .border(1.dp, colors.panelHairline, RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
            .clickable(onClick = onClick)
            .testTag("ar-left-expand-tab"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = FeatherIcons.ChevronRight,
            contentDescription = stringResource(Res.string.ar_workspace_expand_left),
            tint = colors.accentStrong,
            modifier = Modifier.size(13.dp),
        )
    }
}

private fun LazyListScope.workAccordion(
    workSessions: List<ArSessionItem>,
    workspaceName: String,
    currentWorkspaceId: String,
    currentSession: ArSessionItem?,
    expandedOverrides: MutableMap<String, Boolean>,
    renamingSessionId: String?,
    renameDraft: String,
    onStartRename: (ArSessionItem) -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onConfirmRename: (ArSessionItem) -> Unit,
    onCancelRename: () -> Unit,
    onDeleteSession: (ArSessionItem) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onTogglePin: (ArSessionItem) -> Unit,
    onArchive: (ArSessionItem) -> Unit,
) {
    val groups = workSessions
        .groupBy { it.projectId }
        .toList()
        .sortedByDescending { it.second.firstOrNull()?.updatedAtMillis ?: 0L }

    groups.forEach { (projectId, sessionsInGroup) ->
        val isCurrent = projectId == currentWorkspaceId
        val isExpanded = expandedOverrides[projectId] ?: isCurrent
        val groupName = sessionsInGroup.firstOrNull()?.projectName
            ?: if (isCurrent) workspaceName else "-"

        item(key = "hdr-$projectId") {
            ArLeftProjectHeader(
                projectId = projectId,
                groupName = groupName,
                sessionCount = sessionsInGroup.size,
                isCurrent = isCurrent,
                isExpanded = isExpanded,
                onToggle = { expandedOverrides[projectId] = !isExpanded },
                testTag = "ar-left-project-header-$projectId",
            )
        }
        if (isExpanded) {
            sessionsInGroup.forEach { session ->
                item(key = session.id) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .padding(start = 12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(LocalArColors.current.borderSubtle),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ArLeftSessionRow(
                            session = session,
                            isSelected = session.id == currentSession?.id,
                            isRenaming = renamingSessionId == session.id,
                            renameDraft = renameDraft,
                            onRenameDraftChange = onRenameDraftChange,
                            onStartRename = { onStartRename(session) },
                            onConfirmRename = { onConfirmRename(session) },
                            onCancelRename = onCancelRename,
                            onDelete = { onDeleteSession(session) },
                            onClick = { onSelectSession(session) },
                            onTogglePin = { onTogglePin(session) },
                            onArchive = { onArchive(session) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
    if (groups.isEmpty()) {
        item(key = "work-empty") {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.ar_left_sessions_empty),
                    fontSize = 11.sp,
                    color = LocalArColors.current.textMuted,
                )
            }
        }
    }
}

@Composable
private fun ArLeftProjectHeader(
    projectId: String,
    groupName: String,
    sessionCount: Int,
    isCurrent: Boolean,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    testTag: String = "ar-left-project-header-$projectId",
) {
    val colors = LocalArColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .background(if (hovered) colors.bgHover else Color.Transparent)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onToggle)
            .testTag(testTag)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = FeatherIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier
                .size(14.dp)
                .graphicsLayer { rotationZ = if (isExpanded) 90f else 0f },
        )
        Icon(
            imageVector = FeatherIcons.Folder,
            contentDescription = null,
            tint = if (isCurrent) colors.accent else colors.textMuted,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = groupName,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isCurrent) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(Res.string.ar_home_project_sessions_count, sessionCount),
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            color = if (isCurrent) colors.accentStrong else colors.textMuted,
        )
    }
}

private fun LazyListScope.assistantList(
    assistantSessions: List<ArSessionItem>,
    mainChatTitle: String,
    justNowLabel: String,
    currentSession: ArSessionItem?,
    renamingSessionId: String?,
    renameDraft: String,
    onStartRename: (ArSessionItem) -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onConfirmRename: (ArSessionItem) -> Unit,
    onCancelRename: () -> Unit,
    onDeleteSession: (ArSessionItem) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onEnsureMainChat: () -> Unit,
) {
    val mainChat = assistantSessions.firstOrNull { it.type == ArSessionType.ASSISTANT_MAIN }
        ?: assistantSessions.firstOrNull()
    val isPlaceholderMain = mainChat == null
    val mainChatItem = mainChat ?: ArSessionItem(
        id = "main_chat",
        projectId = "",
        title = mainChatTitle,
        updatedAt = justNowLabel,
        type = ArSessionType.ASSISTANT_MAIN,
    )
    val isMainSelected = if (isPlaceholderMain) {
        currentSession == null
    } else {
        currentSession?.id == mainChatItem.id
    }

    item(key = "main-chat") {
        val colors = LocalArColors.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(ArDimens.RadiusMd))
                .background(if (isMainSelected) colors.accentTint else colors.bgSubtle)
                .border(
                    1.dp,
                    if (isMainSelected) colors.accent.copy(alpha = 0.32f) else colors.borderSubtle,
                    RoundedCornerShape(ArDimens.RadiusMd),
                )
                .clickable {
                    if (isPlaceholderMain) onEnsureMainChat() else onSelectSession(mainChatItem)
                }
                .testTag("ar-left-main-chat")
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = FeatherIcons.Star,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = arSessionDisplayTitle(mainChatItem.title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.accentTint)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = mainChatTitle,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accentStrong,
                )
            }
        }
    }

    item(key = "side-chat-section") {
        val colors = LocalArColors.current
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.ar_side_chat_section),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted,
                letterSpacing = 0.8.sp,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(colors.borderSubtle),
            )
        }
    }

    val sideChats = assistantSessions
        .filter { it.id != mainChatItem.id && it.type != ArSessionType.ASSISTANT_MAIN }
    sideChats.forEach { session ->
        item(key = session.id) {
            ArLeftSessionRow(
                session = session,
                isSelected = session.id == currentSession?.id,
                isRenaming = renamingSessionId == session.id,
                renameDraft = renameDraft,
                onRenameDraftChange = onRenameDraftChange,
                onStartRename = { onStartRename(session) },
                onConfirmRename = { onConfirmRename(session) },
                onCancelRename = onCancelRename,
                onDelete = { onDeleteSession(session) },
                onClick = { onSelectSession(session) },
            )
        }
    }
    if (sideChats.isEmpty()) {
        item(key = "side-chat-empty") {
            val colors = LocalArColors.current
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.ar_side_chat_empty),
                    fontSize = 11.sp,
                    color = colors.textMuted,
                )
            }
        }
    }
}

/** 工作会话与助理旁聊共用的会话行：标题、相对时间、状态点、悬停/选中操作与就地重命名。 */
@Composable
private fun ArLeftSessionRow(
    session: ArSessionItem,
    displayTitle: String = session.title,
    isSelected: Boolean,
    isRenaming: Boolean,
    renameDraft: String,
    onRenameDraftChange: (String) -> Unit,
    onStartRename: () -> Unit,
    onConfirmRename: () -> Unit,
    onCancelRename: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    onTogglePin: (() -> Unit)? = null,
    onArchive: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val showActions = isSelected || hovered

    // 行底色（状态色的淡底，14% 不透明度）——按会话状态与「用户是否已点开」决定：
    // - 进行中 / 待决定：淡色渐变带缓慢流动（扫光）；
    // - 报错（未点开，hasUnread 为真）/ 未读：整行统一淡色底，静止不动；
    // - 选中行（已点开）或空闲：无底色、无扫光。
    val stateTint: Color? = if (isSelected) null else when (session.sessionState) {
        ArSessionState.Working -> colors.dotWorking
        ArSessionState.WaitingUser -> colors.dotReview
        ArSessionState.Error -> colors.dotError.takeIf { session.hasUnread }
        ArSessionState.Unread -> colors.blue
        ArSessionState.Idle -> null
    }
    val sweepColor: Color? = when (session.sessionState) {
        ArSessionState.Working, ArSessionState.WaitingUser -> stateTint
        else -> null
    }
    val sweepProgress: State<Float>? = runningSweepProgress(enabled = sweepColor != null)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .background(
                when {
                    isSelected || isRenaming -> colors.bgHover
                    hovered -> colors.bgHover
                    else -> Color.Transparent
                },
            )
            .drawBehind {
                val tint = stateTint ?: return@drawBehind
                val progress = sweepProgress?.value
                if (progress == null || sweepColor == null) {
                    // 静止态（报错 / 未读）：整行统一的同色淡底
                    drawRect(color = tint.copy(alpha = 0.14f), size = size)
                    return@drawBehind
                }
                // 流动态（进行中 / 待决定）：同色渐变带缓慢来回
                drawRunningSweep(progress, sweepColor)
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { if (!isRenaming) onClick() },
            )
            .then(if (isSelected) Modifier.testTag("ar-left-session-row-${session.id}") else Modifier)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelected) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(colors.accent),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        if (isRenaming) {
            ArTextField(
                value = renameDraft,
                onValueChange = onRenameDraftChange,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onConfirmRename),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FeatherIcons.Check,
                    contentDescription = stringResource(Res.string.ar_common_done),
                    tint = colors.accentStrong,
                    modifier = Modifier.size(14.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onCancelRename),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = FeatherIcons.X,
                    contentDescription = stringResource(Res.string.ar_common_cancel),
                    tint = colors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        } else {
            if (session.pinned) {
                Icon(
                    imageVector = FeatherIcons.ArrowUp,
                    contentDescription = stringResource(Res.string.ar_worktree_pin),
                    tint = colors.accentStrong,
                    modifier = Modifier
                        .size(12.dp)
                        .testTag("ar-rail-pinned-${session.id}"),
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = arSessionDisplayTitle(displayTitle),
                fontSize = 12.5.sp,
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                color = if (isSelected) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val dotColor = when (session.sessionState) {
                ArSessionState.WaitingUser -> colors.dotReview
                ArSessionState.Error -> colors.dotError
                ArSessionState.Working -> colors.dotWorking
                ArSessionState.Unread -> colors.blue
                ArSessionState.Idle -> null
            }
            if (dotColor != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = session.updatedAt,
                fontSize = 10.5.sp,
                color = colors.textMuted,
                maxLines = 1,
            )
            if (showActions) {
                Spacer(modifier = Modifier.width(6.dp))
                if (onTogglePin != null) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onTogglePin)
                            .testTag("ar-rail-pin-${session.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (session.pinned) FeatherIcons.ArrowDown else FeatherIcons.ArrowUp,
                            contentDescription = stringResource(
                                if (session.pinned) Res.string.ar_worktree_unpin else Res.string.ar_worktree_pin,
                            ),
                            tint = colors.textMuted,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                if (onArchive != null) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onArchive)
                            .testTag("ar-rail-archive-${session.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = FeatherIcons.Archive,
                            contentDescription = stringResource(Res.string.ar_worktree_archive_session),
                            tint = colors.textMuted,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onStartRename),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = FeatherIcons.Edit2,
                        contentDescription = stringResource(Res.string.ar_session_rename),
                        tint = colors.textMuted,
                        modifier = Modifier.size(13.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onDelete)
                        .testTag("ar-rail-delete-${session.id}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = FeatherIcons.Trash2,
                        contentDescription = stringResource(Res.string.ar_session_delete),
                        tint = colors.textMuted,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}
