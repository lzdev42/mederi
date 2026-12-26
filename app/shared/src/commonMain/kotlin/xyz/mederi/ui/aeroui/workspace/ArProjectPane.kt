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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trello
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_doc_add
import mederi.app.shared.generated.resources.ar_project_documents_count
import mederi.app.shared.generated.resources.ar_project_executing_plans
import mederi.app.shared.generated.resources.ar_project_executing_plans_count
import mederi.app.shared.generated.resources.ar_project_executing_plans_empty
import mederi.app.shared.generated.resources.ar_project_executing_plans_subtasks
import mederi.app.shared.generated.resources.ar_project_executing_plans_toggle
import mederi.app.shared.generated.resources.ar_project_open_board
import mederi.app.shared.generated.resources.ar_project_open_board_desc
import mederi.app.shared.generated.resources.ar_project_overview_action_hint
import mederi.app.shared.generated.resources.ar_project_overview_more
import mederi.app.shared.generated.resources.ar_project_overview_recent_docs
import mederi.app.shared.generated.resources.ar_project_overview_recent_docs_empty
import mederi.app.shared.generated.resources.ar_project_plan_report_unread
import mederi.app.shared.generated.resources.ar_project_plan_version
import mederi.app.shared.generated.resources.ar_project_requirements_count
import mederi.app.shared.generated.resources.ar_project_requirements_overview
import mederi.app.shared.generated.resources.ar_project_recent_sessions
import mederi.app.shared.generated.resources.ar_project_recent_sessions_empty
import mederi.app.shared.generated.resources.ar_project_sessions_count
import mederi.app.shared.generated.resources.ar_project_center_unread
import mederi.app.shared.generated.resources.ar_settings_topbar_new_session
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArItemActionKind
import xyz.mederi.ui.aeroui.components.ArSegmentedProgress
import xyz.mederi.ui.aeroui.components.ArSessionDropdownPopup
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.data.formatRelativeTime
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 概览「最近文档」窗口上限；多出的走「更多 →」进项目中心看全量。 */
internal const val AR_OVERVIEW_RECENT_DOCS_LIMIT = 5

/** 概览「最近会话」窗口上限；多出的走「更多 →」弹顶栏同款会话菜单看全量。 */
internal const val AR_OVERVIEW_SESSIONS_LIMIT = 5

/** 概览「需要你的行动」窗口上限；多出的走「更多 →」进项目中心看全量。 */
internal const val AR_OVERVIEW_ACTION_PLANS_LIMIT = 3

/**
 * 概览「最近会话」候选：本项目全部会话按更新时间倒序；窗口限幅在组合侧做
 * （保留全量供「更多」菜单与计数使用）。
 */
internal fun overviewRecentSessions(sessions: List<ArSessionItem>): List<ArSessionItem> =
    sessions.sortedByDescending { it.updatedAtMillis }

/**
 * 概览「最近文档」候选：文档中心条目排除 plans 分类（计划只进「需要你的行动」窗口），
 * 未读优先、同档按更新时间倒序；限幅在组合侧做（保留全量供「更多」判定与计数）。
 */
internal fun overviewRecentDocCenterItems(items: List<ProjectDocCenterItem>): List<ProjectDocCenterItem> =
    items.filterNot { it.category.equals("plan", ignoreCase = true) }
        .sortedWith(compareByDescending<ProjectDocCenterItem> { it.unread }.thenByDescending { it.updatedAt })

/**
 * 概览「需要你的行动」候选（执行中 + 待审批）：作废不显示；已完成且汇报已读不显示；
 * 其余（含未知状态）保留，不冒充状态标签。限幅在组合侧做。
 */
internal fun overviewActionPlanCandidates(plans: List<ProjectPlanItem>): List<ProjectPlanItem> =
    plans.filter { plan ->
        val status = plan.status.uppercase()
        status != "VOIDED" && !(status == "COMPLETED" && plan.reportRead)
    }

/**
 * Aero UI 左侧工作区/项目面板 — 概览五块结构（项目中心承接全量详情）：
 * 1. 项目头部（名称 + 绑定目录）；
 * 2. 一行状态（三段进度条 + 计数，点击进入项目中心）；
 * 3. 最近会话（本项目全部会话按更新时间倒序、最多 5 条，点击进会话，「更多」弹顶栏同款会话菜单）；
 * 4. 最近文档（文档中心、未读优先、排除 plans、最多 5 条，「更多」进项目中心）；
 * 5. 需要你的行动（执行中 + 待审批计划，最多 3 条，「更多」进项目中心）。
 *
 * 全量文档列表 / 分类过滤 / 计划全量列表已收进项目中心，本面板只做「大概 + 快捷入口」。
 */
