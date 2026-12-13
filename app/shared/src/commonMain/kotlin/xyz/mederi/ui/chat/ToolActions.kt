package xyz.mederi.ui.chat

import mederi.app.shared.generated.resources.Res
import org.jetbrains.compose.resources.StringResource
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.expandBatchToolCall
import mederi.app.shared.generated.resources.tool_action_web_search
import mederi.app.shared.generated.resources.tool_action_web_search_running
import mederi.app.shared.generated.resources.tool_action_web_fetch
import mederi.app.shared.generated.resources.tool_action_web_fetch_running
import mederi.app.shared.generated.resources.tool_action_load_skill
import mederi.app.shared.generated.resources.tool_action_load_skill_running
import mederi.app.shared.generated.resources.tool_action_unload_skill
import mederi.app.shared.generated.resources.tool_action_unload_skill_running
import mederi.app.shared.generated.resources.tool_action_context_remaining
import mederi.app.shared.generated.resources.tool_action_context_remaining_running
import mederi.app.shared.generated.resources.tool_action_new_context
import mederi.app.shared.generated.resources.tool_action_new_context_running
import mederi.app.shared.generated.resources.tool_action_plan_draft
import mederi.app.shared.generated.resources.tool_action_plan_draft_running
import mederi.app.shared.generated.resources.tool_action_plan_draft_running_target
import mederi.app.shared.generated.resources.tool_action_plan_draft_target
import mederi.app.shared.generated.resources.tool_action_plan_update
import mederi.app.shared.generated.resources.tool_action_plan_update_running
import mederi.app.shared.generated.resources.tool_action_plan_update_running_target
import mederi.app.shared.generated.resources.tool_action_plan_update_target
import mederi.app.shared.generated.resources.tool_action_generate_spec
import mederi.app.shared.generated.resources.tool_action_generate_spec_running
import mederi.app.shared.generated.resources.tool_action_generate_spec_running_target
import mederi.app.shared.generated.resources.tool_action_generate_spec_target
import mederi.app.shared.generated.resources.tool_action_write_log
import mederi.app.shared.generated.resources.tool_action_write_log_running
import mederi.app.shared.generated.resources.tool_action_converge_plan
import mederi.app.shared.generated.resources.tool_action_converge_plan_running
import mederi.app.shared.generated.resources.tool_action_update_verify
import mederi.app.shared.generated.resources.tool_action_update_verify_running
import mederi.app.shared.generated.resources.tool_action_update_verify_running_target
import mederi.app.shared.generated.resources.tool_action_update_verify_target
import mederi.app.shared.generated.resources.tool_action_subagent_status
import mederi.app.shared.generated.resources.tool_action_subagent_status_running
import mederi.app.shared.generated.resources.tool_action_subagent_stop
import mederi.app.shared.generated.resources.tool_action_subagent_stop_running
import mederi.app.shared.generated.resources.tool_action_browser_run
import mederi.app.shared.generated.resources.tool_action_browser_run_running
import mederi.app.shared.generated.resources.tool_action_browser_status
import mederi.app.shared.generated.resources.tool_action_browser_status_running
import mederi.app.shared.generated.resources.tool_action_browser_stop
import mederi.app.shared.generated.resources.tool_action_browser_stop_running
import mederi.app.shared.generated.resources.tool_action_browser_info
import mederi.app.shared.generated.resources.tool_action_browser_info_running
import mederi.app.shared.generated.resources.tool_action_list_processes
import mederi.app.shared.generated.resources.tool_action_list_processes_running
import mederi.app.shared.generated.resources.tool_action_stop_process
import mederi.app.shared.generated.resources.tool_action_stop_process_running
import mederi.app.shared.generated.resources.tool_action_set_timer
import mederi.app.shared.generated.resources.tool_action_set_timer_running
import mederi.app.shared.generated.resources.tool_action_subagent_research
import mederi.app.shared.generated.resources.tool_action_subagent_research_running
import mederi.app.shared.generated.resources.tool_action_query_plans
import mederi.app.shared.generated.resources.tool_action_query_plans_running
import mederi.app.shared.generated.resources.tool_action_query_plans_many
import mederi.app.shared.generated.resources.tool_action_kanban_list
import mederi.app.shared.generated.resources.tool_action_kanban_list_running
import mederi.app.shared.generated.resources.tool_action_kanban_list_many
import mederi.app.shared.generated.resources.tool_action_kanban_detail
import mederi.app.shared.generated.resources.tool_action_kanban_detail_running
import mederi.app.shared.generated.resources.tool_action_kanban_detail_many
import mederi.app.shared.generated.resources.tool_action_kanban_add
import mederi.app.shared.generated.resources.tool_action_kanban_add_running
import mederi.app.shared.generated.resources.tool_action_kanban_add_many
import mederi.app.shared.generated.resources.tool_action_kanban_update
import mederi.app.shared.generated.resources.tool_action_kanban_update_running
import mederi.app.shared.generated.resources.tool_action_kanban_update_many
import mederi.app.shared.generated.resources.tool_action_kanban_status
import mederi.app.shared.generated.resources.tool_action_kanban_status_running
import mederi.app.shared.generated.resources.tool_action_kanban_status_many
import mederi.app.shared.generated.resources.tool_action_kanban_delete
import mederi.app.shared.generated.resources.tool_action_kanban_delete_running
import mederi.app.shared.generated.resources.tool_action_kanban_delete_many
import mederi.app.shared.generated.resources.tool_action_kanban_other
import mederi.app.shared.generated.resources.tool_action_kanban_other_running
import mederi.app.shared.generated.resources.tool_action_kanban_other_many
import mederi.app.shared.generated.resources.tool_action_write
import mederi.app.shared.generated.resources.tool_action_write_running
import mederi.app.shared.generated.resources.tool_action_write_many
import mederi.app.shared.generated.resources.tool_action_patch
import mederi.app.shared.generated.resources.tool_action_patch_running
import mederi.app.shared.generated.resources.tool_action_patch_many
import mederi.app.shared.generated.resources.tool_action_batch
import mederi.app.shared.generated.resources.tool_action_batch_running
import mederi.app.shared.generated.resources.tool_action_batch_many
import mederi.app.shared.generated.resources.tool_action_ask_answered
import mederi.app.shared.generated.resources.tool_action_ask_answered_many
import mederi.app.shared.generated.resources.tool_action_ask_unanswered
import mederi.app.shared.generated.resources.tool_action_ask_declined
import mederi.app.shared.generated.resources.tool_action_ask_failed
import mederi.app.shared.generated.resources.tool_action_ask_running
import mederi.app.shared.generated.resources.tool_action_failed_suffix
import mederi.app.shared.generated.resources.tool_action_run_one
import mederi.app.shared.generated.resources.tool_action_run_many
import mederi.app.shared.generated.resources.tool_action_run_running
import mederi.app.shared.generated.resources.tool_action_run_running_target
import mederi.app.shared.generated.resources.tool_action_run_target
import mederi.app.shared.generated.resources.tool_action_read_one
import mederi.app.shared.generated.resources.tool_action_read_many
import mederi.app.shared.generated.resources.tool_action_read_running
import mederi.app.shared.generated.resources.tool_action_read_running_target
import mederi.app.shared.generated.resources.tool_action_read_target
import mederi.app.shared.generated.resources.tool_action_edit_one
import mederi.app.shared.generated.resources.tool_action_edit_many
import mederi.app.shared.generated.resources.tool_action_edit_running
import mederi.app.shared.generated.resources.tool_action_edit_running_target
import mederi.app.shared.generated.resources.tool_action_edit_target
import mederi.app.shared.generated.resources.tool_action_search_one
import mederi.app.shared.generated.resources.tool_action_search_many
import mederi.app.shared.generated.resources.tool_action_search_running
import mederi.app.shared.generated.resources.tool_action_search_running_target
import mederi.app.shared.generated.resources.tool_action_search_target
import mederi.app.shared.generated.resources.tool_action_list_one
import mederi.app.shared.generated.resources.tool_action_list_many
import mederi.app.shared.generated.resources.tool_action_list_running
import mederi.app.shared.generated.resources.tool_action_list_running_target
import mederi.app.shared.generated.resources.tool_action_list_target
import mederi.app.shared.generated.resources.tool_action_subagent_one
import mederi.app.shared.generated.resources.tool_action_subagent_many
import mederi.app.shared.generated.resources.tool_action_subagent_running
import mederi.app.shared.generated.resources.tool_action_subagent_target
import mederi.app.shared.generated.resources.tool_action_mcp_one
import mederi.app.shared.generated.resources.tool_action_mcp_many
import mederi.app.shared.generated.resources.tool_action_mcp_running
import mederi.app.shared.generated.resources.tool_action_mcp_running_target
import mederi.app.shared.generated.resources.tool_action_mcp_target
import mederi.app.shared.generated.resources.tool_action_todo_one
import mederi.app.shared.generated.resources.tool_action_todo_many
import mederi.app.shared.generated.resources.tool_action_todo_running
import mederi.app.shared.generated.resources.tool_action_verify_one
import mederi.app.shared.generated.resources.tool_action_verify_many
import mederi.app.shared.generated.resources.tool_action_verify_running
import mederi.app.shared.generated.resources.tool_action_verify_running_target
import mederi.app.shared.generated.resources.tool_action_verify_target
import mederi.app.shared.generated.resources.tool_action_other_one
import mederi.app.shared.generated.resources.tool_action_other_many
import mederi.app.shared.generated.resources.tool_action_other_running
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.Composable

