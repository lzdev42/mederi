package xyz.mederi.provider.infrastructure.koog.sanitize

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import ai.koog.http.client.KoogHttpClient
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAIChatParams
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamFunction
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIStreamToolCall
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.params.LLMParams
import ai.koog.utils.time.KoogClock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import xyz.mederi.debug.ErrorCategory
import xyz.mederi.debug.ErrorCollector

/**
 * 验证流式路径 [MederiOpenAILLMClient.processStreamingFlow] 把 usage 的 cached_tokens
 * 写进 End 帧的 metaInfo.metadata（修复前流式走父类 createMetaInfo 不写 cached，导致
 * Message.cachedTokens 常态 null）。
 *
 * 直接驱动 processStreamingFlow（internal），不经 HTTP——但父类构造期 createConfiguredHttpClient
 * 会调 factory.create，故需一个返回 fake client 的 factory。
 */
class MederiOpenAILLMClientTest {

    @Test
    fun `invalid outbound tool arguments report fields without values`() {
        val tool = ToolDescriptor(
            name = "private-tool-name",
            description = "Test tool",
            requiredParameters = listOf(ToolParameterDescriptor("title", "Title", ToolParameterType.String)),
        )
        val call = MessagePart.Tool.Call(
            id = "private-call-id",
            tool = tool.name,
            args = """{"title":"private-outbound-value","private-outbound-key":"other-value" "trailing":0}""",
        )
        val prompt = Prompt(listOf(Message.Assistant(call, ResponseMetaInfo.create(KoogClock.System))), "sess-1")
        val error = assertFailsWith<SerializationException> {
            makeClient().buildResponsesRequestJson(prompt, responsesTestModel, listOf(tool), stream = false)
        }
        val record = ErrorCollector.collect(error)
        assertEquals(ErrorCategory.SERIALIZATION, record.category)
        assertContains(record.fullDiagnostic, "[FATAL] SERIALIZATION / UNKNOWN")
        assertContains(record.fullDiagnostic, "Exception chain (innermost):")
        listOf(tool.name, call.id!!, "private-outbound-key", "private-outbound-value", "other-value").forEach { secret ->
            assertTrue(record.toPayload().values.none { secret in it })
        }
    }

    @Test
    fun `invalid inbound response reports only schema fields`() = runBlocking {
        val body = """{"status":"private-inbound-value","private-inbound-key":true,"output":[}"""
        val error = assertFailsWith<SerializationException> {
            responsesClient { body }.execute(Prompt(emptyList(), "sess-1"), responsesTestModel, emptyList())
        }
        val record = ErrorCollector.collect(error)
        assertEquals(ErrorCategory.SERIALIZATION, record.category)
        assertContains(record.fullDiagnostic, "Invalid provider JSON")
        assertTrue(record.toPayload().values.none { "private-inbound" in it })
    }

    @Test
    fun `malformed SSE reports the failing data event rather than the prior one`() = runBlocking {
        val client = responsesClient(sseLines = listOf(
            """data: {"type":"response.reasoning_text.delta","delta":"private-previous-value"}""",
            """data: {"type":"private-failing-type","item_id":"private-failing-id","private-failing-key":true,"response":[}""",
        ))
        val error = kotlin.test.assertFails {
            client.executeStreaming(Prompt(emptyList(), "sess-1"), responsesTestModel, emptyList()).toList()
        }
        val record = ErrorCollector.collect(error)
        assertEquals(ErrorCategory.SERIALIZATION, record.category)
        assertContains(record.fullDiagnostic, "Invalid provider JSON")
        assertTrue(record.toPayload().values.none { "private-" in it })
    }

    @Test
    fun `stream error preserves original payload classification and retry eligibility`() {
        val raw = """{"id":"gen-failed","error":{"code":429,"message":"Rate limit exceeded","metadata":{"provider_name":"upstream","raw":"${"detail".repeat(200)}"}},"choices":[{"index":0,"delta":{},"finish_reason":"error"}]}"""
        val error = kotlin.test.assertFails { makeClient().checkChatResponseError(raw) }
        val record = xyz.mederi.debug.ErrorCollector.collect(error)
        assertEquals(xyz.mederi.debug.ErrorCategory.RATE_LIMIT, record.category)
        assertEquals(429, record.httpStatusCode)
        assertEquals(raw, record.errorBody)
        kotlin.test.assertTrue(record.fullDiagnostic.contains("Rate limit exceeded"))
        kotlin.test.assertTrue(record.toPayload()["errorBody"] == raw)
        kotlin.test.assertTrue(xyz.mederi.provider.infrastructure.koog.retry.RetryableLLMClient.isTransientError(error))
        val report = xyz.mederi.tools.subagent.subagentErrorReport(record.toPayload())
        kotlin.test.assertTrue(report.contains(raw))
    }

    @Test
    fun `responses failures retain raw nested and standalone errors`() {
        for (raw in listOf(
            """{"type":"response.failed","response":{"status":"failed","error":{"code":"server_error","message":"Upstream unavailable","metadata":{"trace":"original"}}}}""",
            """{"type":"error","code":"invalid_request","message":"Original standalone message"}""",
            """{"status":"failed","error":{"code":"server_error","message":"Non-streaming original error"}}"""
        )) {
            val error = kotlin.test.assertFails { makeClient().checkResponsesResponseError(raw) }
            val record = xyz.mederi.debug.ErrorCollector.collect(error)
            assertEquals(raw, record.errorBody)
            assertEquals(raw, record.toPayload()["errorBody"])
            kotlin.test.assertTrue(xyz.mederi.tools.subagent.subagentErrorReport(record.toPayload()).contains(raw))
        }
    }

    @Test
    fun `error only frame without numeric code keeps original reason`() {
        val raw = """{"error":{"code":"provider_failed","message":"Upstream disconnected","metadata":{"trace_id":"trace-original"}}}"""
        val error = kotlin.test.assertFails { makeClient().checkChatResponseError(raw) }
        val record = xyz.mederi.debug.ErrorCollector.collect(error)
        assertEquals(xyz.mederi.debug.ErrorCategory.API, record.category)
        assertNull(record.httpStatusCode)
        assertEquals(raw, record.errorBody)
        assertEquals("Upstream disconnected", record.serverMessage)
        kotlin.test.assertTrue(record.fullDiagnostic.contains("Upstream disconnected"))
    }

    @Test
    fun `choice error and missing error details both preserve response`() {
        for (raw in listOf(
            """{"choices":[{"finish_reason":"error","error":{"code":502,"message":"Upstream failed"}}]}""",
            """{"id":"gen-no-detail","choices":[{"finish_reason":"error"}]}"""
        )) {
            val error = kotlin.test.assertFails { makeClient().checkChatResponseError(raw) }
            assertEquals(raw, xyz.mederi.debug.ErrorCollector.extractDiagnostics(error).errorBody)
        }
    }

