package xyz.mederi.infrastructure.koog

import ai.koog.agents.core.agent.entity.AIAgentGraphStrategy
import ai.koog.agents.core.agent.session.AIAgentLLMWriteSession
import ai.koog.agents.core.dsl.builder.AIAgentNodeDelegate
import ai.koog.agents.core.dsl.builder.node
import ai.koog.agents.core.dsl.builder.strategy
import ai.koog.agents.core.dsl.extension.HistoryCompressionStrategy
import ai.koog.agents.core.dsl.extension.ReceivedToolResults
import ai.koog.agents.core.dsl.extension.ToolCalls
import ai.koog.agents.core.dsl.extension.nodeExecuteTools
import ai.koog.agents.core.dsl.extension.nodeLLMCompressHistory
import ai.koog.agents.core.dsl.extension.onToolCalls
import ai.koog.agents.core.environment.ReceivedToolResult
import ai.koog.agents.core.environment.ToolResultKind
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.ext.agent.HistoryCompressionConfig
import ai.koog.prompt.Prompt
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.toMessageResponse
import ai.koog.serialization.JSONObject
import ai.koog.serialization.JSONPrimitive
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import xyz.mederi.config.MederiIdentity
import xyz.mederi.domain.model.EMPTY_TOOL_OUTPUT_PLACEHOLDER

/**
 * 合并被流式协议切碎的工具调用碎片。
 *
 * 部分端点（deepseek）把一次工具调用拆成多片：首片带 id+name，后续片 id/name 空、
 * 只有 args 增量（`{`、`"path": "calc.py"}`）。Koog StreamFrameFlowBuilder 是
 * "过渡即冲刷"语义（text/reasoning delta 与工具调用挤兑同一个 pending 槽），
 * 中间插着的 text delta 会把进行中的调用提前冲成 Complete——模型明明只调了
 * read_file 一次，重建出来却是 [Call(read_file,{}), Call({}), Call({})] 三个空壳，
 * 空壳进消息历史后下一轮模型调空工具、结果污染上下文（sess_9d484d21 实测）。
 *
 * 合并规则：相邻的 ToolCallComplete，若后片的 id/name 均空（纯 args 续片），
 * 并入前片（args 拼接、name 补缺）。id 非空 = 新调用，不合并。
 */
internal fun List<StreamFrame>.mergeFragmentedToolCalls(): List<StreamFrame> {
    if (none { it is StreamFrame.ToolCallComplete }) return this
    val out = mutableListOf<StreamFrame>()
    // 上一个命名 ToolCallComplete 在 out 中的下标；续片（id/name 空）的 args 并入它。
    // TextDelta/TextComplete 可以穿插在续片之间（Koog builder 挤兑 pending 槽的副产品），
    // 所以不能只看 out.lastOrNull()——要跨非 TC 帧记住位置。
    var lastNamedCallIdx: Int? = null
    for (frame in this) {
        if (frame is StreamFrame.TextComplete && frame.text.isBlank()) continue  // 丢空 Text
        val isContinuation = frame is StreamFrame.ToolCallComplete &&
            frame.id.isNullOrBlank() && frame.name.isNullOrBlank() &&
            lastNamedCallIdx != null
        if (isContinuation) {
            val last = out[lastNamedCallIdx!!] as StreamFrame.ToolCallComplete
            out[lastNamedCallIdx] = last.copy(content = (last.content ?: "") + (frame.content ?: ""))
        } else {
            if (frame is StreamFrame.ToolCallComplete) lastNamedCallIdx = out.size
            else if (frame is StreamFrame.End) lastNamedCallIdx = null
            out.add(frame)
        }
    }
    return out
}

