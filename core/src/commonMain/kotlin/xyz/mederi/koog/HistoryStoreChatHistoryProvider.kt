package xyz.mederi.infrastructure.koog

import ai.koog.agents.chatMemory.feature.ChatHistoryProvider
import ai.koog.prompt.message.Message as KoogMessage
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.store.HistoryStore
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * 原始消息诊断元数据（每个 turn 一份，随 provider 构造注入）。
 *
 * 落库的每条消息都打上"这次请求是谁发的"——原始消息查看器据此还原
 * 请求上下文（哪个模型、什么模式、什么项目），不用再猜。
 */
data class MessageDiagnostics(
    val providerId: String? = null,
    val modelId: String? = null,
    val modelName: String? = null,
    val reasoningLevel: String? = null,
    val agentMode: String? = null,
    val projectId: String? = null,
    val turnId: String? = null,
    val workStartedAt: Long? = null,
    val providerEndpoint: String? = null,
    val providerModelId: String? = null,
    val providerName: String? = null,
    val modelsDevKey: String? = null,
    val apiKeyId: String? = null,
    /** 本轮实际注入系统提示词的已激活 skill 名（enabled 过滤后，按注入顺序）；null = 无快照可记录。 */
    val activeSkills: List<String>? = null,
)

/**
 * 工具调用计时登记表（每个 turn 一份）：EventHandler 记录每次工具调用的开始/结束，
 * store 回写时按 toolCallId 把 status/durationMs/error 回填到 ToolResult part 上。
 */
class TurnToolTimings {
    private val starts = java.util.concurrent.ConcurrentHashMap<String, java.time.Instant>()
    private val records = java.util.concurrent.ConcurrentHashMap<String, ToolTiming>()

    fun onStarting(toolCallId: String?) {
        if (toolCallId != null) starts[toolCallId] = Instant.now()
    }

    fun onCompleted(toolCallId: String?) {
        record(toolCallId, status = "completed", error = null)
    }

    fun onFailed(toolCallId: String?, errorMessage: String) {
        record(toolCallId, status = "failed", error = errorMessage.take(2000))
    }

    fun lookup(toolCallId: String?): ToolTiming? = toolCallId?.let { records[it] }

    private fun record(toolCallId: String?, status: String, error: String?) {
        val start = toolCallId?.let { starts.remove(it) } ?: return
        records[toolCallId] = ToolTiming(status, Duration.between(start, Instant.now()).toMillis(), error)
    }
}

data class ToolTiming(val status: String, val durationMs: Long, val error: String?)

/** 给落库消息打诊断元数据（只补空不覆盖——诊断字段是增强信息）。 */
internal fun xyz.mederi.domain.model.Message.withDiagnostics(d: MessageDiagnostics): xyz.mederi.domain.model.Message =
    copy(
        providerId = providerId ?: d.providerId,
        providerName = providerName ?: d.providerName,
        providerEndpoint = providerEndpoint ?: d.providerEndpoint,
        modelId = modelId ?: d.modelId,
        providerModelId = providerModelId ?: d.providerModelId,
        modelsDevKey = modelsDevKey ?: d.modelsDevKey,
        modelName = modelName ?: d.modelName,
        reasoningLevel = reasoningLevel ?: d.reasoningLevel,
        apiKeyId = apiKeyId ?: d.apiKeyId,
        agentMode = agentMode ?: d.agentMode,
        projectId = projectId ?: d.projectId,
        turnId = turnId ?: d.turnId,
        workStartedAt = workStartedAt ?: d.workStartedAt,
        activeSkills = activeSkills ?: d.activeSkills,
        isFinalAnswer = isFinalAnswer ?: if (role == MessageRole.ASSISTANT && d.turnId != null) false else null
    )

/**
 * Assistant 消息近似耗时：Koogy ResponseMetaInfo 的 timestamp 是响应创建时刻，
 * 与落库时刻之差包含流式传输全程——作为 LLM 请求耗时的下界估计够诊断用。
 */
internal fun xyz.mederi.domain.model.Message.withAssistantDuration(
    koog: KoogMessage,
    storedAt: Instant
): xyz.mederi.domain.model.Message =
    if (role != MessageRole.ASSISTANT) this
    else copy(durationMs = durationMs ?: run {
        val created = Instant.parse(koog.metaInfo.timestamp.toString())
        val delta = Duration.between(created, storedAt).toMillis()
        if (delta >= 0) delta else null
    })

