package xyz.mederi.ui.aeroui.workspace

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronLeft
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.CheckSquare
import compose.icons.feathericons.Clock
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Eye
import compose.icons.feathericons.EyeOff
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Key
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.User
import compose.icons.feathericons.X
import compose.icons.feathericons.XCircle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_assistant_credentials_add_credential
import mederi.app.shared.generated.resources.ar_assistant_credentials_add_site
import mederi.app.shared.generated.resources.ar_assistant_credentials_confirm_delete
import mederi.app.shared.generated.resources.ar_assistant_credentials_credential_count
import mederi.app.shared.generated.resources.ar_assistant_credentials_delete
import mederi.app.shared.generated.resources.ar_assistant_credentials_delete_site_confirm
import mederi.app.shared.generated.resources.ar_assistant_credentials_delete_site_title
import mederi.app.shared.generated.resources.ar_assistant_credentials_empty_under_site
import mederi.app.shared.generated.resources.ar_assistant_credentials_form_add
import mederi.app.shared.generated.resources.ar_assistant_credentials_form_edit
import mederi.app.shared.generated.resources.ar_assistant_credentials_hide
import mederi.app.shared.generated.resources.ar_assistant_credentials_password_hint
import mederi.app.shared.generated.resources.ar_assistant_credentials_privacy_note
import mederi.app.shared.generated.resources.ar_assistant_credentials_remark_hint
import mederi.app.shared.generated.resources.ar_assistant_credentials_save
import mederi.app.shared.generated.resources.ar_assistant_credentials_section
import mederi.app.shared.generated.resources.ar_assistant_credentials_site
import mederi.app.shared.generated.resources.ar_assistant_credentials_site_form_add
import mederi.app.shared.generated.resources.ar_assistant_credentials_site_form_edit
import mederi.app.shared.generated.resources.ar_assistant_credentials_site_name
import mederi.app.shared.generated.resources.ar_assistant_credentials_site_name_hint
import mederi.app.shared.generated.resources.ar_assistant_credentials_site_remark
import mederi.app.shared.generated.resources.ar_assistant_credentials_sites_empty
import mederi.app.shared.generated.resources.ar_assistant_credentials_sites_empty_hint
import mederi.app.shared.generated.resources.ar_assistant_credentials_show
import mederi.app.shared.generated.resources.ar_assistant_credentials_username_hint
import mederi.app.shared.generated.resources.ar_assistant_memories_count
import mederi.app.shared.generated.resources.ar_assistant_memories_empty
import mederi.app.shared.generated.resources.ar_assistant_panel_eyebrow
import mederi.app.shared.generated.resources.ar_assistant_persona_desc_hint
import mederi.app.shared.generated.resources.ar_assistant_persona_edit
import mederi.app.shared.generated.resources.ar_assistant_persona_name_hint
import mederi.app.shared.generated.resources.ar_assistant_persona_save
import mederi.app.shared.generated.resources.ar_assistant_persona_section
import mederi.app.shared.generated.resources.ar_assistant_tab_credentials
import mederi.app.shared.generated.resources.ar_assistant_tab_identity
import mederi.app.shared.generated.resources.ar_assistant_tab_tasks
import mederi.app.shared.generated.resources.ar_assistant_task_detail_back
import mederi.app.shared.generated.resources.ar_assistant_task_detail_logs
import mederi.app.shared.generated.resources.ar_assistant_task_detail_schedule
import mederi.app.shared.generated.resources.ar_assistant_task_detail_success
import mederi.app.shared.generated.resources.ar_assistant_task_detail_what
import mederi.app.shared.generated.resources.ar_assistant_task_log_empty
import mederi.app.shared.generated.resources.ar_assistant_task_recurring_off
import mederi.app.shared.generated.resources.ar_assistant_task_recurring_on
import mederi.app.shared.generated.resources.ar_assistant_task_runs
import mederi.app.shared.generated.resources.ar_assistant_task_schedule_last
import mederi.app.shared.generated.resources.ar_assistant_task_schedule_next
import mederi.app.shared.generated.resources.ar_assistant_task_schedule_none
import mederi.app.shared.generated.resources.ar_assistant_task_schedule_now
import mederi.app.shared.generated.resources.ar_assistant_task_status_failed
import mederi.app.shared.generated.resources.ar_assistant_task_status_not_started
import mederi.app.shared.generated.resources.ar_assistant_task_status_running
import mederi.app.shared.generated.resources.ar_assistant_task_status_success
import mederi.app.shared.generated.resources.ar_assistant_tasks_empty
import mederi.app.shared.generated.resources.ar_assistant_tasks_empty_hint
import mederi.app.shared.generated.resources.ar_common_cancel
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.data.ArAssistantMemory
import xyz.mederi.ui.aeroui.data.ArAssistantPersona
import xyz.mederi.ui.aeroui.data.ArAssistantTask
import xyz.mederi.ui.aeroui.data.ArCredentialItem
import xyz.mederi.ui.aeroui.data.ArCredentialSite
import xyz.mederi.ui.aeroui.data.ArTaskExecutionLog
import xyz.mederi.ui.aeroui.data.ArTaskStatus
import xyz.mederi.ui.aeroui.mvi.ArAssistantPanelTab
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.util.TimeFormatter

