package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.ui.aeroui.components.arSubagentRoleLabel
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.ChevronUp
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.File
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Minimize2
import compose.icons.feathericons.Plus
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Play
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Square
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.Trello
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_mcp_add_action
import mederi.app.shared.generated.resources.ar_mcp_add_hint
import mederi.app.shared.generated.resources.ar_mcp_add_title
import mederi.app.shared.generated.resources.ar_mcp_delete
import mederi.app.shared.generated.resources.ar_mcp_delete_action
import mederi.app.shared.generated.resources.ar_mcp_delete_confirm_body
import mederi.app.shared.generated.resources.ar_mcp_delete_confirm_title
import mederi.app.shared.generated.resources.ar_mcp_edit_action
import mederi.app.shared.generated.resources.ar_mcp_edit_hint
import mederi.app.shared.generated.resources.ar_mcp_edit_title
import mederi.app.shared.generated.resources.ar_mcp_refresh
import mederi.app.shared.generated.resources.ar_mcp_status_failed
import mederi.app.shared.generated.resources.ar_mcp_status_ok
import mederi.app.shared.generated.resources.ar_mcp_status_unchecked
import mederi.app.shared.generated.resources.ar_mcp_tooltip_help
import mederi.app.shared.generated.resources.ar_mcp_tooltip_manage_scope
import mederi.app.shared.generated.resources.ar_mcp_tooltip_toggle_scope
import mederi.app.shared.generated.resources.ar_mcp_unavailable_badge
import mederi.app.shared.generated.resources.ar_mcp_unavailable_hint
import mederi.app.shared.generated.resources.ar_mcp_verify
import mederi.app.shared.generated.resources.ar_overview_auto_compact_threshold
import mederi.app.shared.generated.resources.ar_overview_bg_tasks_count
import mederi.app.shared.generated.resources.ar_overview_bg_tasks_title
import mederi.app.shared.generated.resources.ar_overview_cache_hit
import mederi.app.shared.generated.resources.ar_overview_subagent_configure
import mederi.app.shared.generated.resources.ar_overview_cancel_job
import mederi.app.shared.generated.resources.ar_overview_compact
import mederi.app.shared.generated.resources.ar_overview_context_title
import mederi.app.shared.generated.resources.ar_overview_current_model
import mederi.app.shared.generated.resources.ar_overview_docs_title
import mederi.app.shared.generated.resources.ar_overview_eyebrow
import mederi.app.shared.generated.resources.ar_overview_input_tokens
import mederi.app.shared.generated.resources.ar_overview_mcp_enabled
import mederi.app.shared.generated.resources.ar_overview_mcp_item_summary
import mederi.app.shared.generated.resources.ar_overview_mcp_title
import mederi.app.shared.generated.resources.ar_overview_output_tokens
import mederi.app.shared.generated.resources.ar_overview_raw_title
import mederi.app.shared.generated.resources.ar_overview_session_plans_empty
import mederi.app.shared.generated.resources.ar_overview_session_plans_title
import mederi.app.shared.generated.resources.ar_overview_skills_count
import mederi.app.shared.generated.resources.ar_overview_skills_title
import mederi.app.shared.generated.resources.ar_overview_subagent_running
import mederi.app.shared.generated.resources.ar_overview_subagent_title
import mederi.app.shared.generated.resources.ar_overview_todos_title
import mederi.app.shared.generated.resources.ar_overview_usage_summary
import mederi.app.shared.generated.resources.ar_overview_usage_title
import mederi.app.shared.generated.resources.ar_overview_tasks_eyebrow
import mederi.app.shared.generated.resources.ar_overview_workspace_eyebrow
import mederi.app.shared.generated.resources.ar_project_documents_count
import mederi.app.shared.generated.resources.ar_project_executing_plans_subtasks
import mederi.app.shared.generated.resources.ar_project_executing_plans_toggle
import mederi.app.shared.generated.resources.ar_project_open_board
import mederi.app.shared.generated.resources.ar_project_open_board_desc
import mederi.app.shared.generated.resources.ar_project_plan_report_unread
import mederi.app.shared.generated.resources.ar_project_plan_version
import mederi.app.shared.generated.resources.ar_project_requirements_count
import mederi.app.shared.generated.resources.ar_project_requirements_overview
import mederi.app.shared.generated.resources.ar_skill_builtin_badge
import mederi.app.shared.generated.resources.ar_skill_disable
import mederi.app.shared.generated.resources.ar_skill_enable
import mederi.app.shared.generated.resources.ar_skill_install_action
import mederi.app.shared.generated.resources.ar_skill_install_hint
import mederi.app.shared.generated.resources.ar_skill_install_title
import mederi.app.shared.generated.resources.ar_skill_refresh
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpEditDraft
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArMcpStatus
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.components.ArAgentStatusIndicator
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.arRunningSweep
import xyz.mederi.ui.aeroui.components.ArSlider
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArOneLineDesc
import xyz.mederi.ui.aeroui.components.ArSegmentedProgress
import xyz.mederi.ui.aeroui.components.ArSwitch
import xyz.mederi.ui.aeroui.components.ArTextField
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.components.ArHelpTooltip
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 右侧会话概览面板（完整 10 项手风琴结构，对应 mederi.html）
 */
