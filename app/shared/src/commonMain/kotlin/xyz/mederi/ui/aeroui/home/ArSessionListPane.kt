package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Search
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_common_clear
import mederi.app.shared.generated.resources.ar_common_done
import mederi.app.shared.generated.resources.ar_common_search
import mederi.app.shared.generated.resources.ar_session_delete
import mederi.app.shared.generated.resources.ar_session_just_now
import mederi.app.shared.generated.resources.ar_session_main_chat
import mederi.app.shared.generated.resources.ar_session_new_side_chat
import mederi.app.shared.generated.resources.ar_session_rename
import mederi.app.shared.generated.resources.ar_side_chat_empty
import mederi.app.shared.generated.resources.ar_side_chat_empty_search
import mederi.app.shared.generated.resources.ar_side_chat_section
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 助理模式左侧会话侧边栏（主聊 + 旁聊 + 快速搜索过滤）
 *
 * 遵循设计规范与用户反馈：
 * - 顶部全宽搜索框（左侧搜索图标，无右侧「...」更多按钮）；
 * - 「主要聊天」单项常驻置顶；
 * - 「旁聊」分组头（标题 + 加号新建按钮，无额外问号按钮）；
 * - 旁聊列表单行文本超出省略，带活跃蓝点指示。
 */
@Composable
fun ArSessionListPane(
    sessions: List<ArSessionItem>,
    currentSessionId: String?,
    onSelectSession: (ArSessionItem) -> Unit,
    onCreateSideChat: () -> Unit,
    modifier: Modifier = Modifier,
    onRenameSession: (ArSessionItem, String) -> Unit = { _, _ -> },
    onDeleteSession: (ArSessionItem) -> Unit = {},
    /** 占位主聊（列表为空）点击：幂等确保主聊存在并选中（真实主聊项仍走 [onSelectSession]） */
    onEnsureMainChat: () -> Unit = {},
) {
    val colors = LocalArColors.current
    var searchQuery by remember { mutableStateOf("") }
    var renamingSessionId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    val defaultMainChatTitle = stringResource(Res.string.ar_session_main_chat)
    val defaultJustNow = stringResource(Res.string.ar_session_just_now)
    // 主聊固定项（取 ASSISTANT_MAIN 类型的项，若无则默认取列表第一个）
    val mainChat = sessions.firstOrNull { it.type == ArSessionType.ASSISTANT_MAIN }
        ?: sessions.firstOrNull()
        ?: ArSessionItem(
            id = "main_chat",
            projectId = "",
            title = defaultMainChatTitle,
            updatedAt = defaultJustNow,
            type = ArSessionType.ASSISTANT_MAIN
        )

    // 旁聊列表（排除主聊，并根据搜索词过滤）
    val sideChats = sessions
        .filter { it.id != mainChat.id && it.type != ArSessionType.ASSISTANT_MAIN }
        .filter {
            if (searchQuery.isBlank()) true
            else it.title.contains(searchQuery.trim(), ignoreCase = true)
        }

    // 占位主聊：列表为空时的合成项（非真实会话）——点击触发幂等 ensureMain 而非选中
    val isPlaceholderMainChat = sessions.isEmpty()

    val isMainChatActive = currentSessionId == mainChat.id || currentSessionId == null

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(topEnd = 12.dp))
            .background(colors.bgPanel)
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        // 1. 顶部全宽搜索胶囊框（根据用户要求：搜索右边没有三个点，也就是没有额外按钮）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.bgSurfaceStrong)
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
                        text = stringResource(Res.string.ar_common_search),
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
                    modifier = Modifier.fillMaxWidth()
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

        Spacer(modifier = Modifier.height(12.dp))

        // 2. 「主要聊天」独立常驻按钮（点击进入主要对话）
        ArMainChatItemRow(
            title = arSessionDisplayTitle(mainChat.title),
            isSelected = isMainChatActive,
            onClick = {
                if (isPlaceholderMainChat) onEnsureMainChat() else onSelectSession(mainChat)
            }
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 3. 「旁聊」分组头（标题 + 新建按钮）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(Res.string.ar_side_chat_section),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textMuted
            )

            // 新建旁聊加号按钮
            ArIconButton(
                icon = FeatherIcons.Plus,
                onClick = onCreateSideChat,
                contentDescription = stringResource(Res.string.ar_session_new_side_chat),
                size = 24.dp,
                tint = colors.textMuted,
                iconSize = 15.dp
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 4. 旁聊滚动列表
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items(sideChats, key = { it.id }) { item ->
                val isSelected = item.id == currentSessionId
                ArSideChatItemRow(
                    session = item,
                    isSelected = isSelected,
                    isRenaming = renamingSessionId == item.id,
                    renameDraft = renameDraft,
                    onRenameDraftChange = { renameDraft = it },
                    onStartRename = {
                        renamingSessionId = item.id
                        renameDraft = item.title
                    },
                    onConfirmRename = {
                        if (renameDraft.isNotBlank()) onRenameSession(item, renameDraft.trim())
                        renamingSessionId = null
                    },
                    onCancelRename = { renamingSessionId = null },
                    onDelete = { onDeleteSession(item) },
                    onClick = { onSelectSession(item) }
                )
            }

            if (sideChats.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(if (searchQuery.isNotBlank()) Res.string.ar_side_chat_empty_search else Res.string.ar_side_chat_empty),
                            fontSize = 11.sp,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * 主聊置顶项组件
 */
@Composable
private fun ArMainChatItemRow(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = isSelected,
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp),
        shape = RoundedCornerShape(8.dp),
        selectedBg = colors.bgSurfaceStrong,
        hoverBg = colors.bgHover,
        unselectedBg = colors.bgSurface.copy(alpha = 0.5f),
        selectedBorderColor = colors.borderStrong,
        unselectedBorderColor = colors.borderSubtle,
        borderWidth = 1.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isSelected) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 旁聊单项条目
 */
@Composable
private fun ArSideChatItemRow(
    session: ArSessionItem,
    isSelected: Boolean,
    isRenaming: Boolean,
    renameDraft: String,
    onRenameDraftChange: (String) -> Unit,
    onStartRename: () -> Unit,
    onConfirmRename: () -> Unit,
    onCancelRename: () -> Unit,
    onDelete: () -> Unit,
    onClick: () -> Unit
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = isSelected,
        onClick = { if (!isRenaming) onClick() },
        modifier = Modifier
            .fillMaxWidth()
            .height(35.dp),
        shape = RoundedCornerShape(8.dp),
        selectedBg = colors.bgSurfaceStrong,
        hoverBg = colors.bgHover,
        unselectedBg = Color.Transparent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isRenaming) {
                BasicTextField(
                    value = renameDraft,
                    onValueChange = onRenameDraftChange,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 12.sp, color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentStrong),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.bgInput)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                ArIconButton(
                    icon = FeatherIcons.Check,
                    onClick = onConfirmRename,
                    contentDescription = stringResource(Res.string.ar_common_done),
                    size = 20.dp,
                    iconSize = 12.dp,
                )
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = onCancelRename,
                    contentDescription = stringResource(Res.string.ar_common_cancel),
                    size = 20.dp,
                    iconSize = 12.dp,
                )
            } else {
                Text(
                    text = arSessionDisplayTitle(session.title),
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    color = if (isSelected) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isSelected) {
                    ArIconButton(
                        icon = FeatherIcons.Edit2,
                        onClick = onStartRename,
                        contentDescription = stringResource(Res.string.ar_session_rename),
                        size = 20.dp,
                        iconSize = 11.dp,
                    )
                    ArIconButton(
                        icon = FeatherIcons.Trash2,
                        onClick = onDelete,
                        contentDescription = stringResource(Res.string.ar_session_delete),
                        size = 20.dp,
                        iconSize = 11.dp,
                    )
                }

                // 状态指示圆点（未读蓝点 / 运行中蓝点，完全对齐截图）
                if (session.hasUnread || session.isRunning) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(6.5.dp)
                            .clip(CircleShape)
                            .background(colors.activeDot)
                    )
                }
            }
        }
    }
}