internal fun List<StreamFrame>.mergeFragmentedReasoning(): List<StreamFrame> {
    if (count { it is StreamFrame.ReasoningComplete } <= 1) return this
    val out = mutableListOf<StreamFrame>()
    for (frame in this) {
        val last = out.lastOrNull()
        if (frame is StreamFrame.ReasoningComplete && last is StreamFrame.ReasoningComplete &&
            frame.encrypted == null && last.encrypted == null) {
            val mergedContent = last.content + frame.content
            val lastSummary = last.summary
            val frameSummary = frame.summary
            val mergedSummary = when {
                lastSummary != null && frameSummary != null -> lastSummary + frameSummary
                lastSummary != null -> lastSummary
                else -> frameSummary
            }
            out[out.lastIndex] = last.copy(
                content = mergedContent,
                summary = mergedSummary,
                id = last.id ?: frame.id
            )
        } else {
            out.add(frame)
        }
    }
    return out
}

internal fun List<StreamFrame>.mergeFragmentedText(): List<StreamFrame> {
    if (count { it is StreamFrame.TextComplete } <= 1) return this
    val out = mutableListOf<StreamFrame>()
    for (frame in this) {
        val last = out.lastOrNull()
        if (frame is StreamFrame.TextComplete && last is StreamFrame.TextComplete) {
            out[out.lastIndex] = last.copy(text = last.text + frame.text)
        } else {
            out.add(frame)
        }
    }
    return out
}

internal const val MALFORMED_TOOL_ARGS_PLACEHOLDER = """{"_invalid_json_syntax":true}"""

/**
 * 坏工具参数的容忍轮数：首轮只回喂「别再调用、改用文字问用户」的 Harness 通知；
 * 下一轮仍坏说明模型没照做，直接按脱敏诊断失败，不再浪费轮次重试自纠。
 */
private const val MAX_CONSECUTIVE_MALFORMED_TOOL_JSON_ROUNDS = 1

internal data class MalformedToolCallRecord(
    val callId: String,
    val toolName: String,
    val aiFeedback: String,
    val fatalException: JsonRecordException,
)

internal class ToolJsonRecoveryState {
    private var consecutiveMalformedRounds = 0
    private val pendingMalformedByCallId = linkedMapOf<String, MalformedToolCallRecord>()
    private var lastCalls: List<MessagePart.Tool.Call> = emptyList()

    fun beginTurnResponse(malformed: List<MalformedToolCallRecord>) {
        pendingMalformedByCallId.clear()
        if (malformed.isEmpty()) {
            consecutiveMalformedRounds = 0
            return
        }
        consecutiveMalformedRounds++
        if (consecutiveMalformedRounds > MAX_CONSECUTIVE_MALFORMED_TOOL_JSON_ROUNDS) {
            throw malformed.first().fatalException
        }
        malformed.forEach { pendingMalformedByCallId[it.callId] = it }
    }

    fun filterValidCalls(calls: ToolCalls): ToolCalls {
        lastCalls = calls.toolCalls
        val valid = calls.toolCalls.filter { call ->
            val id = call.id
            id == null || id !in pendingMalformedByCallId
        }
        return ToolCalls(valid)
    }

    fun mergeResults(executed: ReceivedToolResults): ReceivedToolResults {
        if (pendingMalformedByCallId.isEmpty() || lastCalls.isEmpty()) return executed
        val executedById = executed.toolResults.associateBy { it.id }
        val unusedExecuted = ArrayDeque(executed.toolResults.filter { it.id == null })
        val merged = lastCalls.mapNotNull { call ->
            val id = call.id
            val malformed = if (id != null) pendingMalformedByCallId[id] else null
            if (malformed != null) {
                val notice = formatMalformedToolArgumentsNotice(malformed.toolName, malformed.fatalException)
                ReceivedToolResult(
                    id = malformed.callId,
                    tool = malformed.toolName,
                    toolArgs = JSONObject(emptyMap()),
                    toolDescription = null,
                    output = notice,
                    resultKind = ToolResultKind.ValidationError(malformed.fatalException),
                    result = JSONPrimitive.of(notice),
                )
            } else {
                (if (id != null) executedById[id] else null) ?: unusedExecuted.removeFirstOrNull()
            }
        }
        pendingMalformedByCallId.clear()
        lastCalls = emptyList()
        return ReceivedToolResults(merged)
    }
}