@Composable
fun ArSessionOverviewPane(
    session: ArSessionItem?,
    agentJobs: List<ArAgentJob>,
    expandedRowId: String,
    usedTokens: Long,
    maxTokens: Long,
    thresholdPercent: Int,
    currentModel: String? = null,
    requestCount: Int? = null,
    cacheHitPercent: Int? = null,
    inputTokensSummary: String? = null,
    cacheHitSummary: String? = null,
    outputTokensSummary: String? = null,
    bgTasks: List<ArBgTaskItem>,
    /** 已退役（会话概览不再展示计划区）；保留兼容既有调用，计划统一在项目面板展示。 */
    plans: List<ArPlanOverviewItem> = emptyList(),
    documents: List<ArDocumentItem>,
    todos: List<ArTodoItem>,
    mcps: List<ArMcpItem>,
    skills: List<ArSkillItem>,
    rawMessages: List<ArRawMessageItem>,
    expandedRawSeqs: Set<Int>,
    onToggleRow: (String) -> Unit,
    onChangeThreshold: (Int) -> Unit,
    onOpenCompact: () -> Unit,
    isCompacting: Boolean = false,
    onToggleMcp: (Int) -> Unit,
    onRemoveSkill: (Int) -> Unit,
    onToggleRaw: (Int) -> Unit,
    onStopBgTask: (String) -> Unit,
    onCancelAgentJob: (String) -> Unit,
    onSelectDoc: (ArDocumentItem) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    /** 以下四个计划回调已随会话概览计划区删除，保留默认空实现仅为兼容既有调用。 */
    onOpenPlan: (ArPlanOverviewItem) -> Unit = {},
    onOpenSpec: (ArPlanOverviewItem, Int, String) -> Unit = { _, _, _ -> },
    onOpenReport: (ArPlanOverviewItem) -> Unit = {},
    onOpenAgentJob: (String) -> Unit = {},
    onConfigureSubagents: () -> Unit = {},
    /** 技能管理：启停按名称而非列表序号，避免刷新后错位；默认空实现兼容既有调用。 */
    onSetSkillEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onInstallSkill: (String) -> Unit = {},
    onRefreshSkills: () -> Unit = {},
    /** 项目级概览：工作区头部、TASKS 进度、全量项目计划 */
    workspace: ArWorkspaceItem = ArWorkspaceItem(id = "", name = "", path = ""),
    requirements: List<ArRequirementItem> = emptyList(),
    projectPlans: List<ProjectPlanItem> = emptyList(),
    onOpenBoard: () -> Unit = {},
    onOpenPlanDetail: (ProjectPlanItem) -> Unit = {},
    onOpenPlanReport: (ProjectPlanItem) -> Unit = {},
    /** MCP 管理：添加 / 刷新 / 编辑草稿 / 提交编辑 / 删除 / 重新检测（默认空实现兼容既有调用） */
    onAddMcp: (String) -> Unit = {},
    onRefreshMcps: () -> Unit = {},
    onOpenMcpEdit: (String) -> Unit = {},
    onSubmitMcpEdit: (String, String) -> Unit = { _, _ -> },
    onDeleteMcp: (String) -> Unit = {},
    onVerifyMcp: (String) -> Unit = {},
    mcpEditDraft: ArMcpEditDraft? = null,
    onCloseMcpEdit: () -> Unit = {},
) {
    val colors = LocalArColors.current
    var showInstallDialog by remember { mutableStateOf(false) }
    var showMcpAddDialog by remember { mutableStateOf(false) }
    var pendingMcpDelete by remember { mutableStateOf<String?>(null) }
    // 停用行开关点击提示：Pane 本地轻量 Toast（与 ArMainScreen 的 ShowToast 视觉一致），点一次重置计时
    var mcpUnavailableHint by remember { mutableStateOf<String?>(null) }
    var mcpUnavailableHintTick by remember { mutableStateOf(0) }
    val unavailableHintText = stringResource(Res.string.ar_mcp_unavailable_hint)
    val mcpTooltipHelp = stringResource(Res.string.ar_mcp_tooltip_help)
    LaunchedEffect(mcpUnavailableHintTick) {
        if (mcpUnavailableHintTick > 0) {
            delay(3000)
            mcpUnavailableHint = null
        }
    }
    // 计划卡子任务展开是纯瞬态交互：留在 Composable 局部 remember，不进 UiState / Intent
    var expandedPlanIds by remember { mutableStateOf(emptySet<String>()) }

    // -1 = 缺数据占位：不把未到达的 token 统计伪装成 "0k / 0%"，统一渲染 "-"
    val hasTokenData = usedTokens >= 0 && maxTokens > 0
    val pct = if (hasTokenData) ((usedTokens * 100) / maxTokens).toInt() else null
    val tokenSummary = if (hasTokenData) "${usedTokens / 1000}k / $pct%" else "-"
    val tokenDetail = if (hasTokenData) "${usedTokens / 1000}k / ${maxTokens / 1000}k tokens" else "-"
    val runningAgents = agentJobs.count { it.status == ArAgentStatus.RUNNING }
    val runningBg = bgTasks.count { it.status == "running" }
    val enabledMcps = mcps.count { it.enabled }
    val doneTodos = todos.count { it.status == "completed" }

    // 项目级 TASKS 三段进度口径（IN_REVIEW 并入处理中；BLOCKED / FAILED / BACKLOG / NONE 并入待处理）
    val doneCount = requirements.count { it.status == ArRequirementStatus.DONE }
    val doingCount = requirements.count {
        it.status == ArRequirementStatus.IN_PROGRESS || it.status == ArRequirementStatus.IN_REVIEW
    }
    val todoCount = requirements.count {
        it.status in setOf(
            ArRequirementStatus.BACKLOG,
            ArRequirementStatus.BLOCKED,
            ArRequirementStatus.FAILED,
            ArRequirementStatus.NONE,
        )
    }
    val sessionPlans = remember(projectPlans, session?.id) {
        projectPlans.filter { it.sessionId == session?.id }
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(topStart = 12.dp))
            .background(containerColor)
            .padding(horizontal = 12.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 面板头部（标题右对齐，左端留给叠层折叠按钮）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 24.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Text(
                    text = stringResource(Res.string.ar_overview_eyebrow),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    letterSpacing = 1.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
            // 0. 项目头（WORKSPACE 标签 + Layers 图标 + 项目名 + 目录路径）
            item(key = "ar-overview-project-header") {
                Column(modifier = Modifier.fillMaxWidth().testTag("ar-overview-project-header")) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 24.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = stringResource(Res.string.ar_overview_workspace_eyebrow),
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

            // 0.5 一行状态：三段进度条 + 计数，整块点击进入项目中心（不可折叠）
            item(key = "ar-overview-status") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ar-overview-status")
                        .clip(RoundedCornerShape(ArDimens.RadiusMd))
                        .clickable(onClick = onOpenBoard)
                        .padding(vertical = 6.dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = stringResource(Res.string.ar_overview_tasks_eyebrow),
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

            // 1. 上下文占用
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_context_title),
                    isExpanded = expandedRowId == "context",
                    onToggle = { onToggleRow("context") },
                    borderless = true,
                    summaryContent = {
                        Text(
                            text = tokenSummary,
                            fontSize = 11.sp,
                            color = colors.textSecondary
                        )
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tokenDetail,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgHover)
                                    .clickable(enabled = !isCompacting, onClick = onOpenCompact)
                                    .testTag("ar-overview-compact")
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = FeatherIcons.Minimize2,
                                    contentDescription = null,
                                    tint = if (isCompacting) colors.textMuted else colors.accentStrong,
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = stringResource(Res.string.ar_overview_compact),
                                    fontSize = 10.5.sp,
                                    color = if (isCompacting) colors.textMuted else colors.accentStrong,
                                )
                            }
                        }

                        // 进度条
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.borderSubtle)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((pct?.coerceIn(0, 100) ?: 0) / 100f)
                                    .height(5.dp)
                                    .background(colors.accent)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = stringResource(Res.string.ar_overview_auto_compact_threshold), fontSize = 10.5.sp, color = colors.textMuted)
                            Text(
                                text = "$thresholdPercent%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                        }

                        ArSlider(
                            value = thresholdPercent.toFloat(),
                            onValueChange = { onChangeThreshold(it.toInt()) },
                            valueRange = 20f..95f,
                        )
                    }
                }
            }

            // 2. 用量明细矩阵
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_usage_title),
                    isExpanded = expandedRowId == "usage",
                    onToggle = { onToggleRow("usage") },
                    borderless = true,
                    summaryContent = {
                        val reqText = requestCount?.toString() ?: "-"
                        val hitText = cacheHitPercent?.let { "$it%" } ?: "-"
                        Text(
                            text = stringResource(Res.string.ar_overview_usage_summary, reqText, hitText),
                            fontSize = 10.5.sp,
                            color = colors.textSecondary
                        )
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(Res.string.ar_overview_current_model, currentModel?.takeIf { it.isNotBlank() } ?: "-"),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary
                        )

                        // 简要指标列表
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(colors.bgSubtle)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(Res.string.ar_overview_input_tokens), fontSize = 10.5.sp, color = colors.textSecondary)
                                Text(inputTokensSummary ?: "-", fontSize = 10.5.sp, color = colors.textPrimary)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(Res.string.ar_overview_cache_hit), fontSize = 10.5.sp, color = colors.textSecondary)
                                Text(cacheHitSummary ?: "-", fontSize = 10.5.sp, color = colors.accentStrong)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(stringResource(Res.string.ar_overview_output_tokens), fontSize = 10.5.sp, color = colors.textSecondary)
                                Text(outputTokensSummary ?: "-", fontSize = 10.5.sp, color = colors.textPrimary)
                            }
                        }
                    }
                }
            }

            // 3. 子 Agent
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_session_plans_title),
                    isExpanded = expandedRowId == "session_plans",
                    onToggle = { onToggleRow("session_plans") },
                    borderless = true,
                    modifier = Modifier.testTag("ar-overview-session-plans"),
                    summaryContent = {
                        Text(text = "${sessionPlans.size}", fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    if (sessionPlans.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_overview_session_plans_empty),
                            fontSize = 10.sp,
                            color = colors.textMuted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            sessionPlans.forEach { plan ->
                                ArOverviewPlanCard(
                                    plan = plan,
                                    isExpanded = plan.id in expandedPlanIds,
                                    onToggleExpand = {
                                        expandedPlanIds = if (plan.id in expandedPlanIds) {
                                            expandedPlanIds - plan.id
                                        } else {
                                            expandedPlanIds + plan.id
                                        }
                                    },
                                    onOpenPlanDetail = onOpenPlanDetail,
                                    onOpenPlanReport = onOpenPlanReport,
                                )
                            }
                        }
                    }
                }
            }

            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_subagent_title),
                    isExpanded = expandedRowId == "subagent",
                    onToggle = { onToggleRow("subagent") },
                    borderless = true,
                    modifier = Modifier.testTag("ar-overview-subagent"),
                    // 运行中：行头走底色扫光（折叠与展开都可见），与左栏会话行运行态同款；
                    // 扫光只画在行头 Row 上，不铺进展开体（展开后逐条子代理行各自判定）
                    headModifier = Modifier
                        .clip(RoundedCornerShape(ArDimens.RadiusMd))
                        .arRunningSweep(enabled = runningAgents > 0, tint = colors.dotWorking),
                    headActionContent = {
                        ArIconButton(
                            icon = FeatherIcons.Settings,
                            onClick = onConfigureSubagents,
                            contentDescription = stringResource(Res.string.ar_overview_subagent_configure),
                            size = ArControlSize.S)
                    },
                    summaryContent = {
                        Text(
                            text = stringResource(Res.string.ar_overview_subagent_running, runningAgents),
                            fontSize = 10.5.sp,
                            color = if (runningAgents > 0) colors.accentStrong else colors.textMuted
                        )
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        agentJobs.forEach { job ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .testTag("ar-overview-subagent-job-${job.id}")
                                    // 正在工作的那一条单独走同款底色扫光（展开后能一眼看出是谁）
                                    .arRunningSweep(
                                        enabled = job.status == ArAgentStatus.RUNNING,
                                        tint = colors.dotWorking,
                                    )
                                    .clickable { onOpenAgentJob(job.id) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // 运行中这一行已有整行底色扫光，状态点保持静态（同一行不叠加两个循环）
                                ArAgentStatusIndicator(status = job.status, size = 8.dp, breathing = false)
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = job.name,
                                        fontSize = 11.sp,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = listOf(arSubagentRoleLabel(job.role), job.durationText).filter(String::isNotBlank).joinToString(" · "),
                                        fontSize = 9.sp,
                                        color = colors.textMuted
                                    )
                                }
                                if (job.status == ArAgentStatus.RUNNING) {
                                    ArIconButton(
                                        icon = FeatherIcons.Square,
                                        onClick = { onCancelAgentJob(job.id) },
                                        contentDescription = stringResource(Res.string.ar_overview_cancel_job),
                                        size = ArControlSize.S)
                                }
                            }
                        }
                    }
                }
            }

            // 4. 后台任务
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_bg_tasks_title),
                    isExpanded = expandedRowId == "bgtasks",
                    onToggle = { onToggleRow("bgtasks") },
                    borderless = true,
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_overview_bg_tasks_count, runningBg), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        bgTasks.forEach { task ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.title,
                                        fontSize = 11.sp,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "${task.pid} · ${task.duration} · ${task.status}",
                                        fontSize = 9.5.sp,
                                        color = colors.textMuted
                                    )
                                }
                                if (task.status == "running") {
                                    ArIconButton(
                                        icon = FeatherIcons.Square,
                                        onClick = { onStopBgTask(task.id) },
                                        size = ArControlSize.S)
                                }
                            }
                        }
                    }
                }
            }

            // 6. 会话文档
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_docs_title),
                    isExpanded = expandedRowId == "documents",
                    onToggle = { onToggleRow("documents") },
                    borderless = true,
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_project_documents_count, documents.size), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        documents.forEach { doc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onSelectDoc(doc) }
                                    .padding(horizontal = 6.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = FeatherIcons.File,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = doc.title,
                                    fontSize = 11.sp,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 7. Todo 待办
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_todos_title),
                    isExpanded = expandedRowId == "todo",
                    onToggle = { onToggleRow("todo") },
                    borderless = true,
                    summaryContent = {
                        Text(text = "$doneTodos/${todos.size}", fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        todos.forEach { td ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (td.status == "completed") colors.dotDone else if (td.status == "in_progress") colors.blue else colors.dotIdle)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = td.content,
                                    fontSize = 11.sp,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // 8. MCP 插件服务
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_mcp_title),
                    isExpanded = expandedRowId == "mcp",
                    onToggle = { onToggleRow("mcp") },
                    borderless = true,
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_overview_mcp_enabled, enabledMcps, mcps.size), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArHelpTooltip(
                                tooltipTitle = "",
                                modifier = Modifier
                                    .testTag("ar_mcp_help_tooltip")
                                    .semantics { contentDescription = mcpTooltipHelp },
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "• " + stringResource(Res.string.ar_mcp_tooltip_toggle_scope),
                                        fontSize = 11.sp,
                                        color = colors.ink,
                                        lineHeight = 15.sp,
                                    )
                                    Text(
                                        text = "• " + stringResource(Res.string.ar_mcp_tooltip_manage_scope),
                                        fontSize = 11.sp,
                                        color = colors.ink,
                                        lineHeight = 15.sp,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
                            ArIconButton(
                                icon = FeatherIcons.Plus,
                                onClick = { showMcpAddDialog = true },
                                modifier = Modifier.testTag("ar_mcp_add"),
                                contentDescription = stringResource(Res.string.ar_mcp_add_title),
                                size = ArControlSize.S)
                            ArIconButton(
                                icon = FeatherIcons.RefreshCw,
                                onClick = onRefreshMcps,
                                modifier = Modifier.testTag("ar_mcp_refresh"),
                                contentDescription = stringResource(Res.string.ar_mcp_refresh),
                                size = ArControlSize.S)
                        }
                        mcps.forEachIndexed { idx, mcp ->
                            val isUnavailable = mcp.unavailable
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArSwitch(
                                    checked = mcp.enabled && !isUnavailable,
                                    onCheckedChange = {
                                        // 自动停用态：开关保持 off，点击只提示先重新检测，不改项目开关
                                        if (isUnavailable) {
                                            mcpUnavailableHint = unavailableHintText
                                            mcpUnavailableHintTick += 1
                                        } else {
                                            onToggleMcp(idx)
                                        }
                                    },
                                    modifier = Modifier.testTag("ar_mcp_toggle_${mcp.name}"),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = mcp.name,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.textPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isUnavailable) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(ArDimens.RadiusXs))
                                                    .background(colors.redTint)
                                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                                                    .testTag("ar_mcp_unavailable_badge"),
                                            ) {
                                                Text(
                                                    text = stringResource(Res.string.ar_mcp_unavailable_badge),
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.red,
                                                )
                                            }
                                        }
                                    }
                                    ArOneLineDesc(
                                        text = mcpStatusLine(mcp),
                                        fontSize = 9.5.sp,
                                        color = colors.textMuted,
                                    )
                                }
                                ArIconButton(
                                    icon = FeatherIcons.Edit2,
                                    onClick = { onOpenMcpEdit(mcp.name) },
                                    modifier = Modifier.testTag("ar_mcp_edit_${mcp.name}"),
                                    contentDescription = stringResource(Res.string.ar_mcp_edit_title),
                                    size = ArControlSize.S)
                                ArIconButton(
                                    icon = FeatherIcons.RefreshCw,
                                    onClick = { onVerifyMcp(mcp.name) },
                                    modifier = Modifier.testTag("ar_mcp_verify_${mcp.name}"),
                                    contentDescription = stringResource(Res.string.ar_mcp_verify),
                                    size = ArControlSize.S)
                                ArIconButton(
                                    icon = FeatherIcons.Trash2,
                                    onClick = { pendingMcpDelete = mcp.name },
                                    modifier = Modifier.testTag("ar_mcp_delete_${mcp.name}"),
                                    contentDescription = stringResource(Res.string.ar_mcp_delete),
                                    size = ArControlSize.S)
                            }
                        }
                    }
                }
            }

            // 9. Skill 技能清单
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_skills_title),
                    isExpanded = expandedRowId == "skill",
                    onToggle = { onToggleRow("skill") },
                    borderless = true,
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_overview_skills_count, skills.size), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArIconButton(
                                icon = FeatherIcons.Plus,
                                onClick = { showInstallDialog = true },
                                modifier = Modifier.testTag("ar_skill_install"),
                                contentDescription = stringResource(Res.string.ar_skill_install_title),
                                size = ArControlSize.S)
                            ArIconButton(
                                icon = FeatherIcons.RefreshCw,
                                onClick = onRefreshSkills,
                                modifier = Modifier.testTag("ar_skill_refresh"),
                                contentDescription = stringResource(Res.string.ar_skill_refresh),
                                size = ArControlSize.S)
                        }
                        skills.forEachIndexed { idx, sk ->
                            val toggleDescription = stringResource(
                                if (sk.enabled) Res.string.ar_skill_disable else Res.string.ar_skill_enable,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = sk.name,
                                        fontSize = 11.sp,
                                        color = if (sk.enabled) colors.textPrimary else colors.textMuted,
                                    )
                                    ArOneLineDesc(text = sk.desc, fontSize = 9.5.sp, color = colors.textMuted)
                                }
                                if (sk.builtin) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(colors.bgSubtle)
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = stringResource(Res.string.ar_skill_builtin_badge),
                                            fontSize = 8.sp,
                                            color = colors.textSecondary,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                ArSwitch(
                                    checked = sk.enabled,
                                    onCheckedChange = { onSetSkillEnabled(sk.name, it) },
                                    modifier = Modifier
                                        .testTag("ar_skill_toggle_${sk.name}")
                                        .semantics {
                                            contentDescription = toggleDescription
                                        },
                                )
                                if (!sk.builtin) {
                                    ArIconButton(
                                        icon = FeatherIcons.Trash2,
                                        onClick = { onRemoveSkill(idx) },
                                        modifier = Modifier.testTag("ar_skill_remove_${sk.name}"),
                                        size = ArControlSize.S)
                                }
                            }
                        }
                    }
                }
            }

            // 10. 原始消息与审计
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_raw_title),
                    isExpanded = expandedRowId == "raw_messages",
                    onToggle = { onToggleRow("raw_messages") },
                    borderless = true,
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_project_requirements_count, rawMessages.size), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rawMessages.forEach { rm ->
                            val isOpen = expandedRawSeqs.contains(rm.seq)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .padding(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleRaw(rm.seq) },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "#${rm.seq} ${rm.role}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(text = rm.time, fontSize = 9.5.sp, color = colors.textMuted)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = FeatherIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }

                                if (isOpen) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = rm.json,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.5.sp,
                                        color = colors.textSecondary,
                                        lineHeight = 13.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        if (showInstallDialog) {
            ArSkillInstallDialog(
                onDismiss = { showInstallDialog = false },
                onConfirm = { url ->
                    onInstallSkill(url)
                    showInstallDialog = false
                },
            )
        }
        if (showMcpAddDialog) {
            ArMcpAddDialog(
                onDismiss = { showMcpAddDialog = false },
                onConfirm = { json ->
                    onAddMcp(json)
                    showMcpAddDialog = false
                },
            )
        }
        mcpEditDraft?.let { draft ->
            ArMcpEditDialog(
                draft = draft,
                onDismiss = onCloseMcpEdit,
                onConfirm = { json ->
                    onSubmitMcpEdit(draft.name, json)
                    onCloseMcpEdit()
                },
            )
        }
        pendingMcpDelete?.let { name ->
            ArMcpDeleteConfirmDialog(
                name = name,
                onDismiss = { pendingMcpDelete = null },
                onConfirm = {
                    onDeleteMcp(name)
                    pendingMcpDelete = null
                },
            )
        }
        mcpUnavailableHint?.let { hint ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.bgSurfaceStrong.copy(alpha = 0.96f))
                    .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(10.dp))
                    .padding(horizontal = ArDimens.SpacingLg, vertical = ArDimens.SpacingSm)
                    .testTag("ar_mcp_unavailable_hint"),
            ) {
                Text(
                    text = hint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
            }
        }
    }
}

