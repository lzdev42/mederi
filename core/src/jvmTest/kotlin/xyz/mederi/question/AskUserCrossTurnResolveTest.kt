package xyz.mederi.question

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.domain.model.Project
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 提问器亡故（重启/跨 turn）时收答案的行为锁定：
 * - 按本会话最新无结果 ask_user 调用补写真实格式 ToolResult，答案按问题 id 映射回工具入参；
 * - 无挂起调用时如实返回 false，不伪造成功；
 * - 续跑新 turn 失败只记日志（桩 provider 会抛），不影响答案落库。
 * 观测落 `core/build/ask-cross-turn-test.json`。
 */
class AskUserCrossTurnResolveTest {

    // JUnit 每个用例新建一个测试类实例：观测必须放类级共享容器，否则后跑的用例会覆盖落档。
    private companion object {
        val observations = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val output = File("build/ask-cross-turn-test.json")
    }

    private val tmpDir = File.createTempFile("mederi-ask-cross-turn", "").apply {
        delete(); mkdirs()
    }

    private object UnusedProviderManager : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
        override suspend fun list() = unused()
        override suspend fun listWithoutKeys() = unused()
        override suspend fun get(id: String) = unused()
        override suspend fun require(id: String) = unused()
        override suspend fun create(name: String, type: xyz.mederi.provider.domain.model.ProviderType, baseUrl: String, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, modelsDevKey: String?, type: xyz.mederi.provider.domain.model.ProviderType?) = unused()
        override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = unused()
        override suspend fun delete(id: String) = unused()
        override suspend fun listKeys(providerId: String) = unused()
        override suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean) = unused()
        override suspend fun deleteKey(providerId: String, keyId: String) = unused()
        override suspend fun setDefaultKey(providerId: String, keyId: String) = unused()
        override suspend fun getDefaultKeyValue(providerId: String) = unused()
        override suspend fun getKeyValue(providerId: String, keyId: String) = unused()
        override suspend fun listModels(providerId: String) = unused()
        override suspend fun addModel(providerId: String, providerModelId: String, name: String, supportsReasoning: Boolean, reasoningLevel: ReasoningLevel, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean, reasoningLevels: List<ReasoningLevel>, isEnabled: Boolean, inputPricePerMillion: Double?, outputPricePerMillion: Double?) = unused()
        override suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean) = unused()
        override suspend fun applyRemoteMetadata(providerId: String, modelId: String, endpoint: xyz.mederi.provider.domain.model.RemoteModelInfo?, catalog: xyz.mederi.metadata.ModelMetadata?) = unused()
        override suspend fun updateUserModel(providerId: String, modelId: String, name: String?, supportsReasoning: Boolean?, reasoningLevel: ReasoningLevel?, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean?, reasoningLevels: List<ReasoningLevel>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?) = unused()
        override suspend fun deleteModel(providerId: String, modelId: String) = unused()
        override suspend fun getModel(modelId: String) = unused()
        override suspend fun listAllModels() = unused()
        override suspend fun fetchRemoteModels(providerId: String) = unused()
    }

    private class StubProjectManager(val project: Project) : ProjectManager {
        override suspend fun list(): List<Project> = listOf(project)
        override suspend fun get(id: String): Project? = if (id == project.id) project else null
        override suspend fun require(id: String): Project = project
        override suspend fun create(name: String, directory: String): Project = project
        override suspend fun delete(id: String) = Unit
        override suspend fun rename(id: String, name: String): Project = project
        override suspend fun getOrCreateAssistantProject(): Project? = null
        override suspend fun rebindAssistantProject(newWorkingDirectory: String): Project? = null
    }

    private fun newExecutor(
        store: InMemorySessionStore,
        projectManager: ProjectManager,
        historyStore: InMemoryHistoryStore = InMemoryHistoryStore()
    ) = TurnExecutor(
        sessionStore = store,
        historyStore = historyStore,
        eventBus = MutableSharedFlow<MederiEvent>(),
        providerManager = UnusedProviderManager,
        projectManager = projectManager,
        projectsDir = File(tmpDir, "projects")
    )

    private suspend fun insertSession(
        store: InMemorySessionStore,
        sessionId: String,
        projectId: String,
        model: AIModel
    ): String {
        val now = Instant.now().toString()
        store.insert(Session(
            id = sessionId, projectId = projectId, title = "t", status = SessionStatus.IDLE,
            agentMode = AgentMode.APPROVAL, aiModel = model, reasoningLevel = ReasoningLevel.LOW,
            env = emptyMap(), createdAt = now, updatedAt = now
        ))
        return sessionId
    }

    private fun model(id: String) = AIModel(id = id, providerModelId = id, name = "Model $id")

    @AfterTest
    fun cleanup() {
        // 断言失败也要留下观测：AfterTest 无论用例成败都会执行。
        File("build").mkdirs()
        output.writeText(
            observations.toSortedMap().entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\": ${it.value}" },
            Charsets.UTF_8
        )
        tmpDir.deleteRecursively()
    }

    @Test
    fun `cross_turn_answer_writes_tool_result`() = runBlocking {
        val projectId = "test-proj"
        val project = Project(projectId, "p", tmpDir.absolutePath, "now", "now")
        val store = InMemorySessionStore()
        val historyStore = InMemoryHistoryStore()
        val sessionId = insertSession(store, "sess_cross_ask", projectId, model("A"))
        historyStore.append(sessionId, Message(
            id = "msg_ask_pending",
            sessionId = sessionId,
            role = MessageRole.ASSISTANT,
            parts = listOf(MessagePart.ToolCall(
                id = "call_ask1",
                tool = "ask_user",
                args = """{"questions":[{"id":"q1","prompt":"选哪个","options":["A","B"],"multiSelect":false}]}"""
            )),
            status = MessageStatus.COMPLETED,
            createdAt = Instant.now().toString()
        ))

        val executor = newExecutor(store, StubProjectManager(project), historyStore)
        // 桩 provider 无法续跑新 turn，异常被 core 吞掉只记日志；答案落库发生在抛错之前。
        runCatching { executor.resolveQuestion(sessionId, "q_recovered_x", listOf(listOf("答案A"))) }

        val recovered = historyStore.load(sessionId).flatMap { it.parts }
            .filterIsInstance<MessagePart.ToolResult>()
            .firstOrNull { it.id == "call_ask1" }
        observations["cross_turn_answer_writes_tool_result"] = if (recovered != null) 1 else 0
        assertEquals(1, observations["cross_turn_answer_writes_tool_result"]!!)
        assertNotNull(recovered)
        assertTrue(recovered.output.contains("q1"), "答案 JSON 必须对齐真实问题 id：${recovered.output}")
    }

    @Test
    fun `cross_turn_answer_no_dangling_call_returns_false`() = runBlocking {
        val projectId = "test-proj"
        val project = Project(projectId, "p", tmpDir.absolutePath, "now", "now")
        val store = InMemorySessionStore()
        val sessionId = insertSession(store, "sess_cross_ask_empty", projectId, model("A"))
        val executor = newExecutor(store, StubProjectManager(project))

        val result = executor.resolveQuestion(sessionId, "q_x", listOf(listOf("A")))
        observations["cross_turn_answer_no_dangling_call_returns_false"] = if (!result) 1 else 0
        assertEquals(1, observations["cross_turn_answer_no_dangling_call_returns_false"]!!)
        assertEquals(false, result, "无挂起 ask_user 调用时不得伪造成功")
    }
}
