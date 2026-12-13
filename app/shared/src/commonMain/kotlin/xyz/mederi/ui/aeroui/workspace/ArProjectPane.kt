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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trello
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_doc_add
import mederi.app.shared.generated.resources.ar_project_active_sessions
import mederi.app.shared.generated.resources.ar_project_active_sessions_empty
import mederi.app.shared.generated.resources.ar_project_documents
import mederi.app.shared.generated.resources.ar_project_documents_count
import mederi.app.shared.generated.resources.ar_project_executing_plans
import mederi.app.shared.generated.resources.ar_project_executing_plans_count
import mederi.app.shared.generated.resources.ar_project_executing_plans_empty
import mederi.app.shared.generated.resources.ar_project_executing_plans_subtasks
import mederi.app.shared.generated.resources.ar_project_executing_plans_toggle
import mederi.app.shared.generated.resources.ar_project_open_board
import mederi.app.shared.generated.resources.ar_project_open_board_desc
import mederi.app.shared.generated.resources.ar_project_plan_status_approved
import mederi.app.shared.generated.resources.ar_project_plan_status_completed
import mederi.app.shared.generated.resources.ar_project_plan_status_in_progress
import mederi.app.shared.generated.resources.ar_project_plan_status_pending
import mederi.app.shared.generated.resources.ar_project_plan_status_unknown
import mederi.app.shared.generated.resources.ar_project_plan_status_voided
import mederi.app.shared.generated.resources.ar_project_plan_version
import mederi.app.shared.generated.resources.ar_project_requirements_count
import mederi.app.shared.generated.resources.ar_project_requirements_overview
import mederi.app.shared.generated.resources.ar_project_sessions_count
import mederi.app.shared.generated.resources.plan_version_reapproval
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArDocCategory
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArSegmentedProgress
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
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
    /** 当前项目级计划（真 core 全量）；展示层只挑未完结状态，status / version 原样带出 */
    projectPlans: List<ProjectPlanItem> = emptyList(),
    /** 点击计划卡打开只读详情（人话汇报） */
    onOpenPlanDetail: (ProjectPlanItem) -> Unit = {},
    onOpenBoard: () -> Unit,
    onSelectDoc: (ArDocumentItem) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onCollapse: () -> Unit,
    onAddDocument: () -> Unit = {},
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
) {
    val colors = LocalArColors.current
    var selectedCategory by remember { mutableStateOf(ArDocCategory.ALL) }
    // 展开态是纯瞬态交互：留在 Composable 局部 remember，不进 UiState / Intent
    var expandedPlanIds by remember { mutableStateOf(emptySet<String>()) }

    val filteredDocs = remember(documents, selectedCategory) {
        if (selectedCategory == ArDocCategory.ALL) documents
        else documents.filter { it.category == selectedCategory }
    }

    // 活跃会话 = 当前工作区正在运行的会话（sessions 入参即 observeWorkSessions(workspaceId) 的当前工作区工作会话流）
    val activeSessions = remember(sessions) { sessions.filter { it.isRunning } }

    // 终态（COMPLETED）/ 作废（VOIDED）不进项目 todo；未知状态也不冒充执行中
    val executingPlans = remember(projectPlans) {
        projectPlans.filter { it.status.uppercase() in setOf("PENDING_APPROVAL", "APPROVED", "IN_PROGRESS") }
    }

    val doneCount = requirements.count { it.status == ArRequirementStatus.DONE }
    val progressCount = requirements.count { it.status == ArRequirementStatus.IN_PROGRESS }
    val reviewCount = requirements.count { it.status == ArRequirementStatus.IN_REVIEW }
    val blockedCount = requirements.count { it.status == ArRequirementStatus.BLOCKED }
    val failedCount = requirements.count { it.status == ArRequirementStatus.FAILED }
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
                            blockedWeight = blockedCount.toFloat(),
                            failedWeight = failedCount.toFloat(),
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
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(Res.string.ar_project_documents_count, documents.size),
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .clickable(onClick = onAddDocument)
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    imageVector = FeatherIcons.Plus,
                                    contentDescription = stringResource(Res.string.ar_doc_add),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                        }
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

                    // 文档行限高滚动：文档数量多（含执行计划投影）时不把下方「活跃会话」区推出视口
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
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
                        text = stringResource(Res.string.ar_project_sessions_count, activeSessions.size),
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            items(activeSessions, key = { it.id }) { s ->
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
                            text = arSessionDisplayTitle(s.title),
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

            // 诚实空态：当前工作区无运行中会话时明示，不拿空闲会话冒充活跃
            if (activeSessions.isEmpty()) {
                item(key = "ar_active_sessions_empty") {
                    Text(
                        text = stringResource(Res.string.ar_project_active_sessions_empty),
                        fontSize = 10.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            // 5. 执行中的计划：项目级 todo（仅未完结状态），状态为 core 原值映射的诚实文案
            item(key = "ar_executing_plans_header") {
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_project_executing_plans),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(Res.string.ar_project_executing_plans_count, executingPlans.size),
                        fontSize = 10.sp,
                        color = colors.textMuted
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
            }

            if (executingPlans.isEmpty()) {
                item(key = "ar_executing_plans_empty") {
                    Text(
                        text = stringResource(Res.string.ar_project_executing_plans_empty),
                        fontSize = 10.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            } else {
                items(executingPlans, key = { "${it.id}-${it.version}" }) { plan ->
                    val expanded = plan.id in expandedPlanIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.bgHover)
                            .clickable { onOpenPlanDetail(plan) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = plan.title,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(Res.string.ar_project_plan_version, plan.version),
                                fontSize = 9.sp,
                                color = colors.textMuted,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = if (expanded) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown,
                                contentDescription = stringResource(Res.string.ar_project_executing_plans_toggle),
                                tint = colors.textMuted,
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable {
                                        expandedPlanIds = if (expanded) expandedPlanIds - plan.id else expandedPlanIds + plan.id
                                    }
                                    .testTag("ar_executing_plan_toggle_${plan.id}"),
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ArBadge(text = projectPlanStatusText(plan.status, plan.version))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = plan.summary,
                                fontSize = 9.sp,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (expanded) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(
                                    Res.string.ar_project_executing_plans_subtasks,
                                    plan.subtasks.count { it.status.uppercase() == "COMPLETED" },
                                    plan.subtasks.size,
                                ),
                                fontSize = 9.5.sp,
                                color = colors.textSecondary,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            plan.subtasks.forEach { subtask ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when (subtask.status.uppercase()) {
                                                    "COMPLETED" -> colors.dotDone
                                                    "IN_PROGRESS" -> colors.dotWorking
                                                    else -> colors.dotIdle
                                                },
                                            ),
                                    )
                                    Text(
                                        text = "${subtask.index + 1}. ${subtask.name}",
                                        fontSize = 9.5.sp,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 数据层保存 core 原状态；这里仅做展示层文案映射，未知状态原样显示，不伪装成执行中。 */
@Composable
private fun projectPlanStatusText(status: String, version: Int): String = when (status.uppercase()) {
    "PENDING", "PENDING_APPROVAL" ->
        if (version > 1) stringResource(Res.string.plan_version_reapproval, version)
        else stringResource(Res.string.ar_project_plan_status_pending)
    "APPROVED", "AUTO_APPROVED" -> stringResource(Res.string.ar_project_plan_status_approved)
    "IN_PROGRESS" -> stringResource(Res.string.ar_project_plan_status_in_progress)
    "COMPLETED" -> stringResource(Res.string.ar_project_plan_status_completed)
    "VOIDED" -> stringResource(Res.string.ar_project_plan_status_voided)
    else -> status.ifBlank { stringResource(Res.string.ar_project_plan_status_unknown) }
}