internal fun List<StreamFrame>.toAssistantMessageSafe(tools: List<ToolDescriptor> = emptyList()): Message.Assistant {
    val (assistant, malformed) = toAssistantMessagePrepared(tools)
    if (malformed.isNotEmpty()) throw malformed.first().fatalException
    return assistant
}

internal fun List<StreamFrame>.toAssistantMessagePrepared(
    tools: List<ToolDescriptor> = emptyList(),
): Pair<Message.Assistant, List<MalformedToolCallRecord>> {
    val start = System.nanoTime()
    // 未完成的推理也是真实输出；Koog 只从 Complete 帧重建消息，不能丢掉末尾 delta。
    val normalized = mutableListOf<StreamFrame>()
    val pendingReasoningText = StringBuilder()
    val pendingReasoningSummary = StringBuilder()
    fun flushPendingReasoning() {
        if (pendingReasoningText.isNotEmpty() || pendingReasoningSummary.isNotEmpty()) {
            normalized.add(
                StreamFrame.ReasoningComplete(
                    id = null,
                    content = if (pendingReasoningText.isNotEmpty()) listOf(pendingReasoningText.toString()) else emptyList(),
                    summary = if (pendingReasoningSummary.isNotEmpty()) listOf(pendingReasoningSummary.toString()) else null,
                )
            )
            pendingReasoningText.clear()
            pendingReasoningSummary.clear()
        }
    }
    for (frame in this) {
        when (frame) {
            is StreamFrame.ReasoningDelta -> {
                pendingReasoningText.append(frame.text.orEmpty())
                pendingReasoningSummary.append(frame.summary.orEmpty())
            }
            is StreamFrame.ReasoningComplete -> {
                pendingReasoningText.clear()
                pendingReasoningSummary.clear()
            }
            is StreamFrame.End -> flushPendingReasoning()
            else -> Unit
        }
        normalized.add(frame)
    }
    flushPendingReasoning()
    val merged = normalized.mergeFragmentedToolCalls()
        .mergeFragmentedReasoning()
        .mergeFragmentedText()
        .filterNot { it is StreamFrame.TextComplete && it.text.isBlank() }

    val malformed = mutableListOf<MalformedToolCallRecord>()
    var syntheticIdx = 0
    val prepared = merged.map { frame ->
        if (frame !is StreamFrame.ToolCallComplete) return@map frame
        val descriptor = tools.firstOrNull { it.name == frame.name }
        when (val check = prepareInboundToolArguments(frame.name, frame.content, descriptor)) {
            is InboundToolArgumentsResult.Valid ->
                if (check.arguments == frame.content) frame else frame.copy(content = check.arguments)
            is InboundToolArgumentsResult.Invalid -> {
                val safeId = frame.id?.takeIf { it.isNotBlank() } ?: "call_malformed_${++syntheticIdx}"
                malformed.add(MalformedToolCallRecord(safeId, frame.name, check.aiFeedback, check.fatalException))
                frame.copy(id = safeId, content = MALFORMED_TOOL_ARGS_PLACEHOLDER)
            }
        }
    }

    val rebuilt = prepared.toMessageResponse()
    val toolCalls = rebuilt.parts.filterIsInstance<MessagePart.Tool.Call>()
    xyz.mederi.debug.DebugLog.event(
        "StreamRebuild",
        "rebuilt assistant: parts=${rebuilt.parts.map { it::class.simpleName }}, " +
            "finishReason=${rebuilt.finishReason}, toolCalls=${toolCalls.map { "${it.tool}(${it.args.toString().take(80)})" }}, " +
            "malformed=${malformed.size}, tookMs=${(System.nanoTime() - start) / 1_000_000}"
    )
    return rebuilt to malformed
}