/** 行内状态行：未检测 → 未检测；失败 → 失败原因（原样显示）；成功 → 工具数 + 摘要；工具数缺失只报连接正常，不补 0。 */
@Composable
private fun mcpStatusLine(mcp: ArMcpItem): String = when (mcp.status) {
    ArMcpStatus.UNCHECKED -> stringResource(Res.string.ar_mcp_status_unchecked)
    ArMcpStatus.FAILED ->
        mcp.lastError?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.ar_mcp_status_failed)
    ArMcpStatus.OK ->
        mcp.toolsCount?.let { stringResource(Res.string.ar_overview_mcp_item_summary, it, mcp.summary) }
            ?: stringResource(Res.string.ar_mcp_status_ok)
}

/** 项目计划卡：版本号、汇报未读徽章、子任务计数（点击卡看全文、点徽章看汇报）。 */
@Composable
private fun ArOverviewPlanCard(
    plan: ProjectPlanItem,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenPlanDetail: (ProjectPlanItem) -> Unit,
    onOpenPlanReport: (ProjectPlanItem) -> Unit,
) {
    val colors = LocalArColors.current
    Box(modifier = Modifier.fillMaxWidth().testTag("ar-overview-plan-card")) {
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
                    imageVector = if (isExpanded) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown,
                    contentDescription = stringResource(Res.string.ar_project_executing_plans_toggle),
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onToggleExpand)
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
            if (isExpanded) {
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

/** 技能安装：URL 由用户逐字输入，trim 后交给仓储；空白 URL 不提交也不关闭弹窗。 */
@Composable
private fun ArSkillInstallDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.ar_skill_install_title)) },
        text = {
            ArTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(Res.string.ar_skill_install_hint),
                size = ArControlSize.L,
                inputTestTag = "ar_skill_install_url",
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = url.trim()
                    if (trimmed.isBlank()) return@TextButton
                    onConfirm(trimmed)
                },
                modifier = Modifier.testTag("ar_skill_install_confirm"),
            ) {
                Text(text = stringResource(Res.string.ar_skill_install_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.ar_common_cancel))
            }
        },
    )
}

