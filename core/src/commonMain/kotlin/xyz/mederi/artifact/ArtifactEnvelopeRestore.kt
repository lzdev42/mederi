package xyz.mederi.artifact

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.SessionStore

/**
 * 启动迁移：把存量消息里的 `MessagePart.DocumentRef` 就地换成自描述紧凑标签。
 *
 * 旧物化产物是「DocumentRef + 相邻空白 Text」的分片结构，读侧渲染只认消息正文里的
 * `<mederi artifact .../>` 标签。这里按 (projectId, docId) 从 documents 索引取回元数据，
 * 用 [ArtifactReferenceTag] 生成与当前物化器完全同构的标签，并顺手丢弃旧改写留下的空白分片；
 * 索引缺失或 contentMd 为空时原样保留 DocumentRef（没有正文就不伪造标签）。
 */
class ArtifactEnvelopeRestore(
    private val historyStore: HistoryStore,
    private val sessionStore: SessionStore,
    private val documentStore: DocumentStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** 返回本次实际改写的消息数；单条失败只记日志，重跑幂等。 */
    suspend fun restoreAll(): Int = withContext(dispatcher) {
        var restored = 0
        for (session in sessionStore.list()) {
            if (session.projectId.isBlank()) continue
            for (message in historyStore.load(session.id)) {
                val messageId = message.id ?: continue
                if (message.parts.none { it is MessagePart.DocumentRef }) continue
                val changed = runCatching {
                    val parts = restoreParts(message.parts, session.projectId)
                    if (parts != message.parts) {
                        historyStore.updateMessage(session.id, messageId) { it.copy(parts = parts) }
                        true
                    } else false
                }.getOrElse { error ->
                    DebugLog.error(
                        "Artifact",
                        "restore failed for $messageId: ${error.message ?: error::class.simpleName}",
                        error,
                    )
                    false
                }
                if (changed) restored++
            }
        }
        restored
    }

    private suspend fun restoreParts(parts: List<MessagePart>, projectId: String): List<MessagePart> {
        // 先算全部可恢复位置，再按原始下标组装：相邻空白 Text 的判定不依赖遍历方向。
        val tags = mutableMapOf<Int, MessagePart.Text>()
        for ((index, part) in parts.withIndex()) {
            if (part !is MessagePart.DocumentRef) continue
            val stored = documentStore.findByProjectDoc(projectId, part.docId)
            if (stored == null || stored.contentMd.isBlank()) continue
            tags[index] = MessagePart.Text(
                ArtifactReferenceTag.format(
                    title = part.title,
                    docId = part.docId,
                    lines = part.lineCount,
                    chars = part.charCount,
                    projectId = projectId,
                )
            )
        }
        if (tags.isEmpty()) return parts

        val dropped = HashSet<Int>()
        for (index in tags.keys) {
            // 旧改写产物：紧贴 DocumentRef 的空白 Text 分片，只删直接相邻的一层。
            for (neighbor in listOf(index - 1, index + 1)) {
                val text = parts.getOrNull(neighbor) as? MessagePart.Text
                if (text?.text?.isBlank() == true) dropped += neighbor
            }
        }
        val updated = parts.withIndex().filterNot { (index, _) -> index in dropped }.map { (index, part) ->
            tags[index] ?: part
        }
        // 极端存量消息只有 DocumentRef 和空白分片时，不把消息改成空壳。
        return updated.takeIf { it.isNotEmpty() } ?: parts
    }
}
