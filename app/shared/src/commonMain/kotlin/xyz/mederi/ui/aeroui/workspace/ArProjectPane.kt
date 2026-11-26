package xyz.mederi.ui.aeroui.workspace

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Trello
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_project_active_sessions
import mederi.app.shared.generated.resources.ar_project_documents
import mederi.app.shared.generated.resources.ar_project_documents_count
import mederi.app.shared.generated.resources.ar_project_open_board
import mederi.app.shared.generated.resources.ar_project_open_board_desc
import mederi.app.shared.generated.resources.ar_project_requirements_count
import mederi.app.shared.generated.resources.ar_project_requirements_overview
import mederi.app.shared.generated.resources.ar_project_sessions_count
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArDocCategory
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArSegmentedProgress
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 左侧工作区/项目面板（严格复刻 mederi.html 原型 projectPane）
 */
@Composable
fun ArProjectPane(
    workspace: ArWorkspaceItem,
    currentSessionId: String?,
    requirements: List<ArRequirementItem>,
    documents: List<ArDocumentItem>,
    sessions: List<ArSessionItem>,
    onOpenBoard: () -> Unit,
    onSelectDoc: (ArDocumentItem) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
) {
    val colors = LocalArColors.current
    var selectedCategory by remember { mutableStateOf(ArDocCategory.ALL) }

    val filteredDocs = remember(documents, selectedCategory) {
        if (selectedCategory == ArDocCategory.ALL) documents
        else documents.filter { it.category == selectedCategory }
    }

    val doneCount = requirements.count { it.status == ArRequirementStatus.DONE }
    val progressCount = requirements.count { it.status == ArRequirementStatus.IN_PROGRESS }
    val reviewCount = requirements.count { it.status == ArRequirementStatus.IN_REVIEW }
    val backlogCount = requirements.count { it.status == ArRequirementStatus.BACKLOG }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(topEnd = 12.dp))
            .background(containerColor)
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. 项目概览头部
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        text = "WORKSPACE",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.accentTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = FeatherIcons.Layers,
                            contentDescription = null,
                            tint = colors.accentStrong,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = workspace.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = FeatherIcons.Folder,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(11.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = workspace.path,
                                fontSize = 10.sp,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 2. 需求概览卡片 (TASKS Summary)
            item {
                ArSurface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.bgSurfaceStrong,
                    borderColor = colors.borderSubtle,
                    borderWidth = ArDimens.BorderThin
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "TASKS",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textMuted,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = stringResource(Res.string.ar_project_requirements_overview),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                            }
                            Text(
                                text = stringResource(Res.string.ar_project_requirements_count, requirements.size),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accentStrong
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 状态彩色进度条
                        ArSegmentedProgress(
                            doneWeight = doneCount.toFloat(),
                            progressWeight = progressCount.toFloat(),
                            reviewWeight = reviewCount.toFloat(),
                            backlogWeight = backlogCount.toFloat(),
                            height = 5.dp
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // 进入需求看板按钮
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.accentTint)
                                .border(ArDimens.BorderThin, colors.accent.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                .clickable(onClick = onOpenBoard)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = FeatherIcons.Trello,
                                contentDescription = null,
                                tint = colors.accentStrong,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(Res.string.ar_project_open_board),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = stringResource(Res.string.ar_project_open_board_desc),
                                    fontSize = 9.5.sp,
                                    color = colors.textMuted
                                )
                            }
                            Icon(
                                imageVector = FeatherIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }

            // 3. 项目文档资产
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "DOCUMENTS",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textMuted,
                                letterSpacing = 0.8.sp
                            )
                            Text(
                                text = stringResource(Res.string.ar_project_documents),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }
                        Text(
                            text = stringResource(Res.string.ar_project_documents_count, documents.size),
                            fontSize = 10.sp,
                            color = colors.textMuted
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // 分类过滤按钮组
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ArDocCategory.values().forEach { cat ->
                            val isSelected = selectedCategory == cat
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSelected) colors.accentSolid else colors.bgSubtle)
                                    .clickable { selectedCategory = cat }
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = cat.label,
                                    fontSize = 10.sp,
                                    color = if (isSelected) colors.onAccent else colors.textMuted,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    filteredDocs.forEach { doc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectDoc(doc) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = FeatherIcons.FileText,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = doc.title,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    ArBadge(text = doc.category.label)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "${doc.author} · ${doc.time}",
                                        fontSize = 9.sp,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. 活跃会话列表（仅展示当前项目正在工作的会话状态，点击可切换）
            item {
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_project_active_sessions),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(Res.string.ar_project_sessions_count, sessions.size),
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            items(sessions, key = { it.id }) { s ->
                val isSelected = s.id == currentSessionId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) colors.bgHover else Color.Transparent)
                        .clickable { onSelectSession(s) }
                        .padding(horizontal = 8.dp, vertical = 6.5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (s.isRunning) colors.dotWorking else colors.dotIdle)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s.title,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = "${workspace.name} · ${s.updatedAt}",
                            fontSize = 9.sp,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }
    }
}
