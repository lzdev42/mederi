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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.File
import compose.icons.feathericons.Minimize2
import compose.icons.feathericons.Plus
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Play
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Square
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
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
import mederi.app.shared.generated.resources.ar_overview_skills_count
import mederi.app.shared.generated.resources.ar_overview_skills_title
import mederi.app.shared.generated.resources.ar_overview_subagent_running
import mederi.app.shared.generated.resources.ar_overview_subagent_title
import mederi.app.shared.generated.resources.ar_overview_todos_title
import mederi.app.shared.generated.resources.ar_overview_usage_summary
import mederi.app.shared.generated.resources.ar_overview_usage_title
import mederi.app.shared.generated.resources.ar_project_documents_count
import mederi.app.shared.generated.resources.ar_project_requirements_count
import mederi.app.shared.generated.resources.ar_skill_builtin_badge
import mederi.app.shared.generated.resources.ar_skill_disable
import mederi.app.shared.generated.resources.ar_skill_enable
import mederi.app.shared.generated.resources.ar_skill_install_action
import mederi.app.shared.generated.resources.ar_skill_install_hint
import mederi.app.shared.generated.resources.ar_skill_install_title
import mederi.app.shared.generated.resources.ar_skill_refresh
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.components.ArAgentStatusIndicator
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArOneLineDesc
import xyz.mederi.ui.aeroui.components.ArSwitch
import xyz.mederi.ui.aeroui.theme.ArDimens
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
    onOpenPlanDetail: (ArPlanOverviewItem) -> Unit = {},
    onOpenSpec: (ArPlanOverviewItem, Int, String) -> Unit = { _, _, _ -> },
    onOpenReport: (ArPlanOverviewItem) -> Unit = {},
    onOpenAgentJob: (String) -> Unit = {},
    onConfigureSubagents: () -> Unit = {},
    /** 技能管理：启停按名称而非列表序号，避免刷新后错位；默认空实现兼容既有调用。 */
    onSetSkillEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onInstallSkill: (String) -> Unit = {},
    onRefreshSkills: () -> Unit = {},
    /** 减弱动效：运行中子代理状态点静态不呼吸；默认 false 兼容既有调用。 */
    reducedMotion: Boolean = false,
) {
    val colors = LocalArColors.current
    var showInstallDialog by remember { mutableStateOf(false) }

    // -1 = 缺数据占位：不把未到达的 token 统计伪装成 "0k / 0%"，统一渲染 "-"
    val hasTokenData = usedTokens >= 0 && maxTokens > 0
    val pct = if (hasTokenData) ((usedTokens * 100) / maxTokens).toInt() else null
    val tokenSummary = if (hasTokenData) "${usedTokens / 1000}k / $pct%" else "-"
    val tokenDetail = if (hasTokenData) "${usedTokens / 1000}k / ${maxTokens / 1000}k tokens" else "-"
    val runningAgents = agentJobs.count { it.status == ArAgentStatus.RUNNING }
    val runningBg = bgTasks.count { it.status == "running" }
    val enabledMcps = mcps.count { it.enabled }
    val doneTodos = todos.count { it.status == "completed" }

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
            // 1. 上下文占用
            item {
                ArAccordionRow(
                    title = stringResource(Res.string.ar_overview_context_title),
                    isExpanded = expandedRowId == "context",
                    onToggle = { onToggleRow("context") },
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

                        Slider(
                            value = thresholdPercent.toFloat(),
                            onValueChange = { onChangeThreshold(it.toInt()) },
                            valueRange = 20f..95f,
                            colors = SliderDefaults.colors(
                                thumbColor = colors.accentStrong,
                                activeTrackColor = colors.accent,
                                inactiveTrackColor = colors.borderSubtle
                            )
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
                    title = stringResource(Res.string.ar_overview_subagent_title),
                    isExpanded = expandedRowId == "subagent",
                    onToggle = { onToggleRow("subagent") },
                    headActionContent = {
                        ArIconButton(
                            icon = FeatherIcons.Settings,
                            onClick = onConfigureSubagents,
                            contentDescription = stringResource(Res.string.ar_overview_subagent_configure),
                            size = 20.dp
                        )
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
                                    .clickable { onOpenAgentJob(job.id) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArAgentStatusIndicator(status = job.status, size = 8.dp, reducedMotion = reducedMotion)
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
                                        size = 20.dp
                                    )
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
                                        size = 20.dp
                                    )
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
                    summaryContent = {
                        Text(text = stringResource(Res.string.ar_overview_mcp_enabled, enabledMcps, mcps.size), fontSize = 10.5.sp, color = colors.textSecondary)
                    }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        mcps.forEachIndexed { idx, mcp ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.bgSubtle)
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ArSwitch(
                                    checked = mcp.enabled,
                                    onCheckedChange = { onToggleMcp(idx) }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mcp.name,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary
                                    )
                                    ArOneLineDesc(
                                        text = stringResource(Res.string.ar_overview_mcp_item_summary, mcp.toolsCount, mcp.summary),
                                        fontSize = 9.5.sp,
                                        color = colors.textMuted,
                                    )
                                }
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
                                size = 20.dp,
                            )
                            ArIconButton(
                                icon = FeatherIcons.RefreshCw,
                                onClick = onRefreshSkills,
                                modifier = Modifier.testTag("ar_skill_refresh"),
                                contentDescription = stringResource(Res.string.ar_skill_refresh),
                                size = 20.dp,
                            )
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
                                        size = 20.dp,
                                    )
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
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = { Text(text = stringResource(Res.string.ar_skill_install_hint)) },
                singleLine = true,
                modifier = Modifier.testTag("ar_skill_install_url"),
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