/** 网络抛错/取消（用户中止、关闭应用）时保留已输出正文/推理落库，再向上抛原异常；绝不执行中断的工具调用。 */
internal suspend fun Flow<StreamFrame>.collectAssistantPreservingPartial(
    persister: TurnIncrementalPersister?, responseId: String?,
    tools: List<ToolDescriptor> = emptyList(),
    recoveryState: ToolJsonRecoveryState? = null,
): Message.Assistant {
    val frames = mutableListOf<StreamFrame>()
    try {
        recordRequestUsage(persister, responseId).collect { frames.add(it) }
        val (assistant, malformed) = frames.toAssistantMessagePrepared(tools)
        if (recoveryState != null) {
            recoveryState.beginTurnResponse(malformed)
        } else if (malformed.isNotEmpty()) {
            throw malformed.first().fatalException
        }
        return assistant
    } catch (error: Throwable) {
        // 取消（用户中止/关闭应用）与流错误同构：半截正文必须先落库再 rethrow
        // （persist-then-rethrow——"手动关闭一定保存"）。persist 失败不吞原异常。
        val partial = frames.filter { it is StreamFrame.TextDelta || it is StreamFrame.TextComplete ||
            it is StreamFrame.ReasoningDelta || it is StreamFrame.ReasoningComplete }
        if (partial.isNotEmpty()) {
            // 中断正文也可能只有delta；仅无Complete时补齐，避免把完整正文重复拼接。
            val text = partial.filterIsInstance<StreamFrame.TextDelta>().joinToString("") { it.text }
            val readable = if (text.isNotEmpty() && partial.none { it is StreamFrame.TextComplete })
                partial + StreamFrame.TextComplete(text) else partial
            val response = readable.toAssistantMessageSafe().let { if (responseId != null) it.copy(id = responseId) else it }
            runCatching { persister?.persistAssistant(response, requestCompleted = false) }
                .onFailure { xyz.mederi.debug.DebugLog.error("Persist", "partial persist on cancel/error failed: ${it.message}", it) }
        }
        throw error
    }
}

internal fun Prompt.withCompactionContinuation(): Prompt {
    val summaryIndex = messages.indexOfFirst { it !is Message.System }
    val summary = messages.getOrNull(summaryIndex) as? Message.Assistant ?: return this
    if (!summary.textContent().startsWith(HistoryStoreChatHistoryProvider.TLDR_PREFIX)) return this

    val hasUserInput = messages.filterIsInstance<Message.User>().any { user ->
        user.parts.any { part ->
            part is MessagePart.ContentPart && (part !is MessagePart.Text || part.text.isNotBlank())
        }
    }
    if (hasUserInput) return this

    val continuation = Message.User(
        "Continue the current task using the conversation summary and tool results.",
        RequestMetaInfo.Empty
    )
    // Keep tool calls and results adjacent, and provide a user message before the assistant history.
    return withMessages { history -> history.toMutableList().apply { add(summaryIndex, continuation) } }
}

private suspend fun AIAgentLLMWriteSession.requestTurnStreaming(): Flow<StreamFrame> {
    val history = prompt
    val requestPrompt = history.withCompactionContinuation()
    if (requestPrompt === history) return requestLLMStreaming()

    // Koog captures the request prompt when creating the flow. Restore history before ChatMemory can write it back.
    prompt = requestPrompt
    return try {
        requestLLMStreaming()
    } finally {
        prompt = history
    }
}

/** 供应商 End 用量由对话和压缩请求共用，保留在账本后再继续处理帧。 */
internal fun Flow<StreamFrame>.recordRequestUsage(
    persister: TurnIncrementalPersister?,
    requestId: String?,
    purpose: String? = null,
): Flow<StreamFrame> {
    if (persister == null || requestId == null) return this
    return kotlinx.coroutines.flow.flow {
        var usageRecorded = false
        collect { frame ->
            if (!usageRecorded && frame is StreamFrame.End) {
                usageRecorded = persister.recordResponseUsage(requestId, frame, purpose)
            }
            emit(frame)
        }
    }
}

