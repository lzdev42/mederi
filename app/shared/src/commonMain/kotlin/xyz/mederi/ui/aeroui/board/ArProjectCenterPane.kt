package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToLong
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_board_side_cost
import mederi.app.shared.generated.resources.ar_board_side_dash
import mederi.app.shared.generated.resources.ar_board_side_usage_empty
import mederi.app.shared.generated.resources.ar_board_side_usage_error
import mederi.app.shared.generated.resources.ar_board_side_usage_estimate
import mederi.app.shared.generated.resources.ar_board_side_usage_loading
import mederi.app.shared.generated.resources.ar_board_side_usage_model
import mederi.app.shared.generated.resources.ar_board_side_usage_retry
import mederi.app.shared.generated.resources.ar_board_side_usage_tokens
import mederi.app.shared.generated.resources.ar_board_side_usage_total
import mederi.app.shared.generated.resources.ar_project_center_action_blocked
import mederi.app.shared.generated.resources.ar_project_center_action_failed
import mederi.app.shared.generated.resources.ar_project_center_action_plan_approval
import mederi.app.shared.generated.resources.ar_project_center_action_question
import mederi.app.shared.generated.resources.ar_project_center_action_review
import mederi.app.shared.generated.resources.ar_project_center_doc_author
import mederi.app.shared.generated.resources.ar_project_center_doc_empty
import mederi.app.shared.generated.resources.ar_project_center_doc_new
import mederi.app.shared.generated.resources.ar_project_center_doc_title
import mederi.app.shared.generated.resources.ar_project_center_doc_updated
import mederi.app.shared.generated.resources.ar_project_center_doc_version
import mederi.app.shared.generated.resources.ar_project_center_days_ago
import mederi.app.shared.generated.resources.ar_project_center_filter_all
import mederi.app.shared.generated.resources.ar_project_center_filter_deliverable
import mederi.app.shared.generated.resources.ar_project_center_filter_guideline
import mederi.app.shared.generated.resources.ar_project_center_filter_log
import mederi.app.shared.generated.resources.ar_project_center_filter_spec
import mederi.app.shared.generated.resources.ar_project_center_hours_ago
import mederi.app.shared.generated.resources.ar_project_center_just_now
import mederi.app.shared.generated.resources.ar_project_center_minutes_ago
import mederi.app.shared.generated.resources.ar_project_center_plan_empty
import mederi.app.shared.generated.resources.ar_project_center_plan_status_completed
import mederi.app.shared.generated.resources.ar_project_center_plan_status_in_progress
import mederi.app.shared.generated.resources.ar_project_center_plan_status_pending_approval
import mederi.app.shared.generated.resources.ar_project_center_plans_title
import mederi.app.shared.generated.resources.ar_project_center_pending_empty
import mederi.app.shared.generated.resources.ar_project_center_pending_title
import mederi.app.shared.generated.resources.ar_project_center_plan_version
import mederi.app.shared.generated.resources.ar_project_center_running_empty
import mederi.app.shared.generated.resources.ar_project_center_running_title
import mederi.app.shared.generated.resources.ar_project_center_session_empty
import mederi.app.shared.generated.resources.ar_project_center_session_search_hint
import mederi.app.shared.generated.resources.ar_project_center_sessions_title
import mederi.app.shared.generated.resources.ar_project_center_subtask_progress
import mederi.app.shared.generated.resources.ar_project_center_unread
import mederi.app.shared.generated.resources.ar_project_center_usage_title
import mederi.app.shared.generated.resources.ar_project_plan_status_approved
import mederi.app.shared.generated.resources.ar_project_plan_status_unknown
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.formatTokenShort

/**
 * 项目中心第四栏（仅宽容器出现）：上 = 项目文档中心，下 = 回答「需要关注什么」的仪表盘。
 *
 * 本组件只读展示并转发回调：文档点击走 BoardPaneOpenDoc（VM 复用统一阅读壳 + 标记已读），
 * 新建走既有 ArDocCreateModal，待处理项直达计划 / 需求 / 提问，用量重试走 ProjectCenterRefreshUsage。
 * 仪表盘数据在 board 包纯函数 [computeProjectCenterDashboard] 派生，UI 不再二次计算。
 */
