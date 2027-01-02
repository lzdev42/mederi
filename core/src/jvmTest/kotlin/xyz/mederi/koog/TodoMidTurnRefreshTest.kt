package xyz.mederi.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.domain.model.*
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.*
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.store.*
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** 端到端验证 turn 内 update_todo 落库后下一次 LLM 请求的 system 提示词即时刷新。 */
class TodoMidTurnRefreshTest {
    private class TestProviderManager(private val provider: xyz.mederi.provider.domain.model.Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
        override suspend fun list() = listOf(provider)
        override suspend fun listWithoutKeys() = listOf(provider)
        override suspend fun get(id: String) = provider
        override suspend fun require(id: String) = provider
        override suspend fun create(name: String, type: xyz.mederi.provider.domain.model.ProviderType, baseUrl: String, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, modelsDevKey: String?, type: xyz.mederi.provider.domain.model.ProviderType?) = unused()
        override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = unused()
        override suspend fun delete(id: String) = unused()
        override suspend fun listKeys(providerId: String) = provider.apiKeys
        override suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean) = unused()
        override suspend fun deleteKey(providerId: String, keyId: String) = unused()
        override suspend fun setDefaultKey(providerId: String, keyId: String) = unused()
        override suspend fun getDefaultKeyValue(providerId: String) = "test-key"
        override suspend fun getKeyValue(providerId: String, keyId: String) = "test-key"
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

    private class ScriptClient(
        provider: Provider,
        private val script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        val prompts = CopyOnWriteArrayList<Prompt>()
        override val clientName = "TodoMidTurnRefreshTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): ai.koog.prompt.message.Message.Assistant = error("expected true streaming")
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> = flow {
            prompts.add(prompt)
            script(prompt, prompts.size)
        }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): LLMChoice = error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models() = emptyList<LLModel>()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    private class Fixture(
        private val todos: List<TodoItem>,
        script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) {
        private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "gradlew").exists() }
        val directory = File(root, "temp/todo-midturn-${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = InMemoryHistoryStore()
        val requestStore = InMemoryModelRequestStore()
        val sessions = InMemorySessionStore()
        val events = CopyOnWriteArrayList<MederiEvent>()
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 128)
        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test", supportsImages = true)
        val provider = Provider("test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1", models = listOf(model),
            apiKeys = listOf(ProviderApiKey("key", "Test", "***", true)))
        val client = ScriptClient(provider, script)
        val executor = TurnExecutor(sessions, history, bus, TestProviderManager(provider),
            StubProjectManager(Project("project", "Test", directory.absolutePath, "now", "now")),
            scope = scope, llmClientFactory = { _, _ -> client }, modelRequestStore = requestStore,
            projectsDir = File(directory, "projects"))

        init { scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } } }

        suspend fun start() {
            val now = java.time.Instant.now().toString()
            sessions.insert(Session(id = "session", projectId = "project", title = "Test", status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS, aiModel = model, reasoningLevel = ReasoningLevel.NONE,
                env = emptyMap(), createdAt = now, updatedAt = now, todos = todos))
            executor.sendMessage("session", SendMessageRequest(
                AgentConfig(AgentMode.AUTONOMOUS, model, ReasoningLevel.NONE),
                listOf(MessagePart.Text("go")), messageId = "req-${UUID.randomUUID()}"))
        }

        suspend fun completed() = withTimeout(15_000) {
            while (events.none { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }) delay(10)
        }

        suspend fun close() {
            scope.cancel()
            scope.coroutineContext[Job]?.join()
            client.close()
            directory.deleteRecursively()
        }
    }

    private fun systemText(prompt: Prompt): String = prompt.messages
        .filterIsInstance<ai.koog.prompt.message.Message.System>()
        .joinToString("\n") { it.textContent() }

    private fun countOccurrences(text: String, needle: String): Int {
        var count = 0
        var index = text.indexOf(needle)
        while (index >= 0) {
            count++
            index = text.indexOf(needle, index + needle.length)
        }
        return count
    }

    private suspend fun FlowCollector<StreamFrame>.answer(text: String) {
        emit(StreamFrame.TextDelta(text))
        emit(StreamFrame.TextComplete(text))
        emit(StreamFrame.End("stop", ResponseMetaInfo.create(KoogClock.System)))
    }

    @Test
    fun midTurnTodoUpdateChangesOnlyTheNextSystemPrompt() = runBlocking {
        val measured = LinkedHashMap<String, String>()

        // 场景 A（MR1 / MR2）：turn 内 update_todo 立即刷新
        val argsJson = buildJsonObject {
            put("todos", buildJsonArray {
                add(buildJsonObject { put("content", "alpha-step"); put("status", "in_progress") })
                add(buildJsonObject { put("content", "beta-step"); put("status", "pending") })
            })
        }.toString()
        val scenarioA = Fixture(listOf(TodoItem(content = "old-step", status = TodoStatus.PENDING))) { _, call ->
            if (call == 1) {
                emit(StreamFrame.ToolCallComplete("c1", "update_todo", argsJson))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else {
                answer("done")
            }
        }
        try {
            scenarioA.start()
            scenarioA.completed()
            val nextSystem = systemText(scenarioA.client.prompts[1])
            measured["MR1_new_item_in_next_system"] = countOccurrences(nextSystem, "alpha-step").toString()
            measured["MR2_old_item_dropped"] = countOccurrences(nextSystem, "old-step").toString()
        } finally { scenarioA.close() }

        // 场景 B（MR3 护栏）：无 todo 变化时 system 逐字节一致
        val scenarioB = Fixture(listOf(TodoItem(content = "steady-step", status = TodoStatus.PENDING))) { _, call ->
            if (call <= 2) {
                emit(StreamFrame.ToolCallComplete("c$call", "list_directory", """{"path":""}"""))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else {
                answer("done")
            }
        }
        try {
            scenarioB.start()
            scenarioB.completed()
            measured["MR3_guardrail_identical_without_change"] =
                (systemText(scenarioB.client.prompts[0]) == systemText(scenarioB.client.prompts[1])).toString()
        } finally { scenarioB.close() }

        val observations = File("build/todo-midturn-observations.json")
        observations.parentFile.mkdirs()
        observations.writeText(Json.encodeToString(MapSerializer(String.serializer(), String.serializer()), measured))

        assertEquals("1", measured["MR1_new_item_in_next_system"], "下一次请求 system 应包含新 todo：${measured}")
        assertEquals("0", measured["MR2_old_item_dropped"], "下一次请求 system 应移除旧 todo：${measured}")
        assertEquals("true", measured["MR3_guardrail_identical_without_change"], "无 todo 变化时 system 应逐字节一致：${measured}")
    }
}