/** 工具时间线的动作分类与本地化文案。 */
enum class ToolActionKind(
    internal val completedLabel: StringResource? = null,
    internal val runningLabel: StringResource? = null,
    internal val completedTargetLabel: StringResource? = null,
    internal val runningTargetLabel: StringResource? = null,
    internal val completedManyLabel: StringResource? = null,
) {
    COMMAND, READ, EDIT, SEARCH, LIST, SUBAGENT, MCP, ASK, TODO, VERIFY, OTHER,
    WEB_SEARCH(Res.string.tool_action_web_search, Res.string.tool_action_web_search_running),
    WEB_FETCH(Res.string.tool_action_web_fetch, Res.string.tool_action_web_fetch_running),
    LOAD_SKILL(Res.string.tool_action_load_skill, Res.string.tool_action_load_skill_running),
    UNLOAD_SKILL(Res.string.tool_action_unload_skill, Res.string.tool_action_unload_skill_running),
    CONTEXT_REMAINING(Res.string.tool_action_context_remaining, Res.string.tool_action_context_remaining_running),
    NEW_CONTEXT(Res.string.tool_action_new_context, Res.string.tool_action_new_context_running),
    PLAN_DRAFT(
        Res.string.tool_action_plan_draft, Res.string.tool_action_plan_draft_running,
        Res.string.tool_action_plan_draft_target, Res.string.tool_action_plan_draft_running_target,
    ),
    PLAN_UPDATE(
        Res.string.tool_action_plan_update, Res.string.tool_action_plan_update_running,
        Res.string.tool_action_plan_update_target, Res.string.tool_action_plan_update_running_target,
    ),
    GENERATE_SPEC(
        Res.string.tool_action_generate_spec, Res.string.tool_action_generate_spec_running,
        Res.string.tool_action_generate_spec_target, Res.string.tool_action_generate_spec_running_target,
    ),
    WRITE_LOG(Res.string.tool_action_write_log, Res.string.tool_action_write_log_running),
    CONVERGE_PLAN(Res.string.tool_action_converge_plan, Res.string.tool_action_converge_plan_running),
    UPDATE_VERIFY(
        Res.string.tool_action_update_verify, Res.string.tool_action_update_verify_running,
        Res.string.tool_action_update_verify_target, Res.string.tool_action_update_verify_running_target,
    ),
    SUBAGENT_STATUS(Res.string.tool_action_subagent_status, Res.string.tool_action_subagent_status_running),
    SUBAGENT_STOP(Res.string.tool_action_subagent_stop, Res.string.tool_action_subagent_stop_running),
    BROWSER_RUN(Res.string.tool_action_browser_run, Res.string.tool_action_browser_run_running),
    BROWSER_STATUS(Res.string.tool_action_browser_status, Res.string.tool_action_browser_status_running),
    BROWSER_STOP(Res.string.tool_action_browser_stop, Res.string.tool_action_browser_stop_running),
    BROWSER_INFO(Res.string.tool_action_browser_info, Res.string.tool_action_browser_info_running),
    LIST_PROCESSES(Res.string.tool_action_list_processes, Res.string.tool_action_list_processes_running),
    STOP_PROCESS(Res.string.tool_action_stop_process, Res.string.tool_action_stop_process_running),
    SET_TIMER(Res.string.tool_action_set_timer, Res.string.tool_action_set_timer_running),
    SUBAGENT_RESEARCH(Res.string.tool_action_subagent_research, Res.string.tool_action_subagent_research_running),
    QUERY_PLANS(
        Res.string.tool_action_query_plans, Res.string.tool_action_query_plans_running,
        completedManyLabel = Res.string.tool_action_query_plans_many,
    ),
    KANBAN_LIST(
        Res.string.tool_action_kanban_list, Res.string.tool_action_kanban_list_running,
        completedManyLabel = Res.string.tool_action_kanban_list_many,
    ),
    KANBAN_DETAIL(
        Res.string.tool_action_kanban_detail, Res.string.tool_action_kanban_detail_running,
        completedManyLabel = Res.string.tool_action_kanban_detail_many,
    ),
    KANBAN_ADD(
        Res.string.tool_action_kanban_add, Res.string.tool_action_kanban_add_running,
        completedManyLabel = Res.string.tool_action_kanban_add_many,
    ),
    KANBAN_UPDATE(
        Res.string.tool_action_kanban_update, Res.string.tool_action_kanban_update_running,
        completedManyLabel = Res.string.tool_action_kanban_update_many,
    ),
    KANBAN_STATUS(
        Res.string.tool_action_kanban_status, Res.string.tool_action_kanban_status_running,
        completedManyLabel = Res.string.tool_action_kanban_status_many,
    ),
    KANBAN_DELETE(
        Res.string.tool_action_kanban_delete, Res.string.tool_action_kanban_delete_running,
        completedManyLabel = Res.string.tool_action_kanban_delete_many,
    ),
    KANBAN_OTHER(
        Res.string.tool_action_kanban_other, Res.string.tool_action_kanban_other_running,
        completedManyLabel = Res.string.tool_action_kanban_other_many,
    ),
    WRITE_FILE(
        Res.string.tool_action_write, Res.string.tool_action_write_running,
        completedManyLabel = Res.string.tool_action_write_many,
    ),
    APPLY_PATCH(
        Res.string.tool_action_patch, Res.string.tool_action_patch_running,
        completedManyLabel = Res.string.tool_action_patch_many,
    ),
    BATCH(
        Res.string.tool_action_batch, Res.string.tool_action_batch_running,
        completedManyLabel = Res.string.tool_action_batch_many,
    ),
}