@Composable
fun ArProjectCenterPane(
    docCenterItems: List<ProjectDocCenterItem>,
    sessions: List<ArSessionItem> = emptyList(),
    plans: List<ProjectPlanItem> = emptyList(),
    dashboard: ArProjectCenterDashboard,
    projectUsage: UsageStatistics?,
    projectUsageLoading: Boolean,
    projectUsageError: String?,
    onOpenDocument: (ProjectDocCenterItem) -> Unit,
    onCreateDocument: () -> Unit,
    onOpenPlan: (String) -> Unit,
    onOpenSession: (ArSessionItem) -> Unit = {},
    onOpenRequirement: (String) -> Unit,
    onOpenQuestion: (conversationId: String, requestId: String) -> Unit,
    onRetryUsage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    ArSurface(
        modifier = modifier
            .fillMaxHeight()
            .testTag("ar-project-center-pane"),
        shape = RoundedCornerShape(12.dp),
        color = colors.bgSubtle,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                DocCenterSection(
                    items = docCenterItems,
                    onOpenDocument = onOpenDocument,
                    onCreateDocument = onCreateDocument,
                )
            }
            item {
                SessionsSection(sessions = sessions, onOpenSession = onOpenSession)
            }
            item {
                PlansSection(plans = plans, onOpenPlan = onOpenPlan)
            }
            item {
                DashboardSection(
                    dashboard = dashboard,
                    projectUsage = projectUsage,
                    projectUsageLoading = projectUsageLoading,
                    projectUsageError = projectUsageError,
                    onOpenPlan = onOpenPlan,
                    onOpenRequirement = onOpenRequirement,
                    onOpenQuestion = onOpenQuestion,
                    onRetryUsage = onRetryUsage,
                )
            }
        }
    }
}

// ── 文档中心区 ──

/** 分类过滤值：与 core ProjectDocStore.PHYSICAL_CATEGORIES 对齐；plans 分类本期不投影，按钮不出现。 */
private enum class DocFilter(val category: String?) {
    ALL(null),
    GUIDELINE("guideline"),
    SPEC("spec"),
    DELIVERABLE("deliverable"),
    LOG("log"),
}

@Composable
private fun DocCenterSection(
    items: List<ProjectDocCenterItem>,
    onOpenDocument: (ProjectDocCenterItem) -> Unit,
    onCreateDocument: () -> Unit,
) {
    val colors = LocalArColors.current
    var selected by remember { mutableStateOf(DocFilter.ALL) }
    val filtered = items.filter { doc ->
        selected.category == null || doc.category.equals(selected.category, ignoreCase = true)
    }
    Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-docs")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.ar_project_center_doc_title),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = stringResource(Res.string.ar_project_center_doc_new),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.accentStrong,
                modifier = Modifier
                    .clickable { onCreateDocument() }
                    .testTag("ar-project-center-doc-new"),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DocFilterChip(DocFilter.ALL, selected, stringResource(Res.string.ar_project_center_filter_all)) { selected = it }
            DocFilterChip(
                DocFilter.GUIDELINE, selected,
                stringResource(Res.string.ar_project_center_filter_guideline),
            ) { selected = it }
            DocFilterChip(DocFilter.SPEC, selected, stringResource(Res.string.ar_project_center_filter_spec)) { selected = it }
            DocFilterChip(
                DocFilter.DELIVERABLE, selected,
                stringResource(Res.string.ar_project_center_filter_deliverable),
            ) { selected = it }
            DocFilterChip(DocFilter.LOG, selected, stringResource(Res.string.ar_project_center_filter_log)) { selected = it }
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (filtered.isEmpty()) {
            Text(
                text = stringResource(Res.string.ar_project_center_doc_empty),
                fontSize = 10.5.sp,
                color = colors.textMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filtered.forEach { doc ->
                    DocCenterRow(doc = doc, onClick = { onOpenDocument(doc) })
                }
            }
        }
    }
}

@Composable
private fun DocFilterChip(
    filter: DocFilter,
    selected: DocFilter,
    label: String,
    onSelect: (DocFilter) -> Unit,
) {
    val colors = LocalArColors.current
    val active = filter == selected
    Text(
        text = label,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        color = if (active) colors.accentStrong else colors.textMuted,
        modifier = Modifier.clickable { onSelect(filter) },
    )
}

@Composable
private fun DocCenterRow(doc: ProjectDocCenterItem, onClick: () -> Unit) {
    val colors = LocalArColors.current
    ArSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ar-project-center-doc"),
        shape = RoundedCornerShape(8.dp),
        color = colors.bgSurfaceStrong,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (doc.unread) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(colors.accentStrong, RoundedCornerShape(3.dp))
                            .testTag("ar-project-center-doc-unread"),
                    )
                }
                Text(
                    text = doc.title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (doc.unread) colors.accentStrong else colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(Res.string.ar_project_center_doc_version, doc.version),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(
                        Res.string.ar_project_center_doc_updated,
                        relativeTimeLabel(doc.updatedAt),
                    ),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        Res.string.ar_project_center_doc_author,
                        doc.author.takeIf { it.isNotBlank() } ?: stringResource(Res.string.ar_board_side_dash),
                    ),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 相对时间只在渲染时取时钟；缺真值（<=0）显示统一破折号，不伪造「刚刚」。 */