/**
 * 按 toolCallId 回填工具执行状态与耗时（ToolResult part）。
 * 没有登记记录（如压缩回写的历史消息）保持原样。
 */
internal fun xyz.mederi.domain.model.Message.withToolTimings(
    timings: TurnToolTimings?
): xyz.mederi.domain.model.Message {
    if (timings == null) return this
    val changed = parts.map { part ->
        if (part is MessagePart.ToolResult) {
            timings.lookup(part.id)?.let { t ->
                part.copy(status = t.status, durationMs = t.durationMs, error = t.error)
            } ?: part
        } else part
    }
    return if (changed == parts) this else copy(parts = changed)
}

/**
 * 将 Mederi 的 HistoryStore 桥接到 Koog 的 ChatHistoryProvider。
 *
 * 核心设计：**对话历史只有一套（HistoryStore 全量保存，UI 可见），AI 视图是它的窗口**。
 *
 * - load：找到最后一条 SUMMARY（压缩标记）消息，只返回「标记本身 + 标记之后」的消息。
 *   标记之前的历史仍然保存在 HistoryStore 里、UI 照常显示，只是不进 prompt。
 *   SUMMARY 映射为 Assistant 消息发给 AI，模型由此知道上下文被压缩过、压缩了什么。
 * - store：reconcile 回写。识别出本次发生了压缩（首条是未落库的 TLDR）时，
 *   在历史对应位置**插入** SUMMARY 标记（不删除任何已有消息），再追加真正的新消息；
 *   没有压缩时只追加新消息。任何情况下都不用 AI 视图覆盖全量历史。
 *
 * System 消息不持久化（它是 Prompt 配置的一部分，不是对话历史）。
 *
 * [diagnostics] 注入原始消息诊断元数据（模型/供应商/模式/项目）——落库的每条消息
 * 都带上"这次请求是谁发的"，UI 原始消息查看器据此还原请求上下文。
 *
 * [includeImages] load 时是否保留用户消息中的图片（AI 视图按当前模型能力过滤）——
 * 默认 true 行为与原先完全一致；store 回写不受此参数影响：库中带图历史永远以库为准，
 * 无图 AI 视图的回显不会覆盖已落库消息（见 store 的 id 过滤）。
 */
