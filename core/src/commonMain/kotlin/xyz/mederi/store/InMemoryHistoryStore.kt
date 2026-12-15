package xyz.mederi.store

import xyz.mederi.domain.model.Message
import java.util.concurrent.ConcurrentHashMap

/**
 * 仅内存的 HistoryStore 实现。
 *
 * 未指定 configDir 时使用。
 *
 * **线程安全（必须）**：本实现同时是子代理 `EphemeralHistoryStore` 的内嵌内存后端，同一个实例
 * 被所有并行子代理共享。并发 spawn 会跨线程同时 append/load；底层用 ConcurrentHashMap，且所有
 * 复合操作/遍历都在同一把锁（map 实例）内完成，避免读写交错看到半截状态。
 */
class InMemoryHistoryStore : HistoryStore {

    private val messages = ConcurrentHashMap<String, MutableList<Message>>()

    override suspend fun load(sessionId: String): List<Message> =
        synchronized(messages) { messages[sessionId]?.toList() ?: emptyList() }

    override suspend fun append(sessionId: String, message: Message) {
        synchronized(messages) { messages.getOrPut(sessionId) { mutableListOf() }.add(message) }
    }

    override suspend fun updateHistory(sessionId: String, transform: (List<Message>) -> List<Message>) {
        synchronized(messages) {
            messages[sessionId] = transform(messages[sessionId]?.toList().orEmpty()).toMutableList()
        }
    }

    override suspend fun replace(sessionId: String, messages: List<Message>) {
        synchronized(this.messages) { this.messages[sessionId] = messages.toMutableList() }
    }

    override suspend fun delete(sessionId: String) {
        synchronized(messages) { messages.remove(sessionId) }
    }

    override suspend fun rollbackTo(sessionId: String, seq: Long) {
        synchronized(messages) {
            messages[sessionId] = messages[sessionId]
                ?.filterIndexed { index, _ -> index <= seq }
                ?.toMutableList()
                ?: mutableListOf()
        }
    }

    override suspend fun listSummary(sessionId: String): List<MessageSummary> =
        synchronized(messages) {
            messages[sessionId]?.mapIndexed { index, message ->
                MessageSummary(
                    seq = index.toLong(),
                    messageId = message.id,
                    role = message.role.name,
                    content = message.parts.filterIsInstance<xyz.mederi.domain.model.MessagePart.Text>()
                        .firstOrNull()?.text ?: message.role.name.lowercase(),
                    createdAt = message.createdAt
                )
            }
        } ?: emptyList()

    override suspend fun listRaw(sessionId: String): List<RawMessageRecord> {
        // InMemory 无独立 payload 列——现场序列化，语义与 SQLite 实现一致（落库即序列化）
        val snapshot = synchronized(messages) { messages[sessionId]?.toList() } ?: return emptyList()
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        return snapshot.mapIndexed { index, message ->
            RawMessageRecord(
                seq = index.toLong(),
                messageId = message.id,
                role = message.role.name,
                payload = json.encodeToString(xyz.mederi.domain.model.Message.serializer(), message),
                createdAt = message.createdAt,
                modelId = message.modelId,
                durationMs = message.durationMs,
                finishReason = message.finishReason,
                status = message.status.name
            )
        }
    }
}