@Composable
private fun relativeTimeLabel(updatedAt: Long): String {
    if (updatedAt <= 0L) return stringResource(Res.string.ar_board_side_dash)
    val diff = (currentTimeMillis() - updatedAt).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> stringResource(Res.string.ar_project_center_just_now)
        diff < 3_600_000L ->
            stringResource(Res.string.ar_project_center_minutes_ago, (diff / 60_000L).toInt())
        diff < 86_400_000L ->
            stringResource(Res.string.ar_project_center_hours_ago, (diff / 3_600_000L).toInt())
        else -> stringResource(Res.string.ar_project_center_days_ago, (diff / 86_400_000L).toInt())
    }
}

// ── 仪表盘区 ──

/**
 * 会话区：本项目全部会话的家，按更新时间倒序；搜索词是局部瞬态，只按标题过滤，不进 UiState。
 * 运行中会话用强调色圆点标识，不伪造状态文案。
 */
@Composable
private fun SessionsSection(
    sessions: List<ArSessionItem>,
    onOpenSession: (ArSessionItem) -> Unit,
) {
    val colors = LocalArColors.current
    var query by remember { mutableStateOf("") }
    val visible = sessions
        .sortedByDescending { it.updatedAtMillis }
        .filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }

    Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-sessions")) {
        BlockTitle(stringResource(Res.string.ar_project_center_sessions_title))
        Spacer(modifier = Modifier.height(8.dp))
        ArSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = colors.bgSurfaceStrong,
            borderColor = colors.borderSubtle,
            borderWidth = ArDimens.BorderThin,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.ar_project_center_session_search_hint),
                        fontSize = 10.5.sp,
                        color = colors.textMuted,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 10.5.sp, color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentStrong),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ar-project-center-session-search"),
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (visible.isEmpty()) {
            EmptyLine(stringResource(Res.string.ar_project_center_session_empty))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.forEach { session ->
                    SessionRow(session = session, onClick = { onOpenSession(session) })
                }
            }
        }
    }
}

@Composable
private fun SessionRow(session: ArSessionItem, onClick: () -> Unit) {
    val colors = LocalArColors.current
    ArSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ar-project-center-session-${session.id}"),
        shape = RoundedCornerShape(8.dp),
        color = colors.bgSurfaceStrong,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (session.isRunning) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(colors.accent, RoundedCornerShape(3.dp)),
                )
            }
            Text(
                text = arSessionDisplayTitle(session.title),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = relativeTimeLabel(session.updatedAtMillis),
                fontSize = 9.5.sp,
                color = colors.textMuted,
            )
        }
    }
}

// ── 计划区 ──

/**
 * 全量计划列表的家：VOIDED 不展示；非终态在前、已完成在后，各自按 updatedAt 倒序。
 * 状态标签三态分明，点击行复用 onOpenPlan 打开详情。
 */
@Composable
private fun PlansSection(
    plans: List<ProjectPlanItem>,
    onOpenPlan: (String) -> Unit,
) {
    val visible = plans
        .filterNot { it.status.equals("VOIDED", ignoreCase = true) }
        .sortedWith(
            compareBy<ProjectPlanItem> { it.status.equals("COMPLETED", ignoreCase = true) }
                .thenByDescending { it.updatedAt },
        )
    Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-plans")) {
        BlockTitle(stringResource(Res.string.ar_project_center_plans_title))
        Spacer(modifier = Modifier.height(8.dp))
        if (visible.isEmpty()) {
            EmptyLine(stringResource(Res.string.ar_project_center_plan_empty))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visible.forEach { plan ->
                    PlanRow(plan = plan, onClick = { onOpenPlan(plan.id) })
                }
            }
        }
    }
}