/**
 * 助理模式右侧三 Tab 面板（任务 / 身份 / 密码）。
 *
 * 布局接入对齐工作模式右侧 [ArSessionOverviewPane]：
 * 宽度 [ArDimens.SessionOverviewWidth]、960dp 响应式阈值、`ToggleRightPane` 控制显隐
 * （见 [ArWorkspaceScreen]）。表单草稿（人设编辑 / 凭据表单）按「动静分离」原则
 * 保留在 Composable 本地状态，保存经 [ArWorkspaceIntent] 走 MVI 链路。
 */
@Composable
fun ArAssistantPanel(
    tasks: List<ArAssistantTask>,
    persona: ArAssistantPersona,
    memories: List<ArAssistantMemory>,
    sites: List<ArCredentialSite>,
    credentials: List<ArCredentialItem>,
    tab: ArAssistantPanelTab,
    taskDetailId: String?,
    reducedMotion: Boolean,
    onIntent: (ArWorkspaceIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(topStart = 12.dp))
            .background(colors.bgPanel)
            .padding(horizontal = 12.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 面板头部（标题右对齐，左端留给叠层折叠按钮）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = stringResource(Res.string.ar_assistant_panel_eyebrow),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    letterSpacing = 1.sp,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 三 Tab 分段切换
            Row(modifier = Modifier.fillMaxWidth()) {
                ArAssistantTabButton(
                    icon = FeatherIcons.CheckSquare,
                    label = stringResource(Res.string.ar_assistant_tab_tasks),
                    selected = tab == ArAssistantPanelTab.TASKS,
                    onClick = { onIntent(ArWorkspaceIntent.SelectAssistantPanelTab(ArAssistantPanelTab.TASKS)) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                ArAssistantTabButton(
                    icon = FeatherIcons.User,
                    label = stringResource(Res.string.ar_assistant_tab_identity),
                    selected = tab == ArAssistantPanelTab.IDENTITY,
                    onClick = { onIntent(ArWorkspaceIntent.SelectAssistantPanelTab(ArAssistantPanelTab.IDENTITY)) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                ArAssistantTabButton(
                    icon = FeatherIcons.Key,
                    label = stringResource(Res.string.ar_assistant_tab_credentials),
                    selected = tab == ArAssistantPanelTab.CREDENTIALS,
                    onClick = { onIntent(ArWorkspaceIntent.SelectAssistantPanelTab(ArAssistantPanelTab.CREDENTIALS)) },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    if (reducedMotion) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(150)) togetherWith fadeOut(tween(120))
                },
                label = "assistant panel tab",
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { activeTab ->
                when (activeTab) {
                    ArAssistantPanelTab.TASKS -> ArAssistantTasksTab(
                        tasks = tasks,
                        taskDetailId = taskDetailId,
                        onIntent = onIntent,
                    )
                    ArAssistantPanelTab.IDENTITY -> ArAssistantIdentityTab(
                        persona = persona,
                        memories = memories,
                        onIntent = onIntent,
                    )
                    ArAssistantPanelTab.CREDENTIALS -> ArAssistantCredentialsTab(
                        sites = sites,
                        credentials = credentials,
                        onIntent = onIntent,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArAssistantTabButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.bgHover else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(12.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) colors.textPrimary else colors.textMuted,
                maxLines = 1,
            )
        }
    }
}

// ─────────────────────────── 任务 Tab ───────────────────────────

@Composable
private fun ArAssistantTasksTab(
    tasks: List<ArAssistantTask>,
    taskDetailId: String?,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    val detail = tasks.firstOrNull { it.id == taskDetailId }

    if (detail != null) {
        ArAssistantTaskDetail(
            task = detail,
            onBack = { onIntent(ArWorkspaceIntent.ToggleAssistantTaskDetail(detail.id)) },
        )
        return
    }

    if (tasks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(Res.string.ar_assistant_tasks_empty),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.ar_assistant_tasks_empty_hint),
                    fontSize = 11.sp,
                    color = colors.textMuted,
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(tasks, key = { it.id }) { task ->
            ArAssistantTaskCard(
                task = task,
                onClick = { onIntent(ArWorkspaceIntent.ToggleAssistantTaskDetail(task.id)) },
            )
        }
        item { Spacer(modifier = Modifier.height(2.dp)) }
    }
}

@Composable
private fun ArAssistantTaskCard(
    task: ArAssistantTask,
    onClick: () -> Unit,
) {
    val colors = LocalArColors.current
    val (statusText, dotColor, statusColor) = when (task.status) {
        ArTaskStatus.NOT_STARTED -> Triple(stringResource(Res.string.ar_assistant_task_status_not_started), colors.dotIdle, colors.textMuted)
        ArTaskStatus.RUNNING -> Triple(stringResource(Res.string.ar_assistant_task_status_running), colors.dotWorking, colors.accentStrong)
        ArTaskStatus.SUCCESS -> Triple(stringResource(Res.string.ar_assistant_task_status_success), colors.dotDone, colors.dotDone)
        ArTaskStatus.FAILED -> Triple(stringResource(Res.string.ar_assistant_task_status_failed), colors.dotError, colors.dotError)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSubtle)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(dotColor),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = task.title,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = statusText,
                        fontSize = 10.5.sp,
                        color = statusColor,
                    )
                }
                Spacer(modifier = Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = FeatherIcons.Clock,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(10.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = taskScheduleLabel(task),
                        fontSize = 10.5.sp,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (task.executionLogs.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(Res.string.ar_assistant_task_runs, task.executionLogs.size),
                            fontSize = 10.5.sp,
                            color = colors.textMuted,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = FeatherIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(11.dp),
            )
        }
    }
}

@Composable
private fun taskScheduleLabel(task: ArAssistantTask): String {
    val timeText = (task.scheduledAt ?: task.executionLogs.lastOrNull()?.time)
        ?.let(TimeFormatter::formatMonthDayTime)
        .orEmpty()
    return when {
        task.runImmediately -> stringResource(Res.string.ar_assistant_task_schedule_now)
        task.scheduledAt != null ->
            "${stringResource(Res.string.ar_assistant_task_schedule_next)} $timeText"
        task.executionLogs.isNotEmpty() ->
            "${stringResource(Res.string.ar_assistant_task_schedule_last)} $timeText"
        else -> stringResource(Res.string.ar_assistant_task_schedule_none)
    }
}

@Composable
private fun ArAssistantTaskDetail(
    task: ArAssistantTask,
    onBack: () -> Unit,
) {
    val colors = LocalArColors.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArIconButton(
                icon = FeatherIcons.ChevronLeft,
                onClick = onBack,
                contentDescription = stringResource(Res.string.ar_assistant_task_detail_back),
                size = 26.dp,
            )
            Spacer(modifier = Modifier.width(2.dp))
            Text(
                text = task.title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ArAssistantDetailSection(stringResource(Res.string.ar_assistant_task_detail_what)) {
                    Text(
                        text = task.what,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = colors.textSecondary,
                    )
                }
            }
            item {
                ArAssistantDetailSection(stringResource(Res.string.ar_assistant_task_detail_success)) {
                    Text(
                        text = task.successCriteria,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                        color = colors.textSecondary,
                    )
                }
            }
            item {
                ArAssistantDetailSection(stringResource(Res.string.ar_assistant_task_detail_schedule)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = FeatherIcons.Clock,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = taskScheduleLabel(task),
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            if (task.isRecurring) Res.string.ar_assistant_task_recurring_on
                            else Res.string.ar_assistant_task_recurring_off
                        ),
                        fontSize = 11.sp,
                        color = colors.textMuted,
                    )
                }
            }
            item {
                ArAssistantDetailSection(stringResource(Res.string.ar_assistant_task_detail_logs)) {
                    if (task.executionLogs.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_assistant_task_log_empty),
                            fontSize = 11.sp,
                            color = colors.textMuted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // 最新在上
                            task.executionLogs.asReversed().forEach { log ->
                                ArAssistantTaskLogRow(log)
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(2.dp)) }
        }
    }
}