/**
 * 哨兵输入：用户消息已由 TurnExecutor 在 turn 启动前落库（durable-first），
 * ChatMemory load 时它会随历史恢复进 prompt。LLM 节点检测到哨兵时
 * 不再 append user()——否则 LLM 会收到重复的用户消息。
 */
val MEDERI_INPUT_PERSISTED: String get() = "\u0000" + MederiIdentity.PRODUCT_NAME + "_input_persisted\u0000"

/**
 * Mederi 自定义单轮 Agent 策略（流式版）。
 *
 * 与 Koog 的 [ai.koog.agents.core.agent.singleRunStrategy] 行为一致，区别有二：
 * 1. LLM 节点用 [ai.koog.prompt.streaming] 的流式请求（requestLLMStreaming）：
 *    - 逐帧消费产生 MESSAGE_DELTA 的输入，UI 实时可见；
 *    - 完整帧通过 [toAssistantMessageSafe] 重建 [Message.Assistant]，继续工具循环。
 * 2. 在执行前验证完整工具参数，非法 JSON 终止该轮，只保留已输出的正文和推理。
 *
 * 输入为 [MEDERI_INPUT_PERSISTED] 时跳过 user() 追加（消息已落库、随历史恢复）。
 */
/**
 * 待注入的用户引导项。
 */
data class SteeringItem(
    val sessionId: String,
    val text: String,
    val request: xyz.mederi.api.SendMessageRequest,
    val timestamp: Long,
    val messageId: String? = request.messageId,
    val parts: List<xyz.mederi.domain.model.MessagePart> = request.parts
)

/** 插话保留完整附件，只有模型输入中的文本包上引导标签；存储仍保留用户原文。 */
internal fun SteeringItem.toKoogSteering(includeImages: Boolean = true): Message.User =
    KoogMessageMapper.toKoogMessage(
        xyz.mederi.domain.model.Message(
            id = messageId,
            sessionId = sessionId,
            role = xyz.mederi.domain.model.MessageRole.USER,
            parts = parts.map { part ->
                if (part is xyz.mederi.domain.model.MessagePart.Text)
                    part.copy(text = xyz.mederi.prompt.SteeringPrompt.wrap(part.text)) else part
            },
            createdAt = java.time.Instant.ofEpochMilli(timestamp).toString()
        ), includeImages = includeImages
    ) as Message.User

private suspend fun ai.koog.agents.core.agent.session.AIAgentLLMWriteSession.collectAndPersistStreamingResponse(
    persister: TurnIncrementalPersister?,
    recoveryState: ToolJsonRecoveryState,
    refreshSystemPrompt: (suspend () -> String?)? = null,
    todoReminder: (suspend (List<Message>) -> TodoReminderInjection?)? = null,
): Message.Assistant {
    val startNs = System.nanoTime()
    // Skill 中途装卸即时生效（方案 A）：load_skill/unload_skill 只写会话激活列表，
    // 每次向 LLM 发请求前经此处重建 system 消息——同一 turn 内下一请求即携带变更后的 skill 全文。
    refreshSystemPrompt?.invoke()?.let { refreshed ->
        rewritePrompt { p ->
            p.withMessages { msgs ->
                if (msgs.firstOrNull() is Message.System) msgs.drop(1) else msgs
            }.withMessages { msgs -> listOf(Message.System(refreshed, RequestMetaInfo.create(KoogClock.System))) + msgs }
        }
    }
    // 按轮数触发的 todo 提醒：每次真正发请求前评估当前 prompt；命中则追加 user 消息（与落库消息共用 id）
    todoReminder?.invoke(prompt.messages)?.let { injection ->
        appendPrompt {
            message(
                Message.User(
                    parts = listOf(MessagePart.Text(injection.text)),
                    metaInfo = RequestMetaInfo.create(KoogClock.System),
                    id = injection.messageId,
                )
            )
        }
        persister?.persistHiddenUserMessage(injection.text, id = injection.messageId)
    }
    val responseId = persister?.beginResponse()
    // 只在此入口标记模型响应数据非法；半截正文/推理已由 collectAssistantPreservingPartial 先落库再 rethrow，
    // 取消与工具参数失败经 wrapModelResponseDataFailure 原样上抛，压缩策略不经过这里。
    val response = try {
        requestTurnStreaming()
            .collectAssistantPreservingPartial(persister, responseId, tools, recoveryState)
    } catch (error: Throwable) {
        throw wrapModelResponseDataFailure(error)
    }
        .let { if (responseId != null) it.copy(id = responseId) else it }
    val durationMs = (System.nanoTime() - startNs) / 1_000_000
    // requestLLMStreaming() 不会自动追加响应。空响应只保留在历史诊断中。
    if (response.parts.isNotEmpty()) appendPrompt { message(response) }
    // 增量持久化：LLM 响应到达即落库。turn 中途崩溃时本轮对话不丢
    // （ChatMemory 的 strategy 级 store 只在 turn 正常结束时执行）
    persister?.persistAssistant(response, durationMs)
    responseId?.let { persister?.completeResponse(it) }
    return response
}

