package xyz.mederi.artifact

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mederi.debug.DebugLog
import xyz.mederi.doccenter.ProjectDocStore
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.SessionStore
import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * 一次物化的结果：[documentCount] = 本次写入/复用的文档数；
 * [degradedReferences] = 本次降级为普通文字的悬空引用数；[failures] 非空即整体失败。
 */
data class MaterializeResult(
    val documentCount: Int = 0,
    val failures: List<String> = emptyList(),
    val degradedReferences: Int = 0,
) {
    val success: Boolean get() = failures.isEmpty()
}

/**
 * 把已完成的 assistant 消息里闭合的 `<mederi artifact>` 块摘成项目文档：
 * 先原子写文件 + 插 documents 索引，再把消息 Text part 内的原块就地换成自描述紧凑标签。
 * 段落失败只保留该段原文并记入 failures，成功段落照常替换；下次启动对账会重试剩余原文
 * （文件/索引幂等复用）。
 */
class ArtifactMaterializer(
    private val historyStore: HistoryStore,
    private val documentStore: DocumentStore,
    private val documentFileStore: DocumentFileStore,
    private val sessionStore: SessionStore,
    // 文档中心归档（附加写）：纯内存/测试缺省为 null，此时只走旧 documents/ 链路。
    private val projectDocStore: ProjectDocStore? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    // 与自身 Store 同源的引用守卫，保持构造签名不变（既有调用方无需传参）。
    private val referenceGuard = ArtifactReferenceGuard(documentStore, documentFileStore, dispatcher)

    /** 只处理指定消息；非 assistant/未完成/无 artifact 时返回成功的空结果。 */
    suspend fun materializeMessage(
        sessionId: String,
        messageId: String,
        projectId: String,
    ): MaterializeResult = withContext(dispatcher) {
        if (messageId.isBlank()) return@withContext failed("Empty message id")
        if (projectId.isBlank()) return@withContext failed("Empty project id for session=$sessionId")

        val message = historyStore.load(sessionId).firstOrNull { it.id == messageId }
            ?: return@withContext failed("Message not found: $messageId")
        if (message.role != MessageRole.ASSISTANT || message.status != MessageStatus.COMPLETED) {
            return@withContext MaterializeResult()
        }

        val updatedParts = mutableListOf<MessagePart>()
        val failures = mutableListOf<String>()
        var documentCount = 0
        var degradedReferences = 0
        var changed = false
        // ordinal 跨同一消息内所有 Text part 递增，是 (message_id, block_index) 的唯一键。
        var ordinal = 0

        for (part in message.parts) {
            if (part !is MessagePart.Text) {
                updatedParts += part
                continue
            }
            val segments = ArtifactScanner.scan(part.text)
            // 成功落盘的 Artifact 段换成紧凑标签；悬空 Reference 段降级为普通文字；其余原样保留。
            val replacements = mutableListOf<Triple<Int, Int, String>>()
            for (segment in segments) {
                when (segment) {
                    is ArtifactSegment.Artifact -> {
                        val currentOrdinal = ordinal++
                        // 只物化 text/markdown；其它 type 与空正文保留原块原文。
                        if (!segment.type.equals(MARKDOWN_TYPE, ignoreCase = true) || segment.body.isBlank()) continue
                        val stored = runCatching {
                            materializeArtifact(sessionId, messageId, projectId, currentOrdinal, segment)
                        }.getOrElse { error ->
                            failures += "$messageId#$currentOrdinal: ${error.message ?: error::class.simpleName}"
                            null
                        }
                        if (stored != null) {
                            documentCount++
                            replacements += Triple(
                                segment.rawStart,
                                segment.rawEnd,
                                ArtifactReferenceTag.format(
                                    title = stored.title,
                                    docId = stored.docId,
                                    lines = stored.lineCount.toInt(),
                                    chars = stored.charCount.toInt(),
                                    projectId = stored.projectId.orEmpty(),
                                ),
                            )
                        }
                    }
                    is ArtifactSegment.Reference -> {
                        // 引用标签指向的行不存在或正文不可读：持久写回降级，清理存量悬空卡片。
                        val docId = segment.docId?.takeIf { it.isNotBlank() } ?: continue
                        if (!referenceGuard.isReadable(docId, segment.projectId ?: projectId)) {
                            degradedReferences++
                            replacements += Triple(
                                segment.rawStart,
                                segment.rawEnd,
                                "${segment.title}（文档未生成）",
                            )
                        }
                    }
                    else -> {}
                }
            }
            if (replacements.isEmpty()) {
                updatedParts += part
                continue
            }
            var text = part.text
            // 从后往前替换，前面的 rawStart/rawEnd 不会因前一次替换而错位。
            for ((start, end, tag) in replacements.sortedByDescending { it.first }) {
                text = text.substring(0, start) + tag + text.substring(end)
            }
            updatedParts += part.copy(text = text)
            changed = true
        }

        // 至少一个 Text 变化才写库；失败的段落留在原文里，下次对账按剩余块重试。
        if (changed) {
            historyStore.updateMessage(sessionId, messageId) { it.copy(parts = updatedParts) }
        }
        MaterializeResult(
            documentCount = documentCount,
            failures = failures,
            degradedReferences = degradedReferences,
        )
    }

    /** 一条消息失败不影响同 turn 其它消息；失败汇总返回。 */
    suspend fun materializeTurn(
        sessionId: String,
        turnId: String?,
        projectId: String,
    ): MaterializeResult = withContext(dispatcher) {
        val messages = historyStore.load(sessionId).filter {
            it.role == MessageRole.ASSISTANT &&
                it.status == MessageStatus.COMPLETED &&
                it.id != null &&
                (turnId == null || it.turnId == turnId)
        }
        val results = messages.map { message ->
            runCatching { materializeMessage(sessionId, checkNotNull(message.id), projectId) }
                .getOrElse { failed("${message.id}: ${it.message ?: it::class.simpleName}") }
        }
        MaterializeResult(
            documentCount = results.sumOf { it.documentCount },
            failures = results.flatMap { it.failures },
            degradedReferences = results.sumOf { it.degradedReferences },
        )
    }

    /**
     * 读取会话时兜底：把该会话里仍含完整 artifact 的 COMPLETED assistant 消息物化。
     * 覆盖启动对账之后才打开的旧会话、热重载后未重启 core、以及 UI 首次渲染历史。
     */
    suspend fun materializeSession(
        sessionId: String,
        projectId: String,
    ): MaterializeResult = withContext(dispatcher) {
        if (projectId.isBlank()) return@withContext MaterializeResult()
        val messages = historyStore.load(sessionId).filter { message ->
            message.role == MessageRole.ASSISTANT &&
                message.status == MessageStatus.COMPLETED &&
                message.id != null &&
                message.parts.any { part ->
                    part is MessagePart.Text && part.text.contains("<mederi artifact", ignoreCase = true)
                }
        }
        val results = messages.map { message ->
            runCatching { materializeMessage(sessionId, checkNotNull(message.id), projectId) }
                .getOrElse { failed("${message.id}: ${it.message ?: it::class.simpleName}") }
        }
        MaterializeResult(
            documentCount = results.sumOf { it.documentCount },
            failures = results.flatMap { it.failures },
            degradedReferences = results.sumOf { it.degradedReferences },
        )
    }

    /**
     * 启动对账：跨所有持久化会话补物化崩溃窗口（文件已写但消息未替换）。
     * 只扫已完成 assistant 且文本含 `<mederi artifact` 的消息，PROCESSING/未闭合由扫描器自然跳过。
     * 返回本次实际物化的消息数（失败的不计入，下次启动重试）。
     */
    suspend fun reconcileCompleted(): Int = withContext(dispatcher) {
        var processed = 0
        for (session in sessionStore.list()) {
            val candidates = historyStore.load(session.id).filter { message ->
                message.role == MessageRole.ASSISTANT &&
                    message.status == MessageStatus.COMPLETED &&
                    message.id != null &&
                    message.parts.any { part ->
                        part is MessagePart.Text && part.text.contains("<mederi artifact", ignoreCase = true)
                    }
            }
            for (message in candidates) {
                val result = runCatching {
                    materializeMessage(session.id, checkNotNull(message.id), session.projectId)
                }.getOrElse { failed("${message.id}: ${it.message ?: it::class.simpleName}") }
                if (!result.success) {
                    DebugLog.error("Artifact", "reconcile failed for ${message.id}: ${result.failures.joinToString("; ")}")
                } else if (result.documentCount > 0 || result.degradedReferences > 0) {
                    processed++
                }
            }
        }
        processed
    }

    private suspend fun materializeArtifact(
        sessionId: String,
        messageId: String,
        projectId: String,
        ordinal: Int,
        artifact: ArtifactSegment.Artifact,
    ): StoredDocument {
        val bytes = artifact.body.toByteArray(StandardCharsets.UTF_8)
        val contentHash = sha256Hex(bytes)
        val docId = "doc_" + sha256Hex("$sessionId|$messageId|$ordinal".toByteArray(StandardCharsets.UTF_8)).take(16)
        val mimeType = artifact.type.trim()
        val existing = documentStore.findByMessageBlock(messageId, ordinal)
        val path: String
        val stored: StoredDocument

        if (existing != null) {
            require(existing.contentHash == contentHash) {
                "Document conflict at $messageId#$ordinal: existing hash=${existing.contentHash}, new hash=$contentHash"
            }
            path = existing.path
            // 崩溃窗口：索引已写、文件缺失时用 content_md 备份重写。
            if (!documentFileStore.exists(projectId, path)) {
                documentFileStore.writeAt(projectId, path, existing.contentMd)
            }
            stored = existing
        } else {
            documentFileStore.write(projectId, docId, artifact.body)
            path = documentFileStore.relativePath(projectId, docId)
            stored = documentStore.insert(
                StoredDocument(
                    docId = docId,
                    projectId = projectId,
                    sessionId = sessionId,
                    messageId = messageId,
                    blockIndex = ordinal.toLong(),
                    title = artifact.title,
                    path = path,
                    mimeType = mimeType,
                    contentHash = contentHash,
                    sizeBytes = bytes.size.toLong(),
                    lineCount = artifact.body.lines().size.toLong(),
                    charCount = artifact.body.length.toLong(),
                    status = DocumentStore.STATUS_WRITTEN,
                    contentMd = artifact.body,
                    createdAt = Instant.now().toString(),
                )
            )
        }

        // 附加写：同步归档进文档中心 log 类。失败只记日志，不回滚 documents 表/文件主链路。
        runCatching { archiveToDocCenter(sessionId, messageId, projectId, ordinal, artifact) }
            .onFailure { error ->
                DebugLog.error(
                    "Artifact",
                    "doc-center archive failed for $messageId#$ordinal: ${error.message ?: error::class.simpleName}",
                )
            }

        return stored
    }

    /**
     * 把汇报文档归档进文档中心 log 分类（"<projects>/<projectId>/docs/log/<docId>/"）。
     * docId 用标题短名 + 消息身份后缀，人类可读且确定；重复物化先按身份后缀查重，
     * 命中即复用，避免 Store 的递增后缀生成重复条目。作者取会话标题的字符串快照。
     */
    private suspend fun archiveToDocCenter(
        sessionId: String,
        messageId: String,
        projectId: String,
        ordinal: Int,
        artifact: ArtifactSegment.Artifact,
    ) {
        val store = projectDocStore ?: return
        val identity = sha256Hex("$messageId#$ordinal".toByteArray(StandardCharsets.UTF_8)).take(8)
        val alreadyArchived = store.list(projectId).any { doc ->
            doc.category == "log" && !doc.readOnly && doc.docId.contains("-$identity")
        }
        if (alreadyArchived) return
        val author = sessionStore.get(sessionId)?.title?.takeIf { it.isNotBlank() } ?: sessionId
        store.create(
            projectId = projectId,
            category = "log",
            title = artifact.title,
            description = "",
            content = artifact.body,
            slug = archiveSlug(artifact.title, identity),
            author = author,
        )
    }

    /** 标题 → 小写 ASCII 短名 + 8 位身份 hex；满足 ProjectDocStore 的 SAFE_SLUG（<= 80）。 */
    private fun archiveSlug(title: String, identity: String): String {
        val base = title.lowercase().map { ch ->
            when {
                ch in 'a'..'z' || ch in '0'..'9' -> ch
                else -> '-'
            }
        }.joinToString("").trim('-').replace(Regex("-+"), "-").ifEmpty { "doc" }
        val short = base.take(80 - identity.length - 1).trim('-').ifEmpty { "doc" }
        return "$short-$identity"
    }

    private fun failed(reason: String): MaterializeResult =
        MaterializeResult(failures = listOf(reason))

    private companion object {
        const val MARKDOWN_TYPE = "text/markdown"
    }
}