@Composable
private fun ArAssistantDetailSection(title: String, content: @Composable () -> Unit) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSubtle)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Column {
            Text(
                text = title,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted,
                letterSpacing = 0.5.sp,
            )
            Spacer(modifier = Modifier.height(5.dp))
            content()
        }
    }
}

@Composable
private fun ArAssistantTaskLogRow(log: ArTaskExecutionLog) {
    val colors = LocalArColors.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (log.success) FeatherIcons.CheckCircle else FeatherIcons.XCircle,
                contentDescription = null,
                tint = if (log.success) colors.dotDone else colors.dotError,
                modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = TimeFormatter.formatMonthDayTime(log.time),
                fontSize = 11.sp,
                color = colors.textSecondary,
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = stringResource(
                    if (log.success) Res.string.ar_assistant_task_status_success
                    else Res.string.ar_assistant_task_status_failed
                ),
                fontSize = 10.5.sp,
                color = if (log.success) colors.dotDone else colors.dotError,
            )
        }
        if (!log.success) {
            Text(
                text = log.failureReason.orEmpty(),
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = colors.dotError,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

// ─────────────────────────── 身份 Tab ───────────────────────────

@Composable
private fun ArAssistantIdentityTab(
    persona: ArAssistantPersona,
    memories: List<ArAssistantMemory>,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current

    // 人设编辑草稿：Composable 本地状态（动静分离），保存经 Intent 走仓储
    var editing by remember { mutableStateOf(false) }
    var draftName by remember(persona.name) { mutableStateOf(persona.name) }
    var draftDesc by remember(persona.description) { mutableStateOf(persona.description) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.bgSubtle)
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.ar_assistant_persona_section),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (!editing) {
                            ArIconButton(
                                icon = FeatherIcons.Edit2,
                                onClick = {
                                    draftName = persona.name
                                    draftDesc = persona.description
                                    editing = true
                                },
                                contentDescription = stringResource(Res.string.ar_assistant_persona_edit),
                                size = 24.dp,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))

                    if (editing) {
                        ArAssistantPanelTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            placeholder = stringResource(Res.string.ar_assistant_persona_name_hint),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        ArAssistantPanelTextField(
                            value = draftDesc,
                            onValueChange = { draftDesc = it },
                            placeholder = stringResource(Res.string.ar_assistant_persona_desc_hint),
                            minLines = 3,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArButton(
                                text = stringResource(Res.string.ar_common_cancel),
                                variant = ArButtonVariant.GHOST,
                                onClick = { editing = false },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            ArButton(
                                text = stringResource(Res.string.ar_assistant_persona_save),
                                variant = ArButtonVariant.PRIMARY,
                                enabled = draftName.isNotBlank(),
                                onClick = {
                                    onIntent(ArWorkspaceIntent.UpdateAssistantPersona(draftName, draftDesc))
                                    editing = false
                                },
                            )
                        }
                    } else {
                        Text(
                            text = persona.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        if (persona.description.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = persona.description,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(Res.string.ar_assistant_memories_count, memories.size),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted,
                letterSpacing = 0.5.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (memories.isEmpty()) {
            item {
                Text(
                    text = stringResource(Res.string.ar_assistant_memories_empty),
                    fontSize = 11.sp,
                    color = colors.textMuted,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        } else {
            items(memories, key = { it.id }) { memory ->
                ArAssistantMemoryCard(memory)
            }
        }
        item { Spacer(modifier = Modifier.height(2.dp)) }
    }
}

@Composable
private fun ArAssistantMemoryCard(memory: ArAssistantMemory) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSubtle)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Column {
            Text(
                text = memory.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = memory.summary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = FeatherIcons.MessageSquare,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(10.dp),
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = memory.sessionTitle,
                    fontSize = 10.5.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = TimeFormatter.formatMonthDayTime(memory.lastActiveAt),
                    fontSize = 10.5.sp,
                    color = colors.textMuted,
                )
            }
        }
    }
}

// ─────────────────────────── 密码 Tab（站点 → 凭证 层级） ───────────────────────────

/** 站点表单草稿：id 为空 = 新增；否则编辑（id 固定） */
private data class SiteDraft(
    val id: String,
    val name: String,
    val remark: String,
    val isNew: Boolean,
)

/** 凭据表单草稿：id 为空 = 新增；[siteId] 固定（归属不可变更） */
private data class CredentialDraft(
    val id: String,
    val siteId: String,
    val username: String,
    val password: String,
    val remark: String,
    val isNew: Boolean,
)

@Composable
private fun ArAssistantCredentialsTab(
    sites: List<ArCredentialSite>,
    credentials: List<ArCredentialItem>,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    var siteDraft by remember { mutableStateOf<SiteDraft?>(null) }
    var credentialDraft by remember { mutableStateOf<CredentialDraft?>(null) }
    var collapsedSiteIds by remember { mutableStateOf(setOf<String>()) }
    var pendingDeleteSiteId by remember { mutableStateOf<String?>(null) }

    // ── 站点表单（新增 / 编辑站点） ──
    siteDraft?.let { active ->
        var name by remember(active.name) { mutableStateOf(active.name) }
        var remark by remember(active.remark) { mutableStateOf(active.remark) }
        val canSave = name.isNotBlank()

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = { siteDraft = null },
                    contentDescription = stringResource(Res.string.ar_common_cancel),
                    size = 26.dp,
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = stringResource(
                        if (active.isNew) Res.string.ar_assistant_credentials_site_form_add
                        else Res.string.ar_assistant_credentials_site_form_edit
                    ),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    ArAssistantPanelField(
                        label = stringResource(Res.string.ar_assistant_credentials_site_name),
                        value = name,
                        onValueChange = { name = it },
                        placeholder = stringResource(Res.string.ar_assistant_credentials_site_name_hint),
                    )
                }
                item {
                    ArAssistantPanelField(
                        label = stringResource(Res.string.ar_assistant_credentials_site_remark),
                        value = remark,
                        onValueChange = { remark = it },
                        placeholder = stringResource(Res.string.ar_assistant_credentials_remark_hint),
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArButton(
                            text = stringResource(Res.string.ar_common_cancel),
                            variant = ArButtonVariant.GHOST,
                            onClick = { siteDraft = null },
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ArButton(
                            text = stringResource(Res.string.ar_assistant_credentials_save),
                            variant = ArButtonVariant.PRIMARY,
                            enabled = canSave,
                            onClick = {
                                val trimmedName = name.trim()
                                if (active.isNew) {
                                    onIntent(ArWorkspaceIntent.AddAssistantCredentialSite(trimmedName, remark))
                                } else {
                                    onIntent(
                                        ArWorkspaceIntent.UpdateAssistantCredentialSite(
                                            ArCredentialSite(id = active.id, name = trimmedName, remark = remark),
                                        )
                                    )
                                }
                                siteDraft = null
                            },
                        )
                    }
                }
            }
        }
        return
    }

    // ── 凭据表单（新增 / 编辑某站点下的凭证，siteId 归属固定） ──
    credentialDraft?.let { active ->
        var username by remember(active.username) { mutableStateOf(active.username) }
        var password by remember(active.password) { mutableStateOf(active.password) }
        var remark by remember(active.remark) { mutableStateOf(active.remark) }
        var passwordVisible by remember { mutableStateOf(false) }
        val canSave = password.isNotBlank()
        val siteName = sites.firstOrNull { it.id == active.siteId }?.name.orEmpty()

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = { credentialDraft = null },
                    contentDescription = stringResource(Res.string.ar_common_cancel),
                    size = 26.dp,
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = stringResource(
                        if (active.isNew) Res.string.ar_assistant_credentials_form_add
                        else Res.string.ar_assistant_credentials_form_edit
                    ),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 归属站点（只读上下文：siteId 归属不可变更）
                item {
                    Column {
                        Text(
                            text = stringResource(Res.string.ar_assistant_credentials_site),
                            fontSize = 10.sp,
                            color = colors.textMuted,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = siteName,
                            onValueChange = {},
                            enabled = false,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ArAssistantPanelFieldColors(),
                        )
                    }
                }
                item {
                    ArAssistantPanelField(
                        label = stringResource(Res.string.ar_assistant_credentials_username_hint),
                        value = username,
                        onValueChange = { username = it },
                        placeholder = stringResource(Res.string.ar_assistant_credentials_username_hint),
                    )
                }
                item {
                    Box {
                        Column {
                            Text(
                                text = stringResource(Res.string.ar_assistant_credentials_password_hint),
                                fontSize = 10.sp,
                                color = colors.textMuted,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = password,
                                    onValueChange = { password = it },
                                    placeholder = {
                                        Text(
                                            stringResource(Res.string.ar_assistant_credentials_password_hint),
                                            fontSize = 12.sp,
                                        )
                                    },
                                    singleLine = true,
                                    visualTransformation = if (passwordVisible) {
                                        androidx.compose.ui.text.input.VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ArAssistantPanelFieldColors(),
                                )
                                ArIconButton(
                                    icon = if (passwordVisible) FeatherIcons.EyeOff else FeatherIcons.Eye,
                                    onClick = { passwordVisible = !passwordVisible },
                                    contentDescription = stringResource(
                                        if (passwordVisible) Res.string.ar_assistant_credentials_hide
                                        else Res.string.ar_assistant_credentials_show
                                    ),
                                    size = 28.dp,
                                )
                            }
                        }
                    }
                }
                item {
                    ArAssistantPanelField(
                        label = stringResource(Res.string.ar_assistant_credentials_remark_hint),
                        value = remark,
                        onValueChange = { remark = it },
                        placeholder = stringResource(Res.string.ar_assistant_credentials_remark_hint),
                    )
                }
                item {
                    Text(
                        text = stringResource(Res.string.ar_assistant_credentials_privacy_note),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        color = colors.textMuted,
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!active.isNew) {
                            ArButton(
                                text = stringResource(Res.string.ar_assistant_credentials_delete),
                                variant = ArButtonVariant.GHOST,
                                onClick = {
                                    onIntent(ArWorkspaceIntent.DeleteAssistantCredential(active.id))
                                    credentialDraft = null
                                },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        ArButton(
                            text = stringResource(Res.string.ar_common_cancel),
                            variant = ArButtonVariant.GHOST,
                            onClick = { credentialDraft = null },
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ArButton(
                            text = stringResource(Res.string.ar_assistant_credentials_save),
                            variant = ArButtonVariant.PRIMARY,
                            enabled = canSave,
                            onClick = {
                                if (active.isNew) {
                                    onIntent(
                                        ArWorkspaceIntent.AddAssistantCredential(
                                            siteId = active.siteId,
                                            username = username,
                                            password = password,
                                            remark = remark,
                                        )
                                    )
                                } else {
                                    onIntent(
                                        ArWorkspaceIntent.UpdateAssistantCredential(
                                            ArCredentialItem(
                                                id = active.id,
                                                siteId = active.siteId,
                                                username = username,
                                                password = password,
                                                remark = remark,
                                            )
                                        )
                                    )
                                }
                                credentialDraft = null
                            },
                        )
                    }
                }
            }
        }
        return
    }

    // ── 删除站点确认（连带删除其下凭证） ──
    pendingDeleteSiteId?.let { siteId ->
        sites.firstOrNull { it.id == siteId }?.let { site ->
            val count = credentials.count { it.siteId == siteId }
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = FeatherIcons.Trash2,
                    contentDescription = null,
                    tint = colors.dotError,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(Res.string.ar_assistant_credentials_delete_site_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(Res.string.ar_assistant_credentials_delete_site_confirm, site.name, count),
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ArButton(
                        text = stringResource(Res.string.ar_common_cancel),
                        variant = ArButtonVariant.GHOST,
                        onClick = { pendingDeleteSiteId = null },
                    )
                    ArButton(
                        text = stringResource(Res.string.ar_assistant_credentials_confirm_delete),
                        variant = ArButtonVariant.PRIMARY,
                        onClick = {
                            onIntent(ArWorkspaceIntent.DeleteAssistantCredentialSite(siteId))
                            pendingDeleteSiteId = null
                        },
                    )
                }
            }
            return
        }
    }

    // ── 站点分组列表 ──
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.ar_assistant_credentials_section),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textMuted,
                letterSpacing = 0.5.sp,
                modifier = Modifier.weight(1f),
            )
            ArIconButton(
                icon = FeatherIcons.Plus,
                onClick = { siteDraft = SiteDraft(id = "", name = "", remark = "", isNew = true) },
                contentDescription = stringResource(Res.string.ar_assistant_credentials_add_site),
                size = 26.dp,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (sites.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(Res.string.ar_assistant_credentials_sites_empty),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(Res.string.ar_assistant_credentials_sites_empty_hint),
                        fontSize = 10.5.sp,
                        color = colors.textMuted,
                    )
                }
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sites.forEach { site ->
                item(key = "site-${site.id}") {
                    ArAssistantSiteCard(
                        site = site,
                        credentialCount = credentials.count { it.siteId == site.id },
                        expanded = site.id !in collapsedSiteIds,
                        onToggleExpand = {
                            collapsedSiteIds = if (site.id in collapsedSiteIds) {
                                collapsedSiteIds - site.id
                            } else {
                                collapsedSiteIds + site.id
                            }
                        },
                        onEditSite = {
                            siteDraft = SiteDraft(id = site.id, name = site.name, remark = site.remark, isNew = false)
                        },
                        onDeleteSite = { pendingDeleteSiteId = site.id },
                    )
                }
                if (site.id !in collapsedSiteIds) {
                    val siteCreds = credentials.filter { it.siteId == site.id }
                    if (siteCreds.isEmpty()) {
                        item(key = "empty-${site.id}") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(start = 20.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = stringResource(Res.string.ar_assistant_credentials_empty_under_site),
                                    fontSize = 10.5.sp,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                    siteCreds.forEach { credential ->
                        item(key = credential.id) {
                            ArAssistantCredentialRow(
                                credential = credential,
                                onEdit = {
                                    credentialDraft = CredentialDraft(
                                        id = credential.id,
                                        siteId = credential.siteId,
                                        username = credential.username,
                                        password = credential.password,
                                        remark = credential.remark,
                                        isNew = false,
                                    )
                                },
                                onDelete = { onIntent(ArWorkspaceIntent.DeleteAssistantCredential(credential.id)) },
                            )
                        }
                    }
                    item(key = "add-cred-${site.id}") {
                        ArAssistantAddCredentialButton(
                            onClick = {
                                credentialDraft = CredentialDraft(
                                    id = "",
                                    siteId = site.id,
                                    username = "",
                                    password = "",
                                    remark = "",
                                    isNew = true,
                                )
                            },
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(2.dp)) }
        }
    }
}

@Composable
private fun ArAssistantSiteCard(
    site: ArCredentialSite,
    credentialCount: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onEditSite: () -> Unit,
    onDeleteSite: () -> Unit,
) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSubtle)
            .clickable(onClick = onToggleExpand)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (expanded) FeatherIcons.ChevronDown else FeatherIcons.ChevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = FeatherIcons.Globe,
                contentDescription = null,
                tint = colors.accentStrong,
                modifier = Modifier.size(12.dp),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = site.name,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (site.remark.isNotBlank()) {
                        stringResource(Res.string.ar_assistant_credentials_credential_count, credentialCount) + " · " + site.remark
                    } else {
                        stringResource(Res.string.ar_assistant_credentials_credential_count, credentialCount)
                    },
                    fontSize = 10.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ArIconButton(
                icon = FeatherIcons.Edit2,
                onClick = onEditSite,
                contentDescription = stringResource(Res.string.ar_assistant_credentials_site_form_edit),
                size = 22.dp,
                tint = colors.textMuted,
            )
            ArIconButton(
                icon = FeatherIcons.Trash2,
                onClick = onDeleteSite,
                contentDescription = stringResource(Res.string.ar_assistant_credentials_delete),
                size = 22.dp,
                tint = colors.textMuted,
            )
        }
    }
}