/**
 * 工具结果输出为空（或全空白）时，统一换成 [EMPTY_TOOL_OUTPUT_PLACEHOLDER] 占位文本
 * （对齐 opencode：工具结果从不交空串）。
 *
 * 根因：bash 等工具正常结束但没有任何输出时返回空字符串，发到 Responses API 就是
 * `"output": ""`——部分端点（商汤 SenseNova）把它判为「缺少必填参数 input[N].output」直接 400。
 * 工具结果进入对话的入口就在这里（拼进 prompt + 增量落库），统一在此兜住所有工具。
 * 只处理「纯文本且为空」的结果：带图片/文件附件的工具结果保持原样。
 */
internal fun ReceivedToolResults.withNonEmptyToolOutputs(): ReceivedToolResults =
    ReceivedToolResults(toolResults.map { result ->
        val parts = result.parts
        val blankTextOnly = parts == null ||
            parts.all { it is MessagePart.Text && it.text.isBlank() }
        if (result.output.isNotBlank() || !blankTextOnly) result
        else result.copy(output = EMPTY_TOOL_OUTPUT_PLACEHOLDER, parts = null)
    })

/**
 * Koog nodeLLMSendToolResults 的可持久化变体：tool results 落库后再请求下一轮 LLM。
 *
 * 背景：turn 中途崩溃（限流耗尽/断流）时 ChatMemory 的 strategy 级 store 不执行，
 * tool results（user 消息）会丢——下一轮模型看不到自己上一轮工具调用的结果。
 * 先落库再请求；持久化失败由运行时统一报错，不确认交付。
 * 同时在工具边界检查用户引导队列（Steering），若有中途纠偏指令，包装后在同一步注入 prompt。
 */