/** 对内置工具及已知历史别名按实际动作分类。 */
fun classifyToolAction(name: String): ToolActionKind {
    return when (val normalized = name.lowercase()) {
        "bash", "run_command", "exec_command" -> ToolActionKind.COMMAND
        "read_file", "view_file", "cat", "office_read" -> ToolActionKind.READ
        "write_file" -> ToolActionKind.WRITE_FILE
        "edit_file", "replace_file", "office_write" -> ToolActionKind.EDIT
        "apply_patch" -> ToolActionKind.APPLY_PATCH
        "grep", "grep_search", "search_code", "find_files" -> ToolActionKind.SEARCH
        "list_directory", "list_dir", "tree" -> ToolActionKind.LIST
        "query_plans" -> ToolActionKind.QUERY_PLANS
        "kanban_tool" -> ToolActionKind.KANBAN_OTHER
        "batch" -> ToolActionKind.BATCH
        "subagent", "spawn_agent" -> ToolActionKind.SUBAGENT
        "spawn_researcher" -> ToolActionKind.SUBAGENT_RESEARCH
        "agent_status" -> ToolActionKind.SUBAGENT_STATUS
        "stop_agent" -> ToolActionKind.SUBAGENT_STOP
        "ask", "ask_user", "ask_question" -> ToolActionKind.ASK
        "verify_subtask" -> ToolActionKind.VERIFY
        "update_todo", "session_todo" -> ToolActionKind.TODO
        "web_search" -> ToolActionKind.WEB_SEARCH
        "web_fetch" -> ToolActionKind.WEB_FETCH
        "load_skill" -> ToolActionKind.LOAD_SKILL
        "unload_skill" -> ToolActionKind.UNLOAD_SKILL
        "get_context_remaining" -> ToolActionKind.CONTEXT_REMAINING
        "new_context" -> ToolActionKind.NEW_CONTEXT
        "write_plan", "create_plan" -> ToolActionKind.PLAN_DRAFT
        "generate_spec" -> ToolActionKind.GENERATE_SPEC
        "write_log" -> ToolActionKind.WRITE_LOG
        "converge_plan" -> ToolActionKind.CONVERGE_PLAN
        "update_verify", "update_verification" -> ToolActionKind.UPDATE_VERIFY
        "run_browser_task" -> ToolActionKind.BROWSER_RUN
        "browser_task_status" -> ToolActionKind.BROWSER_STATUS
        "stop_browser_task" -> ToolActionKind.BROWSER_STOP
        "browser_info" -> ToolActionKind.BROWSER_INFO
        "list_processes" -> ToolActionKind.LIST_PROCESSES
        "stop_process" -> ToolActionKind.STOP_PROCESS
        "set_timer" -> ToolActionKind.SET_TIMER
        else -> if (normalized.startsWith("mcp_")) ToolActionKind.MCP else ToolActionKind.OTHER
    }
}