    @Test
    fun `provider error after partial text does not emit successful end`() = runBlocking {
        val client = makeClient()
        val frames = mutableListOf<StreamFrame>()
        val partialDelivered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val error = kotlin.test.assertFails {
            client.processStreamingFlow(kotlinx.coroutines.flow.flow {
                emit(SanitizedStreamResponse(
                    choices = listOf(SanitizedStreamChoice(SanitizedStreamDelta(content = "partial"), index = 0)),
                    created = 0, id = "gen-partial", model = "test", objectType = "chat.completion.chunk"))
                // 等待真实交付一帧后再模拟断流，避免纯内存生产者抢先失败取消缓冲帧。
                kotlinx.coroutines.withTimeout(5_000) { partialDelivered.await() }
                client.checkChatResponseError("""{"error":{"code":502,"message":"Provider disconnected"},"choices":[{"finish_reason":"error"}]}""")
            }).collect {
                frames.add(it)
                if (it is StreamFrame.TextDelta) partialDelivered.complete(Unit)
            }
        }
        kotlin.test.assertTrue(frames.any { it is StreamFrame.TextDelta })
        kotlin.test.assertTrue(frames.none { it is StreamFrame.End })
        assertEquals(502, xyz.mederi.debug.ErrorCollector.extractDiagnostics(error).httpStatusCode)
    }

    /** 不会被实际调用（processStreamingFlow 不走 HTTP）；构造期需要一个非 null 的 KoogHttpClient */
    private val fakeHttpClient = object : KoogHttpClient {
        override val clientName: String = "fake"
        override suspend fun <R : Any> get(
            path: String, responseType: KClass<R>,
            parameters: Map<String, String>, headers: Map<String, String>
        ): R = error("not used")

        override suspend fun <T : Any, R : Any> post(
            path: String, requestBody: T, requestBodyType: KClass<T>, responseType: KClass<R>,
            parameters: Map<String, String>, headers: Map<String, String>
        ): R = error("not used")

        override fun <T : Any, R : Any, O : Any> sse(
            path: String, requestBody: T, requestBodyType: KClass<T>,
            dataFilter: (String?) -> Boolean,
            decodeStreamingResponse: (String) -> R,
            processStreamingChunk: (R) -> O?,
            parameters: Map<String, String>, headers: Map<String, String>
        ): Flow<O> = error("not used")

        override fun <T : Any> lines(
            path: String, requestBody: T, requestBodyType: KClass<T>,
            parameters: Map<String, String>, headers: Map<String, String>
        ): Flow<String> = error("not used")

        override fun close() { }
    }

    private val fakeFactory = object : KoogHttpClient.Factory {
        override fun create(
            clientName: String,
            baseUrl: String,
            headers: Map<String, String>,
            queryParameters: Map<String, String>,
            requestTimeoutMillis: Long,
            connectTimeoutMillis: Long,
            socketTimeoutMillis: Long,
            json: Json
        ): KoogHttpClient = fakeHttpClient
    }

    private fun makeClient(): MederiOpenAILLMClient =
        MederiOpenAILLMClient(
            apiKey = "test-key",
            settings = OpenAIClientSettings(),
            httpClientFactory = fakeFactory,
            chatCompletionsPath = "https://example.com/v1/chat/completions"
        )

    @Test
    fun `streaming end frame carries cached tokens from usage`() = runBlocking {
        val client = makeClient()
        // OpenAI 流式惯例：最后一帧带 usage、choices 可为空
        val response = flowOf(
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(content = "hello"),
                        finishReason = null,
                        index = 0
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = null
            ),
            SanitizedStreamResponse(
                choices = emptyList(),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = SanitizedChatUsage(
                    promptTokens = 100,
                    completionTokens = 50,
                    totalTokens = 150,
                    promptTokensDetails = SanitizedInputTokensDetails(cachedTokens = 80)
                )
            )
        )