private fun nodeLLMSendToolResultsPersistable(
    persister: TurnIncrementalPersister?,
    pollSteering: (() -> SteeringItem?)? = null,
    recoveryState: ToolJsonRecoveryState,
    refreshSystemPrompt: (suspend () -> String?)? = null,
    todoReminder: (suspend (List<Message>) -> TodoReminderInjection?)? = null,
): AIAgentNodeDelegate<ReceivedToolResults, Message.Assistant> =
    node("send_tool_results") {
        // 与 beginResponse() 同理：生成稳定 ID，让增量落库版与内存 Prompt 版共用同一 ID，
        // turn 结束 ChatMemory 回写时按 id 过滤跳过，避免靠内容指纹对齐误判重复追加。
        val toolResultId = "msg_${java.util.UUID.randomUUID()}"
        val results = it.withNonEmptyToolOutputs()
        persister?.persistToolResults(results, id = toolResultId)
        llm.writeSession {
            appendPrompt {
                message(
                    Message.User(
                        parts = results.toolResults.map(ReceivedToolResult::toMessagePart),
                        metaInfo = RequestMetaInfo.create(KoogClock.System),
                        id = toolResultId
                    )
                )
            }
            // 工具边界检查引导注入
            var steer = pollSteering?.invoke()
            while (steer != null) {
                val current = steer
                val steerId = current.messageId ?: "msg_${java.util.UUID.randomUUID()}"
                appendPrompt { message(current.copy(messageId = steerId).toKoogSteering(persister?.includeImages ?: true)) }
                if (current.messageId != null) persister?.consumeSteering(current)
                else persister?.persistSteeringUserMessage(current.text, id = steerId, timestamp = current.timestamp)
                steer = pollSteering?.invoke()
            }
            collectAndPersistStreamingResponse(persister, recoveryState, refreshSystemPrompt, todoReminder)
        }
    }

fun mederiSingleRunStrategy(
    persister: TurnIncrementalPersister? = null,
    pollSteering: (() -> SteeringItem?)? = null,
    refreshSystemPrompt: (suspend () -> String?)? = null,
    todoReminder: (suspend (List<Message>) -> TodoReminderInjection?)? = null,
): AIAgentGraphStrategy<String, String> =
    buildMederiSingleRunStrategy(
        name = MederiIdentity.PRODUCT_NAME + "_single_run",
        compressionConfig = null,
        persister = persister,
        pollSteering = pollSteering,
        refreshSystemPrompt = refreshSystemPrompt,
        todoReminder = todoReminder,
    )

/**
 * Mederi 流式 + 自动压缩策略。
 *
 * 基于 Koog 的 singleRunStrategyWithHistoryCompression，但 LLM 节点改用流式
 * （requestLLMStreaming），保持 UI 实时输出。
 * 压缩节点（nodeLLMCompressHistory）保持 Koog 原版（阻塞调用，对用户透明）。
 */
fun mederiSingleRunStrategyWithCompression(
    config: HistoryCompressionConfig,
    persister: TurnIncrementalPersister? = null,
    pollSteering: (() -> SteeringItem?)? = null,
    refreshSystemPrompt: (suspend () -> String?)? = null,
    todoReminder: (suspend (List<Message>) -> TodoReminderInjection?)? = null,
): AIAgentGraphStrategy<String, String> =
    buildMederiSingleRunStrategy(
        name = MederiIdentity.PRODUCT_NAME + "_single_run_with_compression",
        compressionConfig = config,
        persister = persister,
        pollSteering = pollSteering,
        refreshSystemPrompt = refreshSystemPrompt,
        todoReminder = todoReminder,
    )