internal fun classifyToolAction(call: ToolCallUi): ToolActionKind {
    val input = when (val state = call.state) {
        is ToolCallState.Pending -> state.input
        is ToolCallState.Running -> state.input
        is ToolCallState.Completed -> state.input
        is ToolCallState.Failed -> state.input
    }
    return when (call.name.lowercase()) {
        "subagent" -> when (input["action"]) {
            "SPAWN" -> ToolActionKind.SUBAGENT
            "SPAWN_RESEARCHER" -> ToolActionKind.SUBAGENT_RESEARCH
            "STATUS" -> ToolActionKind.SUBAGENT_STATUS
            "STOP" -> ToolActionKind.SUBAGENT_STOP
            else -> ToolActionKind.OTHER
        }
        "browser" -> when (input["action"]) {
            "RUN" -> ToolActionKind.BROWSER_RUN
            "STATUS" -> ToolActionKind.BROWSER_STATUS
            "STOP" -> ToolActionKind.BROWSER_STOP
            "INFO" -> ToolActionKind.BROWSER_INFO
            else -> ToolActionKind.OTHER
        }
        "write_plan" -> if (input["planId"].isNullOrBlank()) ToolActionKind.PLAN_DRAFT else ToolActionKind.PLAN_UPDATE
        "kanban_tool" -> when (input["operation"]?.trim()?.lowercase()) {
            "list", "list_done" -> ToolActionKind.KANBAN_LIST
            "detail", "get" -> ToolActionKind.KANBAN_DETAIL
            "add" -> ToolActionKind.KANBAN_ADD
            "update" -> ToolActionKind.KANBAN_UPDATE
            "status" -> ToolActionKind.KANBAN_STATUS
            "delete" -> ToolActionKind.KANBAN_DELETE
            else -> ToolActionKind.KANBAN_OTHER
        }
        else -> classifyToolAction(call.name)
    }
}