/** 多行 JSON 输入区：ArTextField 只支持单行，这里用 BasicTextField 自绘（对齐输入底色/边框/强调色光标）。 */
@Composable
private fun ArJsonTextArea(
    value: String,
    onValueChange: (String) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(ArControlSize.L.radius)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp)
            .clip(shape)
            .background(colors.bgInput)
            .border(ArDimens.BorderThin, colors.borderSubtle, shape)
            .padding(ArDimens.SpacingSm)
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = TextStyle(fontSize = ArType.Body, color = colors.textPrimary, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(colors.accentStrong),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        )
    }
}

/**
 * MCP 添加 / 编辑共用弹窗：紧凑内边距（SpacingLg）、宽大 JSON 区（240dp / ArType.Body），
 * 打开即自动聚焦输入框；字段集与空白不提交行为不变。
 */
@Composable
private fun ArMcpJsonDialog(
    title: String,
    hint: String,
    actionLabel: String,
    initialJson: String,
    stateKey: Any,
    jsonTestTag: String,
    confirmTestTag: String,
    cancelTestTag: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var json by remember(stateKey) { mutableStateOf(initialJson) }
    val focusRequester = remember { FocusRequester() }
    val colors = LocalArColors.current
    LaunchedEffect(focusRequester) { focusRequester.requestFocus() }
    // 真窗口级 Dialog（usePlatformDefaultWidth = false）：挂到 OS 窗口层级，
    // 遮罩与卡片覆盖整个软件窗口并居中，不再随右栏 304dp 槽位缩小。
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .clickable(onClick = onDismiss)
                .testTag("ar_mcp_json_dialog"),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = ArDimens.ModalMaxWidth)
                    .fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(ArDimens.RadiusModal))
                    .background(colors.bgSurfaceStrong)
                    .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(ArDimens.RadiusModal))
                    .clickable(enabled = false) {}
                    .padding(ArDimens.SpacingLg),
            ) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(
                text = hint,
                fontSize = ArType.Caption,
                color = colors.textSecondary,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
            ArJsonTextArea(
                value = json,
                onValueChange = { json = it },
                testTag = jsonTestTag,
                focusRequester = focusRequester,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ArButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag(cancelTestTag),
                    variant = ArButtonVariant.GHOST,
                    text = stringResource(Res.string.ar_common_cancel),
                )
                Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
                ArButton(
                    onClick = {
                        val trimmed = json.trim()
                        if (trimmed.isBlank()) return@ArButton
                        onConfirm(trimmed)
                    },
                    modifier = Modifier.testTag(confirmTestTag),
                    variant = ArButtonVariant.PRIMARY,
                    text = actionLabel,
                )
            }
            }
        }
    }
}