@Composable
private fun PlanRow(plan: ProjectPlanItem, onClick: () -> Unit) {
    val colors = LocalArColors.current
    val (statusLabel, statusTint, statusTextColor) = planStatusStyle(plan.status)
    val completed = plan.subtasks.count { subtask ->
        subtask.status.equals("DONE", ignoreCase = true) ||
            subtask.status.equals("COMPLETED", ignoreCase = true)
    }
    ArSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ar-project-center-plan-${plan.id}"),
        shape = RoundedCornerShape(8.dp),
        color = colors.bgSurfaceStrong,
        borderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = plan.title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ArBadge(
                    text = statusLabel,
                    color = statusTint,
                    textColor = statusTextColor,
                    modifier = Modifier.testTag("ar-project-center-plan-status-${plan.id}"),
                )
                Text(
                    text = stringResource(Res.string.ar_project_center_plan_version, plan.version),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = relativeTimeLabel(plan.updatedAt),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                )
                if (plan.subtasks.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            Res.string.ar_project_center_subtask_progress,
                            completed,
                            plan.subtasks.size,
                        ),
                        fontSize = 9.5.sp,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

/** 状态标签文案与配色：进行中强调色 / 待审批警示黄 / 已完成成功绿；已批准与未知复用既有语义串。 */
@Composable
private fun planStatusStyle(status: String): Triple<String, Color, Color> {
    val colors = LocalArColors.current
    return when (status.uppercase()) {
        "PENDING_APPROVAL" ->
            Triple(
                stringResource(Res.string.ar_project_center_plan_status_pending_approval),
                colors.amberTint,
                colors.amber,
            )
        "APPROVED" ->
            Triple(
                stringResource(Res.string.ar_project_plan_status_approved),
                colors.blueTint,
                colors.blue,
            )
        "IN_PROGRESS" ->
            Triple(
                stringResource(Res.string.ar_project_center_plan_status_in_progress),
                colors.accentTint,
                colors.accentStrong,
            )
        "COMPLETED" ->
            Triple(
                stringResource(Res.string.ar_project_center_plan_status_completed),
                colors.accentTint,
                colors.dotDone,
            )
        else ->
            Triple(
                stringResource(Res.string.ar_project_plan_status_unknown),
                colors.bgSurface,
                colors.textMuted,
            )
    }
}

@Composable
private fun DashboardSection(
    dashboard: ArProjectCenterDashboard,
    projectUsage: UsageStatistics?,
    projectUsageLoading: Boolean,
    projectUsageError: String?,
    onOpenPlan: (String) -> Unit,
    onOpenRequirement: (String) -> Unit,
    onOpenQuestion: (conversationId: String, requestId: String) -> Unit,
    onRetryUsage: () -> Unit,
) {
    val colors = LocalArColors.current
    Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-dashboard")) {
        // ① 待你处理
        BlockTitle(stringResource(Res.string.ar_project_center_pending_title))
        Spacer(modifier = Modifier.height(6.dp))
        Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-pending")) {
            if (dashboard.pendingActions.isEmpty()) {
                EmptyLine(stringResource(Res.string.ar_project_center_pending_empty))
            } else {
                dashboard.pendingActions.forEach { action ->
                    val label = actionLabel(action)
                    val onClick: () -> Unit = when (val target = action.target) {
                        is ArProjectCenterActionTarget.Plan -> ({ onOpenPlan(target.planId) })
                        is ArProjectCenterActionTarget.Requirement -> ({ onOpenRequirement(target.requirementId) })
                        is ArProjectCenterActionTarget.Question ->
                            ({ onOpenQuestion(target.conversationId, target.requestId) })
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onClick)
                            .padding(vertical = 3.dp)
                            .testTag("ar-project-center-pending-item"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.5.sp,
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ② 执行中
        BlockTitle(stringResource(Res.string.ar_project_center_running_title))
        Spacer(modifier = Modifier.height(6.dp))
        Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-running")) {
            if (dashboard.activePlans.isEmpty()) {
                EmptyLine(stringResource(Res.string.ar_project_center_running_empty))
            } else {
                dashboard.activePlans.forEach { plan ->
                    val completed = plan.subtasks.count { subtask ->
                        subtask.status.equals("DONE", ignoreCase = true) ||
                            subtask.status.equals("COMPLETED", ignoreCase = true)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenPlan(plan.id) }
                            .padding(vertical = 3.dp)
                            .testTag("ar-project-center-running-item"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = plan.title,
                                fontSize = 10.5.sp,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(Res.string.ar_project_center_plan_version, plan.version),
                                fontSize = 9.5.sp,
                                color = colors.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        if (plan.subtasks.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    Res.string.ar_project_center_subtask_progress,
                                    completed,
                                    plan.subtasks.size,
                                ),
                                fontSize = 9.5.sp,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // ③ 项目消耗
        BlockTitle(stringResource(Res.string.ar_project_center_usage_title))
        Spacer(modifier = Modifier.height(6.dp))
        Column(modifier = Modifier.fillMaxWidth().testTag("ar-project-center-usage")) {
            UsageSection(
                projectUsage = projectUsage,
                projectUsageLoading = projectUsageLoading,
                projectUsageError = projectUsageError,
                onRetryUsage = onRetryUsage,
            )
        }
    }
}

@Composable
private fun BlockTitle(text: String) {
    val colors = LocalArColors.current
    Text(
        text = text,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Medium,
        color = colors.textSecondary,
    )
}

@Composable
private fun EmptyLine(text: String) {
    val colors = LocalArColors.current
    Text(text = text, fontSize = 10.5.sp, color = colors.textMuted)
}

@Composable
private fun actionLabel(action: ArProjectCenterAction): String = when (action.kind) {
    ArProjectCenterActionKind.PLAN_APPROVAL ->
        stringResource(Res.string.ar_project_center_action_plan_approval, action.title)
    ArProjectCenterActionKind.ASK_QUESTION ->
        stringResource(Res.string.ar_project_center_action_question, action.title)
    ArProjectCenterActionKind.FAILED ->
        stringResource(Res.string.ar_project_center_action_failed, action.title)
    ArProjectCenterActionKind.BLOCKED ->
        stringResource(Res.string.ar_project_center_action_blocked, action.title)
    ArProjectCenterActionKind.IN_REVIEW ->
        stringResource(Res.string.ar_project_center_action_review, action.title)
}

@Composable
private fun UsageSection(
    projectUsage: UsageStatistics?,
    projectUsageLoading: Boolean,
    projectUsageError: String?,
    onRetryUsage: () -> Unit,
) {
    val colors = LocalArColors.current
    val dash = stringResource(Res.string.ar_board_side_dash)
    when {
        projectUsageError != null -> {
            Text(
                text = stringResource(Res.string.ar_board_side_usage_error),
                fontSize = 10.5.sp,
                color = colors.red,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = projectUsageError,
                fontSize = 9.5.sp,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.ar_board_side_usage_retry),
                fontSize = 10.5.sp,
                color = colors.accentStrong,
                modifier = Modifier.clickable { onRetryUsage() },
            )
        }
        projectUsageLoading && projectUsage == null -> {
            Text(
                text = stringResource(Res.string.ar_board_side_usage_loading),
                fontSize = 10.5.sp,
                color = colors.textMuted,
            )
        }
        projectUsage == null || projectUsage.groups.isEmpty() -> {
            Text(
                text = stringResource(Res.string.ar_board_side_usage_empty),
                fontSize = 10.5.sp,
                color = colors.textMuted,
            )
        }
        else -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(Res.string.ar_board_side_usage_model),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                )
                Text(
                    text = stringResource(Res.string.ar_board_side_usage_estimate),
                    fontSize = 9.5.sp,
                    color = colors.textMuted,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                projectUsage.groups.forEach { group ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = group.modelName?.takeIf { it.isNotBlank() }
                                    ?: group.modelId?.takeIf { it.isNotBlank() }
                                    ?: dash,
                                fontSize = 10.5.sp,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = formatCost(group.providerEstimate ?: group.estimate, dash),
                                fontSize = 10.5.sp,
                                color = colors.textPrimary,
                            )
                        }
                        Text(
                            text = stringResource(
                                Res.string.ar_board_side_usage_tokens,
                                group.inputTokens?.let { formatTokenShort(it) } ?: dash,
                                group.outputTokens?.let { formatTokenShort(it) } ?: dash,
                            ),
                            fontSize = 9.5.sp,
                            color = colors.textMuted,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(Res.string.ar_board_side_usage_total),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                )
                Text(
                    text = formatCost(
                        projectUsage.totalProviderEstimatedCost ?: projectUsage.totalEstimatedCost,
                        dash,
                    ),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }
        }
    }
}

/** 沿用概览用量页的费用格式（两位起、极小正数不显示为 0）；null 用统一破折号。 */
@Composable
private fun formatCost(estimate: Double?, dash: String): String {
    if (estimate == null) return dash
    if (estimate > 0.0 && estimate < 0.000001) {
        return stringResource(Res.string.ar_board_side_cost, "<0.000001")
    }
    val millionths = (estimate * 1_000_000).roundToLong()
    val decimals = (millionths % 1_000_000).toString().padStart(6, '0').trimEnd('0').padEnd(2, '0')
    return stringResource(Res.string.ar_board_side_cost, "${millionths / 1_000_000}.$decimals")
}