/**
 * 连续同类工具动作聚合组。
 */
data class ToolActionGroup(
    val kind: ToolActionKind,
    val calls: List<ToolCallUi>,
)

/**
 * 将工具调用列表转换为单项动作组（严格保持时序不汇总，如实展示每个工具调用）。
 */
fun groupToolCallsByAction(calls: List<ToolCallUi>): List<ToolActionGroup> {
    return calls.flatMap { expandBatchToolCall(it) }.map { call ->
        ToolActionGroup(classifyToolAction(call), listOf(call))
    }
}

/**
 * 工具动作行的唯一标题口径：老 UI 与 ArUI 共用。
 *
 * ASK 单独按问答状态显示；其余按「进行态 → 带目标的完成态 → 带资源文案的完成态 → 单条 → 多条」取值，
 * 失败统一追加后缀。展示文案全部来自资源，原始工具名只在展开明细里出现。
 */
@Composable
internal fun toolActionTitle(
    group: ToolActionGroup,
    isFailed: Boolean,
    isRunning: Boolean,
    singleTarget: String? = group.calls.firstOrNull()?.target?.trim()?.takeIf { it.isNotBlank() },
    answeredQuestionCount: Int = 0,
    isAskDeclined: Boolean = false,
): String {
    val count = group.calls.size.coerceAtLeast(1)
    if (group.kind == ToolActionKind.ASK) {
        return when {
            isFailed -> stringResource(Res.string.tool_action_ask_failed)
            isRunning -> toolActionRunningTitle(group, singleTarget)
            answeredQuestionCount > 1 -> stringResource(Res.string.tool_action_ask_answered_many, answeredQuestionCount)
            answeredQuestionCount == 1 -> stringResource(Res.string.tool_action_ask_answered)
            isAskDeclined -> stringResource(Res.string.tool_action_ask_declined)
            else -> stringResource(Res.string.tool_action_ask_unanswered)
        }
    }

    val completedTargetLabel = group.kind.completedTargetLabel
    val base = when {
        isRunning -> toolActionRunningTitle(group, singleTarget)
        completedTargetLabel != null && singleTarget != null -> stringResource(completedTargetLabel, singleTarget)
        group.kind.completedManyLabel != null && count > 1 -> stringResource(group.kind.completedManyLabel, count)
        group.kind.completedLabel != null -> stringResource(group.kind.completedLabel)
        count == 1 -> when (group.kind) {
            ToolActionKind.COMMAND -> singleTarget?.let { stringResource(Res.string.tool_action_run_target, it) }
                ?: stringResource(Res.string.tool_action_run_one)
            ToolActionKind.READ -> singleTarget?.let { stringResource(Res.string.tool_action_read_target, it) }
                ?: stringResource(Res.string.tool_action_read_one)
            ToolActionKind.EDIT -> singleTarget?.let { stringResource(Res.string.tool_action_edit_target, it) }
                ?: stringResource(Res.string.tool_action_edit_one)
            ToolActionKind.SEARCH -> singleTarget?.let { stringResource(Res.string.tool_action_search_target, it) }
                ?: stringResource(Res.string.tool_action_search_one)
            ToolActionKind.LIST -> singleTarget?.let { stringResource(Res.string.tool_action_list_target, it) }
                ?: stringResource(Res.string.tool_action_list_one)
            ToolActionKind.SUBAGENT -> singleTarget?.let { stringResource(Res.string.tool_action_subagent_target, it) }
                ?: stringResource(Res.string.tool_action_subagent_one)
            ToolActionKind.MCP -> singleTarget?.let { stringResource(Res.string.tool_action_mcp_target, it) }
                ?: stringResource(Res.string.tool_action_mcp_one)
            ToolActionKind.TODO -> stringResource(Res.string.tool_action_todo_one)
            ToolActionKind.VERIFY -> singleTarget?.let { stringResource(Res.string.tool_action_verify_target, it) }
                ?: stringResource(Res.string.tool_action_verify_one)
            else -> stringResource(Res.string.tool_action_other_one)
        }
        else -> when (group.kind) {
            ToolActionKind.COMMAND -> stringResource(Res.string.tool_action_run_many, count)
            ToolActionKind.READ -> stringResource(Res.string.tool_action_read_many, count)
            ToolActionKind.EDIT -> stringResource(Res.string.tool_action_edit_many, count)
            ToolActionKind.SEARCH -> stringResource(Res.string.tool_action_search_many, count)
            ToolActionKind.LIST -> stringResource(Res.string.tool_action_list_many, count)
            ToolActionKind.SUBAGENT -> stringResource(Res.string.tool_action_subagent_many, count)
            ToolActionKind.MCP -> stringResource(Res.string.tool_action_mcp_many, count)
            ToolActionKind.TODO -> stringResource(Res.string.tool_action_todo_many, count)
            ToolActionKind.VERIFY -> stringResource(Res.string.tool_action_verify_many, count)
            else -> stringResource(Res.string.tool_action_other_many, count)
        }
    }

    return if (isFailed) "$base ${stringResource(Res.string.tool_action_failed_suffix)}" else base
}