@Composable
private fun ArMcpAddDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    ArMcpJsonDialog(
        title = stringResource(Res.string.ar_mcp_add_title),
        hint = stringResource(Res.string.ar_mcp_add_hint),
        actionLabel = stringResource(Res.string.ar_mcp_add_action),
        initialJson = "",
        stateKey = Unit,
        jsonTestTag = "ar_mcp_add_json",
        confirmTestTag = "ar_mcp_add_confirm",
        cancelTestTag = "ar_mcp_add_cancel",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Composable
private fun ArMcpEditDialog(draft: ArMcpEditDraft, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    ArMcpJsonDialog(
        title = stringResource(Res.string.ar_mcp_edit_title),
        hint = stringResource(Res.string.ar_mcp_edit_hint),
        actionLabel = stringResource(Res.string.ar_mcp_edit_action),
        initialJson = draft.json,
        stateKey = draft.name to draft.json,
        jsonTestTag = "ar_mcp_edit_json",
        confirmTestTag = "ar_mcp_edit_confirm",
        cancelTestTag = "ar_mcp_edit_cancel",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Composable
private fun ArMcpDeleteConfirmDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.ar_mcp_delete_confirm_title)) },
        text = { Text(text = stringResource(Res.string.ar_mcp_delete_confirm_body, name)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("ar_mcp_delete_confirm")) {
                Text(text = stringResource(Res.string.ar_mcp_delete_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("ar_mcp_delete_cancel")) {
                Text(text = stringResource(Res.string.ar_common_cancel))
            }
        },
    )
}
