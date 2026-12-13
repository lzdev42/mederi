package xyz.mederi.core.contract

import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ArUI 流尾标签的数据层契约：11 个场景全部驱动真实 [ConversationStateReducer]，
 * 断言失败则 Gradle 失败且不产生取证 JSON（脚本机器判 FAIL）。
 */
class ArWorkingLabelStateTest {

    private fun ev(type: CoreEventType, payload: Map<String, String> = emptyMap()) =
        CoreEvent(type = type, sessionId = "s", messageId = null, payload = payload)

    private fun delta(type: String, messageId: String = "r1", content: String = "") =
        CoreEvent(CoreEventType.MESSAGE_DELTA, "s", messageId, mapOf("type" to type, "content" to content))

    private fun state() = ConversationState(
        conversation = Conversation("s", "p", "test", ConversationStatus.Idle, 0L, 0L),
        messages = emptyList(),
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )

    private fun apply(vararg events: CoreEvent): ConversationState =
        events.fold(state()) { acc, e -> ConversationStateReducer.apply(acc, e) }

    private fun b(v: Boolean) = if (v) "1" else "0"

    @Test
    fun recordsWorkingLabelContractCases() {
        val cases = linkedMapOf<String, String>()

        val turnStarted = apply(ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")))
        val awaitingAfterTurnStart = b(turnStarted.awaitingModelResponse)
        assertEquals("1", awaitingAfterTurnStart, "TURN_START_SETS_AWAITING")
        cases["TURN_START_SETS_AWAITING"] = awaitingAfterTurnStart

        val steering = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            ev(CoreEventType.SESSION_UPDATED),
        )
        val awaitingAfterSteering = b(steering.awaitingModelResponse)
        assertEquals("1", awaitingAfterSteering, "STEERING_UPDATE_KEEPS_AWAITING")
        cases["STEERING_UPDATE_KEEPS_AWAITING"] = awaitingAfterSteering

        val responseStarted = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            delta("response_started"),
        )
        val awaitingAfterResponseStarted = b(responseStarted.awaitingModelResponse)
        assertEquals("1", awaitingAfterResponseStarted, "RESPONSE_STARTED_KEEPS_AWAITING")
        cases["RESPONSE_STARTED_KEEPS_AWAITING"] = awaitingAfterResponseStarted

        val textDelta = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            delta("response_started"),
            delta("text", content = "hi"),
        )
        val awaitingAfterText = b(textDelta.awaitingModelResponse)
        assertEquals("0", awaitingAfterText, "TEXT_DELTA_CLEARS_AWAITING")
        cases["TEXT_DELTA_CLEARS_AWAITING"] = awaitingAfterText

        val toolCalled = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            delta("response_started"),
            ev(
                CoreEventType.TOOL_CALLED,
                mapOf("toolCallId" to "t1", "tool" to "read_file", "args" to "{}"),
            ).copy(messageId = "r1"),
        )
        val awaitingAfterToolCall = b(toolCalled.awaitingModelResponse)
        assertEquals("0", awaitingAfterToolCall, "TOOL_CALLED_CLEARS_AWAITING")
        cases["TOOL_CALLED_CLEARS_AWAITING"] = awaitingAfterToolCall

        val providerRetry = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            ev(
                CoreEventType.STATUS,
                mapOf("scope" to "provider", "code" to "RETRYING", "attempt" to "3", "maxAttempts" to "10"),
            ),
        )
        val awaitingDuringRetry = b(providerRetry.awaitingModelResponse)
        assertEquals("1", awaitingDuringRetry, "PROVIDER_RETRY_KEEPS_AWAITING")
        cases["PROVIDER_RETRY_KEEPS_AWAITING"] = awaitingDuringRetry

        val errored = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            ev(CoreEventType.MESSAGE_ERROR, mapOf("error" to "boom", "finalStatus" to "ERROR")),
        )
        val awaitingAfterError = b(errored.awaitingModelResponse)
        assertEquals("0", awaitingAfterError, "ERROR_CLEARS_AWAITING")
        cases["ERROR_CLEARS_AWAITING"] = awaitingAfterError

        val compactionRunning = apply(
            ev(CoreEventType.STATUS, mapOf("scope" to "compaction", "code" to "RUNNING")),
        )
        val runningFlag = b(compactionRunning.compactionRunning)
        assertEquals("1", runningFlag, "COMPACTION_RUNNING_SETS_FLAG")
        cases["COMPACTION_RUNNING_SETS_FLAG"] = runningFlag

        val compactionIdle = apply(
            ev(CoreEventType.STATUS, mapOf("scope" to "compaction", "code" to "RUNNING")),
            ev(CoreEventType.STATUS, mapOf("scope" to "compaction", "code" to "IDLE")),
        )
        val idleFlag = b(compactionIdle.compactionRunning)
        assertEquals("0", idleFlag, "COMPACTION_IDLE_CLEARS_FLAG")
        cases["COMPACTION_IDLE_CLEARS_FLAG"] = idleFlag

        val staleCompaction = apply(
            ev(CoreEventType.STATUS, mapOf("scope" to "compaction", "code" to "RUNNING")),
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
        )
        val staleFlag = b(staleCompaction.compactionRunning)
        assertEquals("0", staleFlag, "TURN_START_CLEARS_STALE_COMPACTION")
        cases["TURN_START_CLEARS_STALE_COMPACTION"] = staleFlag

        val completed = apply(
            ev(CoreEventType.SESSION_UPDATED, mapOf("turnStarted" to "true")),
            ev(CoreEventType.STATUS, mapOf("scope" to "compaction", "code" to "RUNNING")),
            ev(CoreEventType.MESSAGE_COMPLETED, mapOf("turnId" to "turn")),
        )
        val bothFlags = "${b(completed.awaitingModelResponse)},${b(completed.compactionRunning)}"
        assertEquals("0,0", bothFlags, "COMPLETE_CLEARS_BOTH_FLAGS")
        cases["COMPLETE_CLEARS_BOTH_FLAGS"] = bothFlags

        val json = cases.entries.joinToString(separator = ",", prefix = "{", postfix = "}") {
            "\"${it.key}\":\"${it.value}\""
        }
        var root = File(".").absoluteFile
        while (!File(root, "settings.gradle.kts").exists()) {
            root = root.parentFile ?: error("settings.gradle.kts not found from ${File(".").absoluteFile}")
        }
        val out = File(root, "app/shared/build/verify/ar-working-label-state-cases.json")
        out.parentFile.mkdirs()
        out.writeText(json + "\n")
    }
}