private fun buildMederiSingleRunStrategy(
    name: String,
    compressionConfig: HistoryCompressionConfig?,
    persister: TurnIncrementalPersister?,
    pollSteering: (() -> SteeringItem?)?,
    refreshSystemPrompt: (suspend () -> String?)? = null,
    todoReminder: (suspend (List<Message>) -> TodoReminderInjection?)? = null,
): AIAgentGraphStrategy<String, String> =
    strategy<String, String>(name) {
        val recoveryState = ToolJsonRecoveryState()

        val nodeCallLLM by node<String, Message.Assistant>("call_llm_streaming") { message ->
            llm.writeSession {
                if (message != MEDERI_INPUT_PERSISTED) appendPrompt { user(message) }
                collectAndPersistStreamingResponse(persister, recoveryState, refreshSystemPrompt, todoReminder)
            }
        }
        val nodeFilterValidTools by node<ToolCalls, ToolCalls>("filter_valid_tool_calls") { calls ->
            recoveryState.filterValidCalls(calls)
        }
        val nodeExecuteTool by nodeExecuteTools(parallel = true)
        val nodeEmptyToolResults by node<ToolCalls, ReceivedToolResults>("empty_tool_results") {
            ReceivedToolResults(emptyList())
        }
        val nodeMergeMalformedResults by node<ReceivedToolResults, ReceivedToolResults>("merge_malformed_tool_results") { executed ->
            recoveryState.mergeResults(executed)
        }
        val nodeSendToolResult by nodeLLMSendToolResultsPersistable(persister, pollSteering, recoveryState, refreshSystemPrompt, todoReminder)

        val nodeCheckSteering by node<Message.Assistant, String>("check_steering") { response ->
            val steer = pollSteering?.invoke()
            if (steer != null) {
                val steerId = steer.messageId ?: "msg_${java.util.UUID.randomUUID()}"
                llm.writeSession {
                    appendPrompt { message(steer.copy(messageId = steerId).toKoogSteering(persister?.includeImages ?: true)) }
                }
                if (steer.messageId != null) persister?.consumeSteering(steer)
                else persister?.persistSteeringUserMessage(steer.text, id = steerId, timestamp = steer.timestamp)
                MEDERI_INPUT_PERSISTED
            } else {
                response.textContent()
            }
        }

        edge(nodeStart forwardTo nodeCallLLM)
        edge(nodeCallLLM forwardTo nodeFilterValidTools onToolCalls { true })
        edge(nodeCallLLM forwardTo nodeCheckSteering onCondition { it.parts.none { part -> part is MessagePart.Tool.Call } })

        edge(nodeFilterValidTools forwardTo nodeExecuteTool onCondition { it.toolCalls.isNotEmpty() })
        edge(nodeFilterValidTools forwardTo nodeEmptyToolResults onCondition { it.toolCalls.isEmpty() })
        edge(nodeExecuteTool forwardTo nodeMergeMalformedResults)
        edge(nodeEmptyToolResults forwardTo nodeMergeMalformedResults)

        if (compressionConfig != null) {
            val nodeCompressHistory by nodeLLMCompressHistory<ReceivedToolResults>(
                strategy = compressionConfig.compressionStrategy,
                retrievalModel = compressionConfig.retrievalModel
            )
            edge(nodeMergeMalformedResults forwardTo nodeCompressHistory onCondition {
                llm.readSession { compressionConfig.isHistoryTooBig(prompt) }
            })
            edge(nodeMergeMalformedResults forwardTo nodeSendToolResult onCondition {
                llm.readSession { !compressionConfig.isHistoryTooBig(prompt) }
            })
            edge(nodeCompressHistory forwardTo nodeSendToolResult)
        } else {
            edge(nodeMergeMalformedResults forwardTo nodeSendToolResult)
        }

        // 有工具调用时继续工具循环。空响应和纯推理响应也会进入 steering 检查。
        edge(nodeSendToolResult forwardTo nodeFilterValidTools onToolCalls { true })
        edge(nodeSendToolResult forwardTo nodeCheckSteering onCondition { it.parts.none { part -> part is MessagePart.Tool.Call } })
        edge(nodeCheckSteering forwardTo nodeCallLLM onCondition { it == MEDERI_INPUT_PERSISTED })
        edge(nodeCheckSteering forwardTo nodeFinish onCondition { it != MEDERI_INPUT_PERSISTED })
    }

/**
 * 手动压缩专用策略：单节点，只做 replaceHistoryWithTLDR。
 *
 * 在 mini agent 中使用：ChatMemory 加载历史 → 压缩 → ChatMemory 存储压缩后的历史。
 */
fun compressOnlyStrategy(
    compressionStrategy: HistoryCompressionStrategy
): AIAgentGraphStrategy<String, String> =
    strategy<String, String>("compress_only") {
        val nodeCompress by nodeLLMCompressHistory<String>(strategy = compressionStrategy)
        edge(nodeStart forwardTo nodeCompress)
        edge(nodeCompress forwardTo nodeFinish)
    }
