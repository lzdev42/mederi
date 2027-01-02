package xyz.mederi.core.bridge

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.AgentMode
import xyz.mederi.core.contract.models.AgentOption
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CustomModelEntry
import xyz.mederi.ui.aeroui.MemoryArPreferences
import xyz.mederi.ui.aeroui.withArRealHost

/**
 * 复现：会话正在执行 bash 工具时，会话列表（aiCore.projects）里该会话的状态是什么。
 * 假模型（本地 chat/completions SSE）：第一轮返回一次 bash 工具调用（sleep 4），之后返回文本。
 */
class SessionStatusDuringToolTest {

    @Test
    fun `status during bash tool execution`(): Unit = runBlocking {
        val requests = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val requestBody = exchange.requestBody.readBytes().decodeToString()
            val index = requests.getAndIncrement()
            
            if (exchange.requestURI.path.endsWith("/models")) {
                val payload = """{"data":[{"id":"fake-model"}]}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
                return@createContext
            }
            val isTitleCall = requestBody.contains("会话标题")
            val hasToolResult = requestBody.contains("tool_call_id") || requestBody.contains("\"role\":\"tool\"")
            println("[PROBE] request#$index title=$isTitleCall toolResult=$hasToolResult")
            val chunk: String
            if (isTitleCall) {
                chunk = """{"id":"t1","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"标题"},"finish_reason":"stop"}]}"""
            } else if (!hasToolResult) {
                chunk = """
                    data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{"role":"assistant","content":null,"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"bash","arguments":"{\"command\":\"sleep 4\"}"}}]},"finish_reason":null}]}

                    data: {"id":"c1","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}

                    data: [DONE]

                """.trimIndent()
            } else {
                chunk = """
                    data: {"id":"c2","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{"role":"assistant","content":"done"},"finish_reason":null}]}

                    data: {"id":"c2","object":"chat.completion.chunk","created":1,"model":"fake-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}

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
                val provider = host.core.createCustomProvider(
                    CreateCustomProviderInput(
                        name = "FakeLocal",
                        baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                        apiKey = "fixture-key",
                        customModels = listOf(CustomModelEntry(id = "fake-model", name = "FakeModel")),
                    ),
                ).getOrThrow()
                println("[PROBE] provider=${provider.id} models=${provider.models.map { it.name }}")
                val model = withTimeout(10_000) {
                    host.core.availableModels.first { list -> list.any { it.name == "FakeModel" } }
                }.first { it.name == "FakeModel" }
                val projectId = host.createProject("StatusP")
                val conversationId = host.createConversation(projectId)
                val repository = host.repository(MemoryArPreferences())
                val itemsFlow = kotlinx.coroutines.flow.MutableStateFlow<List<xyz.mederi.ui.aeroui.ArSessionItem>>(emptyList())
                val uiJob = launch { repository.observeAllWorkSessions().collect { itemsFlow.value = it } }
                val vm = xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel(repository)
                val vmJob = launch { vm.uiState.collect {} }
                withTimeout(5_000) { while (vm.uiState.value.allWorkSessions.none { it.id == conversationId }) delay(50) }
                val sent = host.core.sendMessage(
                    conversationId,
                    ChatPromptInput(
                        text = "run a slow command",
                        model = model,
                        agent = AgentOption(id = "auto", name = "auto", description = null, mode = AgentMode.AUTONOMOUS),
                        thinkingLevel = null,
                        messageId = "m_probe_1",
                    ),
                )
                println("[PROBE] sendMessage=${sent.isSuccess} err=${sent.exceptionOrNull()}")
                fun status(): ConversationStatus? = host.core.projects.value
                    .flatMap { it.conversations }.firstOrNull { it.id == conversationId }?.status

                var sawWorking = false
                val deadline = System.currentTimeMillis() + 8_000
                while (System.currentTimeMillis() < deadline) {
                    val s = status()
                    val item = itemsFlow.value.firstOrNull { it.id == conversationId }
                    val uiItem = vm.uiState.value.allWorkSessions.firstOrNull { it.id == conversationId }
                    println("[PROBE] t=${System.currentTimeMillis() % 100_000} status=$s itemRunning=${item?.isRunning} uiRunning=${uiItem?.isRunning} requests=${requests.get()}")
                    if (s == ConversationStatus.Working) sawWorking = true
                    if (sawWorking && s == ConversationStatus.Idle && requests.get() >= 2) break
                    delay(400)
                }
                println("[PROBE] final status=${status()} sawWorking=$sawWorking requests=${requests.get()}")
                assertEquals(true, sawWorking, "bash 执行期间会话状态应为 Working")
                uiJob.cancel()
                vmJob.cancel()
                host.core.abort(conversationId)
                Unit
            }
        } finally {
            server.stop(0)
        }
    }
}
