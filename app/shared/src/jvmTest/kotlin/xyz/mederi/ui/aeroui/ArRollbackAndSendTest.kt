package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ArRollbackAndSendTest {
    private val conversationId = ArDemoFixtures.sampleSessions.first().id
    private val otherConversationId = ArDemoFixtures.sampleAssistantSessions.first().id

    @Test
    fun invalidReplacementLeavesMessagesAndFeedbackUntouched() = runTest {
        val repository = ArFakeRepository(backgroundScope)
        repository.sendMessage(conversationId, prompt("/demo interrupt", "target")).getOrThrow()
        val messages = repository.observeMessages(conversationId)
        val run = repository.observeConversationRun(conversationId)
        val snapshot = messages.first()
        val interrupted = run.first()
        assertNotNull(interrupted.feedback)
        val assistantReplyId = snapshot.last().id
        val replacement = prompt("修改后的要求", "replacement")

        assertTrue(repository.rollbackAndSend(conversationId, "target", prompt(" ", "blank")).isFailure)
        assertTrue(repository.rollbackAndSend(conversationId, "stale-target", replacement).isFailure)
        assertTrue(repository.rollbackAndSend(conversationId, assistantReplyId, replacement).isFailure)
        assertTrue(repository.rollbackAndSend(otherConversationId, "target", replacement).isFailure)
        assertTrue(repository.rollbackAndSend(conversationId, "target", prompt("修改后的要求", "target")).isFailure)
        assertEquals(snapshot, messages.first())
        assertEquals(interrupted, run.first())
    }

    @Test
    fun busyConversationRejectsRollbackWithoutInterruptingTheActiveTurn() = runTest {
        val repository = ArFakeRepository(backgroundScope)
        val sending = launch { repository.sendMessage(conversationId, prompt("现有请求", "target")).getOrThrow() }
        runCurrent()
        val messages = repository.observeMessages(conversationId)
        val run = repository.observeConversationRun(conversationId)
        val snapshot = messages.first()
        assertTrue(run.first().isRunning)

        assertTrue(repository.rollbackAndSend(conversationId, "target", prompt("修改后的要求", "replacement")).isFailure)
        assertEquals(snapshot, messages.first())
        assertTrue(run.first().isRunning)

        sending.join()
        assertEquals(1, messages.first().count { it.isFinalAnswer == true && it.turnId == snapshot.last().turnId })
    }

    @Test
    fun acceptedReplacementKeepsPrefixAndStartsPlaybackWhileTheCallReturns() = runTest {
        val repository = ArFakeRepository(backgroundScope)
        repository.sendMessage(conversationId, prompt("之前完成的请求", "keep")).getOrThrow()
        val messages = repository.observeMessages(conversationId)
        val run = repository.observeConversationRun(conversationId)
        val prefix = messages.first()

        repository.sendMessage(conversationId, prompt("待修改的请求", "target")).getOrThrow()
        repository.sendMessage(conversationId, prompt("/demo interrupt", "discard")).getOrThrow()
        assertNotNull(run.first().feedback)

        val input = prompt("替换请求", "replacement")
        repository.rollbackAndSend(conversationId, "target", input).getOrThrow()
        val accepted = messages.first()
        assertEquals(prefix, accepted.dropLast(1))
        val replacement = accepted.last()
        assertEquals("replacement", replacement.id)
        assertEquals("替换请求", replacement.content)
        assertTrue(replacement.isUser)
        assertTrue(run.first().isRunning)
        assertNull(run.first().feedback)
        repository.rollbackAndSend(conversationId, "target", input).getOrThrow()
        assertEquals(accepted, messages.first())

        advanceTimeBy(3050)
        runCurrent()
        val delivered = messages.first()
        assertEquals(1, delivered.count { it.id == "replacement" })
        assertEquals(1, delivered.count { it.isFinalAnswer == true && it.turnId == replacement.turnId })
        assertFalse(run.first().isRunning)
    }

    private fun prompt(text: String, id: String) =
        ChatPromptInput(text = text, model = null, agent = null, thinkingLevel = null, messageId = id)
}
