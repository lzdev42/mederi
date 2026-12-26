package xyz.mederi.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.contract.SubagentTracker
import xyz.mederi.core.contract.models.*
import xyz.mederi.ui.ChatListItem
import xyz.mederi.ui.SubagentChatItems
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 子会话使用与主会话相同的事件/消息/投影，不能重猜推理或模拟工具完成。 */
class SubagentEventParityTest {
    private fun child(type: CoreEventType, response: String? = "r1", payload: Map<String, String> = emptyMap()) =
        CoreEvent(type, "child", response, payload + ("turnId" to "work"), "2026-10-27T08:00:00Z")
    private fun delta(kind: String, content: String, response: String = "r1") =
        child(CoreEventType.MESSAGE_DELTA, response, mapOf("type" to kind, "content" to content))
    private fun base() = SubagentState("child", "parent", "RESEARCHER", "model", "Model", "HIGH",
        "investigate", null, "RUNNING", "2026-10-27T08:00:00Z")
    private fun forward(state: SubagentState, event: CoreEvent): SubagentState {
        val envelope = CoreEvent(CoreEventType.SUBAGENT_PROGRESS, "parent", payload = mapOf(
            "agentId" to "child", "eventJson" to Json.encodeToString(event)), timestamp = event.timestamp)
        return SubagentTracker.apply(mapOf("child" to state), envelope).getValue("child")
    }

    @Test
    fun retryAndFullErrorDiagnosticSurviveProgressReplayAndStaleSnapshots() {
        val diagnostic = "network diagnostic\nCaused by: java.io.EOFException\n" + "full details\n".repeat(600)
        val retry = child(CoreEventType.STATUS, null, mapOf("code" to "RETRYING", "scope" to "provider",
            "attempt" to "3", "delayMs" to "1000", "message" to "connection reset"))
        val failure = child(CoreEventType.MESSAGE_ERROR, null, mapOf("error" to "[NETWORK] EOFException",
            "errorId" to "err-detail", "fullDiagnostic" to diagnostic))
        val retrying = forward(base(), retry)
        assertTrue(retrying.statusHint.orEmpty().contains("connection reset"))
        val failed = forward(retrying, failure)
        assertEquals(diagnostic, failed.errorDiagnostic)
        assertEquals("err-detail", failed.errorId)
        assertNull(failed.statusHint)
        val replayed = SubagentTracker.replay(base().copy(status = "ERROR"), listOf(retry, failure))
        assertEquals(diagnostic, replayed.errorDiagnostic)
        val reconciled = SubagentTracker.reconcileSnapshots(listOf(base()), listOf(replayed)).single()
        assertEquals(diagnostic, reconciled.errorDiagnostic)
        assertEquals("ERROR", reconciled.status)
        val wire = Json.decodeFromString<SubagentState>(Json.encodeToString(replayed))
        assertEquals(diagnostic, wire.errorDiagnostic)
        val finishedRetry = forward(retrying, child(CoreEventType.STATUS, null, mapOf("scope" to "provider", "code" to "RETRY_FINISHED")))
        assertNull(finishedRetry.statusHint)
    }

    @Test
    fun repeatedSameNameCallsArePairedByCallIdAndKeepErrors() {
        val args1 = buildJsonObject { put("path", "first.kt") }.toString()
        val args2 = buildJsonObject { put("path", "second.kt") }.toString()
        val events = listOf(delta("response_started", ""),
            child(CoreEventType.TOOL_CALLED, payload = mapOf("toolCallId" to "one", "tool" to "read_file", "args" to args1)),
            child(CoreEventType.TOOL_CALLED, payload = mapOf("toolCallId" to "two", "tool" to "read_file", "args" to args2)),
            child(CoreEventType.TOOL_RESULT, payload = mapOf("toolCallId" to "two", "tool" to "read_file", "output" to "second failed", "isError" to "true")),
            child(CoreEventType.TOOL_RESULT, payload = mapOf("toolCallId" to "one", "tool" to "read_file", "output" to "first complete", "isError" to "false")))
        val tools = events.fold(base(), ::forward).messages.single().blocks.filterIsInstance<ChatBlock.ToolCall>()
        assertEquals(2, tools.size)
        val one = tools.single { it.id == "tool_one" }.state as ToolCallState.Completed
        val two = tools.single { it.id == "tool_two" }.state as ToolCallState.Failed
        assertEquals("first.kt", one.input["path"])
        assertEquals("first complete", one.output)
        assertEquals("second.kt", two.input["path"])
        assertEquals("second failed", two.error)
    }

    @Test
    fun hydratedMessagesIgnoreReplayedProgressWithoutDroppingNewerFrames() {
        val events = listOf(delta("response_started", ""), delta("reasoning", "plan_d87a4db4."))
        var state = SubagentTracker.replay(base(), events)
        assertEquals(2L, state.progressSequence)
        fun envelope(event: CoreEvent, sequence: Long) = CoreEvent(CoreEventType.SUBAGENT_PROGRESS, "parent", payload = mapOf(
            "agentId" to "child", "sequence" to sequence.toString(), "eventJson" to Json.encodeToString(event)))
        state = SubagentTracker.apply(mapOf("child" to state), envelope(events.last(), 2)).getValue("child")
        assertEquals("plan_d87a4db4.", state.messages.single().blocks.filterIsInstance<ChatBlock.Reasoning>().single().text)
        val next = delta("reasoning", " next")
        state = SubagentTracker.apply(mapOf("child" to state), envelope(next, 3)).getValue("child")
        assertEquals("plan_d87a4db4. next", state.messages.single().blocks.filterIsInstance<ChatBlock.Reasoning>().single().text)
        val restarted = CoreEvent(CoreEventType.SUBAGENT_STARTED, "parent", payload = mapOf("agentId" to "child"), timestamp = "older")
        val afterStartReplay = SubagentTracker.apply(mapOf("child" to state), restarted).getValue("child")
        assertEquals(state.messages, afterStartReplay.messages)
        assertEquals(3L, afterStartReplay.progressSequence)
    }

}
