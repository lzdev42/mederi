package xyz.mederi.provider.infrastructure.koog.sanitize

import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.executor.clients.openai.OpenAIChatParams
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIResponsesParams
import ai.koog.prompt.executor.clients.openai.base.models.OpenAIMessage
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.AttachmentContent
import ai.koog.prompt.message.AttachmentSource
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.StreamFrameFlowBuilder
import ai.koog.prompt.streaming.emitEnd
import ai.koog.prompt.streaming.emitReasoningDelta
import ai.koog.prompt.streaming.emitTextDelta
import ai.koog.prompt.streaming.emitToolCallDelta
import ai.koog.prompt.streaming.requireEndFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.timeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import ai.koog.agents.core.tools.ToolDescriptor
import kotlin.time.TimeSource
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.debug.ErrorCollector
import xyz.mederi.debug.StreamCloseDiagnostics
import xyz.mederi.debug.StreamTimingLog
import xyz.mederi.debug.StreamTrace
import xyz.mederi.domain.model.EMPTY_TOOL_OUTPUT_PLACEHOLDER
import xyz.mederi.http.SseIdleTimeoutException
import xyz.mederi.http.SSE_IDLE_TIMEOUT
import xyz.mederi.infrastructure.koog.InboundToolArgumentsResult
import xyz.mederi.infrastructure.koog.JsonRecordKind
import xyz.mederi.infrastructure.koog.prepareInboundToolArguments
import xyz.mederi.infrastructure.koog.requireToolCallArguments
import xyz.mederi.tools.patch.ApplyPatchProtocol
import java.net.URI