class HistoryStoreChatHistoryProvider(
    private val historyStore: HistoryStore,
    private val diagnostics: MessageDiagnostics = MessageDiagnostics(),
    private val toolTimings: TurnToolTimings? = null,
    private val includeImages: Boolean = true
) : ChatHistoryProvider {

    override suspend fun load(conversationId: String): List<KoogMessage> {
        val window = aiViewWindow(historyStore, conversationId)
        return KoogMessageMapper.toKoogMessages(window, includeImages)
    }

    override suspend fun store(conversationId: String, messages: List<KoogMessage>) {
        val storedAt = Instant.now()
        val incoming = messages.mapNotNull { msg ->
            when (msg) {
                is KoogMessage.Assistant -> KoogMessageMapper.fromKoogMessage(conversationId, msg)
                is KoogMessage.User -> KoogMessageMapper.fromKoogUserMessage(conversationId, msg)
                is KoogMessage.System -> null
            }
                ?.withDiagnostics(diagnostics)
                ?.withAssistantDuration(msg, storedAt)
                ?.withToolTimings(toolTimings)
        }
        if (incoming.isEmpty()) return

        historyStore.updateHistory(conversationId) { stored ->
            val pending = stored.filter { it.pendingSteering || it.pendingWorkspaceInput != null }
            val existing = stored.filterNot { it.pendingSteering || it.pendingWorkspaceInput != null }

            // ── 已有 id 过滤（AI 视图回显不覆盖已落库消息）：
            //    库是含全量字段（图片等）的真理源。includeImages=false 时 load 返回的
            //    无图 AI 视图在 store 回写时若参与 reconcile，指纹与库中带图版不同，
            //    常规对齐会失败 → 走整表 replace，把带图历史替换成无图版本。
            //    这里先按 id 剔除已在库中的回显消息，只对真正的新消息做回写——
            //    已落库消息永远以库中版本为准，无图 AI 视图不得覆盖历史。
            val existingIds = existing.mapTo(java.util.HashSet<String?>()) { it.id }
            val incomingIds = incoming.mapTo(java.util.HashSet<String?>()) { it.id }
            val freshIncoming = incoming.filter { it.id !in existingIds }
            if (freshIncoming.isEmpty()) return@updateHistory stored

            val freshIncomingSigs = freshIncoming.map { signature(it) }
            val existingSigs = existing.map { signature(it) }

            // ── 压缩回写：首条是 TLDR 且它不在已有历史里（本次新生成的总结）
            val first = freshIncoming.first()
            val firstText = first.parts.filterIsInstance<MessagePart.Text>().firstOrNull()?.text.orEmpty()
            val tldrLike = first.role == MessageRole.ASSISTANT && firstText.startsWith(TLDR_PREFIX)

            if (tldrLike) {
                // 对齐用 id 过滤前的完整 incoming（recent 携带库中同 id，见下方注释）
                val incomingSigs = incoming.map { signature(it) }
                val alreadyMarked = existing.any {
                    it.role == MessageRole.SUMMARY &&
                        it.parts.filterIsInstance<MessagePart.Text>().firstOrNull()?.text == firstText
                }
                if (!alreadyMarked) {
                    // 本次新生成的压缩：与库尾的指纹对齐必须用 id 过滤前的 incoming。
                    // Koog ChatMemory 在 strategy 完成时把压缩后的历史（[TLDR, recent...]）
                    // 整体交给 store，recent 携带与库中一致的 id——若用 freshIncoming
                    // （id 去重后只剩 TLDR）做对齐，k 恒为 0，SUMMARY 会插到历史末尾、
                    // 保留的 recent 退出 AI 视图窗口（压缩后模型看不到保留的最近原文）。
                    // 现在只把 TLDR 之后的头部与库尾做最长指纹匹配，k = recent 条数，
                    // SUMMARY 插在 recent 起点（压缩点）；recent 取库中版，
                    // 新消息仅追加未落库（id 不在库、内容不在 recent 段）的部分。
                    var k = minOf(incoming.size - 1, existing.size)
                    while (k > 0) {
                        val head = incomingSigs.subList(1, 1 + k)
                        val tail = existingSigs.takeLast(k)
                        if (head == tail) break
                        k--
                    }
                    // The replay view can remove raw tool parts or entire rows. A stable
                    // message ID still locates the start of the retained suffix.
                    val retainedId = incoming.getOrNull(1)?.id
                    val retainedIndex = existing.indexOfFirst { retainedId != null && it.id == retainedId }
                    val markerAt = if (retainedIndex >= 0) retainedIndex else existing.size - k
                    val marker = summaryMarker(conversationId, firstText)
                    val recentSigs = existing.drop(markerAt).mapTo(java.util.HashSet()) { signature(it) }
                    val fresh = incoming.drop(1 + k).filter {
                        it.id !in existingIds && signature(it) !in recentSigs
                    }
                    val merged = existing.take(markerAt) + marker +
                        existing.drop(markerAt) + fresh
                    return@updateHistory merged + pending
                }
                // TLDR 已在早前的 store 调用中落库（同一 run 压缩后的后续回写）：
                // 跳过 TLDR 头，对齐已有历史尾部，只追加新消息
                val rest = freshIncomingSigs.drop(1)
                var k = minOf(rest.size, existingSigs.size)
                while (k > 0 && rest.take(k) != existingSigs.takeLast(k)) k--
                return@updateHistory existing + freshIncoming.drop(1 + k) + pending
            }

            // ── 常规回写：freshIncoming 应与已有历史的一段对齐（无标记时从头对齐，
            //    有标记时 freshIncoming 首条就是被映射回来的 SUMMARY），对齐后只追加新消息。
            val alignStart = if (existingSigs.isNotEmpty() && freshIncomingSigs.first() == existingSigs.first()) {
                0
            } else {
                existingSigs.lastIndexOf(freshIncomingSigs.first())
            }
            if (alignStart >= 0) {
                var i = 0
                var j = alignStart
                while (i < freshIncoming.size && j < existing.size) {
                    if (freshIncomingSigs[i] == existingSigs[j]) {
                        i++
                        j++
                    } else if (existing[j].id in incomingIds) {
                        // existing[j] 在 incoming 中存在但被 id 过滤移出了 freshIncoming（如 steering 消息）
                        // 跳过它继续对齐
                        j++
                    } else {
                        break
                    }
                }
                // i 之后的是本轮新增消息（j 已到已有历史末尾或内容不再匹配）
                return@updateHistory existing + freshIncoming.drop(i) + pending
            }

            // ── 对齐失败（异常状态，如运行期间历史被外部清空/内容不匹配）：
            //    退回整体替换，但必须 existing + freshIncoming——只用 freshIncoming 会删掉
            //    库中全部旧消息；existing 已在库、freshIncoming 保证不在库（id 已去重），
            //    拼接无重复，且库中带图版本原样保留。
            existing + freshIncoming + pending
        }
    }

    /**
     * 消息内容指纹：用于 store 回写时与已有历史逐条对齐。
     *
     * 只取能跨 Koog 往返稳定保留的内容（文本/工具调用/工具结果/推理/图片 URL），
     * 忽略 id、时间戳、token 统计等每次往返都会变化的字段；
     * File 片段在 Koog 映射中会被丢弃，同样不参与指纹。
     */
    private fun signature(message: Message): String = buildString {
        append(message.role.name)
        for (part in message.parts) {
            when (part) {
                is MessagePart.Text -> append("|t:").append(part.text)
                is MessagePart.ToolCall -> append("|c:").append(part.id).append(':').append(part.tool).append(':').append(part.args)
                is MessagePart.ToolResult -> append("|r:").append(part.id).append(':').append(part.tool).append(':').append(part.output)
                is MessagePart.Reasoning -> {
                    append("|n:").append(part.content.joinToString("\u0001"))
                    part.summary?.takeIf { it.isNotEmpty() }?.let {
                        append("|ns:").append(it.joinToString("\u0001"))
                    }
                    part.encrypted?.takeIf { it.isNotBlank() }?.let {
                        append("|ne:").append(it)
                    }
                }
                is MessagePart.Image -> append("|i:").append(part.url)
                is MessagePart.File -> append("|f:").append(part.path)
                is MessagePart.DocumentRef -> append("|d:")
                    .append(part.docId).append(':')
                    .append(part.title).append(':')
                    .append(part.contentHash)
            }
        }
    }

    private fun summaryMarker(sessionId: String, tldrText: String): Message = Message(
        id = "msg_${UUID.randomUUID().toString().take(8)}",
        sessionId = sessionId,
        role = MessageRole.SUMMARY,
        parts = listOf(MessagePart.Text(tldrText)),
        status = MessageStatus.COMPLETED,
        createdAt = DateTimeFormatter.ISO_INSTANT.format(Instant.now())
    )

    companion object {
        /** 压缩总结的首行前缀，与 MederiCompressionStrategy.SUMMARY_PROMPT 的输出约定一致 */
        const val TLDR_PREFIX = "TLDR:"
        /**
         * AI 视图窗口：找到最后一条 SUMMARY（压缩标记），返回「标记本身 + 标记之后」的消息；
         * 无标记则返回全量历史。标记之前的历史保留在库里（UI 可见），只是不发给 AI。
         * 所有需要「发送给 AI 的内容」的地方（ChatMemory load、token 估算等）都应使用本函数。
         */
        suspend fun aiViewWindow(historyStore: HistoryStore, sessionId: String): List<Message> {
            val all = historyStore.load(sessionId).filterNot { it.pendingSteering || it.pendingWorkspaceInput != null }
            val markerIndex = all.indexOfLast { it.role == MessageRole.SUMMARY }
            return if (markerIndex >= 0) all.drop(markerIndex) else all
        }

        /**
         * 插入一条压缩标记（不生成总结，用于 new_context 等只需截断 AI 视图的场景）。
         * 标记之前的历史保留在库里、UI 可见，只是不再发送给 AI。
         */
        suspend fun insertMarker(historyStore: HistoryStore, sessionId: String, note: String) {
            historyStore.append(
                sessionId,
                Message(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    sessionId = sessionId,
                    role = MessageRole.SUMMARY,
                    parts = listOf(MessagePart.Text(note)),
                    status = MessageStatus.COMPLETED,
                    createdAt = DateTimeFormatter.ISO_INSTANT.format(Instant.now())
                )
            )
        }
    }
}
