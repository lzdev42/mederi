package xyz.mederi.ui.common

import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi

/** 子代理工具名集合（对话投影区分主代理工具与子代理调用）。 */
val SUBAGENT_TOOL_NAMES = setOf("subagent")

/** 计划创建/更新工具名集合（write_plan 为核心工具名，兼容历史/别名 create_plan）。 */
val PLAN_CREATION_TOOL_NAMES = setOf("write_plan", "create_plan")

/** 从工具参数中探测"核心目标"单行摘要（文件路径 / 命令等），供 ToolCallUi.target 使用。 */
internal fun toToolCallUi(toolCall: ChatBlock.ToolCall, snapshot: ConversationSnapshot?): ToolCallUi {
    val input = when (val s = toolCall.state) {
        is ToolCallState.Running -> s.input
        is ToolCallState.Completed -> s.input
        is ToolCallState.Failed -> s.input
        is ToolCallState.Pending -> s.input
    }
    return ToolCallUi(
        id = toolCall.id,
        name = toolCall.name,
        state = toolCall.state,
        target = probeToolTarget(toolCall.name, input, snapshot),
        isFailed = toolCall.state is ToolCallState.Failed,
    )
}

/**
 * 从 write_plan/create_plan 工具调用状态提取计划身份（planId / title）。
 *
 * 只有"确实创建或更新了计划"的调用才有身份，失败尝试一律返回 (null, null)：
 * - Completed 且输出以 Error 开头 = 校验/执行被拒，**未落盘任何计划**——若参与匹配，
 *   会被同 title 的后续成功创建"错认"，把审批卡锚到最早的失败尝试上（真实事故：
 *   Obscura 会话 12 次 write_plan 连试，6 次失败与成功共用同一 title）；
 * - Failed（参数解析失败，isError=true）同上；
 * - Running/Pending = 工具结果尚未到达或历史没有结果，按已有入参匹配；
 * - Completed 且非 Error 输出 = 成功路径（approved / auto-approved / 用户继续对话保持
 *   PENDING_APPROVAL 的中性结果），按入参 planId（更新路径）、输出 Plan ID 或 title 匹配。
 */
internal fun planCallIdentity(state: ToolCallState): Pair<String?, String?> = when (state) {
    is ToolCallState.Completed -> {
        if (state.output.startsWith("Error") || state.output.startsWith("Plan superseded")) null to null
        else {
            val idFromOutput = Regex("""Plan ID:\s*([a-zA-Z0-9_-]+)""").find(state.output)?.groupValues?.getOrNull(1)
                ?: Regex("""(plan_[a-f0-9]{8})""").find(state.output)?.groupValues?.getOrNull(1)
            (state.input["planId"] ?: idFromOutput) to state.input["title"]
        }
    }
    is ToolCallState.Running -> state.input["planId"] to state.input["title"]
    is ToolCallState.Pending -> state.input["planId"] to state.input["title"]
    is ToolCallState.Failed -> null to null
}

/** 事件消息解析数据模型 */
data class ParsedEventMessage(
    val eventType: String,
    val agentId: String,
    val status: String,
    val role: String,
    val subtaskInfo: String?,
    val reportPath: String?,
    val taskType: String?,
    val summary: String
)

private val EVENT_MESSAGE_REGEX = Regex(
    """<event_message\s+type="([^"]+)"\s+agentId="([^"]+)"\s+status="([^"]+)">([\s\S]*?)</event_message>"""
)

private val BACKGROUND_TASK_EVENT_MESSAGE_REGEX = Regex(
    """<event_message\s+type="([^"]+)"\s+taskId="([^"]+)"\s+taskType="([^"]+)"\s+status="([^"]+)">([\s\S]*?)</event_message>"""
)

/** 解析 <event_message> 标签文本 */
fun parseEventMessage(text: String): ParsedEventMessage? {
    val trimmed = text.trim()
    // 先试子代理形态（agentId 属性）
    EVENT_MESSAGE_REGEX.find(trimmed)?.let { match ->
        val eventType = match.groupValues[1]
        val agentId = match.groupValues[2]
        val status = match.groupValues[3]
        val body = match.groupValues[4]

        var role = "AGENT"
        var subtaskInfo: String? = null
        var reportPath: String? = null

        Regex("""^Role:\s*(.*)$""", RegexOption.MULTILINE).find(body)?.let { roleMatch ->
            role = roleMatch.groupValues[1].trim()
        }
        Regex("""^Subtask:\s*(.*)$""", RegexOption.MULTILINE).find(body)?.let { subtaskMatch ->
            subtaskInfo = subtaskMatch.groupValues[1].trim()
        }
        Regex("""^ReportPath:\s*(.*)$""", RegexOption.MULTILINE).find(body)?.let { reportPathMatch ->
            reportPath = reportPathMatch.groupValues[1].trim()
        }

        val summaryIdx = body.indexOf("Summary:")
        val summary = if (summaryIdx != -1) body.substring(summaryIdx + "Summary:".length).trim() else body.trim()

        return ParsedEventMessage(
            eventType = eventType, agentId = agentId, status = status,
            role = role, subtaskInfo = subtaskInfo, reportPath = reportPath,
            taskType = null, summary = summary
        )
    }
    // 再试后台任务形态（taskId/taskType 属性）
    BACKGROUND_TASK_EVENT_MESSAGE_REGEX.find(trimmed)?.let { match ->
        val eventType = match.groupValues[1]
        val taskType = match.groupValues[3]
        val status = match.groupValues[4]
        val body = match.groupValues[5].trim()

        return ParsedEventMessage(
            eventType = eventType, agentId = "", status = status,
            role = "BACKGROUND_TASK", subtaskInfo = null, reportPath = null,
            taskType = taskType, summary = body
        )
    }
    return null
}
