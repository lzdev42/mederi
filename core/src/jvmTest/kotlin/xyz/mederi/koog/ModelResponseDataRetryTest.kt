package xyz.mederi.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.LLMClientException
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.debug.ErrorCollector
import xyz.mederi.domain.model.*
import xyz.mederi.infrastructure.koog.JsonRecordKind
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.infrastructure.koog.jsonRecordException
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.*
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.store.*
import xyz.mederi.tools.subagent.SubagentManager
import xyz.mederi.tools.subagent.SubagentRunnerImpl
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/** 模型响应数据非法的反馈+自动重试一次：观测写 core/build/model-data-retry-observations.json。 */
class ModelResponseDataRetryTest {
    companion object {
        private const val CASE_RETRY_THEN_SUCCESS = "CASE_RETRY_THEN_SUCCESS"
        private const val CASE_RETRY_EXHAUSTED_HONEST = "CASE_RETRY_EXHAUSTED_HONEST"
        private const val CASE_TOOL_ARGS_NOT_RETRIED = "CASE_TOOL_ARGS_NOT_RETRIED"
        private const val CASE_SUBAGENT_RETRY = "CASE_SUBAGENT_RETRY"

        private val CASE_IDS = listOf(
            CASE_RETRY_THEN_SUCCESS,
            CASE_RETRY_EXHAUSTED_HONEST,
            CASE_TOOL_ARGS_NOT_RETRIED,
            CASE_SUBAGENT_RETRY,
        )

        private const val HARNESS_HEADER = "[Harness notice — not a message from the user]"
        private const val SECRET = "private-secret-value"

        private val observationFile = File("build/model-data-retry-observations.json")
        private val json = Json { prettyPrint = true }

        private fun writeObservations(observations: Map<String, String>) {
            // 四个固定键必须全部落盘：缺失时显式写 missing，断言失败也保留真实观测。
            val complete = CASE_IDS.associateWith { observations[it] ?: "missing" }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), complete),
                Charsets.UTF_8,
            )
        }

        /** 与真实 MederiOpenAILLMClient 一致：JsonRecordException 外包一层 LLMClientException。 */
        private fun invalidProviderJson(): Throwable {
            val record = jsonRecordException(
                "Invalid provider JSON",
                JsonRecordKind.SSE_EVENT,
                """{"id":"$SECRET","object":"chat.completion.chunk","created":1,"model":"test-model","choices":null}""",
                setOf("id", "object", "created", "model", "choices"),
            )
            return LLMClientException("MederiOpenAILLMClient", "Invalid provider JSON", record)
        }

        private fun invalidToolArguments(): Throwable = jsonRecordException(
            "Invalid JSON arguments for tool",
            JsonRecordKind.RECEIVED_TOOL_ARGUMENTS,
            """{"x":""",
            setOf("x"),
        )
    }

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
        val calls = AtomicInteger()
        val prompts = CopyOnWriteArrayList<Prompt>()
        override val clientName = "ModelResponseDataRetryTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): ai.koog.prompt.message.Message.Assistant = error("expected true streaming")
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> = flow {
            prompts.add(prompt)
            script(prompt, calls.incrementAndGet())
        }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): LLMChoice = error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models() = emptyList<LLModel>()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    private class Fixture(script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit) {
        private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "gradlew").exists() }
        val directory = File(root, "temp/model-response-data-retry-${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = InMemoryHistoryStore()
        val childHistory = InMemoryHistoryStore()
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
        val childManager = SubagentManager(
            SubagentRunnerImpl(
                providerManager = TestProviderManager(provider),
                projectManager = StubProjectManager(Project("project", "Test", directory.absolutePath, "now", "now")),
                llmClientFactory = { _, _ -> client },
                sessionStore = InMemorySessionStore(),
                historyStore = childHistory,
                modelRequestStore = requestStore,
                usageEventBus = bus,
            ), scope, bus)
        init { scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } } }

        suspend fun initialize() {
            val now = java.time.Instant.now().toString()
            sessions.insert(Session(id = "session", projectId = "project", title = "Test", status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS, aiModel = model, reasoningLevel = ReasoningLevel.NONE,
                env = emptyMap(), createdAt = now, updatedAt = now))
        }

        suspend fun send(id: String, text: String) {
            executor.sendMessage("session", SendMessageRequest(
                AgentConfig(AgentMode.AUTONOMOUS, model, ReasoningLevel.NONE),
                listOf(MessagePart.Text(text)), messageId = id))
        }

        suspend fun spawnChild(): String = childManager.spawn(task = "analyze", briefing = null, plan = null,
            role = SubagentRole.EXECUTOR, directories = listOf(directory.absolutePath), aiModel = model,
            reasoningLevel = ReasoningLevel.NONE, projectId = "project", parentSessionId = "parent")

        /** 主 turn 终态：MESSAGE_ERROR 或带工作完成时刻的 MESSAGE_COMPLETED。 */
        suspend fun terminal(): MederiEvent = withTimeout(15_000) {
            while (true) {
                events.firstOrNull { event ->
                    event.type == EventType.MESSAGE_ERROR ||
                        (event.type == EventType.MESSAGE_COMPLETED && event.payload["workCompletedAt"] != null)
                }?.let { return@withTimeout it }
                delay(10)
            }
            error("unreachable")
        }

        suspend fun childTerminal(): MederiEvent = withTimeout(15_000) {
            while (true) {
                events.firstOrNull { it.type in setOf(EventType.SUBAGENT_ERROR, EventType.SUBAGENT_COMPLETED) }
                    ?.let { return@withTimeout it }
                delay(10)
            }
            error("unreachable")
        }

        suspend fun close() {
            scope.cancel()
            scope.coroutineContext[Job]?.join()
            client.close()
            directory.deleteRecursively()
        }
    }

    private suspend fun FlowCollector<StreamFrame>.answer(text: String) {
        emit(StreamFrame.TextDelta(text))
        emit(StreamFrame.TextComplete(text))
        emit(StreamFrame.End("stop", ResponseMetaInfo.create(KoogClock.System)))
    }

    private fun harnessTexts(history: List<Message>): List<String> = history
        .filter { it.role == MessageRole.USER }
        .flatMap { it.parts.filterIsInstance<MessagePart.Text>().map { part -> part.text } }
        .filter { it.startsWith(HARNESS_HEADER) }

    private suspend fun retryThenSuccess(): String {
        val fixture = Fixture { _, call ->
            if (call == 1) {
                emit(StreamFrame.TextDelta("partial-reply"))
                throw invalidProviderJson()
            } else answer("recovered reply")
        }
        try {
            fixture.initialize()
            fixture.send("request-retry-success", "Please answer")
            fixture.terminal()
            val calls = fixture.client.calls.get()
            val completed = fixture.events.count { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }
            val errors = fixture.events.count { it.type == EventType.MESSAGE_ERROR }
            val status = fixture.sessions.get("session")!!.status.name
            val messages = fixture.history.load("session")
            val feedbackTexts = harnessTexts(messages)
            val feedback = feedbackTexts.size
            val harnessHeader = feedbackTexts.any { "not a message from the user" in it }
            val allText = messages.flatMap { it.parts.filterIsInstance<MessagePart.Text>().map { part -> part.text } } +
                fixture.client.prompts.map { it.toString() }
            val secretLeaked = allText.count { SECRET in it } > 0
            val partialKept = messages.filter { it.role == MessageRole.ASSISTANT }
                .any { it.parts.filterIsInstance<MessagePart.Text>().any { part -> "partial-reply" in part.text } }
            val firstDiag = if (ErrorCollector.recentForSession("session").isNotEmpty()) 1 else 0
            return "calls=$calls,completed=$completed,errors=$errors,status=$status,feedback=$feedback," +
                "harness_header=$harnessHeader,secret_leaked=$secretLeaked,partial_kept=$partialKept,first_failure_diag=$firstDiag"
        } finally {
            fixture.close()
        }
    }

    private suspend fun retryExhaustedHonest(): String {
        val fixture = Fixture { _, _ ->
            emit(StreamFrame.TextDelta("partial-reply"))
            throw invalidProviderJson()
        }
        try {
            fixture.initialize()
            fixture.send("request-retry-exhausted", "Please answer")
            val terminal = fixture.terminal()
            val calls = fixture.client.calls.get()
            val completed = fixture.events.count { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }
            val errors = fixture.events.count { it.type == EventType.MESSAGE_ERROR }
            val status = fixture.sessions.get("session")!!.status.name
            val category = terminal.payload["errorCategory"] ?: "missing"
            val diag = terminal.payload["fullDiagnostic"]?.contains("Invalid provider JSON") == true
            val feedback = harnessTexts(fixture.history.load("session")).size
            return "calls=$calls,completed=$completed,errors=$errors,status=$status,category=$category," +
                "has_original_diag=$diag,feedback=$feedback"
        } finally {
            fixture.close()
        }
    }

    private suspend fun toolArgsNotRetried(): String {
        val fixture = Fixture { _, _ -> throw invalidToolArguments() }
        try {
            fixture.initialize()
            fixture.send("request-tool-args", "Please answer")
            fixture.terminal()
            val calls = fixture.client.calls.get()
            val completed = fixture.events.count { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }
            val errors = fixture.events.count { it.type == EventType.MESSAGE_ERROR }
            val status = fixture.sessions.get("session")!!.status.name
            val feedback = harnessTexts(fixture.history.load("session")).size
            return "calls=$calls,completed=$completed,errors=$errors,status=$status,feedback=$feedback"
        } finally {
            fixture.close()
        }
    }

    private suspend fun subagentRetry(): String {
        val fixture = Fixture { _, call ->
            if (call == 1) throw invalidProviderJson() else answer("child recovered")
        }
        try {
            fixture.spawnChild()
            val terminal = fixture.childTerminal()
            val calls = fixture.client.calls.get()
            // 子代理历史可能是 ephemeral，用发给模型的 prompt 观测 Harness 反馈是否进入下一轮。
            val childFeedback = fixture.client.prompts.count { HARNESS_HEADER in it.toString() }
            return "child=${terminal.type.name},calls=$calls,child_feedback=$childFeedback"
        } finally {
            fixture.close()
        }
    }

    @Test
    fun modelResponseDataRetryContract() = runBlocking {
        val observations = linkedMapOf<String, String>()
        try {
            observations[CASE_RETRY_THEN_SUCCESS] = retryThenSuccess()
            observations[CASE_RETRY_EXHAUSTED_HONEST] = retryExhaustedHonest()
            observations[CASE_TOOL_ARGS_NOT_RETRIED] = toolArgsNotRetried()
            observations[CASE_SUBAGENT_RETRY] = subagentRetry()
        } finally {
            writeObservations(observations)
        }

        assertEquals(
            "calls=2,completed=1,errors=0,status=IDLE,feedback=1,harness_header=true," +
                "secret_leaked=false,partial_kept=true,first_failure_diag=1",
            observations[CASE_RETRY_THEN_SUCCESS],
        )
        assertEquals(
            "calls=2,completed=0,errors=1,status=ERROR,category=SERIALIZATION,has_original_diag=true,feedback=1",
            observations[CASE_RETRY_EXHAUSTED_HONEST],
        )
        assertEquals(
            "calls=1,completed=0,errors=1,status=ERROR,feedback=0",
            observations[CASE_TOOL_ARGS_NOT_RETRIED],
        )
        assertEquals(
            "child=SUBAGENT_COMPLETED,calls=2,child_feedback=1",
            observations[CASE_SUBAGENT_RETRY],
        )
    }
}