class MederiOpenAILLMClient(
    apiKey: String,
    settings: OpenAIClientSettings,
    httpClientFactory: KoogHttpClient.Factory,
    private val chatCompletionsPath: String,
    clock: KoogClock = KoogClock.System,
    private val chatGptPlan: Boolean = false,
    private val accessTokenProvider: (suspend () -> String)? = null,
) : OpenAILLMClient(
    apiKey = apiKey,
    settings = settings,
    httpClientFactory = httpClientFactory,
    clock = clock,
) {

    private val responsesAPIPath: String = chatCompletionsPath.replace("chat/completions", "responses")

    // 父类 OpenAILLMClient 的 settings 为 private，此处仅保留 baseUrl 供 store 端点探测使用。
    private val baseUrl: String = settings.baseUrl

    // Custom tools are an OpenAI Responses feature, not part of the compatible-server contract.
    private val supportsCustomApplyPatch = runCatching {
        fun isOfficialOrigin(uri: URI): Boolean = uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("api.openai.com", ignoreCase = true) && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
        val endpoint = URI(chatCompletionsPath)
        isOfficialOrigin(URI(settings.baseUrl)) &&
            (!endpoint.isAbsolute && endpoint.rawAuthority == null || isOfficialOrigin(endpoint))
    }.getOrDefault(false)

    private val isOpenCodeOrigin = runCatching {
        fun isOpenCodeHost(uri: URI): Boolean = uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("opencode.ai", ignoreCase = true) && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
        val chatEndpoint = URI(chatCompletionsPath)
        val responsesEndpoint = URI(responsesAPIPath)
        isOpenCodeHost(URI(settings.baseUrl)) &&
            (!chatEndpoint.isAbsolute && chatEndpoint.rawAuthority == null || isOpenCodeHost(chatEndpoint)) &&
            (!responsesEndpoint.isAbsolute && responsesEndpoint.rawAuthority == null || isOpenCodeHost(responsesEndpoint))
    }.getOrDefault(false)

    override val clientName: String = MederiOpenAILLMClient::class.java.simpleName

    /**
     * Chat Completions 规范不包含 input_file。
     * 当 Prompt 中含有文件附件时，在转给 Chat Completions 序列化前安全降级为文件文本引用，
     * 避免底层端点或 Koog 校验因不支持 document 抛出异常。
     * Responses API 路径不经过此函数，保持原生 input_file 序列化。
     */
    private fun sanitizePromptForChatCompletions(prompt: Prompt): Prompt {
        val hasFile = prompt.messages.any { m ->
            m.parts.any { it is MessagePart.Attachment && it.source is AttachmentSource.File }
        }
        if (!hasFile) return prompt

        val sanitizedMessages = prompt.messages.map { msg ->
            val newParts = msg.parts.map { part ->
                if (part is MessagePart.Attachment && part.source is AttachmentSource.File) {
                    val name = part.source.fileName ?: "file"
                    MessagePart.Text("[File: $name]")
                } else part
            }
            when (msg) {
                is ai.koog.prompt.message.Message.User -> ai.koog.prompt.message.Message.User(
                    parts = newParts.filterIsInstance<MessagePart.RequestPart>(),
                    metaInfo = msg.metaInfo,
                    id = msg.id
                )
                is ai.koog.prompt.message.Message.Assistant -> ai.koog.prompt.message.Message.Assistant(
                    parts = newParts.filterIsInstance<MessagePart.ResponsePart>(),
                    metaInfo = msg.metaInfo,
                    finishReason = msg.finishReason,
                    id = msg.id
                )
                is ai.koog.prompt.message.Message.System -> ai.koog.prompt.message.Message.System(
                    parts = newParts.filterIsInstance<MessagePart.Text>(),
                    metaInfo = msg.metaInfo,
                    id = msg.id
                )
            }
        }
        return Prompt(messages = sanitizedMessages, id = prompt.id, params = prompt.params)
    }

    /**
     * 从 Prompt.id 提取 prompt_cache_key（OpenAI 请求级前缀缓存键）。
     *
     * Prompt.id 由 TurnExecutor 设为 Session.id（Mederi 会话 ID），两者是同一个值——
     * Prompt.id 是 Koog 层的载体，Session.id 是 Mederi 层的载体，值一致。
     * 为空时不发送（返回 null → Koog explicitNulls=false 自动省略该字段）。
     */
    private fun promptCacheKey(prompt: Prompt): String? =
        prompt.id.takeIf { it.isNotBlank() }

    /**
     * 是否为 OpenAI / Azure 官方端点（移植自 opencode detectSupportsStore）。
     *
     * 这些端点默认按组织级日志存储未显式拒绝的请求，故显发 `store: false`；
     * 其他严格兼容端点遇到该字段会 400，所以只命中官方端点时才发。
     * 只看 baseUrl 的 host 子串，不依赖 provider（构造期只有 settings.baseUrl 可用）。
     */
    private fun detectSupportsStore(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl).host }.getOrNull()?.lowercase()
            ?: baseUrl.lowercase()
        return host.contains("api.openai.com") ||
            host.contains(".openai.azure.com") ||
            host.contains(".cognitiveservices.azure.com") ||
            host.contains(".services.ai.azure.com")
    }

    private fun withChatPromptCacheKey(prompt: Prompt): LLMParams =
        (prompt.params as? OpenAIChatParams)
            ?.let { p -> promptCacheKey(prompt)?.let { p.copy(promptCacheKey = it) } }
            ?: prompt.params

    /**
     * Chat 路径的端点默认参数：命中 OpenAI/Azure 官方端点且调用方未显式设置 store 时，
     * 在 OpenAIChatParams 上补 `store = false`（显式 false 会随请求发出，null 不发）。
     * 与 [withChatPromptCacheKey] 同点调用；非命中端点零变化，不新增 store 字段。
     */
    private fun withEndpointDefaults(params: LLMParams): LLMParams {
        val chatParams = params as? OpenAIChatParams ?: return params
        if (chatParams.store != null || !detectSupportsStore(baseUrl)) return chatParams
        return chatParams.copy(store = false)
    }

    /** OpenCode API（opencode.ai 端点，如内置的 OpenCode Go）要求每条会话请求携带稳定的 `x-opencode-session` 请求头（值为会话 ID）。 */
    private fun openCodeSessionHeaders(prompt: Prompt): Map<String, String> =
        if (isOpenCodeOrigin) {
            promptCacheKey(prompt)?.let { mapOf(OPENCODE_SESSION_HEADER to it) }.orEmpty()
        } else {
            emptyMap()
        }

    /**
     * 最近一次流式请求的关闭诊断——`onCompletion` 写入，[xyz.mederi.koog.TurnExecutor] 断流时读取。
     * 包含流结束模式（premature-close = 服务端关连接 / exception = 客户端网络异常）、
     * 最后 N 条原始 SSE 行、非 data: 错误信号行、时间统计。
     */
    @Volatile
    var lastStreamDiagnostics: StreamCloseDiagnostics? = null

    override fun llmProvider(): LLMProvider = LLMProvider.OpenAI

    // ------------------------------------------------------------------
    // 非流式 execute
    // ------------------------------------------------------------------

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Message.Assistant {
        DebugLog.section("SSE", "$clientName.execute (non-streaming)")
        DebugLog.data("SSE", "model", model.id)
        DebugLog.data("SSE", "messages", prompt.messages.size)
        DebugLog.data("SSE", "tools", tools.size)

        if (chatGptPlan) {
            // SIWC 不接受非流式 HTTP。压缩/改名等 execute 调用仍走同一 SSE 协议，
            // 只在内部收集完整帧，不把 delta 当作正式完整响应。
            return collectChatGptResponse(executeStreamingResponsesAPI(prompt, model, tools), tools)
        }
        if (!model.supports(LLMCapability.OpenAIEndpoint.Completions)) {
            DebugLog.event("SSE", "routing to Responses API (model lacks Completions capability)")
            return executeResponsesAPI(prompt, model, tools)
        }

        val chatPrompt = sanitizePromptForChatCompletions(prompt)
        val messages = convertChatMessagesWithFullReasoning(chatPrompt, model)
        val llmTools = tools.map { it.toOpenAIChatTool() }
        val toolChoice = chatPrompt.params.toolChoice?.toOpenAIToolChoice()
        val effectiveParams = withEndpointDefaults(withChatPromptCacheKey(chatPrompt))
        logChatReasoningParams(effectiveParams)
        val requestJson = super.serializeProviderChatRequest(
            messages = messages,
            model = model,
            tools = llmTools.takeIf { it.isNotEmpty() },
            toolChoice = toolChoice,
            params = effectiveParams,
            stream = false
        )
        DebugLog.event("SSE", "POST $chatCompletionsPath (stream=false)")

        val rawResponse = postJson(
            chatCompletionsPath,
            requestJson,
            "HTTP POST failed",
            headers = openCodeSessionHeaders(prompt),
        )
        DebugLog.data("SSE", "response length", rawResponse.length)

        val response = decodeReceivedJson<SanitizedChatCompletionResponse>(
            rawResponse, JsonRecordKind.RESPONSE_BODY, ::checkChatResponseError,
        )
        require(response.choices.isNotEmpty()) { "Empty choices in response" }

        val choice = response.choices[0]
        val parts = buildList {
            choice.message.effectiveReasoning
                ?.takeIf { it.isNotBlank() }
                ?.let { add(MessagePart.Reasoning(content = listOf(it))) }
            choice.message.content
                ?.takeIf { it.isNotBlank() }
                ?.let { add(MessagePart.Text(it)) }
            choice.message.toolCalls?.forEach { toolCall ->
                add(
                    MessagePart.Tool.Call(
                        id = toolCall.id,
                        tool = toolCall.function.name,
                        args = requireInboundToolCallArguments(
                            toolCall.function.name,
                            toolCall.function.arguments,
                            tools.firstOrNull { it.name == toolCall.function.name },
                        )
                    )
                )
            }
        }
        DebugLog.event("SSE", "response parsed: parts=${parts.size}, finishReason=${choice.finishReason}")

        return Message.Assistant(
            parts = parts,
            metaInfo = chatMetaInfo(response.usage),
            finishReason = choice.finishReason
        )
    }

    // ------------------------------------------------------------------
    // 流式 executeStreaming
    // ------------------------------------------------------------------

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> {
        DebugLog.section("SSE", "$clientName.executeStreaming")
        DebugLog.data("SSE", "model", model.id)
        DebugLog.data("SSE", "messages", prompt.messages.size)
        DebugLog.data("SSE", "tools", tools.size)
        DebugLog.data("SSE", "capabilities", model.capabilities)

        // Responses API：Ktor SSE 插件在部分端点挂起（父类 executeStreaming 用 httpClient.sse()，
        // incoming.collect 不关闭），且父类 Responses 响应模型 text 字段非空会反序列化失败。
        // 统一走自建 SSE 解析（httpClient.lines()），真流式逐事件发帧，绝不等待全量响应。
        if (chatGptPlan || !model.supports(LLMCapability.OpenAIEndpoint.Completions)) {
            DebugLog.event("SSE", "routing to Responses API (model lacks Completions capability)")
            return executeStreamingResponsesAPI(prompt, model, tools)
        }

        // Chat Completions - SanitizedModels 解析 + 共享 SSE 管线
        val chatPrompt = sanitizePromptForChatCompletions(prompt)
        val messages = convertChatMessagesWithFullReasoning(chatPrompt, model)
        val llmTools = tools.map { it.toOpenAIChatTool() }
        val toolChoice = chatPrompt.params.toolChoice?.toOpenAIToolChoice()
        val effectiveParams = withEndpointDefaults(withChatPromptCacheKey(chatPrompt))
        logChatReasoningParams(effectiveParams)
        val requestJson = super.serializeProviderChatRequest(
            messages = messages,
            model = model,
            tools = llmTools.takeIf { it.isNotEmpty() },
            toolChoice = toolChoice,
            params = effectiveParams,
            stream = true
        )
        DebugLog.event("SSE", "POST $chatCompletionsPath (stream=true)")

        return streamSseFrames(
            path = chatCompletionsPath,
            requestBody = requestJson,
            timingLabel = "chat lines",
            logPrefix = "chat",
            extraHeaders = { openCodeSessionHeaders(prompt) },
            stopOnEmptyData = false,
        ) { dataLines ->
            dataLines
                .map { data ->
                    decodeReceivedJson<SanitizedStreamResponse>(data, JsonRecordKind.SSE_EVENT, ::checkChatResponseError)
                }
                .let { processStreamingFlow(it) }
                .requireEndFrame()
        }
    }

    // ------------------------------------------------------------------
    // Responses API 实现（Koog internal 模型不可用，用 SanitizedResponsesAPIResponse 替代）
    // ------------------------------------------------------------------

    private suspend fun executeResponsesAPI(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Message.Assistant {
        val requestJson = buildResponsesRequestJson(prompt, model, tools, stream = false)
        DebugLog.event("SSE", "POST $responsesAPIPath (Responses API, stream=false)")
        DebugLog.data("SSE", "request size", requestJson.length)

        val rawResponse = postJson(
            responsesAPIPath,
            requestJson,
            "Responses API POST failed",
            headers = openCodeSessionHeaders(prompt),
        )
        DebugLog.data("SSE", "response length", rawResponse.length)

        val response = decodeReceivedJson<SanitizedResponsesAPIResponse>(
            rawResponse, JsonRecordKind.RESPONSE_BODY, ::checkResponsesResponseError,
        )
        val parts = mutableListOf<MessagePart.ResponsePart>()
        val toolCallIds = mutableSetOf<String>()
        var finishReason: String? = null

        for (item in response.output) {
            when (item.type) {
                "reasoning" -> {
                    parts.add(
                        MessagePart.Reasoning(
                            id = item.id,
                            content = item.content.mapNotNull { it.text?.takeIf(String::isNotEmpty) },
                            summary = item.summary.mapNotNull { it.text?.takeIf(String::isNotEmpty) },
                            encrypted = item.encryptedContent,
                        )
                    )
                }
                "message" -> {
                    finishReason = item.status
                    for (contentPart in item.content) {
                        when (contentPart.type) {
                            "output_text" -> parts.add(MessagePart.Text(contentPart.text ?: ""))
                            "refusal" -> parts.add(MessagePart.Text(contentPart.refusal ?: ""))
                        }
                    }
                }
                "function_call", "custom_tool_call" -> {
                    require(response.status == null || response.status == "completed") {
                        "Incomplete Responses tool call response: ${response.status}"
                    }
                    require(item.status == null || item.status == "completed") { "Incomplete Responses tool call output item" }
                    val callId = item.requireCallId()
                    val name = item.requireToolName()
                    require(toolCallIds.add(callId)) { "Duplicate Responses call ID: $callId" }
                    val isCustom = item.type == "custom_tool_call"
                    require(!isCustom || name == ApplyPatchProtocol.TOOL_NAME) { "Unsupported custom tool: $name" }
                    parts.add(
                        MessagePart.Tool.Call(
                            id = callId,
                            tool = name,
                            args = if (isCustom) ApplyPatchProtocol.encodeArguments(requireNotNull(item.input) { "Missing apply_patch input" })
                                else requireInboundToolCallArguments(name, item.arguments, tools.firstOrNull { it.name == name })
                        )
                    )
                }
            }
        }
        if (response.status == "incomplete") {
            finishReason = "incomplete"
        }

        val metaInfo = responsesMetaInfo(response.usage) ?: ResponseMetaInfo.Empty

        return Message.Assistant(
            parts = parts,
            finishReason = finishReason,
            metaInfo = metaInfo
        )
    }

    private fun SanitizedResponsesOutputItem.requireCallId(): String =
        requireNotNull(callId?.takeIf { it.isNotBlank() }) { "Missing Responses tool call ID" }

    private fun SanitizedResponsesOutputItem.requireToolName(): String =
        requireNotNull(name?.takeIf { it.isNotBlank() }) { "Missing Responses tool name for call $callId" }

    private val SanitizedResponsesOutputItem.isToolCall: Boolean
        get() = type == "function_call" || type == "custom_tool_call"

    private suspend fun collectChatGptResponse(
        stream: Flow<StreamFrame>,
        tools: List<ToolDescriptor>,
    ): Message.Assistant {
        val parts = mutableListOf<MessagePart.ResponsePart>()
        var completed: StreamFrame.End? = null
        stream.requireEndFrame().collect { frame ->
            when (frame) {
                is StreamFrame.TextComplete -> parts.add(MessagePart.Text(frame.text))
                is StreamFrame.ReasoningComplete -> parts.add(MessagePart.Reasoning(
                    id = frame.id, content = frame.content, summary = frame.summary.orEmpty(),
                    encrypted = frame.encrypted,
                ))
                is StreamFrame.ToolCallComplete -> parts.add(MessagePart.Tool.Call(
                    id = frame.id, tool = frame.name,
                    args = requireInboundToolCallArguments(frame.name, frame.content, tools.firstOrNull { it.name == frame.name }),
                ))
                is StreamFrame.End -> completed = frame
                else -> Unit
            }
        }
        val end = requireNotNull(completed) { "ChatGPT response did not complete" }
        return Message.Assistant(parts = parts, metaInfo = end.metaInfo, finishReason = end.finishReason)
    }

    internal fun buildResponsesRequestJson(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
        stream: Boolean
    ): String = buildJsonObject {
        put("model", model.id)
        val params = prompt.params
        val responsesParams = params as? OpenAIResponsesParams
        val cacheKey = responsesParams?.promptCacheKey ?: promptCacheKey(prompt)
        cacheKey?.let { put("prompt_cache_key", it) }
        if (!chatGptPlan) {
            params.temperature?.let { put("temperature", it) }
            params.maxTokens?.let { put("max_output_tokens", it) }
            responsesParams?.apply {
                maxToolCalls?.let { put("max_tool_calls", it) }
                parallelToolCalls?.let { put("parallel_tool_calls", it) }
                reasoning?.let { put("reasoning", sanitizeJson.encodeToJsonElement(it)) }
                truncation?.let { put("truncation", sanitizeJson.encodeToJsonElement(it)) }
                safetyIdentifier?.let { put("safety_identifier", it) }
                serviceTier?.let { put("service_tier", sanitizeJson.encodeToJsonElement(it)) }
                store?.let { put("store", it) }
                include?.let { put("include", sanitizeJson.encodeToJsonElement(it)) }
                topP?.let { put("top_p", it) }
                topLogprobs?.let { put("top_logprobs", it) }
                require(background != true) { "Responses background polling is not supported" }
            }
            // 命中 OpenAI/Azure 官方端点且未显式设置 store 时显发 store:false，避免组织级日志存储；
            // 其他端点零变化，不出现 store 键（严格兼容端点对未知字段可能 400）。
            if (responsesParams?.store == null && detectSupportsStore(baseUrl)) {
                put("store", false)
            }
            (params.schema as? LLMParams.Schema.JSON)?.let { schema ->
                require(model.supports(schema.capability)) { "Model ${model.id} does not support schema ${schema.name}" }
                put("text", buildJsonObject {
                    put("format", buildJsonObject {
                        put("type", "json_schema")
                        put("name", schema.name)
                        put("schema", schema.schema)
                        put("strict", true)
                    })
                })
            }
        }
        params.toolChoice?.let { choice ->
            put("tool_choice", when (choice) {
                LLMParams.ToolChoice.Auto -> JsonPrimitive("auto")
                LLMParams.ToolChoice.None -> JsonPrimitive("none")
                LLMParams.ToolChoice.Required -> JsonPrimitive("required")
                is LLMParams.ToolChoice.Named -> {
                    require(tools.any { it.name == choice.name }) { "Responses tool_choice references undeclared tool '${choice.name}'" }
                    buildJsonObject {
                        put("type", if (supportsCustomApplyPatch && choice.name == ApplyPatchProtocol.TOOL_NAME) "custom" else "function")
                        put("name", choice.name)
                    }
                }
            })
        }
        if (tools.isNotEmpty()) {
            // Responses API 工具是扁平结构（type/name/description/parameters 在根级），
            // 与 Chat 的 {type:function, function:{...}} 嵌套不同；参数 schema 复用 Chat 的转换
            val declaredTools = buildJsonArray {
                tools.forEach { tool ->
                    val chatTool = tool.toOpenAIChatTool()
                    add(buildJsonObject {
                        val isCustom = supportsCustomApplyPatch && tool.name == ApplyPatchProtocol.TOOL_NAME
                        put("type", if (isCustom) "custom" else "function")
                        put("name", chatTool.function.name)
                        if (isCustom) {
                            put("description", ApplyPatchProtocol.FREEFORM_DESCRIPTION)
                            put("format", buildJsonObject {
                                put("type", "grammar")
                                put("syntax", "lark")
                                put("definition", ApplyPatchProtocol.LARK_GRAMMAR)
                            })
                        } else {
                            chatTool.function.description?.let { put("description", it) }
                            chatTool.function.parameters?.let { put("parameters", it) }
                        }
                    })
                }
            }
            put("tools", if (chatGptPlan) buildJsonArray {
                add(buildJsonObject {
                    put("type", "namespace")
                    put("name", MederiIdentity.PRODUCT_NAME)
                    put("description", "${MederiIdentity.displayName} tools")
                    put("tools", declaredTools)
                })
            } else declaredTools)
        }
        put("input", buildJsonArray {
            val pendingCalls = mutableMapOf<String, String>()

            fun addMessageItem(role: String, content: JsonElement) {
                add(buildJsonObject {
                    put("type", "message")
                    put("role", role)
                    put("content", content)
                })
            }

            prompt.messages.forEach { message ->
                when (message) {
                    is Message.System -> {
                        val text = message.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }
                        if (text.isNotBlank()) {
                            addMessageItem("developer", JsonPrimitive(text))
                        }
                    }
                    is Message.User -> {
                        // Tool results are user parts in Koog. Preserve their causal position;
                        // treating them as ordinary text silently drops the result on the next request.
                        val content = mutableListOf<JsonElement>()
                        fun flushContent() {
                            if (content.isEmpty()) return
                            addMessageItem("user", JsonArray(content.toList()))
                            content.clear()
                        }
                        message.parts.forEach { part ->
                            when (part) {
                                is MessagePart.Text -> content.add(encodeResponsesContent(part))
                                is MessagePart.Attachment -> content.add(encodeResponsesContent(part))
                                is MessagePart.Tool.Result -> {
                                    flushContent()
                                    add(buildJsonObject {
                                        val custom = supportsCustomApplyPatch && part.tool == ApplyPatchProtocol.TOOL_NAME
                                        put("type", if (custom) "custom_tool_call_output" else "function_call_output")
                                        val id = requireResponsesCallId(part.id, part.tool)
                                        require(pendingCalls.remove(id) == part.tool) { "No matching Responses tool call for result '$id'" }
                                        put("call_id", id)
                                        val text = part.parts.singleOrNull() as? MessagePart.Text
                                        if (text != null || custom) {
                                            require(text != null) { "Responses custom tool result must be text" }
                                            // 空 output 会被严格校验的端点判为缺少必填参数（400）；统一占位文本
                                            put("output", text.text.ifBlank { EMPTY_TOOL_OUTPUT_PLACEHOLDER })
                                        } else {
                                            put("output", buildJsonArray {
                                                part.parts.forEach { add(encodeResponsesContent(it)) }
                                            })
                                        }
                                    })
                                }
                                else -> {}
                            }
                        }
                        flushContent()
                    }
                    is Message.Assistant -> {
                        message.parts.forEach { part ->
                            when (part) {
                                is MessagePart.Text -> {
                                    addMessageItem("assistant", buildJsonArray {
                                        add(buildJsonObject {
                                            put("type", "output_text")
                                            put("text", part.text)
                                        })
                                    })
                                }
                                is MessagePart.Tool.Call -> {
                                    add(buildJsonObject {
                                        val custom = supportsCustomApplyPatch && part.tool == ApplyPatchProtocol.TOOL_NAME
                                        put("type", if (custom) "custom_tool_call" else "function_call")
                                        val id = requireResponsesCallId(part.id, part.tool)
                                        require(part.tool.isNotBlank()) { "Missing Responses tool name" }
                                        require(pendingCalls.putIfAbsent(id, part.tool) == null) { "Duplicate Responses tool call '$id'" }
                                        put("call_id", id)
                                        put("name", part.tool)
                                        if (chatGptPlan) put("namespace", MederiIdentity.PRODUCT_NAME)
                                        if (custom) put("input", ApplyPatchProtocol.decodeArguments(part.args))
                                        else put("arguments", requireToolCallArguments(
                                            part.args, tools.firstOrNull { it.name == part.tool }, JsonRecordKind.SENT_TOOL_ARGUMENTS,
                                        ))
                                    })
                                }
                                is MessagePart.Reasoning -> {
                                    // 无状态模式下仅回放带 encrypted_content 的 reasoning item，避免 store=false 时裸 rs_* ID 报 404
                                    if (model.supports(LLMCapability.Thinking) && !part.encrypted.isNullOrBlank()) {
                                        add(buildJsonObject {
                                            put("type", "reasoning")
                                            part.id?.takeIf { it.isNotBlank() }?.let { put("id", it) }
                                            put("summary", buildJsonArray {
                                                part.summary.orEmpty().forEach { text ->
                                                    add(buildJsonObject {
                                                        put("type", "summary_text")
                                                        put("text", text)
                                                    })
                                                }
                                            })
                                            if (part.content.isNotEmpty()) {
                                                put("content", buildJsonArray {
                                                    part.content.forEach { text ->
                                                        add(buildJsonObject {
                                                            put("type", "reasoning_text")
                                                            put("text", text)
                                                        })
                                                    }
                                                })
                                            }
                                            put("encrypted_content", part.encrypted)
                                        })
                                    }
                                }
                                is MessagePart.Attachment -> {}
                            }
                        }
                    }
                }
            }
            require(pendingCalls.isEmpty()) { "Missing Responses tool results for calls ${pendingCalls.keys}" }
        })
        if (chatGptPlan) put("store", false)
        put("stream", stream || chatGptPlan)
        params.additionalProperties.orEmpty().forEach { (key, value) ->
            require(key !in setOf("model", "input", "stream", "tools", "tool_choice", "background", "conversation", "previous_response_id") &&
                (!chatGptPlan || key !in setOf("store", "temperature", "max_output_tokens"))) {
                "Responses custom parameters cannot override '$key'"
            }
            put(key, value)
        }
        val reasoningLog = listOfNotNull(
            responsesParams?.reasoning?.let { "reasoning=$it" },
            params.additionalProperties?.get("reasoning")?.let { "additional.reasoning=$it" },
            params.additionalProperties?.get("thinking")?.let { "additional.thinking=$it" },
            params.additionalProperties?.get("reasoning_effort")?.let { "additional.reasoning_effort=$it" },
        )
        DebugLog.event("SSE", "Responses request reasoning: ${reasoningLog.ifEmpty { listOf("none") }.joinToString(", ")}, additionalKeys=${params.additionalProperties?.keys.orEmpty()}")
    }.toString()

    internal fun convertChatMessagesWithFullReasoning(prompt: Prompt, model: LLModel): List<OpenAIMessage> {
        val converted = super.convertPromptToMessages(prompt, model)
        val assistantSources = prompt.messages.filterIsInstance<Message.Assistant>()
        var assistantIdx = 0
        return converted.map { msg ->
            if (msg !is OpenAIMessage.Assistant) return@map msg
            val source = assistantSources.getOrNull(assistantIdx++) ?: return@map msg
            val fullReasoning = source.parts
                .filterIsInstance<MessagePart.Reasoning>()
                .mapNotNull { part ->
                    part.content.joinToString("").ifBlank { part.summary.orEmpty().joinToString("") }
                        .takeIf { it.isNotBlank() }
                }
                .joinToString("")
                .takeIf { it.isNotBlank() }
            if (fullReasoning == msg.reasoningContent) msg
            else OpenAIMessage.Assistant(
                content = msg.content,
                reasoningContent = fullReasoning,
                audio = msg.audio,
                name = msg.name,
                refusal = msg.refusal,
                toolCalls = msg.toolCalls,
                annotations = msg.annotations,
            )
        }
    }

    private fun logChatReasoningParams(params: LLMParams) {
        val chat = params as? OpenAIChatParams
        val props = chat?.additionalProperties.orEmpty()
        DebugLog.event(
            "SSE",
            "Chat request reasoning: reasoningEffort=${chat?.reasoningEffort}, additionalProps=$props"
        )
    }

    private fun requireResponsesCallId(id: String?, tool: String): String {
        require(!id.isNullOrBlank()) { "Missing Responses call_id for tool '$tool'" }
        return id
    }

    private fun requireInboundToolCallArguments(
        toolName: String,
        arguments: String?,
        descriptor: ToolDescriptor?,
    ): String = when (val result = prepareInboundToolArguments(toolName, arguments, descriptor)) {
        is InboundToolArgumentsResult.Valid -> result.arguments
        is InboundToolArgumentsResult.Invalid -> throw result.fatalException
    }

    private fun encodeResponsesContent(part: MessagePart): JsonElement = buildJsonObject {
        when (part) {
            is MessagePart.Text -> {
                put("type", "input_text")
                put("text", part.text)
            }
            is MessagePart.Attachment -> {
                val source = part.source
                val data = when (val content = source.content) {
                    is AttachmentContent.URL -> content.url
                    is AttachmentContent.Binary -> "data:${source.mimeType};base64,${content.asBase64()}"
                    else -> throw IllegalArgumentException("Unsupported Responses attachment content")
                }
                when (source) {
                    is AttachmentSource.Image -> {
                        put("type", "input_image")
                        put("image_url", data)
                        put("detail", "auto")
                    }
                    is AttachmentSource.File -> {
                        put("type", "input_file")
                        if (source.content is AttachmentContent.URL) put("file_url", data)
                        else put("file_data", data)
                        source.fileName?.let { put("filename", it) }
                    }
                    else -> throw IllegalArgumentException("Unsupported Responses attachment type: ${source::class.simpleName}")
                }
            }
            else -> throw IllegalArgumentException("Unsupported Responses content part: ${part::class.simpleName}")
        }
    }

    // ------------------------------------------------------------------
    // Responses API 流式（真流式：SSE 逐事件解析，推理/正文/工具参数按增量发帧）
    // ------------------------------------------------------------------

    /**
     * Responses API 真流式。
     *
     * 请求 stream=true，SSE data 行逐条解析为 [SanitizedResponsesStreamEvent]：
     * - reasoning_text.delta / reasoning_summary_text.delta → [StreamFrame.ReasoningDelta]
     * - output_text.delta / refusal.delta → [StreamFrame.TextDelta]
     * - function_call_arguments.delta → [StreamFrame.ToolCallDelta]（call_id/name 取自 output_item.added）
     * - response.completed → usage 记账 + End 帧
     *
     * text/reasoning 由 Koog builder 生成 Complete；工具按 output_index 独立累计，
     * 在 done/completed 事件确认后生成唯一 ToolCallComplete，避免并行工具或正文交错时
     * 单 pending 槽把未完成补丁提前冲成非法 JSON。所有输入 delta 仍在到达时立刻外显。
     */
    private fun executeStreamingResponsesAPI(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>
    ): Flow<StreamFrame> {
        val requestJson = buildResponsesRequestJson(prompt, model, tools, stream = true)
        DebugLog.event("SSE", "POST $responsesAPIPath (Responses API, stream=true)")

        return streamSseFrames(
            path = responsesAPIPath,
            requestBody = requestJson,
            timingLabel = "responses events",
            logPrefix = "responses",
            extraHeaders = {
                // 每次实际收集（包括重试）重新获取凭据；不能把首次 access token
                // 固定在 client 的默认头里让长任务过期后仍反复发送旧值。
                val auth = if (chatGptPlan) accessTokenProvider?.invoke()?.let {
                    mapOf("Authorization" to "Bearer $it")
                }.orEmpty() else emptyMap()
                auth + openCodeSessionHeaders(prompt)
            },
            stopOnEmptyData = true,
        ) { dataLines ->
            dataLines
                .map { data ->
                    decodeReceivedJson<SanitizedResponsesStreamEvent>(data, JsonRecordKind.SSE_EVENT, ::checkResponsesResponseError)
                }
                .let { processResponsesStreamingFlow(it) }
                .requireEndFrame()
        }
    }

    internal fun processResponsesStreamingFlow(
        events: Flow<SanitizedResponsesStreamEvent>
    ): Flow<StreamFrame> = flow {
        val output = this
        // The Koog builder has one pending tool slot. Responses may interleave tool
        // indices and commentary, so tools are accumulated independently below. The
        // builder still owns text/reasoning completions and flushes at tool boundaries.
        val frames = StreamFrameFlowBuilder(output)
        val toolMetaByIndex = HashMap<Int, SanitizedResponsesOutputItem>()
        val indexByItemId = HashMap<String, Int>()
        val indexByCallId = HashMap<String, Int>()
        val customInputs = HashMap<Int, ApplyPatchProtocol.StreamingArguments>()
        val functionInputs = HashMap<Int, StringBuilder>()
        val finalFunctionArguments = HashMap<Int, String>()
        val completedTools = mutableSetOf<Int>()
        val textByPart = mutableMapOf<Triple<Int?, Int?, Boolean>, StringBuilder>()
        val completedText = mutableSetOf<Triple<Int?, Int?, Boolean>>()
        var activeTextPart: Triple<Int?, Int?, Boolean>? = null

        class ReasoningState(
            var id: String? = null,
            var outputIndex: Int? = null,
            val contentParts: LinkedHashMap<Int, StringBuilder> = linkedMapOf(),
            val summaryParts: LinkedHashMap<Int, StringBuilder> = linkedMapOf(),
            var encrypted: String? = null,
            var emitted: Boolean = false,
        )
        val reasoningStates = mutableListOf<ReasoningState>()
        val reasoningByItemId = HashMap<String, ReasoningState>()
        val reasoningByIndex = HashMap<Int, ReasoningState>()
        var reasoningTextDeltaCount = 0
        var reasoningSummaryDeltaCount = 0
        var reasoningDoneEventCount = 0
        val observedEventTypes = LinkedHashSet<String>()

        fun resolveReasoningState(itemId: String?, outputIndex: Int?): ReasoningState {
            val existing = itemId?.let(reasoningByItemId::get)
                ?: outputIndex?.let(reasoningByIndex::get)
                ?: if (itemId == null && outputIndex == null) reasoningStates.lastOrNull { !it.emitted }
                else if (outputIndex == null) reasoningStates.singleOrNull { it.id == null }
                else null
            val state = existing ?: ReasoningState(id = itemId, outputIndex = outputIndex).also { reasoningStates.add(it) }
            if (state.id == null && itemId != null) state.id = itemId
            if (state.outputIndex == null && outputIndex != null) state.outputIndex = outputIndex
            itemId?.let { reasoningByItemId[it] = state }
            outputIndex?.let { reasoningByIndex[it] = state }
            return state
        }

        suspend fun emitReasoningDeltaPart(state: ReasoningState, isSummary: Boolean, partIndex: Int, delta: String) {
            if (delta.isEmpty()) return
            frames.tryEmitPendingText()
            val buf = (if (isSummary) state.summaryParts else state.contentParts).getOrPut(partIndex) { StringBuilder() }
            buf.append(delta)
            if (isSummary) reasoningSummaryDeltaCount++ else reasoningTextDeltaCount++
            output.emit(
                StreamFrame.ReasoningDelta(
                    id = state.id,
                    text = if (isSummary) null else delta,
                    summary = if (isSummary) delta else null,
                    index = state.outputIndex,
                )
            )
        }

        suspend fun applyReasoningFinalPart(state: ReasoningState, isSummary: Boolean, partIndex: Int, finalText: String) {
            if (finalText.isEmpty()) return
            val buf = (if (isSummary) state.summaryParts else state.contentParts).getOrPut(partIndex) { StringBuilder() }
            val received = buf.toString()
            val suffix = when {
                received.isEmpty() -> finalText
                finalText.startsWith(received) -> finalText.substring(received.length)
                else -> ""
            }
            if (suffix.isNotEmpty()) {
                emitReasoningDeltaPart(state, isSummary, partIndex, suffix)
            }
        }

        suspend fun flushReasoningState(state: ReasoningState) {
            if (state.emitted) return
            val content = state.contentParts.values.map { it.toString() }.filter { it.isNotEmpty() }
            val summary = state.summaryParts.values.map { it.toString() }.filter { it.isNotEmpty() }
            if (content.isNotEmpty() || summary.isNotEmpty() || !state.encrypted.isNullOrBlank()) {
                output.emit(
                    StreamFrame.ReasoningComplete(
                        id = state.id,
                        content = content,
                        summary = summary.ifEmpty { null },
                        encrypted = state.encrypted,
                        index = state.outputIndex,
                    )
                )
            }
            state.emitted = true
        }

        suspend fun flushPendingReasoning() {
            reasoningStates.forEach { if (!it.emitted) flushReasoningState(it) }
        }

        suspend fun reconcileReasoningItem(item: SanitizedResponsesOutputItem, outputIndex: Int?): ReasoningState {
            val state = resolveReasoningState(item.id, outputIndex)
            item.encryptedContent?.takeIf { it.isNotBlank() }?.let { state.encrypted = it }
            item.content.forEachIndexed { idx, part ->
                part.text?.takeIf { it.isNotEmpty() }?.let { applyReasoningFinalPart(state, isSummary = false, idx, it) }
            }
            item.summary.forEachIndexed { idx, part ->
                part.text?.takeIf { it.isNotEmpty() }?.let { applyReasoningFinalPart(state, isSummary = true, idx, it) }
            }
            return state
        }

        suspend fun emitTextPart(key: Triple<Int?, Int?, Boolean>, delta: String) {
            flushPendingReasoning()
            if (key != activeTextPart) frames.tryEmitPendingText()
            activeTextPart = key
            if (delta.isNotEmpty()) frames.emitTextDelta(delta, key.first)
        }

        suspend fun emitToolFrame(frame: StreamFrame) {
            frames.tryEmitPendingText()
            flushPendingReasoning()
            output.emit(frame)
        }

        fun toolIndex(
            outputIndex: Int?,
            itemId: String?,
            item: SanitizedResponsesOutputItem?,
        ): Int? {
            val indices = listOfNotNull(
                outputIndex,
                itemId?.let(indexByItemId::get),
                item?.id?.let(indexByItemId::get),
                item?.callId?.let(indexByCallId::get),
            ).distinct()
            require(indices.size <= 1) { "Conflicting Responses tool output indices: $indices" }
            return indices.singleOrNull()
        }

        fun indexOf(event: SanitizedResponsesStreamEvent): Int? {
            val index = toolIndex(event.outputIndex, event.itemId, event.item)
            val meta = index?.let(toolMetaByIndex::get)
            require(event.itemId == null || meta?.id == null || event.itemId == meta.id) {
                "Responses tool item ID changed for output index $index"
            }
            require(event.name == null || meta?.name == null || event.name == meta.name) {
                "Responses tool name changed for output index $index"
            }
            return index
        }

        fun validateFinalItem(index: Int, item: SanitizedResponsesOutputItem) {
            val meta = toolMetaByIndex.getValue(index)
            require(item.type == meta.type &&
                (item.id == null || meta.id == null || item.id == meta.id) &&
                (item.callId == null || item.callId == meta.callId) &&
                (item.name == null || item.name == meta.name)
            ) { "Responses tool identity changed for output index $index" }
            require(item.status == null || item.status == "completed") {
                "Incomplete Responses tool call at output index $index"
            }
        }

        fun confirmFunctionArguments(index: Int, arguments: String) {
            val previous = finalFunctionArguments.putIfAbsent(index, arguments)
            require(previous == null || previous == arguments) { "Final function JSON arguments disagree for output index $index" }
        }

        suspend fun completeTool(index: Int, finalItem: SanitizedResponsesOutputItem? = null, finalInput: String? = null) {
            // input.done can precede output_item.done; validate final item status even
            // when its arguments were already completed by the earlier event.
            finalItem?.let { validateFinalItem(index, it) }
            if (index in functionInputs) {
                finalItem?.arguments?.let { confirmFunctionArguments(index, it) }
            }
            if (index in completedTools) {
                customInputs[index]?.completeArguments(finalInput ?: finalItem?.input)
                return
            }
            val meta = requireNotNull(toolMetaByIndex[index]) { "Tool completion without an added item" }
            val encoder = customInputs[index]
            val arguments = if (encoder != null) {
                val suffix = encoder.close(finalInput ?: finalItem?.input)
                emitToolFrame(StreamFrame.ToolCallDelta(meta.callId, meta.name, suffix, index))
                encoder.completeArguments()
            } else {
                val received = requireNotNull(functionInputs[index])
                finalFunctionArguments[index]?.let { final ->
                    require(final.startsWith(received.toString())) { "Function arguments disagree with streamed deltas" }
                    val suffix = final.substring(received.length)
                    if (suffix.isNotEmpty()) {
                        received.append(suffix)
                        emitToolFrame(StreamFrame.ToolCallDelta(meta.callId, meta.name, suffix, index))
                    }
                }
                val args = received.toString()
                confirmFunctionArguments(index, args)
                args
            }
            emitToolFrame(StreamFrame.ToolCallComplete(meta.callId, requireNotNull(meta.name), arguments, index))
            completedTools.add(index)
        }

        events.collect { event ->
            observedEventTypes.add(event.type)
            when (event.type) {
                "response.output_item.added" -> {
                    val item = event.item ?: return@collect
                    if (item.type == "reasoning") {
                        resolveReasoningState(item.id, event.outputIndex)
                    } else if (item.isToolCall) {
                        val callId = item.requireCallId()
                        val name = item.requireToolName()
                        val index = requireNotNull(event.outputIndex) { "Missing Responses tool output index for call $callId" }
                        require(index >= 0) { "Invalid Responses tool output index: $index" }
                        require(index !in toolMetaByIndex) { "Duplicate tool output index: $index" }
                        require(indexByCallId.putIfAbsent(callId, index) == null) { "Duplicate Responses call ID: $callId" }
                        item.id?.let {
                            require(indexByItemId.putIfAbsent(it, index) == null) { "Duplicate Responses tool item ID: $it" }
                        }
                        toolMetaByIndex[index] = item
                        val args = if (item.type == "custom_tool_call") {
                            require(name == ApplyPatchProtocol.TOOL_NAME) { "Unsupported custom tool: $name" }
                            ApplyPatchProtocol.StreamingArguments().also { customInputs[index] = it }.open(item.input.orEmpty())
                        } else {
                            item.arguments.orEmpty().also { functionInputs[index] = StringBuilder(it) }
                        }
                        emitToolFrame(StreamFrame.ToolCallDelta(callId, name, args, index))
                    }
                }
                "response.reasoning_text.delta" -> event.delta?.takeIf { it.isNotEmpty() }?.let { delta ->
                    val state = resolveReasoningState(event.itemId, event.outputIndex)
                    emitReasoningDeltaPart(state, isSummary = false, event.contentIndex ?: 0, delta)
                }
                "response.reasoning_text.done" -> (event.text ?: event.delta)?.takeIf { it.isNotEmpty() }?.let { finalText ->
                    reasoningDoneEventCount++
                    val state = resolveReasoningState(event.itemId, event.outputIndex)
                    applyReasoningFinalPart(state, isSummary = false, event.contentIndex ?: 0, finalText)
                }
                "response.reasoning_summary_text.delta" -> event.delta?.takeIf { it.isNotEmpty() }?.let { delta ->
                    val state = resolveReasoningState(event.itemId, event.outputIndex)
                    emitReasoningDeltaPart(state, isSummary = true, event.summaryIndex ?: event.contentIndex ?: 0, delta)
                }
                "response.reasoning_summary_text.done" -> (event.text ?: event.delta)?.takeIf { it.isNotEmpty() }?.let { finalSummary ->
                    reasoningDoneEventCount++
                    val state = resolveReasoningState(event.itemId, event.outputIndex)
                    applyReasoningFinalPart(state, isSummary = true, event.summaryIndex ?: event.contentIndex ?: 0, finalSummary)
                }
                "response.output_text.delta", "response.refusal.delta",
                "response.output_text.done", "response.refusal.done" -> {
                    val refusal = event.type.startsWith("response.refusal.")
                    val key = Triple(event.outputIndex, event.contentIndex, refusal)
                    val received = textByPart.getOrPut(key) { StringBuilder() }
                    if (event.type.endsWith(".delta")) {
                        require(key !in completedText) { "Responses text delta after completion for part $key" }
                        val delta = requireNotNull(event.delta) { "Missing Responses text delta for part $key" }
                        received.append(delta)
                        emitTextPart(key, delta)
                    } else {
                        val finalText = requireNotNull(if (refusal) event.refusal else event.text) {
                            "Missing finalized Responses text for part $key"
                        }
                        require(finalText.startsWith(received.toString())) { "Final Responses text conflicts with deltas for part $key" }
                        val suffix = finalText.substring(received.length)
                        received.append(suffix)
                        completedText.add(key)
                        emitTextPart(key, suffix)
                    }
                }
                "response.custom_tool_call_input.delta", "response.function_call_arguments.delta" -> {
                    val index = requireNotNull(indexOf(event)) { "Tool input delta without an added item" }
                    require(index !in completedTools) { "Tool input delta after completion" }
                    val meta = requireNotNull(toolMetaByIndex[index]) { "Tool delta without metadata" }
                    event.delta?.takeIf { it.isNotEmpty() }?.let { delta ->
                        val args = if (event.type == "response.custom_tool_call_input.delta") {
                            requireNotNull(customInputs[index]) { "Custom input for a function tool" }.append(delta)
                        } else {
                            require(index !in finalFunctionArguments) { "Function argument delta after arguments.done" }
                            requireNotNull(functionInputs[index]) { "Function arguments for a custom tool" }.append(delta)
                            delta
                        }
                        emitToolFrame(StreamFrame.ToolCallDelta(meta.callId, meta.name, args, index))
                    }
                }
                "response.custom_tool_call_input.done" -> {
                    val index = requireNotNull(indexOf(event)) { "Custom input.done without an added item" }
                    require(index in customInputs) { "Custom input.done without a custom tool call" }
                    completeTool(index, finalInput = requireNotNull(event.input) { "Missing custom input in input.done" })
                }
                "response.function_call_arguments.done" -> {
                    val index = requireNotNull(indexOf(event)) { "Function arguments.done without an added item" }
                    require(index in functionInputs) { "Function arguments.done without a function call" }
                    confirmFunctionArguments(index, requireNotNull(event.arguments) { "Missing JSON arguments in arguments.done" })
                }
                "response.output_item.done" -> {
                    val item = event.item
                    if (item?.type == "reasoning") {
                        reasoningDoneEventCount++
                        val state = reconcileReasoningItem(item, event.outputIndex)
                        flushReasoningState(state)
                    } else {
                        val index = indexOf(event)
                        if (item?.isToolCall == true) {
                            require(index != null && index in toolMetaByIndex) { "Responses tool item.done without an added item" }
                        }
                        if (index != null && index in toolMetaByIndex) {
                            completeTool(index, finalItem = requireNotNull(item) { "Missing Responses tool item in output_item.done" })
                        }
                    }
                }
                "response.completed", "response.incomplete" -> {
                    val response = event.response
                    val isIncomplete = event.type == "response.incomplete" || response?.status == "incomplete"
                    require(!chatGptPlan || !isIncomplete) { "Incomplete ChatGPT response" }
                    require(response?.status == null || response.status in setOf("completed", "incomplete")) {
                        "Unexpected Responses terminal status: ${response?.status}"
                    }
                    require(!isIncomplete || toolMetaByIndex.isEmpty()) {
                        "Responses stream ended before tool call completion"
                    }
                    val finalTools = mutableMapOf<Int, SanitizedResponsesOutputItem>()
                    for (item in response?.output.orEmpty()) {
                        if (item.type == "reasoning") {
                            reconcileReasoningItem(item, outputIndex = null)
                            continue
                        }
                        val index = toolIndex(outputIndex = null, itemId = null, item = item)
                        if (item.isToolCall || index != null) {
                            requireNotNull(index) { "Responses terminal tool item without an added item" }
                            validateFinalItem(index, item)
                            require(finalTools.putIfAbsent(index, item) == null) {
                                "Duplicate Responses terminal tool item at output index $index"
                            }
                        }
                    }
                    flushPendingReasoning()
                    toolMetaByIndex.keys.sorted().forEach { index ->
                        val finalItem = finalTools[index]
                        if (index !in completedTools && index in customInputs) {
                            require(finalItem?.input != null) { "Incomplete apply_patch input stream" }
                        }
                        completeTool(index, finalItem)
                    }
                    val finishReason = if (isIncomplete) {
                        "incomplete"
                    } else {
                        response?.output?.lastOrNull { it.type == "message" }?.status
                            ?: "completed"
                    }
                    DebugLog.event(
                        "SSE-Frame",
                        "responses summary: events=${observedEventTypes.joinToString(",")}, " +
                            "reasoningTextDeltas=$reasoningTextDeltaCount, " +
                            "reasoningSummaryDeltas=$reasoningSummaryDeltaCount, " +
                            "reasoningDone=$reasoningDoneEventCount, " +
                            "reasoningItems=${reasoningStates.size}, finishReason=$finishReason"
                    )
                    frames.emitEnd(finishReason, responsesMetaInfo(response?.usage))
                }
                "response.failed" -> {
                    val error = response_error(event)
                    throw LLMClientException(clientName, "Responses stream failed: ${error.first} ${error.second}".trim())
                }
                "error" -> throw LLMClientException(clientName,
                    "Responses stream error: ${event.code.orEmpty()} ${event.message.orEmpty()}".trim())
            }
        }
    }

    /** response.failed 事件：错误明细在 response.error 里（standalone error 事件才在顶层） */
    private fun response_error(event: SanitizedResponsesStreamEvent): Pair<String?, String?> =
        event.response?.error?.let { it.code to it.message } ?: (event.code to event.message)

    private fun responsesMetaInfo(usage: SanitizedResponsesUsage?): ResponseMetaInfo? =
        usage?.let {
            buildUsageMetaInfo(
                totalTokens = it.totalTokens,
                inputTokens = it.effectiveInputTokens,
                outputTokens = it.effectiveOutputTokens,
                cachedTokens = it.effectiveCachedTokens,
                cacheWriteTokens = it.effectiveCacheWriteTokens,
            )
        }

    // ------------------------------------------------------------------
    // 流式帧处理
    // ------------------------------------------------------------------

    /** 在成功 DTO 忽略扩展字段之前捕获原始错误；同时覆盖无 choices 的错误帧。 */
    internal fun checkChatResponseError(rawResponse: String) {
        val envelope = sanitizeJson.decodeFromString<SanitizedChatErrorEnvelope>(rawResponse)
        val error = envelope.error ?: envelope.choices.firstNotNullOfOrNull { it.error }
        if (error == null && envelope.choices.none { it.finishReason == "error" }) return
        throwProviderResponseError(rawResponse, error)
    }

    internal fun checkResponsesResponseError(rawResponse: String) {
        val envelope = sanitizeJson.decodeFromString<SanitizedResponsesErrorEnvelope>(rawResponse)
        val error = envelope.error ?: envelope.response?.error
        if (error == null && envelope.type !in setOf("error", "response.failed") &&
            envelope.status != "failed" && envelope.response?.status != "failed") return
        val details = error ?: sanitizeJson.parseToJsonElement(rawResponse) as kotlinx.serialization.json.JsonObject
        throwProviderResponseError(rawResponse, details)
    }

    private fun throwProviderResponseError(rawResponse: String, error: kotlinx.serialization.json.JsonObject?): Nothing {
        val code = (error?.get("code") as? JsonPrimitive)?.intOrNull?.takeIf { it in 400..599 }
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull
            ?: "Provider reported an error without an error message."
        // 原始响应保存在 cause，统一分类/重试/子代理事件均可取回，不伪装成本地状态错误。
        throw LLMClientException(clientName, message,
            KoogHttpClientException(statusCode = code, errorBody = rawResponse))
    }

    // internal 以便 MederiOpenAILLMClientTest 直接驱动流式管线
    internal fun processStreamingFlow(response: Flow<SanitizedStreamResponse>): Flow<StreamFrame> = flow {
        var finishReason: String? = null
        var metaInfo: ResponseMetaInfo? = null
        var toolCallDeltaCount = 0
        // 工具调用 index 归一化：部分 OpenAI 兼容端点（deepseek）只在首个 delta 带 index、
        // 后续续片省略 id 和 index。Koog 的 StreamFrameFlowBuilder 自己会合并续片
        // （id 相同 or id 空 → appendArgumentsDelta），这里只需要把 index 兜底补上，
        // 保证 index 序列自洽不抛 UnexpectedPartialToolCallIndex。切不可自己缓冲拆帧——
        // 之前尝试缓冲后续片再 flush，反而把一次调用拆成 N 个空壳 Complete 帧污染消息历史。
        var lastToolCallIndex: Int? = null
        // 并行工具调用按 index 独立成槽累积（与 Responses 路径 toolMetaByIndex/functionInputs
        // 同构）：Koog builder 只有一个 pending 槽，交错 index 时一边冲刷旧槽一边开新槽，
        // 把一次调用切成多个残片 Complete。参数文本只 append 不 flush，Complete 仅在流尾
        // 按 index 升序补发一次。注意 OpenAIStreamToolCall.index 在 Koog 1.4.0 是非空 Int，
        // 缺省 index 的续片在反序列化时是 0——wireIndex==0 且当前槽非 0 时按续片处理
        // （deepseek 式省略 index），其余照常按 resolvedIndex 归槽。
        val toolMetaByIndex = LinkedHashMap<Int, Pair<String?, String?>>()
        val argsByIndex = HashMap<Int, StringBuilder>()
        // text/reasoning Complete 冲刷：与 Koog builder 语义对齐——本地累计本段增量，
        // 工具帧到来或流尾才发 Complete（有 pending 才发），Delta 帧仍即时直发。
        var pendingText: StringBuilder? = null
        var pendingTextIndex: Int? = null
        var pendingReasoningText: StringBuilder? = null
        var pendingReasoningIndex: Int? = null
        // 同一 chunk 同时带 content 与 reasoning_content 时（deepseek 等 OpenAI 兼容端点
        // 偶发在推理/正文切换点挤块），块内先后不能写死 content 优先——否则正文尾巴前的
        // 推理增量被 flush 到正文之后，落库成 推理|正文|推理|正文 的交错。按「延续上一段」
        // 决定先后：上一段是推理 → 先处理 reasoning 再 content；否则先 content 再 reasoning。
        var lastSegmentWasReasoning = false

        suspend fun flushPendingText() {
            pendingText?.let { emit(StreamFrame.TextComplete(it.toString(), pendingTextIndex)) }
            pendingText = null
            pendingTextIndex = null
        }

        suspend fun flushPendingReasoning() {
            pendingReasoningText?.let {
                emit(StreamFrame.ReasoningComplete(id = null, content = listOf(it.toString()), index = pendingReasoningIndex))
            }
            pendingReasoningText = null
            pendingReasoningIndex = null
        }

        suspend fun acceptContent(delta: String, index: Int?) {
            DebugLog.debug("SSE-Frame", "chat textDelta len=${delta.length}")
            flushPendingReasoning()
            if (pendingText == null) {
                pendingText = StringBuilder(delta)
                pendingTextIndex = index
            } else {
                pendingText!!.append(delta)
            }
            emitTextDelta(delta, index)
            lastSegmentWasReasoning = false
        }

        suspend fun acceptReasoning(delta: String, index: Int?) {
            DebugLog.debug("SSE-Frame", "chat reasoningDelta len=${delta.length}")
            flushPendingText()
            if (pendingReasoningText == null) {
                pendingReasoningText = StringBuilder(delta)
                pendingReasoningIndex = index
            } else {
                pendingReasoningText!!.append(delta)
            }
            emitReasoningDelta(text = delta, index = index)
            lastSegmentWasReasoning = true
        }

        response.collect { chunk ->
            chunk.choices.firstOrNull()?.let { choice ->
                val contentDelta = choice.delta.content?.takeIf { it.isNotEmpty() }
                val reasoningDelta = choice.delta.effectiveReasoning?.takeIf { it.isNotEmpty() }
                val contentFirst = contentDelta != null && (reasoningDelta == null || !lastSegmentWasReasoning)
                if (contentDelta != null && contentFirst) {
                    acceptContent(contentDelta, choice.index)
                }
                if (reasoningDelta != null) {
                    acceptReasoning(reasoningDelta, choice.index)
                }
                if (contentDelta != null && !contentFirst) {
                    acceptContent(contentDelta, choice.index)
                }
                choice.delta.toolCalls?.forEach { toolCall ->
                    val wireIndex = toolCall.index
                    val resolvedIndex = when {
                        wireIndex == 0 && toolMetaByIndex.isNotEmpty() && 0 !in toolMetaByIndex -> lastToolCallIndex
                        else -> wireIndex
                    } ?: lastToolCallIndex
                    if (resolvedIndex != null) lastToolCallIndex = resolvedIndex
                    toolCallDeltaCount++
                    DebugLog.event(
                        "SSE-Frame",
                        "chat toolCallDelta #$toolCallDeltaCount: id=${toolCall.id}, " +
                            "wireIndex=${toolCall.index}, resolvedIndex=$resolvedIndex, " +
                            "name=${toolCall.function?.name}, argsLen=${toolCall.function?.arguments?.length ?: 0}"
                    )
                    flushPendingText()
                    flushPendingReasoning()
                    // Koog 会把 null 参数合成为 "{}"；空增量保留缺失状态供完整调用校验。
                    val argsDelta = toolCall.function?.arguments.orEmpty()
                    val cleanId = toolCall.id?.takeUnless { it.isBlank() }
                    val cleanName = toolCall.function?.name
                    if (resolvedIndex != null) {
                        val slot = resolvedIndex
                        val prev = toolMetaByIndex[slot]
                        toolMetaByIndex[slot] = Pair(
                            cleanId ?: prev?.first,
                            cleanName ?: prev?.second,
                        )
                        argsByIndex.getOrPut(slot) { StringBuilder() }.append(argsDelta)
                    }
                    emitToolCallDelta(
                        id = toolCall.id,
                        name = toolCall.function?.name,
                        content = argsDelta,
                        index = resolvedIndex,
                    )
                }
                choice.finishReason?.takeIf { it.isNotBlank() }?.let {
                    finishReason = it
                    DebugLog.event("SSE-Frame", "chat finishReason=$it")
                }
            }
            chunk.usage?.let { metaInfo = chatMetaInfo(it, metaInfo) }
        }

        DebugLog.event("SSE-Frame", "chat emitEnd: finishReason=$finishReason, toolCallDeltas=$toolCallDeltaCount, usage=${metaInfo != null}")
        // 与 builder emitEnd 冲刷顺序一致：ToolCallComplete → TextComplete → ReasoningComplete → End
        toolMetaByIndex.keys.sorted().forEach { index ->
            val (id, name) = toolMetaByIndex.getValue(index)
            emit(StreamFrame.ToolCallComplete(id, name ?: "", argsByIndex[index]?.toString() ?: "{}", index))
        }
        flushPendingText()
        flushPendingReasoning()
        emitEnd(finishReason, metaInfo)
    }

    // ------------------------------------------------------------------
    // 辅助（Chat / Responses 共享传输与用量清洗）
    // ------------------------------------------------------------------

    private suspend fun postJson(
        path: String,
        requestJson: String,
        failureLabel: String,
        headers: Map<String, String> = emptyMap(),
    ): String = try {
        httpClient.post(
            path = path,
            requestBody = requestJson,
            requestBodyType = String::class,
            responseType = String::class,
            headers = headers,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DebugLog.error("SSE", "$failureLabel: ${e.message}", e)
        throw LLMClientException(clientName, e.message, e)
    }

    private fun streamSseFrames(
        path: String,
        requestBody: String,
        timingLabel: String,
        logPrefix: String,
        extraHeaders: suspend () -> Map<String, String> = { emptyMap() },
        stopOnEmptyData: Boolean,
        transformDataLines: (Flow<String>) -> Flow<StreamFrame>,
    ): Flow<StreamFrame> = flow {
        val timing = StreamTimingLog("SSE-Timing", timingLabel)
        var sawDone = false
        var bytesReceived = 0L
        var linesReceived = 0
        // 流遥测：起始时间进入流式时记录一次，按已收 SSE data 帧累计帧数与字符数。
        val streamStartNanos = System.nanoTime()
        var streamCharsReceived = 0L
        var streamChunksReceived = 0
        // 原始 SSE 行 ring buffer（data: 过滤前）+ 非 data: 错误信号行——供断流诊断
        val lastRawLines = ArrayDeque<String>()
        val errorSseLines = mutableListOf<String>()
        try {
            val authHeaders = extraHeaders()
            emitAll(
                httpClient.lines(
                    path = path,
                    requestBody = requestBody,
                    requestBodyType = String::class,
                    headers = authHeaders + mapOf(
                        "Accept" to "text/event-stream",
                        "Cache-Control" to "no-cache",
                        "Content-Type" to "application/json"
                    )
                )
                    .timeout(SSE_IDLE_TIMEOUT)
                    .catch { e ->
                        if (e is TimeoutCancellationException) {
                            DebugLog.error(
                                "SSE",
                                "SSE $logPrefix idle timeout triggered: no lines received for ${SSE_IDLE_TIMEOUT.inWholeSeconds}s (lines=$linesReceived, bytes=$bytesReceived)"
                            )
                            throw SseIdleTimeoutException(
                                "SSE idle timeout: no data received for ${SSE_IDLE_TIMEOUT.inWholeSeconds}s"
                            )
                        } else {
                            throw e
                        }
                    }
                    .onEach {
                        timing.sample(it.length)
                        bytesReceived += it.length
                        linesReceived++
                        lastRawLines.addLast(it)
                        while (lastRawLines.size > 5) lastRawLines.removeFirst()
                        if (!it.startsWith("data:") && it.isNotBlank()) {
                            val lower = it.lowercase()
                            if (lower.contains("error") || it.startsWith("event:")) {
                                if (errorSseLines.size < 10) errorSseLines.add(it)
                            }
                        }
                    }
                    // SSE 注释行（`: ping` / `: OPENROUTER PROCESSING` 等 keep-alive）与
                    // event:/id:/retry: 行不是 JSON——不过滤直接解码会抛异常炸断整条流。
                    .filter { it.startsWith("data:") }
                    .map { line -> line.removePrefix("data:").trim() }
                    .onEach { data ->
                        if (data == "[DONE]" || (stopOnEmptyData && data.isEmpty())) sawDone = true
                        streamChunksReceived++
                        streamCharsReceived += data.length
                    }
                    .takeWhile { data -> data != "[DONE]" && (!stopOnEmptyData || data.isNotEmpty()) }
                    .onCompletion { error ->
                        val mode = when {
                            error != null -> "exception"
                            sawDone -> "done"
                            else -> "premature-close"
                        }
                        DebugLog.event(
                            "SSE",
                            "$logPrefix lines flow closed: mode=$mode, lines=$linesReceived, bytes=$bytesReceived, " +
                                "sawDone=$sawDone, cause=${error?.message?.take(120) ?: "none"}"
                        )
                        StreamTrace.record("Stream.Summary", mapOf(
                            "event" to "flow-completion",
                            "mode" to mode,
                            "lines" to linesReceived.toString(),
                            "bytes" to bytesReceived.toString(),
                            "cause" to (error?.message?.take(120) ?: "none")
                        ))
                        val ts = timing.snapshot()
                        lastStreamDiagnostics = StreamCloseDiagnostics(
                            mode = mode,
                            linesReceived = linesReceived,
                            bytesReceived = bytesReceived,
                            durationMs = ts.durationMs,
                            maxGapMs = ts.maxGapMs,
                            ttfbMs = ts.ttfbMs,
                            lastRawLines = lastRawLines.toList(),
                            errorSseLines = errorSseLines.toList(),
                            errorType = error?.let { it::class.simpleName },
                            errorMessage = error?.message?.lineSequence()?.firstOrNull()?.take(120)
                        )
                    }
                    .let(transformDataLines)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 采集边界：collect 在 TurnExecutor 等上层调用，拿不到帧循环计数；
            // 将遥测挂到异常上随异常传递，由 ErrorCollector.collect 填入 ErrorContext 对应字段。
            ErrorCollector.attachStreamTelemetry(
                e,
                elapsedMs = (System.nanoTime() - streamStartNanos) / 1_000_000L,
                charsReceived = streamCharsReceived,
                chunksReceived = streamChunksReceived
            )
            DebugLog.error(
                "SSE",
                "$logPrefix streaming failed: lines=$linesReceived, bytes=$bytesReceived, sawDone=$sawDone, " +
                    "cause=${e.message?.take(120)}",
                e
            )
            throw LLMClientException(clientName, e.message, e)
        } finally {
            timing.close()
        }
    }

    private fun chatMetaInfo(usage: SanitizedChatUsage?, previous: ResponseMetaInfo? = null): ResponseMetaInfo =
        buildUsageMetaInfo(
            totalTokens = usage?.totalTokens ?: previous?.totalTokensCount,
            inputTokens = usage?.promptTokens ?: previous?.inputTokensCount,
            outputTokens = usage?.completionTokens ?: previous?.outputTokensCount,
            cachedTokens = usage?.effectiveCachedTokens
                ?: (previous?.metadata?.get("cachedTokens") as? JsonPrimitive)?.intOrNull,
            cacheWriteTokens = usage?.effectiveCacheWriteTokens
                ?: (previous?.metadata?.get("cacheWriteTokens") as? JsonPrimitive)?.intOrNull,
        )

    private fun buildUsageMetaInfo(
        totalTokens: Int?,
        inputTokens: Int?,
        outputTokens: Int?,
        cachedTokens: Int?,
        cacheWriteTokens: Int?,
    ): ResponseMetaInfo = ResponseMetaInfo.create(
        clock,
        totalTokensCount = totalTokens,
        inputTokensCount = inputTokens,
        outputTokensCount = outputTokens,
        metadata = buildJsonObject {
            cachedTokens?.let { put("cachedTokens", it) }
            cacheWriteTokens?.let { put("cacheWriteTokens", it) }
        }.takeIf { it.isNotEmpty() }
    )

    private companion object {
        const val OPENCODE_SESSION_HEADER = "x-opencode-session"
    }
}
