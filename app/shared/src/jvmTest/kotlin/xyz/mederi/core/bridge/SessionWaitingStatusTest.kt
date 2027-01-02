package xyz.mederi.core.bridge

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.AgentMode
import xyz.mederi.core.contract.models.AgentOption
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CustomModelEntry
import xyz.mederi.ui.aeroui.withArRealHost

/**
 * 等待用户状态以 core 内存真值为准：假模型调用 ask_user 挂起提问 → 列表应显示等待用户；
 * 用户回答后（core 真值消失）列表状态退出等待用户。
 */
class SessionWaitingStatusTest {

    @Test
    fun `waiting user status follows core pending question`(): Unit = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val requestBody = exchange.requestBody.readBytes().decodeToString()
            val chunk = when {
                exchange.requestURI.path.endsWith("/models") ->
                    """{"data":[{"id":"fake-model"}]}"""
                requestBody.contains("会话标题") ->
                    """{"id":"t1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"标题"},"finish_reason":"stop"}]}"""
                requestBody.contains("tool_call_id") ->
                    """
                    data: {"id":"c2","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{"role":"assistant","content":"done"},"finish_reason":null}]}

                    data: {"id":"c2","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}

                    data: [DONE]

                    """.trimIndent()
                else ->
                    """
                    data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"ask_user","arguments":"{\"questions\":[{\"id\":\"q1\",\"prompt\":\"Pick one\",\"description\":\"\",\"options\":[\"A\",\"B\"]}]}"}}]},"finish_reason":null}]}

                    data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}

                    data: [DONE]

                    """.trimIndent()
            }
            val payload = chunk.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            withArRealHost { host ->
                host.core.createCustomProvider(
                    CreateCustomProviderInput(
                        name = "FakeLocal",
                        baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                        apiKey = "fixture-key",
                        customModels = listOf(CustomModelEntry(id = "fake-model", name = "FakeModel")),
                    ),
                ).getOrThrow()
                val model = withTimeout(10_000) {
                    host.core.availableModels.first { list -> list.any { it.name == "FakeModel" } }
                }.first { it.name == "FakeModel" }
                val projectId = host.createProject("WaitP")
                val conversationId = host.createConversation(projectId)
                var questionId: String? = null
                val eventJob = launch {
                    host.core.events().collect { ev ->
                        if (ev.type.name.startsWith("QUESTION")) {
                            println("[PROBE] event type=${ev.type} payload=${ev.payload}")
                            if (ev.type.name == "QUESTION_REQUESTED") {
                                questionId = ev.payload["questionId"] ?: ev.payload["id"]
                            }
                        }
                    }
                }
                host.core.sendMessage(
                    conversationId,
                    ChatPromptInput(
                        text = "ask me something",
                        model = model,
                        agent = AgentOption(id = "auto", name = "auto", description = null, mode = AgentMode.AUTONOMOUS),
                        thinkingLevel = null,
                        messageId = "m_wait_1",
                    ),
                ).getOrThrow()
                fun status(): ConversationStatus? = host.core.projects.value
                    .flatMap { it.conversations }.firstOrNull { it.id == conversationId }?.status

                val deadline = System.currentTimeMillis() + 10_000
                while (status() != ConversationStatus.WaitingUser && System.currentTimeMillis() < deadline) delay(200)
                println("[PROBE] pending status=${status()}")
                assertEquals(ConversationStatus.WaitingUser, status(), "挂起提问期间会话应为等待用户")

                val qid = questionId
                println("[PROBE] questionId=$qid")
                val answered = if (qid != null) host.core.resolveQuestion(conversationId, qid, listOf(listOf("A")))
                    else Result.failure(IllegalStateException("no question id captured"))
                eventJob.cancel()
                println("[PROBE] resolveQuestion=${answered.isSuccess} err=${answered.exceptionOrNull()}")
                assertEquals(true, answered.isSuccess, "回答应成功")

                var after: ConversationStatus? = null
                val deadline2 = System.currentTimeMillis() + 10_000
                while (System.currentTimeMillis() < deadline2) {
                    after = status()
                    if (after != ConversationStatus.WaitingUser && after == ConversationStatus.Idle) break
                    delay(200)
                }
                println("[PROBE] after answer status=$after")
                assertNotEquals(ConversationStatus.WaitingUser, after, "回答后应退出等待用户")
                Unit
            }
        } finally {
            server.stop(0)
        }
    }
}