@Composable
fun ArProjectPane(
    workspace: ArWorkspaceItem,
    currentSessionId: String?,
    requirements: List<ArRequirementItem>,
    documents: List<ArDocumentItem>,
    sessions: List<ArSessionItem>,
    /** 当前项目级计划（真 core 全量）；作废与已读完成隐藏，其余进「需要你的行动」窗口 */
    projectPlans: List<ProjectPlanItem> = emptyList(),
    /** 概览「最近文档」数据源：项目文档中心（未读优先、排除 plans 分类） */
    docCenterItems: List<ProjectDocCenterItem> = emptyList(),
    /** 点击计划卡打开只读详情（人话汇报） */
    onOpenPlanDetail: (ProjectPlanItem) -> Unit = {},
    /** 点击「有汇报未读」徽章直接打开该计划的验收汇报（概览 = 列表位置 → 模态阅读壳） */
    onOpenPlanReport: (ProjectPlanItem) -> Unit = {},
    /** 点击最近文档走文档中心阅读壳（真正文 + 标记已读） */
    onOpenDocCenterDoc: (ProjectDocCenterItem) -> Unit = {},
    /** 保留兼容参数：会话「更多 →」已改为弹顶栏同款会话菜单，不再走路由 */
    onOpenAllSessions: () -> Unit = {},
    /** 会话菜单「新建会话」：沿用顶栏 ArWorkspaceIntent.CreateSession 通道 */
    onCreateSession: (String) -> Unit = {},
    onRenameSession: (ArSessionItem, String) -> Unit = { _, _ -> },
    onDeleteSession: (ArSessionItem) -> Unit = {},
    onOpenBoard: () -> Unit,
    onSelectDoc: (ArDocumentItem) -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onCollapse: () -> Unit,
    onAddDocument: () -> Unit = {},
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
) {
    val colors = LocalArColors.current
    val nowMillis = currentTimeMillis()
    // 展开态是纯瞬态交互：留在 Composable 局部 remember，不进 UiState / Intent
    var expandedPlanIds by remember { mutableStateOf(emptySet<String>()) }
    var isSessionMenuOpen by remember { mutableStateOf(false) }
    val newSessionTitle = stringResource(Res.string.ar_settings_topbar_new_session)

    // 1/2 的状态口径：三段条（IN_REVIEW 并入处理中；BLOCKED / FAILED / BACKLOG / NONE 并入待处理）
    val doneCount = requirements.count { it.status == ArRequirementStatus.DONE }
    val progressCount = requirements.count { it.status == ArRequirementStatus.IN_PROGRESS }
    val reviewCount = requirements.count { it.status == ArRequirementStatus.IN_REVIEW }
    val doingCount = progressCount + reviewCount
    val todoCount = requirements.count {
        it.status in setOf(
            ArRequirementStatus.BACKLOG,
            ArRequirementStatus.BLOCKED,
            ArRequirementStatus.FAILED,
            ArRequirementStatus.NONE,
        )
    }

    // 3. 最近会话 = 本项目全部会话按更新时间倒序；只显窗口条数，全量交给「更多」菜单
    val recentSessions = remember(sessions) { overviewRecentSessions(sessions) }
    val visibleSessions = recentSessions.take(AR_OVERVIEW_SESSIONS_LIMIT)

    // 4. 最近文档：文档中心排除 plans、未读优先；只显窗口条数，全量留给「更多」判定
    val eligibleDocs = remember(docCenterItems) { overviewRecentDocCenterItems(docCenterItems) }
    val visibleDocs = eligibleDocs.take(AR_OVERVIEW_RECENT_DOCS_LIMIT)

    // 5. 需要你的行动：执行中 + 待审批计划，窗口式展示
    val eligiblePlans = remember(projectPlans) { overviewActionPlanCandidates(projectPlans) }
    val visiblePlans = eligiblePlans.take(AR_OVERVIEW_ACTION_PLANS_LIMIT)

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
            // 1. 项目头部
            item(key = "ar-overview-project-header") {
                Column(modifier = Modifier.fillMaxWidth().testTag("ar-overview-project-header")) {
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
            }

            // 2. 一行状态：三段进度条 + 计数，点击进入项目中心（全量详情）
            item(key = "ar-overview-status") {
                ArSurface(
                    modifier = Modifier.fillMaxWidth().testTag("ar-overview-status"),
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

                        // 进度条三段式（保持子任务 0 口径，不动）
                        ArSegmentedProgress(
                            doneWeight = doneCount.toFloat(),
                            doingWeight = doingCount.toFloat(),
                            todoWeight = todoCount.toFloat(),
                            height = 5.dp
                        )

                        Spacer(modifier = Modifier.height(12.dp))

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

            // 3. 最近会话（按更新时间倒序、最多 5 条）——放在最近文档上面
            item(key = "ar-overview-recent-sessions-header") {
                Column(modifier = Modifier.fillMaxWidth().testTag("ar-overview-recent-sessions")) {
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(Res.string.ar_project_recent_sessions),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(Res.string.ar_project_sessions_count, sessions.size),
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                            if (sessions.size > AR_OVERVIEW_SESSIONS_LIMIT) {
                                Spacer(modifier = Modifier.width(8.dp))
                                // 弹层开合是纯瞬态交互：局部 remember，不进 UiState / Intent
                                Box {
                                    ArOverviewMore(
                                        tag = "ar-overview-more-sessions",
                                        onClick = { isSessionMenuOpen = true },
                                    )
                                    ArSessionDropdownPopup(
                                        sessions = sessions,
                                        currentSessionId = currentSessionId.orEmpty(),
                                        isOpen = isSessionMenuOpen,
                                        onSelectSession = onSelectSession,
                                        onNewSession = { onCreateSession(newSessionTitle) },
                                        onActionRequest = { s, kind ->
                                            when (kind) {
                                                ArItemActionKind.DELETE -> onDeleteSession(s)
                                                ArItemActionKind.RENAME -> onRenameSession(s, s.title)
                                            }
                                        },
                                        onClose = { isSessionMenuOpen = false },
                                        showInlineActions = false,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            items(visibleSessions, key = { "ar-overview-session-${it.id}" }) { s ->
                val isSelected = s.id == currentSessionId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) colors.bgHover else Color.Transparent)
                        .clickable { onSelectSession(s) }
                        .padding(horizontal = 8.dp, vertical = 6.5.dp)
                        .testTag("ar-overview-session-${s.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val dotColor = when {
                        s.isRunning -> colors.dotWorking
                        s.hasUnread -> colors.accentStrong
                        else -> colors.dotIdle
                    }
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor)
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

            // 诚实空态：本项目无任何会话时明示
            if (sessions.isEmpty()) {
                item(key = "ar_recent_sessions_empty") {
                    Text(
                        text = stringResource(Res.string.ar_project_recent_sessions_empty),
                        fontSize = 10.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            // 4. 最近文档：文档中心来源、未读优先、排除 plans，最多 5 条
            item(key = "ar-overview-recent-docs-header") {
                Column(modifier = Modifier.fillMaxWidth().testTag("ar-overview-recent-docs")) {
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(4.dp))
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
                                text = stringResource(Res.string.ar_project_overview_recent_docs),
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
                                text = stringResource(Res.string.ar_project_documents_count, eligibleDocs.size),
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
                            if (eligibleDocs.size > AR_OVERVIEW_RECENT_DOCS_LIMIT) {
                                ArOverviewMore(tag = "ar-overview-more-docs", onClick = onOpenBoard)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            if (eligibleDocs.isEmpty()) {
                item(key = "ar-overview-recent-docs-empty") {
                    Text(
                        text = stringResource(Res.string.ar_project_overview_recent_docs_empty),
                        fontSize = 10.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            } else {
                items(visibleDocs, key = { "ar-overview-doc-${it.docId}" }) { doc ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenDocCenterDoc(doc) }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                            .testTag("ar-overview-doc-${doc.docId}"),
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
                                ArBadge(text = doc.category)
                                if (doc.unread) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    ArBadge(text = stringResource(Res.string.ar_project_center_unread))
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "${doc.author} · ${formatRelativeTime(doc.updatedAt, nowMillis)}",
                                    fontSize = 9.sp,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 5. 需要你的行动（执行中 + 待审批计划），窗口式展示
            item(key = "ar-overview-action-plans-header") {
                Column(modifier = Modifier.fillMaxWidth().testTag("ar-overview-action-plans")) {
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(Res.string.ar_project_overview_action_hint),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accentStrong
                    )
                    Spacer(modifier = Modifier.height(2.dp))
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(Res.string.ar_project_executing_plans_count, eligiblePlans.size),
                                fontSize = 10.sp,
                                color = colors.textMuted
                            )
                            if (eligiblePlans.size > AR_OVERVIEW_ACTION_PLANS_LIMIT) {
                                Spacer(modifier = Modifier.width(8.dp))
                                ArOverviewMore(tag = "ar-overview-more-plans", onClick = onOpenBoard)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            if (eligiblePlans.isEmpty()) {
                item(key = "ar_executing_plans_empty") {
                    Text(
                        text = stringResource(Res.string.ar_project_executing_plans_empty),
                        fontSize = 10.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            } else {
                items(visiblePlans, key = { "${it.id}-${it.version}" }) { plan ->
                    val expanded = plan.id in expandedPlanIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.bgHover)
                            .clickable { onOpenPlanDetail(plan) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("ar-overview-plan-${plan.id}"),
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
                            if (plan.status.uppercase() == "COMPLETED" && !plan.reportRead) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                        .clickable { onOpenPlanReport(plan) }
                                        .testTag("ar-plan-report-unread-${plan.id}"),
                                ) {
                                    ArBadge(text = stringResource(Res.string.ar_project_plan_report_unread))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                            }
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

/** 概览各块统一的「更多 →」快捷入口；[tag] 供 UI 测试精确定位点击。 */
@Composable
private fun ArOverviewMore(tag: String, onClick: () -> Unit) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag(tag),
    ) {
        Text(
            text = stringResource(Res.string.ar_project_overview_more),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.accentStrong,
        )
    }
}
