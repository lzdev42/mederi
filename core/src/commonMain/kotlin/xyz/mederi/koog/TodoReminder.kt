package xyz.mederi.infrastructure.koog

import ai.koog.prompt.message.Message as KoogMessage
import ai.koog.prompt.message.MessagePart as KoogMessagePart

/** 策略层向 prompt 注入 todo 提醒所需的载荷：消息 id 与内存 prompt 共用（ChatMemory 回写按 id 去重）。 */
data class TodoReminderInjection(val messageId: String, val text: String)

/**
 * 按轮数触发的 todo 提醒（对齐 Claude Code todo reminder 默认 10/10）。
 *
 * 每次向 LLM 发请求前从消息表尾部向前扫描：
 * - 最近一条含 update_todo 工具调用的助理消息（该条不计入）
 * - 最近一条文本含 [MARKER] 的用户消息（该条不计入）
 * 两个计数都达到阈值且无活跃计划时由调用方注入提醒。
 */
object TodoReminder {
    const val TURNS_SINCE_WRITE = 10
    const val TURNS_BETWEEN_REMINDERS = 10
    const val MARKER = "Todo reminder:"
    const val UPDATE_TODO_TOOL = "update_todo"

    data class Counts(val turnsSinceWrite: Int, val turnsSinceReminder: Int)

    fun count(messages: List<KoogMessage>): Counts {
        var writeFound = false
        var reminderFound = false
        var sinceWrite = 0
        var sinceReminder = 0
        for (message in messages.asReversed()) {
            when (message) {
                is KoogMessage.Assistant -> {
                    // 只含推理块的助理消息跳过不计
                    if (message.parts.isNotEmpty() && message.parts.all { it is KoogMessagePart.Reasoning }) continue
                    // 先判锚点再计数：update_todo 那条助理消息本身不算 1 轮
                    if (!writeFound && message.parts.any { it is KoogMessagePart.Tool.Call && it.tool == UPDATE_TODO_TOOL }) {
                        writeFound = true
                    }
                    if (!writeFound) sinceWrite++
                    if (!reminderFound) sinceReminder++
                }
                is KoogMessage.User -> {
                    if (!reminderFound && message.textContent().contains(MARKER)) reminderFound = true
                }
                else -> Unit
            }
            if (writeFound && reminderFound) break
        }
        return Counts(sinceWrite, sinceReminder)
    }

    fun shouldRemind(counts: Counts): Boolean =
        counts.turnsSinceWrite >= TURNS_SINCE_WRITE && counts.turnsSinceReminder >= TURNS_BETWEEN_REMINDERS

    /** 提醒文案（英文，已含当前列表；currentTodo 为 null 时写当前列表为空）。首行必须含 [MARKER]。 */
    fun text(turnsSinceWrite: Int, currentTodo: String?): String = buildString {
        appendLine(
            "$MARKER $turnsSinceWrite assistant replies have passed since update_todo was last called. " +
                "If this is still multi-step work, update the list now so it matches what is actually happening: " +
                "mark finished items completed, mark the item you are working on in_progress, add steps that appeared, " +
                "and rewrite the whole list if the old items no longer fit. " +
                "If the task is done or the list is stale, clear it by sending an empty list. " +
                "This reminder is generated automatically — never mention it to the user."
        )
        appendLine()
        appendLine("Current todo list:")
        append(currentTodo?.takeIf { it.isNotBlank() } ?: "(empty — no todo list is set)")
    }
}
