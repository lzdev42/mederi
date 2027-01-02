package xyz.mederi.question

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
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
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.tools.AgentTools
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 带原因拒绝（declined + declineReason）链路观测：
 * 工具返回、挂起提问器、跨 turn 兜底三处均产出结构化结果。
 * 观测落 `core/build/ask-decline-reason.json`。
 */
class AskUserDeclineReasonTest {

    // JUnit 每个用例新建一个测试类实例：观测必须放类级共享容器，否则后跑的用例会覆盖落档。
    private companion object {
        val observations = ConcurrentHashMap<String, String>()
        val output = File("build/ask-decline-reason.json")
    }

    private val tmpDir = File.createTempFile("mederi-ask-decline-reason", "").apply {
        delete(); mkdirs()
    }

    private val json = Json { ignoreUnknownKeys = true }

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

    private fun model(id: String) = AIModel(id = id, providerModelId = id, name = "Model $id")

    private suspend fun waitForPending(requester: QuestionRequester): String {
        repeat(200) {
            val id = requester.pendingQuestion()?.questionId
            if (id != null) return id
            delay(10)
        }
        error("question was never requested")
    }

    @AfterTest
    fun cleanup() {
        File("build").mkdirs()
        output.writeText(
            json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toSortedMap()
            ),
            Charsets.UTF_8
        )
        tmpDir.deleteRecursively()
    }

    @Test
    fun `ask_user_tool_reports_decline_reason_and_answer`() = runBlocking {
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 32)
        val requester = QuestionRequester("s1", bus)
        val tools = AgentTools(
            sessionId = "s1",
            historyStore = InMemoryHistoryStore(),
            sessionStore = null,
            eventBus = bus,
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            questionRequester = requester
        )
        val args = AgentTools.AskUserArgs(
            listOf(AgentTools.AskUserQuestionArg(id = "q1", prompt = "用哪种方式修？", options = listOf("方案 A", "方案 B"), description = ""))
        )

        val declined = async { tools.AskUserTool().execute(args) }
        val declinedId = waitForPending(requester)
        assertEquals(true, requester.reject(declinedId, "不想改"))
        val declinedResult = json.decodeFromString<AgentTools.AskUserResult>(declined.await())
        observations["ST0_TOOL_DECLINED"] = declinedResult.declined.toString()
        observations["ST0_TOOL_REASON"] = declinedResult.declineReason ?: "none"

        val answered = async { tools.AskUserTool().execute(args) }
        val answeredId = waitForPending(requester)
        assertEquals(true, requester.resolve(answeredId, listOf(listOf("方案 B"))))
        val answeredResult = json.decodeFromString<AgentTools.AskUserResult>(answered.await())
        observations["ST0_TOOL_ANSWER"] = answeredResult.answers.first().answers.first()
    }

    @Test
    fun `requester_reject_passes_reason`() = runBlocking {
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 32)
        val requester = QuestionRequester("s1", bus)
        val pending = async { requester.request(listOf(Question(id = "q1", prompt = "p"))) }
        val qid = waitForPending(requester)
        assertEquals(true, requester.reject(qid, "不想改"))
        val result = pending.await()
        observations["ST0_REQUESTER_REJECTED"] = result.rejected.toString()
        observations["ST0_REQUESTER_REASON"] = result.reason ?: "none"
    }

    @Test
    fun `cross_turn_decline_writes_structured_tool_result`() = runBlocking {
        val projectId = "test-proj"
        val project = Project(projectId, "p", tmpDir.absolutePath, "now", "now")
        val store = InMemorySessionStore()
        val historyStore: HistoryStore = InMemoryHistoryStore()
        val sessionId = "sess_decline_reason"
        val now = Instant.now().toString()
        store.insert(Session(
            id = sessionId, projectId = projectId, title = "t", status = SessionStatus.IDLE,
            agentMode = AgentMode.APPROVAL, aiModel = model("A"), reasoningLevel = ReasoningLevel.LOW,
            env = emptyMap(), createdAt = now, updatedAt = now
        ))
        val argsJson = json.encodeToString(
            AgentTools.AskUserArgs.serializer(),
            AgentTools.AskUserArgs(listOf(AgentTools.AskUserQuestionArg(id = "q1", prompt = "p", options = listOf("A", "B"), description = "")))
        )
        historyStore.append(sessionId, Message(
            id = "msg_ask_pending",
            sessionId = sessionId,
            role = MessageRole.ASSISTANT,
            parts = listOf(MessagePart.ToolCall(id = "c1", tool = "ask_user", args = argsJson)),
            status = MessageStatus.COMPLETED,
            createdAt = now
        ))

        val executor = TurnExecutor(
            sessionStore = store,
            historyStore = historyStore,
            eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16),
            providerManager = UnusedProviderManager,
            projectManager = StubProjectManager(project),
            projectsDir = File(tmpDir, "projects")
        )
        assertEquals(true, executor.resolveQuestion(sessionId, "", emptyList(), declined = true, declineReason = "不想改"))

        val recovered = historyStore.load(sessionId).flatMap { it.parts }
            .filterIsInstance<MessagePart.ToolResult>()
            .firstOrNull { it.id == "c1" }
        val result = checkNotNull(recovered).let { json.decodeFromString<AgentTools.AskUserResult>(it.output) }
        observations["ST0_CROSS_TURN_DECLINED"] = result.declined.toString()
        observations["ST0_CROSS_TURN_REASON"] = result.declineReason ?: "none"
    }
}
