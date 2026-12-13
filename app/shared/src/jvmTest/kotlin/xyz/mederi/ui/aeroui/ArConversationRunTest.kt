package xyz.mederi.ui.aeroui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.models.ConversationStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 会话运行域行为验证，宿主为真实 MederiAiCore。
 *
 * Fake 的脚本化流式回复 / 中断重放不是真域行为（core 的回复由 LLM 驱动），相关用例永久退役；
 * 这里断言真 core 可证的运行态：空闲会话不伪造运行中/反馈、未知会话发送与中止必须失败。
 */
class ArConversationRunTest {

    private fun prompt(text: String) =
        ChatPromptInput(text = text, model = null, agent = null, thinkingLevel = null, messageId = null)

    @Test
    fun idleConversationHasNoRunningOrFeedbackState() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val conversationId = host.createConversation(projectId)
            val repository = host.repository()

            assertEquals(ConversationStatus.Idle, host.core.getSnapshot(conversationId).getOrThrow().conversation.status)
            val run = repository.observeConversationRun(conversationId).first()
            assertFalse(run.isRunning, "真 core 空闲会话不得报运行中")
            assertFalse(run.isSending)
            assertNull(run.feedback, "无错误事件时不得伪造反馈条")
            assertTrue(repository.observeMessages(conversationId).first().isEmpty())

            repository.abort(conversationId).getOrThrow()
            assertFalse(repository.observeConversationRun(conversationId).first().isRunning)
        }
    }

    @Test
    fun unknownConversationRejectsSendWhileAbortIsIdempotent() = runBlocking {
        withArRealHost { host ->
            val repository = host.repository()
            assertTrue(host.core.sendMessage("missing-conversation", prompt("测试")).isFailure)
            // 真 core 的 abort 对未知会话幂等成功（无在飞 turn 可停），不伪造失败
            repository.abort("missing-conversation").getOrThrow()
            assertTrue(repository.rollbackAndSend("missing-conversation", "missing-message", prompt("测试")).isFailure)
        }
    }
}