        val frames = client.processStreamingFlow(response).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertEquals(100, end.metaInfo.inputTokensCount)
        assertEquals(50, end.metaInfo.outputTokensCount)
        // 修复前（走父类 createMetaInfo）metadata 为 null → 此断言失败
        val cached = end.metaInfo.metadata?.get("cachedTokens")
        assertNotNull(cached, "cachedTokens metadata 必须存在（修复后走 createMetaInfoInternal）")
        assertEquals("80", cached.jsonPrimitive.content)
    }

    @Test
    fun `streaming without usage produces end frame with null token counts`() = runBlocking {
        val client = makeClient()
        val response = flowOf(
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(content = "hi"),
                        finishReason = "stop",
                        index = 0
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = null
            )
        )

        val frames = client.processStreamingFlow(response).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertNull(end.metaInfo.inputTokensCount)
        assertNull(end.metaInfo.outputTokensCount)
        assertNull(end.metaInfo.metadata)
    }

    @Test
    fun `blank finish reason in intermediate chunks stays null on premature close`() = runBlocking {
        val client = makeClient()
        val response = flowOf(
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(reasoningContent = "thinking..."),
                        finishReason = "",
                        index = 0
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = null
            )
        )

        val frames = client.processStreamingFlow(response).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertNull(end.finishReason, "空字符串 finishReason 应被忽略，提前结束时 End.finishReason 必须为 null")
    }

    @Test
    fun `trailing blank finish reason does not overwrite prior valid finish reason`() = runBlocking {
        val client = makeClient()
        val response = flowOf(
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(content = "done"),
                        finishReason = "stop",
                        index = 0
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = null
            ),
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(),
                        finishReason = "",
                        index = 0
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = SanitizedChatUsage(promptTokens = 10, completionTokens = 5, totalTokens = 15)
            )
        )

        val frames = client.processStreamingFlow(response).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertEquals("stop", end.finishReason, "末尾帧的空串 finishReason 不得覆盖已收到的有效 finishReason")
    }

    @Test
    fun `chat streaming decodes hetzner non-standard chunks and preserves trailing cached tokens`() = runBlocking {
        val rawChunks = listOf(
            """{"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"Qwen/Qwen3.6-35B-A3B","choices":[{"index":0,"delta":{"role":"assistant","content":""},"logprobs":null,"finish_reason":null}],"usage":{"prompt_tokens":2540,"total_tokens":2540,"completion_tokens":0,"completion_tokens_details":{"reasoning_tokens":0}},"prompt_token_ids":null,"prompt_text":null}""",
            """{"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"Qwen/Qwen3.6-35B-A3B","choices":[{"index":0,"delta":{"reasoning":"thinking"},"logprobs":null,"finish_reason":null,"token_ids":null}],"usage":{"prompt_tokens":2540,"total_tokens":2545,"completion_tokens":5,"completion_tokens_details":{"reasoning_tokens":5}}}""",
            """{"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"Qwen/Qwen3.6-35B-A3B","choices":[{"index":0,"delta":{"content":"391"},"logprobs":null,"finish_reason":"stop","stop_reason":null,"token_ids":null}],"usage":{"prompt_tokens":2540,"total_tokens":2556,"completion_tokens":16,"completion_tokens_details":{"reasoning_tokens":5}}}""",
            """{"id":"chatcmpl-1","object":"chat.completion.chunk","created":1,"model":"Qwen/Qwen3.6-35B-A3B","choices":[],"usage":{"prompt_tokens":2540,"total_tokens":2556,"completion_tokens":16,"prompt_tokens_details":{"cached_tokens":2096,"created_cache_tokens":0},"completion_tokens_details":{"reasoning_tokens":5}}}"""
        )
        val decoded = kotlinx.coroutines.flow.flow {
            rawChunks.forEach { emit(sanitizeJson.decodeFromString<SanitizedStreamResponse>(it)) }
        }
        val frames = makeClient().processStreamingFlow(decoded).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertEquals("stop", end.finishReason)
        assertEquals(2540, end.metaInfo.inputTokensCount)
        assertEquals(16, end.metaInfo.outputTokensCount)
        assertEquals("2096", end.metaInfo.metadata?.get("cachedTokens")?.jsonPrimitive?.content)
        assertEquals("0", end.metaInfo.metadata?.get("cacheWriteTokens")?.jsonPrimitive?.content)
        assertEquals("thinking", frames.filterIsInstance<StreamFrame.ReasoningDelta>().single().text)
        assertEquals("391", frames.filterIsInstance<StreamFrame.TextDelta>().single().text)
    }

    @Test
    fun `chat usage preserves compatible cache aliases when later chunks omit them`() = runBlocking {
        val chunks = flowOf(
            """{"id":"1","object":"chat.completion.chunk","created":1,"model":"test","choices":[],"usage":{"prompt_tokens":100,"prompt_cache_hit_tokens":80,"cache_created_input_tokens":12}}""",
            """{"id":"1","object":"chat.completion.chunk","created":1,"model":"test","choices":[],"usage":{"completion_tokens":5,"total_tokens":105}}""",
        )
        val frames = makeClient().processStreamingFlow(kotlinx.coroutines.flow.flow {
            chunks.collect { emit(sanitizeJson.decodeFromString<SanitizedStreamResponse>(it)) }
        }).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()
        assertEquals(100, end.metaInfo.inputTokensCount)
        assertEquals(5, end.metaInfo.outputTokensCount)
        assertEquals("80", end.metaInfo.metadata?.get("cachedTokens")?.jsonPrimitive?.content)
        assertEquals("12", end.metaInfo.metadata?.get("cacheWriteTokens")?.jsonPrimitive?.content)
    }

    @Test
    fun `streaming keeps interleaved tool call indices in separate slots`() = runBlocking {
        fun chunk(toolCalls: List<OpenAIStreamToolCall>?): SanitizedStreamResponse =
            SanitizedStreamResponse(
                choices = listOf(
                    SanitizedStreamChoice(
                        delta = SanitizedStreamDelta(toolCalls = toolCalls),
                        index = 0,
                    )
                ),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
            )

        fun tc(index: Int, id: String?, name: String?, args: String) = OpenAIStreamToolCall(
            index = index,
            id = id,
            function = OpenAIStreamFunction(name = name, arguments = args),
        )

        val aArgs = listOf("""{"command":""", "\"echo a\"", """}""")
        val bArgs = listOf("""{"path":""", "\"calc.py\"", """}""")
        val interleaved = listOf(
            tc(0, "call_a", "bash", aArgs[0]),
            tc(1, "call_b", "read_file", bArgs[0]),
            tc(0, null, null, aArgs[1]),
            tc(1, null, null, bArgs[1]),
            tc(0, null, null, aArgs[2]),
            tc(1, null, null, bArgs[2]),
        )
        val response = flowOf(
            *interleaved.map { chunk(listOf(it)) }.toTypedArray(),
            SanitizedStreamResponse(
                choices = listOf(SanitizedStreamChoice(SanitizedStreamDelta(), finishReason = "tool_calls", index = 0)),
                created = 0L,
                id = "1",
                model = "test",
                objectType = "chat.completion.chunk",
                usage = SanitizedChatUsage(promptTokens = 10, completionTokens = 5, totalTokens = 15),
            ),
        )

        val frames = makeClient().processStreamingFlow(response).toList()

        val completes = frames.filterIsInstance<StreamFrame.ToolCallComplete>()
        assertEquals(2, completes.size, "每个工具只应有一帧 ToolCallComplete: $frames")
        assertEquals("call_a", completes[0].id)
        assertEquals("bash", completes[0].name)
        assertEquals(0, completes[0].index)
        assertEquals(aArgs.joinToString(""), completes[0].content, "index 0 的参数应完整拼接且无交叉污染")
        assertEquals("call_b", completes[1].id)
        assertEquals("read_file", completes[1].name)
        assertEquals(1, completes[1].index)
        assertEquals(bArgs.joinToString(""), completes[1].content, "index 1 的参数应完整拼接且无交叉污染")

        // ToolCallDelta 仍逐片即时发出，不被多槽累积缓冲。
        val deltas = frames.filterIsInstance<StreamFrame.ToolCallDelta>()
        assertEquals(6, deltas.size)
        assertEquals(listOf(aArgs[0], bArgs[0], aArgs[1], bArgs[1], aArgs[2], bArgs[2]), deltas.map { it.content })

        val end = frames.filterIsInstance<StreamFrame.End>().single()
        assertEquals("tool_calls", end.finishReason)
        assertEquals(10, end.metaInfo.inputTokensCount)
        assertEquals(5, end.metaInfo.outputTokensCount)
    }

    // ------------------------------------------------------------------
    // 同 chunk 双字段（content + reasoning_content）：按「延续上一段」决定块内先后，
    // 否则推理尾巴被排到正文之后，落库成交错的 推理|正文|推理|正文。
    // ------------------------------------------------------------------

    private fun streamChunk(content: String? = null, reasoning: String? = null, finish: String? = null) =
        SanitizedStreamResponse(
            choices = listOf(
                SanitizedStreamChoice(
                    delta = SanitizedStreamDelta(content = content, reasoningContent = reasoning),
                    finishReason = finish.orEmpty(),
                    index = 0,
                )
            ),
            created = 0L,
            id = "1",
            model = "test",
            objectType = "chat.completion.chunk",
        )

    @Test
    fun `dual-field chunk during reasoning flushes reasoning tail before content`() = runBlocking {
        // deepseek 式切换点挤块：推理流中一个 chunk 同时带 reasoning 尾巴与正文开头
        val response = flowOf(
            streamChunk(reasoning = "R1."),
            streamChunk(reasoning = "R2-tail", content = "T1"),
            streamChunk(content = "T2"),
            streamChunk(finish = "stop"),
        )

        val frames = makeClient().processStreamingFlow(response).toList()

        // R1+R2 合并为一段推理（双字段块的推理尾巴不被正文切开），正文为另一段
        assertEquals(
            listOf("R1.R2-tail"),
            frames.filterIsInstance<StreamFrame.ReasoningComplete>().map { it.content.joinToString("") },
            "推理应合并为一段 Complete: $frames"
        )
        assertEquals(listOf("T1T2"), frames.filterIsInstance<StreamFrame.TextComplete>().map { it.text })
        assertTrue(
            frames.indexOfFirst { it is StreamFrame.ReasoningComplete } < frames.indexOfFirst { it is StreamFrame.TextComplete },
            "推理 Complete 应先于正文 Complete: $frames"
        )
    }

    @Test
    fun `dual-field chunk during content keeps content first`() = runBlocking {
        // 正文流中一个 chunk 同时带正文增量与新推理段开头：延续上一段（正文），content 先处理
        val response = flowOf(
            streamChunk(reasoning = "R1."),
            streamChunk(content = "T1"),
            streamChunk(content = "T2", reasoning = "R2"),
            streamChunk(reasoning = "R3"),
            streamChunk(finish = "stop"),
        )

        val frames = makeClient().processStreamingFlow(response).toList()

        assertEquals(listOf("R1."), frames.filterIsInstance<StreamFrame.ReasoningComplete>().map { it.content.joinToString("") }.filter { it == "R1." })
        assertEquals(listOf("T1T2"), frames.filterIsInstance<StreamFrame.TextComplete>().map { it.text })
        // R2+R3 合并为一段新推理且排在正文之后
        assertEquals(listOf("R2R3"), frames.filterIsInstance<StreamFrame.ReasoningComplete>().map { it.content.joinToString("") }.filter { it == "R2R3" })
        assertTrue(
            frames.indexOfFirst { it is StreamFrame.TextComplete } < frames.indexOfLast { it is StreamFrame.ReasoningComplete },
            "正文后的新推理段应排在正文 Complete 之后: $frames"
        )
    }

    @Test
    fun `responses streaming handles null content array, cached tokens, and incomplete status`() = runBlocking {
        val rawEvents = listOf(
            """{"type":"response.output_item.added","output_index":0,"item":{"id":"rs_1","summary":[],"type":"reasoning","content":null,"encrypted_content":null,"status":"in_progress"}}""",
            """{"type":"response.reasoning_text.delta","output_index":0,"item_id":"rs_1","delta":"step 1"}""",
            """{"type":"response.completed","response":{"id":"resp_1","status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[{"id":"rs_1","summary":[],"type":"reasoning","content":[{"type":"reasoning_text","text":"step 1"}]}],"usage":{"input_tokens":2540,"output_tokens":16,"total_tokens":2556,"input_tokens_details":{"cached_tokens":2096,"cache_write_tokens":0}}}}"""
        )
        val events = kotlinx.coroutines.flow.flow {
            rawEvents.forEach { emit(sanitizeJson.decodeFromString<SanitizedResponsesStreamEvent>(it)) }
        }
        val frames = makeClient().processResponsesStreamingFlow(events).toList()
        val end = frames.filterIsInstance<StreamFrame.End>().single()

        assertEquals("incomplete", end.finishReason)
        assertEquals(2540, end.metaInfo.inputTokensCount)
        assertEquals(16, end.metaInfo.outputTokensCount)
        assertEquals("2096", end.metaInfo.metadata?.get("cachedTokens")?.jsonPrimitive?.content)
        assertEquals("0", end.metaInfo.metadata?.get("cacheWriteTokens")?.jsonPrimitive?.content)
        assertEquals("step 1", frames.filterIsInstance<StreamFrame.ReasoningDelta>().single().text)
    }

    @Test
    fun `responses uses finalized function arguments and rejects conflicting final metadata`() = runBlocking {
        val args = """{"path":"file.txt"}"""
        val start = listOf(
            SanitizedResponsesStreamEvent("response.output_item.added", outputIndex = 0,
                item = SanitizedResponsesOutputItem("function_call", id = "item-read", callId = "call-read", name = "read_file", arguments = "")),
            SanitizedResponsesStreamEvent("response.function_call_arguments.delta", itemId = "item-read", delta = args.take(5)),
            SanitizedResponsesStreamEvent("response.function_call_arguments.done", itemId = "item-read", arguments = args)
        )
        val finalItem = SanitizedResponsesOutputItem("function_call", id = "item-read", callId = "call-read",
            name = "read_file", status = "completed", arguments = args)
        val itemDone = SanitizedResponsesStreamEvent("response.output_item.done", item = finalItem.copy(arguments = null))
        fun terminal(item: SanitizedResponsesOutputItem) = SanitizedResponsesStreamEvent("response.completed",
            response = SanitizedResponsesAPIResponse(status = "completed", output = listOf(item)))
        val client = makeClient()
        val frames = client.processResponsesStreamingFlow(flowOf(*(start + itemDone + terminal(finalItem)).toTypedArray())).toList()
        assertEquals(args, frames.filterIsInstance<StreamFrame.ToolCallComplete>().single().content)
        assertEquals(args, frames.filterIsInstance<StreamFrame.ToolCallDelta>().joinToString("") { it.content.orEmpty() })

        kotlin.test.assertFailsWith<IllegalArgumentException> {
            val conflicting = terminal(finalItem.copy(arguments = """{"path":"different.txt"}"""))
            client.processResponsesStreamingFlow(flowOf(*(start + itemDone + conflicting).toTypedArray())).toList()
        }
        Unit
    }

    @Test
    fun `responses streams interleaved text parts and reads the distinct refusal done field`() = runBlocking {
        val start = listOf(
            SanitizedResponsesStreamEvent("response.output_text.delta", outputIndex = 0, contentIndex = 0, delta = "first"),
            SanitizedResponsesStreamEvent("response.output_text.delta", outputIndex = 1, contentIndex = 0, delta = "second"),
            SanitizedResponsesStreamEvent("response.output_text.done", outputIndex = 1, contentIndex = 0, text = "second"),
        )
        val refusal = sanitizeJson.decodeFromString<SanitizedResponsesStreamEvent>(
            """{"type":"response.refusal.done","output_index":1,"content_index":1,"refusal":"refused"}"""
        )
        val terminal = SanitizedResponsesStreamEvent("response.completed", response = SanitizedResponsesAPIResponse())
        val frames = makeClient().processResponsesStreamingFlow(flowOf(*(start + refusal + terminal).toTypedArray())).toList()
        assertEquals(listOf("first", "second", "refused"), frames.filterIsInstance<StreamFrame.TextComplete>().map { it.text })
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            val inconsistent = start.last().copy(text = "conflict")
            makeClient().processResponsesStreamingFlow(flowOf(*(start.dropLast(1) + inconsistent + terminal).toTypedArray())).toList()
        }
        Unit
    }

    @Test
    fun `responses terminal event cannot turn incomplete into completed via message status`() = runBlocking {
        val frames = makeClient().processResponsesStreamingFlow(flowOf(
            SanitizedResponsesStreamEvent("response.output_text.delta", outputIndex = 0, delta = "Partial"),
            SanitizedResponsesStreamEvent("response.incomplete", response = SanitizedResponsesAPIResponse(
                output = listOf(SanitizedResponsesOutputItem("message", status = "completed")),
            )),
        )).toList()
        assertEquals("Partial", frames.filterIsInstance<StreamFrame.TextComplete>().single().text)
        assertEquals("incomplete", frames.filterIsInstance<StreamFrame.End>().single().finishReason)
    }

    @Test
    fun `responses tool events require valid and consistent provider identities`() = runBlocking {
        val client = makeClient()
        val tool = SanitizedResponsesOutputItem("function_call", id = "item", callId = "call", name = "read_file",
            arguments = "{}")
        fun added(item: SanitizedResponsesOutputItem, index: Int? = 0) =
            SanitizedResponsesStreamEvent("response.output_item.added", item = item, outputIndex = index)
        fun done(item: SanitizedResponsesOutputItem) =
            SanitizedResponsesStreamEvent("response.output_item.done", item = item, outputIndex = 0)
        fun completed(vararg items: SanitizedResponsesOutputItem) = SanitizedResponsesStreamEvent(
            "response.completed", response = SanitizedResponsesAPIResponse(output = items.toList()),
        )

        val invalidSequences = listOf(
            listOf(added(tool.copy(callId = null)), completed()),
            listOf(added(tool.copy(name = " ")), completed()),
            listOf(added(tool, index = null), completed()),
            listOf(added(tool), added(tool.copy(id = "other-item"), index = 1), completed()),
            listOf(added(tool), added(tool.copy(callId = "other-call"), index = 1), completed()),
            listOf(added(tool), done(tool.copy(type = "message")), completed()),
            listOf(added(tool), done(tool.copy(callId = "other-call")), completed()),
            listOf(added(tool), done(tool.copy(id = "other-item")), completed()),
            listOf(added(tool), done(tool.copy(name = "list_directory")), completed()),
            listOf(added(tool), SanitizedResponsesStreamEvent(
                "response.function_call_arguments.done", itemId = "item", outputIndex = 1, arguments = "{}",
            ), completed()),
            listOf(added(tool), SanitizedResponsesStreamEvent("response.custom_tool_call_input.done",
                outputIndex = 0, input = "{}"), completed()),
            listOf(completed(tool)),
            listOf(added(tool), completed(tool.copy(id = "other-item"))),
            listOf(added(tool), completed(tool.copy(name = "other-tool"))),
            listOf(added(tool), completed(tool.copy(type = "message"))),
            listOf(added(tool), completed(tool, tool)),
            listOf(added(tool), completed(tool.copy(status = "incomplete"))),
        )
        for (events in invalidSequences) {
            val observed = mutableListOf<StreamFrame>()
            assertFailsWith<IllegalArgumentException>(events.toString()) {
                client.processResponsesStreamingFlow(flowOf(*events.toTypedArray())).toList(observed)
            }
            assertTrue(observed.none { it is StreamFrame.End }, events.toString())
        }
    }

    @Test
    fun `responses non-stream preserves cached tokens and incomplete status`() = runBlocking {
        val body = """{"id":"resp_1","status":"incomplete","output":[{"type":"reasoning","id":"rs_1","summary":null,"content":[{"type":"reasoning_text","text":"partial"}]}],"usage":{"input_tokens":2540,"output_tokens":16,"total_tokens":2556,"input_tokens_details":{"cached_tokens":2096,"cache_write_tokens":0}}}"""
        val response = responsesClient { body }.execute(Prompt(emptyList(), "sess-1"), responsesTestModel, emptyList())

        assertEquals("incomplete", response.finishReason)
        assertEquals(2540, response.metaInfo.inputTokensCount)
        assertEquals(16, response.metaInfo.outputTokensCount)
        assertEquals("2096", response.metaInfo.metadata?.get("cachedTokens")?.jsonPrimitive?.content)
        assertEquals("0", response.metaInfo.metadata?.get("cacheWriteTokens")?.jsonPrimitive?.content)
        assertEquals(listOf("partial"), response.parts.filterIsInstance<MessagePart.Reasoning>().single().content)
    }

    @Test
    fun `responses non-stream never synthesizes tool names or call IDs`() = runBlocking {
        val tool = SanitizedResponsesOutputItem("function_call", callId = "call", name = "read_file", arguments = "{}")
        for (items in listOf(listOf(tool.copy(callId = null)), listOf(tool.copy(name = "")), listOf(tool, tool))) {
            val body = sanitizeJson.encodeToString(SanitizedResponsesAPIResponse(status = "completed", output = items))
            assertFailsWith<IllegalArgumentException> {
                responsesClient { body }.execute(Prompt(emptyList(), "sess-1"), responsesTestModel, emptyList())
            }
        }
    }

    @Test
    fun `file attachment in chat completions degrades to text without throwing`() = runBlocking {
        var capturedJson = ""
        val http = object : KoogHttpClient {
            override val clientName: String = "fake"
            override suspend fun <R : Any> get(path: String, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R = error("not used")
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T : Any, R : Any> post(path: String, requestBody: T, requestBodyType: KClass<T>, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R {
                capturedJson = requestBody.toString()
                return """{"id":"1","created":123456789,"model":"gpt-4o","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""" as R
            }
            override fun <T : Any, R : Any, O : Any> sse(path: String, requestBody: T, requestBodyType: KClass<T>, dataFilter: (String?) -> Boolean, decodeStreamingResponse: (String) -> R, processStreamingChunk: (R) -> O?, parameters: Map<String, String>, headers: Map<String, String>): Flow<O> = error("not used")
            override fun <T : Any> lines(path: String, requestBody: T, requestBodyType: KClass<T>, parameters: Map<String, String>, headers: Map<String, String>): Flow<String> = error("not used")
            override fun close() = Unit
        }
        val factory = object : KoogHttpClient.Factory {
            override fun create(clientName: String, baseUrl: String, headers: Map<String, String>, queryParameters: Map<String, String>, requestTimeoutMillis: Long, connectTimeoutMillis: Long, socketTimeoutMillis: Long, json: Json): KoogHttpClient = http
        }
        val client = MederiOpenAILLMClient(
            apiKey = "test-key",
            settings = OpenAIClientSettings(),
            httpClientFactory = factory,
            chatCompletionsPath = "https://example.com/v1/chat/completions"
        )
        val filePart = ai.koog.prompt.message.MessagePart.Attachment(
            source = ai.koog.prompt.message.AttachmentSource.File(
                content = ai.koog.prompt.message.AttachmentContent.URL("https://example.com/test.pdf"),
                format = "pdf",
                fileName = "test.pdf",
                mimeType = "application/pdf"
            )
        )
        val prompt = Prompt(
            messages = listOf(ai.koog.prompt.message.Message.User(listOf(filePart), ai.koog.prompt.message.RequestMetaInfo.create(ai.koog.utils.time.KoogClock.System))),
            id = "sess-1"
        )
        val model = LLModel(LLMProvider.OpenAI, "gpt-4o", capabilities = listOf(ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint.Completions))
        val response = client.execute(prompt, model, emptyList())
        assertEquals("ok", response.parts.filterIsInstance<MessagePart.Text>().single().text)
        assertTrue(capturedJson.contains("[File: test.pdf]"), "Chat completions should include degraded text [File: test.pdf]")
    }

    @Test
    fun `file attachment in responses api serializes to input_file`() {
        val client = responsesClient { "{}" }
        val filePart = ai.koog.prompt.message.MessagePart.Attachment(
            source = ai.koog.prompt.message.AttachmentSource.File(
                content = ai.koog.prompt.message.AttachmentContent.URL("https://example.com/doc.pdf"),
                format = "pdf",
                fileName = "doc.pdf",
                mimeType = "application/pdf"
            )
        )
        val prompt = Prompt(
            messages = listOf(ai.koog.prompt.message.Message.User(listOf(filePart), ai.koog.prompt.message.RequestMetaInfo.create(ai.koog.utils.time.KoogClock.System))),
            id = "sess-2"
        )
        val json = client.buildResponsesRequestJson(prompt, responsesTestModel, emptyList(), stream = false)
        assertTrue(json.contains("\"type\":\"input_file\""), "Responses API should serialize file to input_file")
        assertTrue(json.contains("\"filename\":\"doc.pdf\""), "Responses API should include filename")
        assertTrue(json.contains("\"file_url\":\"https://example.com/doc.pdf\""), "Responses API should include file_url")
    }

    @Test
    fun `responses streaming captures reasoning summary done, output_item done, and encrypted content`() = runBlocking {
        val rawEvents = listOf(
            """{"type":"response.output_item.added","output_index":0,"item":{"id":"rs_sum","type":"reasoning","summary":[]}}""",
            """{"type":"response.reasoning_summary_text.done","output_index":0,"item_id":"rs_sum","summary_index":0,"text":"summary from done"}""",
            """{"type":"response.output_item.done","output_index":0,"item":{"id":"rs_sum","type":"reasoning","summary":[{"type":"summary_text","text":"summary from done"}],"encrypted_content":"enc_abc"}}""",
            """{"type":"response.output_text.delta","output_index":1,"delta":"final answer"}""",
            """{"type":"response.completed","response":{"id":"resp_sum","status":"completed"}}"""
        )
        val events = kotlinx.coroutines.flow.flow {
            rawEvents.forEach { emit(sanitizeJson.decodeFromString<SanitizedResponsesStreamEvent>(it)) }
        }
        val frames = makeClient().processResponsesStreamingFlow(events).toList()

        val reasoningDelta = frames.filterIsInstance<StreamFrame.ReasoningDelta>().single()
        assertEquals("summary from done", reasoningDelta.summary)
        val reasoningComplete = frames.filterIsInstance<StreamFrame.ReasoningComplete>().single()
        assertEquals(listOf("summary from done"), reasoningComplete.summary)
        assertEquals("enc_abc", reasoningComplete.encrypted)
        assertEquals("final answer", frames.filterIsInstance<StreamFrame.TextComplete>().single().text)
    }

    @Test
    fun `responses history replays only encrypted reasoning items`() {
        val thinkingModel = LLModel(
            LLMProvider.OpenAI,
            "glm-5.3",
            capabilities = listOf(
                ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint.Responses,
                ai.koog.prompt.llm.LLMCapability.Thinking,
            ),
        )
        val prompt = Prompt(
            messages = listOf(
                Message.Assistant(
                    parts = listOf(
                        MessagePart.Reasoning(id = "rs_plain", content = emptyList(), summary = listOf("plain summary"), encrypted = null),
                        MessagePart.Reasoning(id = "rs_enc", content = emptyList(), summary = listOf("enc summary"), encrypted = "enc_payload"),
                        MessagePart.Text("answer"),
                    ),
                    metaInfo = ResponseMetaInfo.Empty,
                )
            ),
            id = "sess-reasoning-replay",
        )
        val root = Json.parseToJsonElement(
            makeClient().buildResponsesRequestJson(prompt, thinkingModel, emptyList(), stream = false)
        ).jsonObject
        val inputTypes = root["input"]!!.jsonArray.map { (it as kotlinx.serialization.json.JsonObject)["type"]!!.jsonPrimitive.content }
        assertEquals(listOf("reasoning", "message"), inputTypes)
        val replayed = root["input"]!!.jsonArray[0] as kotlinx.serialization.json.JsonObject
        assertEquals("rs_enc", replayed["id"]!!.jsonPrimitive.content)
        assertEquals("enc_payload", replayed["encrypted_content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `chat completions replay joins multi-chunk reasoning and falls back to summary`() {
        val prompt = Prompt(
            messages = listOf(
                Message.Assistant(
                    parts = listOf(
                        MessagePart.Reasoning(content = listOf("part 1 ", "part 2")),
                        MessagePart.Text("done"),
                    ),
                    metaInfo = ResponseMetaInfo.Empty,
                ),
                Message.Assistant(
                    parts = listOf(
                        MessagePart.Reasoning(content = emptyList(), summary = listOf("summary reasoning")),
                        MessagePart.Text("done 2"),
                    ),
                    metaInfo = ResponseMetaInfo.Empty,
                ),
            ),
            id = "sess-chat-replay",
        )
        val converted = makeClient().convertChatMessagesWithFullReasoning(prompt, responsesTestModel)
            .filterIsInstance<ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage.Assistant>()
        assertEquals("part 1 part 2", converted[0].reasoningContent)
        assertEquals("summary reasoning", converted[1].reasoningContent)
    }

    private val responsesTestModel = LLModel(LLMProvider.OpenAI, "Qwen/Qwen3.6-35B-A3B")

    private fun responsesClient(
        sseLines: List<String> = emptyList(),
        body: () -> String = { error("not used") },
    ): MederiOpenAILLMClient {
        val http = object : KoogHttpClient {
            override val clientName: String = "fake-responses"
            override suspend fun <R : Any> get(path: String, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R = error("not used")
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T : Any, R : Any> post(path: String, requestBody: T, requestBodyType: KClass<T>, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R = body() as R
            override fun <T : Any, R : Any, O : Any> sse(path: String, requestBody: T, requestBodyType: KClass<T>, dataFilter: (String?) -> Boolean, decodeStreamingResponse: (String) -> R, processStreamingChunk: (R) -> O?, parameters: Map<String, String>, headers: Map<String, String>): Flow<O> = error("not used")
            override fun <T : Any> lines(path: String, requestBody: T, requestBodyType: KClass<T>, parameters: Map<String, String>, headers: Map<String, String>): Flow<String> = flowOf(*sseLines.toTypedArray())
            override fun close() = Unit
        }
        val factory = object : KoogHttpClient.Factory {
            override fun create(clientName: String, baseUrl: String, headers: Map<String, String>, queryParameters: Map<String, String>, requestTimeoutMillis: Long, connectTimeoutMillis: Long, socketTimeoutMillis: Long, json: Json): KoogHttpClient = http
        }
        return MederiOpenAILLMClient(
            apiKey = "test-key",
            settings = OpenAIClientSettings(),
            httpClientFactory = factory,
            chatCompletionsPath = "https://example.com/v1/chat/completions"
        )
    }

    @Test
    fun `opencode endpoints send x-opencode-session header and other endpoints omit it`() = runBlocking {
        val capturedHeaders = mutableListOf<Map<String, String>>()
        val chatBody = """{"id":"1","created":1,"model":"m","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}"""
        val chatLines = listOf(
            """data: {"id":"1","created":1,"model":"m","object":"chat.completion.chunk","choices":[{"index":0,"delta":{"content":"ok"},"finish_reason":"stop"}]}""",
            "data: [DONE]",
        )
        val responsesBody = """{"id":"resp_1","status":"completed","output":[{"type":"message","status":"completed","content":[{"type":"output_text","text":"ok"}]}]}"""
        val responsesLines = listOf(
            """data: {"type":"response.output_text.delta","output_index":0,"delta":"ok"}""",
            """data: {"type":"response.completed","response":{"id":"resp_1","status":"completed"}}""",
        )
        var currentBody = chatBody
        var currentLines = chatLines
        val http = object : KoogHttpClient {
            override val clientName: String = "fake-opencode"
            override suspend fun <R : Any> get(path: String, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R = error("not used")
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T : Any, R : Any> post(path: String, requestBody: T, requestBodyType: KClass<T>, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R {
                capturedHeaders += headers
                return currentBody as R
            }
            override fun <T : Any, R : Any, O : Any> sse(path: String, requestBody: T, requestBodyType: KClass<T>, dataFilter: (String?) -> Boolean, decodeStreamingResponse: (String) -> R, processStreamingChunk: (R) -> O?, parameters: Map<String, String>, headers: Map<String, String>): Flow<O> = error("not used")
            override fun <T : Any> lines(path: String, requestBody: T, requestBodyType: KClass<T>, parameters: Map<String, String>, headers: Map<String, String>): Flow<String> {
                capturedHeaders += headers
                return flowOf(*currentLines.toTypedArray())
            }
            override fun close() = Unit
        }
        val factory = object : KoogHttpClient.Factory {
            override fun create(clientName: String, baseUrl: String, headers: Map<String, String>, queryParameters: Map<String, String>, requestTimeoutMillis: Long, connectTimeoutMillis: Long, socketTimeoutMillis: Long, json: Json): KoogHttpClient = http
        }
        fun clientFor(baseUrl: String, prefix: String) = MederiOpenAILLMClient(
            apiKey = "test-key",
            settings = OpenAIClientSettings(
                baseUrl = baseUrl,
                chatCompletionsPath = "${prefix}chat/completions",
                responsesAPIPath = "${prefix}responses",
            ),
            httpClientFactory = factory,
            chatCompletionsPath = "${prefix}chat/completions",
        )

        val chatModel = LLModel(LLMProvider.OpenAI, "glm-5.3", capabilities = listOf(ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint.Completions))
        val respModel = LLModel(LLMProvider.OpenAI, "gpt-5.6-luna", capabilities = listOf(ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint.Responses))
        val sessionPrompt = Prompt(emptyList(), "sess_opencode_123")

        // 1. OpenCode endpoints send x-opencode-session on all 4 paths (chat/responses x non-stream/stream)
        for (prefix in listOf("zen/v1/", "zen/go/v1/")) {
            capturedHeaders.clear()
            val c = clientFor("https://opencode.ai", prefix)
            currentBody = chatBody
            currentLines = chatLines
            c.execute(sessionPrompt, chatModel, emptyList())
            c.executeStreaming(sessionPrompt, chatModel, emptyList()).toList()
            currentBody = responsesBody
            currentLines = responsesLines
            c.execute(sessionPrompt, respModel, emptyList())
            c.executeStreaming(sessionPrompt, respModel, emptyList()).toList()
            assertEquals(4, capturedHeaders.size, "Expected 4 calls for prefix=$prefix")
            assertTrue(capturedHeaders.all { it["x-opencode-session"] == "sess_opencode_123" }, "Missing x-opencode-session for $prefix: $capturedHeaders")
        }

        // 2. Blank prompt ID omits x-opencode-session
        capturedHeaders.clear()
        currentBody = chatBody
        currentLines = chatLines
        val openCodeClient = clientFor("https://opencode.ai", "zen/go/v1/")
        openCodeClient.execute(Prompt(emptyList(), "  "), chatModel, emptyList())
        openCodeClient.executeStreaming(Prompt(emptyList(), ""), chatModel, emptyList()).toList()
        assertTrue(capturedHeaders.all { "x-opencode-session" !in it }, "Blank session ID must omit header: $capturedHeaders")

        // 3. Non-OpenCode hosts must NOT receive x-opencode-session
        for (otherBase in listOf("https://api.openai.com", "https://openrouter.ai", "https://opencode.ai.evil.example", "http://opencode.ai")) {
            capturedHeaders.clear()
            val other = clientFor(otherBase, "v1/")
            currentBody = chatBody
            currentLines = chatLines
            other.execute(sessionPrompt, chatModel, emptyList())
            other.executeStreaming(sessionPrompt, chatModel, emptyList()).toList()
            currentBody = responsesBody
            currentLines = responsesLines
            other.execute(sessionPrompt, respModel, emptyList())
            other.executeStreaming(sessionPrompt, respModel, emptyList()).toList()
            assertTrue(capturedHeaders.all { "x-opencode-session" !in it }, "Non-opencode host $otherBase must omit x-opencode-session: $capturedHeaders")
        }
    }

    @Test
    fun `store false is sent only for official OpenAI and Azure endpoints`() = runBlocking {
        val chatBody = """{"id":"1","created":1,"model":"m","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}"""
        var capturedJson = ""
        val http = object : KoogHttpClient {
            override val clientName: String = "fake-store"
            override suspend fun <R : Any> get(path: String, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R = error("not used")
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T : Any, R : Any> post(path: String, requestBody: T, requestBodyType: KClass<T>, responseType: KClass<R>, parameters: Map<String, String>, headers: Map<String, String>): R {
                capturedJson = requestBody.toString()
                return chatBody as R
            }
            override fun <T : Any, R : Any, O : Any> sse(path: String, requestBody: T, requestBodyType: KClass<T>, dataFilter: (String?) -> Boolean, decodeStreamingResponse: (String) -> R, processStreamingChunk: (R) -> O?, parameters: Map<String, String>, headers: Map<String, String>): Flow<O> = error("not used")
            override fun <T : Any> lines(path: String, requestBody: T, requestBodyType: KClass<T>, parameters: Map<String, String>, headers: Map<String, String>): Flow<String> = error("not used")
            override fun close() = Unit
        }
        val factory = object : KoogHttpClient.Factory {
            override fun create(clientName: String, baseUrl: String, headers: Map<String, String>, queryParameters: Map<String, String>, requestTimeoutMillis: Long, connectTimeoutMillis: Long, socketTimeoutMillis: Long, json: Json): KoogHttpClient = http
        }
        fun clientFor(baseUrl: String) = MederiOpenAILLMClient(
            apiKey = "test-key",
            settings = OpenAIClientSettings(baseUrl = baseUrl),
            httpClientFactory = factory,
            chatCompletionsPath = "${baseUrl.trimEnd('/')}/v1/chat/completions",
        )
        val chatModel = LLModel(LLMProvider.OpenAI, "gpt-4o", capabilities = listOf(ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint.Completions))
        val chatPrompt = Prompt(emptyList(), "sess-store", params = OpenAIChatParams())

        // Chat 路径经真实 HTTP 捕获请求体：官方端点必须显式带 store:false。
        capturedJson = ""
        clientFor("https://api.openai.com").execute(chatPrompt, chatModel, emptyList())
        assertTrue(capturedJson.contains("\"store\":false"), "api.openai.com chat request must send store:false: $capturedJson")

        // 非命中端点零变化：请求体不得出现 store 键（严格兼容端点会因此 400）。
        capturedJson = ""
        clientFor("https://openrouter.ai").execute(chatPrompt, chatModel, emptyList())
        assertTrue(!capturedJson.contains("\"store\""), "non-official endpoint must omit store: $capturedJson")

        // OpenAIChatParams 对象层：命中端点补 store=false 直接可查，非命中端点保持 null。
        val officialParams = clientFor("https://api.openai.com").let { client ->
            // withEndpointDefaults 是私有实现细节；通过序列化结果验证对象层语义：
            // 官方端点请求体带 store:false，而非命中端点不带，证明 params.store 分别为 false / null。
            capturedJson = ""
            client.execute(chatPrompt.copy(params = OpenAIChatParams()), chatModel, emptyList())
            capturedJson
        }
        assertTrue(officialParams.contains("\"store\":false"))
        val otherParamsJson = run {
            capturedJson = ""
            clientFor("https://openrouter.ai").execute(chatPrompt.copy(params = OpenAIChatParams()), chatModel, emptyList())
            capturedJson
        }
        assertTrue(!otherParamsJson.contains("\"store\""))

        // Responses 路径：命中端点 JSON 含 "store":false，非命中端点无 store 键。
        val responsesPrompt = Prompt(emptyList(), "sess-store-responses")
        val officialResponses = Json.parseToJsonElement(
            clientFor("https://api.openai.com").buildResponsesRequestJson(responsesPrompt, responsesTestModel, emptyList(), stream = false)
        ).jsonObject
        assertEquals(false, officialResponses["store"]?.jsonPrimitive?.content?.toBoolean())
        val otherResponses = Json.parseToJsonElement(
            clientFor("https://openrouter.ai").buildResponsesRequestJson(responsesPrompt, responsesTestModel, emptyList(), stream = false)
        ).jsonObject
        assertNull(otherResponses["store"], "non-official endpoint Responses JSON must omit store")
    }

    @Test
    fun `strict schema gate rejects models without schema capability before emitting request`() {
        val schema = LLMParams.Schema.JSON.Basic(
            name = "strict_probe",
            schema = buildJsonObject { put("type", "object") },
        )
        val prompt = Prompt(emptyList(), "sess-strict", params = LLMParams(schema = schema))
        val modelWithoutSchema = LLModel(LLMProvider.OpenAI, "no-schema-model")
        val error = assertFailsWith<IllegalArgumentException> {
            makeClient().buildResponsesRequestJson(prompt, modelWithoutSchema, emptyList(), stream = false)
        }
        assertContains(error.message.orEmpty(), "does not support")
    }

    @Test
    fun `MederiHttpClientFactory preserves per-request headers including x-opencode-session over Ktor wire`() = runBlocking {
        val captured = mutableListOf<Pair<String, Map<String, List<String>>>>()
        val server = com.sun.net.httpserver.HttpServer.create(
            java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), 0),
            0,
        )
        server.createContext("/") { exchange ->
            val hdrs = exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.toList() }
            captured += exchange.requestURI.path to hdrs
            val body = if (exchange.requestURI.path.endsWith("/stream")) {
                "data: {\"id\":\"1\",\"created\":1,\"model\":\"m\",\"object\":\"chat.completion.chunk\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
            } else {
                """{"id":"1","created":1,"model":"m","object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}"""
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set(
                "Content-Type",
                if (exchange.requestURI.path.endsWith("/stream")) "text/event-stream" else "application/json",
            )
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val client = xyz.mederi.http.MederiHttpClientFactory.create(
            clientName = "wire-headers-test",
            baseUrl = "http://127.0.0.1:${server.address.port}",
            headers = mapOf("Authorization" to "Bearer k"),
        )
        try {
            client.get<String>(
                path = "zen/v1/models",
                responseType = String::class,
                headers = mapOf("x-opencode-session" to "sess_get_1"),
            )
            client.post<String, String>(
                path = "zen/v1/chat/completions",
                requestBody = "{}",
                requestBodyType = String::class,
                responseType = String::class,
                headers = mapOf(
                    "x-opencode-session" to "sess_post_1",
                    "User-Agent" to "Override-Blocked/1.0",
                ),
            )
            client.lines(
                path = "zen/go/v1/chat/completions/stream",
                requestBody = "{}",
                requestBodyType = String::class,
                headers = mapOf(
                    "x-opencode-session" to "sess_stream_1",
                    "Accept" to "text/event-stream",
                    "Cache-Control" to "no-cache",
                    "Content-Type" to "application/json",
                ),
            ).toList()
        } finally {
            client.close()
            server.stop(0)
        }
        assertEquals(3, captured.size)
        assertEquals(listOf("sess_get_1"), captured[0].second["x-opencode-session"])
        assertEquals(listOf("sess_post_1"), captured[1].second["x-opencode-session"])
        assertEquals(listOf(xyz.mederi.http.MederiHttpClientFactory.userAgent), captured[1].second["user-agent"])
        assertEquals(listOf("sess_stream_1"), captured[2].second["x-opencode-session"])
        assertEquals(listOf("text/event-stream"), captured[2].second["accept"])
        assertEquals(listOf("no-cache"), captured[2].second["cache-control"])
    }
}
