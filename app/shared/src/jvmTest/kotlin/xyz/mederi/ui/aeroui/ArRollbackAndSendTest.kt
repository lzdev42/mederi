package xyz.mederi.ui.aeroui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.dto.ChatPromptInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 回滚重发行为验证，宿主为真实 MederiAiCore。
 *
 * 原 Fake 的「在飞 turn / 预置 partial 文本」脚本无法由真 core 复现，相关用例退役；
 * 保留真契约可证的守卫：未知目标 / 未知会话的回滚重发必须失败且不改历史与运行态。
 */
class ArRollbackAndSendTest {

    private fun prompt(text: String) =
        ChatPromptInput(text = text, model = null, agent = null, thinkingLevel = null, messageId = null)

    @Test
    fun invalidReplacementLeavesMessagesAndFeedbackUntouched() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val conversationId = host.createConversation(projectId)
            val repository = host.repository()
            val messages = repository.observeMessages(conversationId)
            val run = repository.observeConversationRun(conversationId)
            val beforeMessages = messages.first()
            val beforeRun = run.first()

            assertTrue(repository.rollbackAndSend(conversationId, "stale-target", prompt("修改后的要求")).isFailure)
            assertTrue(repository.rollbackAndSend("missing-conversation", "stale-target", prompt("修改后的要求")).isFailure)
            assertTrue(repository.rollbackAndSend(conversationId, "stale-target", prompt(" ")).isFailure)

            assertEquals(beforeMessages, messages.first(), "失败回滚不得改动消息历史")
            assertEquals(beforeRun, run.first(), "失败回滚不得伪造运行反馈")
        }
    }
}
