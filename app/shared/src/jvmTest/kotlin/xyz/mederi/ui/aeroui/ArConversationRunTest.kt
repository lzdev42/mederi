package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ArConversationRunTest {
    private val conversationId = ArDemoFixtures.sampleSessions.first().id
    private val otherConversationId = ArDemoFixtures.sampleAssistantSessions.first().id

    @Test
    fun steeringUsesTheActiveTurnAndStableClientId() = runTest {
        val repository = ArFakeRepository()
        val first = launch { repository.sendMessage(conversationId, prompt("先核对项目", "prompt")).getOrThrow() }
        runCurrent()
        assertTrue(repository.observeConversationRun(conversationId).first().isRunning)
        val start = repository.observeMessages(conversationId).first().last()
        assertEquals("prompt", start.id)

        advanceTimeBy(2400)
        runCurrent()
        val steering = prompt("补充设计约束", "steering")
        repository.sendMessage(conversationId, steering).getOrThrow()
        repository.sendMessage(conversationId, steering).getOrThrow()
        assertFalse(repository.observeConversationRun(otherConversationId).first().isRunning)

        first.join()
        val turn = repository.observeMessages(conversationId).first().filter { it.turnId == start.turnId }
        assertEquals(listOf("prompt", "steering"), turn.filter { it.isUser }.map { it.id })
        assertEquals(2, turn.count { it.toolCall != null })
        assertEquals(1, turn.count { it.isFinalAnswer == true })
        assertTrue(turn.last().isFinalAnswer == true)
        assertTrue(turn.last().content.contains(steering.text))
        assertFalse(repository.observeConversationRun(conversationId).first().isRunning)
    }

    @Test
    fun abortKeepsPartialTextWithoutConfirmingDelivery() = runTest {
        val repository = ArFakeRepository()
        val running = launch { repository.sendMessage(conversationId, prompt("开始生成", "aborted")).getOrThrow() }
        advanceTimeBy(2400)
        runCurrent()
        val beforeAbort = repository.observeMessages(conversationId).first().last()
        assertTrue(beforeAbort.isStreaming)

        assertTrue(repository.abort("wrong-session").isFailure)
        assertTrue(repository.observeConversationRun(conversationId).first().isRunning)
        repository.abort(conversationId).getOrThrow()
        running.join()

        val afterAbort = repository.observeMessages(conversationId).first().last()
        assertEquals(beforeAbort.id, afterAbort.id)
        assertEquals(beforeAbort.content, afterAbort.content)
        assertFalse(afterAbort.isStreaming)
        assertFalse(afterAbort.isFinalAnswer == true)
        assertFalse(repository.observeConversationRun(conversationId).first().isRunning)
        assertNull(repository.observeConversationRun(conversationId).first().feedback)
    }

    @Test
    fun interruptionContinuesTheSameTurnAndKeepsThePreviousPartial() = runTest {
        val repository = ArFakeRepository()
        repository.sendMessage(conversationId, prompt("/demo interrupt", "interrupted")).getOrThrow()

        val beforeResume = repository.observeMessages(conversationId).first()
        val partial = beforeResume.last()
        val feedback = assertNotNull(repository.observeConversationRun(conversationId).first().feedback)
        assertTrue(feedback.isStreamInterrupted)
        assertFalse(partial.isStreaming)
        assertFalse(partial.isFinalAnswer == true)
        assertFalse(projectArConversationTimeline(beforeResume).any { it is ArTimelineItem.Process && it.key.contains(partial.turnId!!) })
        assertTrue(repository.dismissConversationFeedback(otherConversationId, feedback.id).isFailure)
        assertTrue(repository.dismissConversationFeedback(conversationId, "stale-feedback").isFailure)

        val resuming = launch { repository.sendMessage(conversationId, prompt("Continue", "continue")).getOrThrow() }
        runCurrent()
        assertNull(repository.observeConversationRun(conversationId).first().feedback)
        assertTrue(repository.observeConversationRun(conversationId).first().isRunning)
        resuming.join()

        val turn = repository.observeMessages(conversationId).first().filter { it.turnId == partial.turnId }
        assertEquals(partial, turn.single { it.id == partial.id })
        assertEquals(listOf("interrupted", "continue"), turn.filter { it.isUser }.map { it.id })
        assertEquals(2, turn.count { it.toolCall?.state is ToolCallState.Completed })
        val delivered = turn.single { it.isFinalAnswer == true }
        assertTrue(delivered.content.startsWith(partial.content))
        assertFalse(delivered.isStreaming)
        assertTrue(projectArConversationTimeline(turn).any { it is ArTimelineItem.Process })
    }

    @Test
    fun abortStopsPendingAndRunningToolsAndExecutionApprovalAcceptsOneScopedDecision() = runTest {
        val repository = ArFakeRepository()
        val running = launch { repository.sendMessage(conversationId, prompt("开始核对", "tools")).getOrThrow() }
        advanceTimeBy(900)
        runCurrent()
        val activeToolIds = repository.observeMessages(conversationId).first().mapNotNull { it.toolCall?.id }.takeLast(2)
        assertEquals(2, activeToolIds.size)
        repository.abort(conversationId).getOrThrow()
        running.join()
        val after = repository.observeMessages(conversationId).first()
        val stopped = after.mapNotNull { it.toolCall }.filter { it.id in activeToolIds }
        assertEquals(2, stopped.size)
        assertTrue(stopped.all { it.state is ToolCallState.Failed })
        val approval = after.mapNotNull { it.interaction as? ArConversationInteraction.Execution }.single()
        assertTrue(repository.resolveExecutionApproval(otherConversationId, approval.request.id, true).isFailure)
        repository.resolveExecutionApproval(conversationId, approval.request.id, false).getOrThrow()
        val decided = repository.observeMessages(conversationId).first()
            .mapNotNull { it.interaction as? ArConversationInteraction.Execution }.single()
        assertEquals(false, decided.decision)
        assertTrue(repository.resolveExecutionApproval(conversationId, approval.request.id, true).isFailure)
    }

    private fun prompt(text: String, id: String) =
        ChatPromptInput(text = text, model = null, agent = null, thinkingLevel = null, messageId = id)
}
