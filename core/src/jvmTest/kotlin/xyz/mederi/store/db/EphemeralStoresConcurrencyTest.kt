package xyz.mederi.store.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * 子代理 ephemeral 装饰器并发回归（真实事故锚点）：
 *
 * 两个子代理同消息并行 spawn 时共用同一份 `EphemeralSessionStore` / `EphemeralHistoryStore`
 * （根 TurnExecutor 只创建一份装饰器实例），其内嵌内存后端被并发 register/insert/get。
 * 旧实现的内嵌后端是普通 HashMap → 并发 insert 会丢写入，子代理刚 insert 的 session
 * 在 sendMessage 里立刻 `get` 不到 → `NoSuchElementException: Session not found: sub_xxx`
 * 直接崩溃（2026-12-14 实测 sub_aa7cc6ba 即此形态）。
 *
 * 本测试用与真实并发同等形态（多协程 × register + insert + append + get）钉住线程安全不变量：
 * 全部登记/写入必须可读回，且必须路由到内存 overlay、不污染共享 delegate。
 */
class EphemeralStoresConcurrencyTest {

    private fun session(id: String) = Session(
        id = id, projectId = "proj_1", title = "T $id", status = SessionStatus.IDLE,
        agentMode = AgentMode.AUTONOMOUS, aiModel = null, reasoningLevel = null,
        createdAt = "2026-12-14T00:00:00Z", updatedAt = "2026-12-14T00:00:00Z"
    )

    private fun message(id: String, sessionId: String) = Message(
        id = id,
        sessionId = sessionId,
        role = MessageRole.USER,
        parts = listOf(MessagePart.Text("body of $id")),
        createdAt = "2026-12-14T00:00:00Z"
    )

    @Test
    fun `parallel ephemeral sessions and histories never lose writes`() = runBlocking {
        // 共享 delegate：ephemeral 写入不得落 here（子代理会话永不持久化）
        val delegateSessions = InMemorySessionStore()
        val delegateHistory = InMemoryHistoryStore()
        val sessions = EphemeralSessionStore(delegateSessions)
        val histories = EphemeralHistoryStore(delegateHistory)

        val agentCount = 8
        val messagesPerAgent = 50
        val agentIds = (0 until agentCount).map { "sub_conc_$it" }

        // 并发形态与生产一致：每个子代理先登记，再 insert + append（不同协程同时发生）
        agentIds.map { id ->
            async(Dispatchers.Default) {
                sessions.registerEphemeral(id)
                histories.registerEphemeral(id)
                // register 与 insert 之间故意让出，放大交错窗口
                kotlinx.coroutines.yield()
                sessions.insert(session(id))
                repeat(messagesPerAgent) { n -> histories.append(id, message("${id}_m$n", id)) }
            }
        }.awaitAll()

        // 1) 每个子代理 session 必须能读回（旧 HashMap 实现会丢失部分写入）
        agentIds.forEach { id ->
            assertNotNull(sessions.get(id), "ephemeral session $id 丢失（并发 insert 未线程安全）")
        }

        // 2) 每个子代理消息必须完整
        agentIds.forEach { id ->
            val loaded = histories.load(id)
            assertEquals(messagesPerAgent, loaded.size, "ephemeral history $id 消息丢失")
        }

        // 3) ephemeral 数据不得落共享 delegate（隔离语义）
        assertEquals(0, delegateSessions.list().size, "子代理会话不得写入共享会话存储")
        agentIds.forEach { id ->
            assertEquals(0, delegateHistory.load(id).size, "子代理历史不得写入共享历史存储")
        }
    }
}
