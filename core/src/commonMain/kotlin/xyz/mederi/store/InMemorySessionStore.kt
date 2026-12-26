package xyz.mederi.store

import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.domain.model.TodoItem
import xyz.mederi.provider.domain.model.ReasoningLevel
import java.util.concurrent.ConcurrentHashMap

/**
 * 仅内存的 SessionStore 实现。
 *
 * 未指定 configDir 时使用。
 *
 * **线程安全（必须）**：本实现同时是子代理 `EphemeralSessionStore` 的内嵌内存后端——同一个
 * 实例被所有并行子代理共享（根 TurnExecutor 只创建一份装饰器）。并发 spawn 时 insert/get
 * 会跨线程并发发生，普通 HashMap 会丢写入（真实事故：两个子代理同消息并行派发，其中一个的
 * session 行被并发写入挤掉，sendMessage 立即 "Session not found" 崩溃）。
 * 因此底层一律 ConcurrentHashMap，读-改-写用 computeIfPresent 原子完成。
 */
class InMemorySessionStore : SessionStore {

    private val sessions = ConcurrentHashMap<String, Session>()
    private val lastReadAt = ConcurrentHashMap<String, Long>()

    override suspend fun list(): List<Session> =
        sessions.values.toList().sortedByDescending { it.updatedAt }

    override suspend fun get(id: String): Session? = sessions[id]

    override suspend fun insert(session: Session) {
        sessions[session.id] = session
    }

    override suspend fun update(id: String, status: SessionStatus?, title: String?) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                status = status ?: s.status,
                title = title ?: s.title,
                updatedAt = if (status != null) java.time.Instant.now().toString() else s.updatedAt
            )
        }
    }

    override suspend fun updateAgentConfig(
        id: String,
        agentMode: AgentMode?,
        aiModel: AIModel?,
        reasoningLevel: ReasoningLevel?,
        apiKeyId: String?
    ) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                agentMode = agentMode ?: s.agentMode,
                aiModel = aiModel ?: s.aiModel,
                reasoningLevel = reasoningLevel ?: s.reasoningLevel,
                apiKeyId = apiKeyId ?: s.apiKeyId,
                updatedAt = java.time.Instant.now().toString()
            )
        }
    }

    override suspend fun updateComposeState(
        id: String,
        agentMode: AgentMode,
        aiModel: AIModel?,
        reasoningLevel: ReasoningLevel?,
        apiKeyId: String?,
        draftText: String
    ) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                agentMode = agentMode,
                aiModel = aiModel,
                reasoningLevel = reasoningLevel,
                apiKeyId = apiKeyId,
                draftText = draftText
            )
        }
    }

    override suspend fun updateTodos(id: String, todos: List<TodoItem>) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                todos = todos
            )
        }
    }

    override suspend fun updateActiveSkills(id: String, activeSkills: List<String>) {
        sessions.computeIfPresent(id) { _, s -> s.copy(activeSkills = activeSkills) }
    }

    override suspend fun updateWorkspaceBinding(id: String, workspaceId: String?, associatedWorktreeId: String?) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                workspaceId = workspaceId,
                associatedWorktreeId = associatedWorktreeId,
                updatedAt = java.time.Instant.now().toString()
            )
        }
    }

    override suspend fun setArchived(id: String, archivedAt: String?) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                archivedAt = archivedAt,
                updatedAt = java.time.Instant.now().toString()
            )
        }
    }

    override suspend fun setPinned(id: String, pinned: Boolean) {
        sessions.computeIfPresent(id) { _, s ->
            s.copy(
                pinned = pinned,
                updatedAt = java.time.Instant.now().toString()
            )
        }
    }

    override suspend fun updateSubagentConfigs(id: String, configs: Map<xyz.mederi.domain.model.SubagentRole, xyz.mederi.domain.model.SubagentModelConfig>) {
        sessions.computeIfPresent(id) { _, s -> s.copy(subagentConfigs = configs) }
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Session not found: $id")
    }

    override suspend fun updateSubagentMaxConcurrent(id: String, count: Int?) {
        sessions.computeIfPresent(id) { _, s -> s.copy(subagentMaxConcurrent = count) }
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Session not found: $id")
    }

    override suspend fun markRead(id: String, readAt: Long) {
        lastReadAt[id] = readAt
    }

    override suspend fun lastReadAt(id: String): Long = lastReadAt[id] ?: 0L

    override suspend fun delete(id: String) {
        sessions.remove(id)
        lastReadAt.remove(id)
    }
}
