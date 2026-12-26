package xyz.mederi.artifact

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole

/**
 * 文档引用存在性守卫：紧凑标签只是展示线索，只有 documents 索引有行且正文可读时才是真文档。
 *
 * 与 `Mederi.readProjectDocument` 同口径：先按 (projectId, docId) 查行、缺失再按全局 docId 查行；
 * 正文优先索引里的 contentMd，空白时按行内真实 projectId 读索引 path 指向的文件。两者都取不到
 * 即判为悬空，把引用标签降级为普通文字 `{title}（文档未生成）`。
 *
 * 读取路径只做内存降级（不写 history）；物化/启动对账用同样的判据持久写回，清理存量悬空引用。
 */
class ArtifactReferenceGuard(
    private val documentStore: DocumentStore,
    private val documentFileStore: DocumentFileStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** 索引有行且正文（contentMd 或索引 path 指向的文件）非空才算真实可读文档。 */
    suspend fun isReadable(docId: String, projectId: String?): Boolean = withContext(dispatcher) {
        val document = if (projectId.isNullOrBlank()) {
            documentStore.findByDoc(docId)
        } else {
            documentStore.findByProjectDoc(projectId, docId) ?: documentStore.findByDoc(docId)
        } ?: return@withContext false

        if (document.contentMd.isNotBlank()) return@withContext true
        runCatching { documentFileStore.read(document.projectId.orEmpty(), document.path) }
            .getOrNull()?.isNotEmpty() == true
    }

    /**
     * 把文本里所有悬空的 Reference 段就地降级为普通文字；有效引用与其它段落原样保留。
     * 用扫描器给出的 rawStart/rawEnd 做字符串切片，从后往前替换，不做正则手术。
     */
    suspend fun sanitizeText(text: String, sessionProjectId: String?): String {
        val replacements = mutableListOf<Triple<Int, Int, String>>()
        for (segment in ArtifactScanner.scan(text)) {
            if (segment !is ArtifactSegment.Reference) continue
            val docId = segment.docId?.takeIf { it.isNotBlank() } ?: continue
            if (!isReadable(docId, segment.projectId ?: sessionProjectId)) {
                replacements += Triple(segment.rawStart, segment.rawEnd, "${segment.title}（文档未生成）")
            }
        }
        if (replacements.isEmpty()) return text
        var sanitized = text
        for ((start, end, tag) in replacements.sortedByDescending { it.first }) {
            sanitized = sanitized.substring(0, start) + tag + sanitized.substring(end)
        }
        return sanitized
    }

    /** 读取会话消息时复用：只降级 assistant 消息的 Text parts；无变化返回原 Message 实例。 */
    suspend fun sanitizeAssistantMessage(message: Message, sessionProjectId: String): Message {
        if (message.role != MessageRole.ASSISTANT) return message
        var changed = false
        val parts = message.parts.map { part ->
            if (part !is MessagePart.Text) return@map part
            val sanitized = sanitizeText(part.text, sessionProjectId)
            if (sanitized == part.text) {
                part
            } else {
                changed = true
                part.copy(text = sanitized)
            }
        }
        return if (changed) message.copy(parts = parts) else message
    }
}