/** 工具行与工作过程活动摘要共用的进行态文案（与老 UI 折叠器同一口径）。 */
@Composable
internal fun toolActionRunningTitle(
    group: ToolActionGroup,
    singleTarget: String? = group.calls.firstOrNull()?.target?.trim()?.takeIf { it.isNotBlank() },
): String {
    val runningTargetLabel = group.kind.runningTargetLabel
    if (runningTargetLabel != null && singleTarget != null) return stringResource(runningTargetLabel, singleTarget)
    group.kind.runningLabel?.let { return stringResource(it) }
    return when (group.kind) {
        ToolActionKind.COMMAND -> singleTarget?.let { stringResource(Res.string.tool_action_run_running_target, it) }
            ?: stringResource(Res.string.tool_action_run_running)
        ToolActionKind.READ -> singleTarget?.let { stringResource(Res.string.tool_action_read_running_target, it) }
            ?: stringResource(Res.string.tool_action_read_running)
        ToolActionKind.EDIT -> singleTarget?.let { stringResource(Res.string.tool_action_edit_running_target, it) }
            ?: stringResource(Res.string.tool_action_edit_running)
        ToolActionKind.SEARCH -> singleTarget?.let { stringResource(Res.string.tool_action_search_running_target, it) }
            ?: stringResource(Res.string.tool_action_search_running)
        ToolActionKind.LIST -> singleTarget?.let { stringResource(Res.string.tool_action_list_running_target, it) }
            ?: stringResource(Res.string.tool_action_list_running)
        ToolActionKind.SUBAGENT -> stringResource(Res.string.tool_action_subagent_running)
        ToolActionKind.MCP -> singleTarget?.let { stringResource(Res.string.tool_action_mcp_running_target, it) }
            ?: stringResource(Res.string.tool_action_mcp_running)
        ToolActionKind.ASK -> stringResource(Res.string.tool_action_ask_running)
        ToolActionKind.TODO -> stringResource(Res.string.tool_action_todo_running)
        ToolActionKind.VERIFY -> singleTarget?.let { stringResource(Res.string.tool_action_verify_running_target, it) }
            ?: stringResource(Res.string.tool_action_verify_running)
        else -> stringResource(Res.string.tool_action_other_running)
    }
}