@Composable
private fun ArAssistantCredentialRow(
    credential: ArCredentialItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgPanel)
            .clickable(onClick = onEdit)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = FeatherIcons.Key,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(10.dp),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = credential.username,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    // 密码打码：AI 与旁观者均不可见明文
                    text = "●".repeat(credential.password.length.coerceIn(4, 12)),
                    fontSize = 10.sp,
                    color = colors.textMuted,
                    letterSpacing = 1.sp,
                )
                ArIconButton(
                    icon = FeatherIcons.Trash2,
                    onClick = onDelete,
                    contentDescription = stringResource(Res.string.ar_assistant_credentials_delete),
                    size = 22.dp,
                    tint = colors.textMuted,
                )
            }
            if (credential.remark.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = credential.remark,
                    fontSize = 10.5.sp,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ArAssistantAddCredentialButton(onClick: () -> Unit) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgSubtle)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Icon(
                imageVector = FeatherIcons.Plus,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(11.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(Res.string.ar_assistant_credentials_add_credential),
                fontSize = 11.sp,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun ArAssistantPanelFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LocalArColors.current.accent,
    unfocusedBorderColor = LocalArColors.current.borderSubtle,
)

@Composable
private fun ArAssistantPanelTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, fontSize = 12.sp) },
        minLines = minLines,
        modifier = modifier.fillMaxWidth(),
        colors = ArAssistantPanelFieldColors(),
    )
}

@Composable
private fun ArAssistantPanelField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean = true,
) {
    val colors = LocalArColors.current
    Column {
        Text(
            text = label,
            fontSize = 10.sp,
            color = colors.textMuted,
        )
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 12.sp) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            colors = ArAssistantPanelFieldColors(),
        )
    }
}
