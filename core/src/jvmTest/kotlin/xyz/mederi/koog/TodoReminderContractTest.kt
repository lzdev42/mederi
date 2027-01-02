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
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.testPlanStore
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.*
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.store.*
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** 端到端验证按轮数触发的 todo 提醒：阈值、去重、携带列表、隐藏落库、update_todo 清零、活跃计划护栏。 */
class TodoReminderContractTest {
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
        override val clientName = "TodoReminderContractTest"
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
        plan: Plan? = null,
        script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) {
        private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "gradlew").exists() }
        val directory = File(root, "temp/todo-reminder-${UUID.randomUUID()}").apply { mkdirs() }
        // 工作目录独立于仓库 git 树：避免仓库根 AGENTS.md（正文提到 "# Current Todo"）混入系统提示词，
        // 保证 RM8 只测动态 todo 段是否挂载。
        val workspaceDir = File(System.getProperty("java.io.tmpdir"), "mederi-todo-reminder-ws-${UUID.randomUUID()}").apply { mkdirs() }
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
            StubProjectManager(Project("project", "Test", workspaceDir.absolutePath, "now", "now")),
            scope = scope, llmClientFactory = { _, _ -> client }, modelRequestStore = requestStore,
            projectsDir = File(directory, "projects"))

        init {
            if (plan != null) testPlanStore(directory, "project").save(plan)
            scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } }
        }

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
            workspaceDir.deleteRecursively()
        }
    }

    private fun reminderMessages(prompt: Prompt): List<ai.koog.prompt.message.Message.User> =
        prompt.messages.filterIsInstance<ai.koog.prompt.message.Message.User>()
            .filter { it.textContent().contains("Todo reminder:") }

    private fun reminderCount(prompt: Prompt): Int = reminderMessages(prompt).size

    private fun reminderTexts(prompt: Prompt): List<String> = reminderMessages(prompt).map { it.textContent() }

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
    fun todoReminderContract() = runBlocking {
        val measured = LinkedHashMap<String, String>()

        // 场景 A（RM1–RM5）：阈值、去重、携带列表、隐藏落库
        val scenarioA = Fixture(
            todos = listOf(TodoItem(content = "ship-feature", status = TodoStatus.PENDING)),
        ) { _, call ->
            if (call <= 13) {
                emit(StreamFrame.ToolCallComplete("c$call", "list_directory", """{"path":""}"""))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else {
                answer("done")
            }
        }
        try {
            scenarioA.start()
            scenarioA.completed()
            measured["RM1_not_before_threshold"] = reminderCount(scenarioA.client.prompts[9]).toString()
            measured["RM2_reminder_at_threshold"] = reminderCount(scenarioA.client.prompts[10]).toString()
            measured["RM3_reminder_carries_todos"] =
                countOccurrences(reminderTexts(scenarioA.client.prompts[10]).joinToString("\n"), "ship-feature").toString()
            measured["RM4_single_reminder_after"] = reminderCount(scenarioA.client.prompts[11]).toString()
            val hiddenReminder = scenarioA.history.load("session").any { msg ->
                msg.role == MessageRole.USER && msg.hiddenFromUi &&
                    msg.parts.any { it is MessagePart.Text && it.text.contains("Todo reminder:") }
            }
            measured["RM5_persisted_hidden"] = hiddenReminder.toString()
        } finally { scenarioA.close() }

        // 场景 B（RM6）：update_todo 后计数清零
        val updateArgs = buildJsonObject {
            put("todos", buildJsonArray {
                add(buildJsonObject { put("content", "after-reset-step"); put("status", "in_progress") })
            })
        }.toString()
        val scenarioB = Fixture(
            todos = listOf(TodoItem(content = "before-reset", status = TodoStatus.PENDING)),
        ) { _, call ->
            if (call == 12) {
                emit(StreamFrame.ToolCallComplete("c$call", "update_todo", updateArgs))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else if (call <= 22) {
                emit(StreamFrame.ToolCallComplete("c$call", "list_directory", """{"path":""}"""))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else {
                answer("done")
            }
        }
        try {
            scenarioB.start()
            scenarioB.completed()
            measured["RM6_update_todo_resets_counter"] = reminderCount(scenarioB.client.prompts[21]).toString()
        } finally { scenarioB.close() }

        // 场景 C（RM7 / RM8）：有活跃计划时不提醒、不挂 todo 段
        val activePlan = Plan(
            id = "plan_reminder_guard",
            projectId = "project",
            title = "Guard",
            sessionId = "session",
            subtasks = emptyList(),
            status = PlanStatus.APPROVED,
            createdAt = java.time.Instant.now().toString(),
            agentMode = AgentMode.AUTONOMOUS,
        )
        val scenarioC = Fixture(
            todos = listOf(TodoItem(content = "plan-guarded-step", status = TodoStatus.PENDING)),
            plan = activePlan,
        ) { _, call ->
            if (call <= 12) {
                emit(StreamFrame.ToolCallComplete("c$call", "list_directory", """{"path":""}"""))
                emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
            } else {
                answer("done")
            }
        }
        try {
            scenarioC.start()
            scenarioC.completed()
            measured["RM7_active_plan_no_reminder"] = reminderCount(scenarioC.client.prompts[10]).toString()
            measured["RM8_active_plan_no_todo_section"] =
                systemText(scenarioC.client.prompts[10]).contains("# Current Todo").toString()
        } finally { scenarioC.close() }

        val observations = File("build/todo-reminder-observations.json")
        observations.parentFile.mkdirs()
        observations.writeText(Json.encodeToString(MapSerializer(String.serializer(), String.serializer()), measured))

        assertEquals("0", measured["RM1_not_before_threshold"], "prompts=${scenarioA.client.prompts.size}, $measured")
        assertEquals("1", measured["RM2_reminder_at_threshold"], "prompts=${scenarioA.client.prompts.size}, $measured")
        assertEquals("1", measured["RM3_reminder_carries_todos"], "prompts=${scenarioA.client.prompts.size}, $measured")
        assertEquals("1", measured["RM4_single_reminder_after"], "prompts=${scenarioA.client.prompts.size}, $measured")
        assertEquals("true", measured["RM5_persisted_hidden"], "prompts=${scenarioA.client.prompts.size}, $measured")
        assertEquals("1", measured["RM6_update_todo_resets_counter"], "prompts=${scenarioB.client.prompts.size}, $measured")
        assertEquals("0", measured["RM7_active_plan_no_reminder"], "prompts=${scenarioC.client.prompts.size}, $measured")
        assertEquals("false", measured["RM8_active_plan_no_todo_section"], "prompts=${scenarioC.client.prompts.size}, $measured")
    }
}
