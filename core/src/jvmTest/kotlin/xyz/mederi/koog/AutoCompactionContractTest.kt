package xyz.mederi.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.domain.model.*
import xyz.mederi.infrastructure.koog.HistoryStoreChatHistoryProvider
import xyz.mederi.infrastructure.koog.KoogMessageMapper
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.*
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.store.*
import xyz.mederi.tools.estimateTokens
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

/**
 * 自动压缩行为契约采集器（真实 TurnExecutor + 可控 LLM 传输，不联网）。
 *
 * 采集三个场景的标量观测并写入 `core/build/auto-compaction-observations.json`，
 * 由计划 checkCommand 与期望值逐条比对（机器判定）：
 * - SCENARIO_A：窗口 10 万、阈值 20%、历史 2.4 万 token（越过 20% 触发线、但仍在旧「保留最近 30%」预算内）
 *   → 触发后必须真的产生压缩总结、发出 RUNNING/IDLE，且压缩后 AI 视图占用落到窗口 5% 以内；
 * - SCENARIO_B：同一窗口/阈值、历史 1.6 万 token（低于触发线）
 *   → 不得压缩、不得出现「压缩中」状态；
 * - SCENARIO_C：两条超大消息（合计 8 万 token，越过触发线，但可压缩旧消息只剩 1 条）
 *   → 按拍板保留「少于 2 条旧消息不压」守卫：不得压缩、不得出现「压缩中」状态。
 */
class AutoCompactionContractTest {

    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used")
        override suspend fun list() = listOf(provider)
        override suspend fun listWithoutKeys() = listOf(provider)
        override suspend fun get(id: String) = provider
        override suspend fun require(id: String) = provider
        override suspend fun create(name: String, type: ProviderType, baseUrl: String, reasoningParameter: ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: ReasoningParameter?, modelsDevKey: String?, type: ProviderType?) = unused()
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
        override suspend fun applyRemoteMetadata(providerId: String, modelId: String, endpoint: RemoteModelInfo?, catalog: xyz.mederi.metadata.ModelMetadata?) = unused()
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
        override val clientName = "AutoCompactionContract"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): ai.koog.prompt.message.Message.Assistant = error("expected streaming")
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

    private class Fixture(contextWindow: Int, threshold: Int, script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit) {
        private val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "gradlew").exists() }
        val directory = File(root, "temp/auto-compaction-contract-${UUID.randomUUID()}").apply { mkdirs() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = InMemoryHistoryStore()
        val sessions = InMemorySessionStore()
        val events = CopyOnWriteArrayList<MederiEvent>()
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 256)
        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test", supportsImages = false, contextWindow = contextWindow)
        val provider = Provider("test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1", models = listOf(model),
            apiKeys = listOf(ProviderApiKey("key", "Test", "***", true)))
        val client = ScriptClient(provider, script)
        val executor = TurnExecutor(sessions, history, bus, TestProviderManager(provider),
            StubProjectManager(Project("project", "Test", directory.absolutePath, "now", "now")),
            scope = scope, llmClientFactory = { _, _ -> client },
            modelRequestStore = InMemoryModelRequestStore(),
            projectsDir = File(directory, "projects"),
            compactionThresholdPercent = { threshold })
        init { scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } } }
        suspend fun initialize() {
            val now = java.time.Instant.now().toString()
            sessions.insert(Session(id = "session", projectId = "project", title = "Test", status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS, aiModel = model, reasoningLevel = ReasoningLevel.NONE,
                env = emptyMap(), createdAt = now, updatedAt = now))
        }
        suspend fun send(text: String) {
            executor.sendMessage("session", SendMessageRequest(xyz.mederi.api.AgentConfig(AgentMode.AUTONOMOUS, model, ReasoningLevel.NONE), listOf(MessagePart.Text(text)), messageId = "m-$text"))
        }
        suspend fun completed() = withTimeout(20_000) {
            while (events.none { it.type == EventType.MESSAGE_COMPLETED }) delay(10)
        }
        suspend fun close() {
            scope.cancel()
            client.close()
            directory.deleteRecursively()
        }
    }

    private suspend fun FlowCollector<StreamFrame>.answer(text: String, reason: String = "stop") {
        emit(StreamFrame.TextDelta(text))
        emit(StreamFrame.TextComplete(text))
        emit(StreamFrame.End(reason, ResponseMetaInfo.create(KoogClock.System)))
    }

    private suspend fun seed(history: InMemoryHistoryStore, messageTokens: Int, count: Int) {
        for (i in 0 until count) {
            val isUser = i % 2 == 0
            // estimateTokens 的 KOOG 映射按 ASCII/4 计：4 字符 ≈ 1 token
            val text = (if (isUser) "u" else "a").repeat(messageTokens * 4)
            history.append("session", Message(
                id = "seed-$i", sessionId = "session",
                role = if (isUser) MessageRole.USER else MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text(text)),
                status = MessageStatus.COMPLETED,
                createdAt = "2026-12-01T00:00:0${i % 10}Z"
            ))
        }
    }

    private suspend fun runScenario(
        contextWindow: Int,
        threshold: Int,
        messageTokens: Int,
        count: Int,
        label: String
    ): Triple<Int, String, Int> {
        val fixture = Fixture(contextWindow, threshold) { prompt, _ ->
            val promptText = prompt.messages.toString()
            if (promptText.contains("直接总结以上对话")) answer("TLDR: 压缩总结")
            else answer("ok")
        }
        try {
            fixture.initialize()
            seed(fixture.history, messageTokens, count)
            fixture.send("hi")
            fixture.completed()
            val stored = fixture.history.load("session")
            val summaries = stored.count { it.role == MessageRole.SUMMARY }
            val compactionCodes = fixture.events
                .filter { it.type == EventType.STATUS && it.payload["scope"] == "compaction" }
                .joinToString(",") { it.payload["code"].orEmpty() }
                .ifEmpty { "NONE" }
            val window = HistoryStoreChatHistoryProvider.aiViewWindow(fixture.history, "session")
            val postTokens = estimateTokens(KoogMessageMapper.toKoogMessages(window, includeImages = false))
            println("[COMPACTION-CONTRACT] $label summaries=$summaries codes=$compactionCodes postTokens=$postTokens")
            return Triple(summaries, compactionCodes, postTokens)
        } finally { fixture.close() }
    }

    @Test
    fun collectAutoCompactionObservations() = runBlocking {
        // 窗口 100k、阈值 20%（触发线 20k）、目标保留 4%（4k）
        val a = runScenario(contextWindow = 100_000, threshold = 20, messageTokens = 4_000, count = 6, label = "A")
        val b = runScenario(contextWindow = 100_000, threshold = 20, messageTokens = 4_000, count = 4, label = "B")
        val c = runScenario(contextWindow = 100_000, threshold = 20, messageTokens = 40_000, count = 2, label = "C")
        val coreDefaultThreshold = xyz.mederi.config.MederiConfig().compactionThresholdPercent()
        val observations = buildJsonObject {
            put("D_core_default", coreDefaultThreshold)
            put("A_summaries", a.first)
            put("A_codes", a.second)
            put("A_below_5pct", (a.third <= 5_000).toString())
            put("A_post_tokens", a.third)
            put("B_summaries", b.first)
            put("B_codes", b.second)
            put("C_summaries", c.first)
            put("C_codes", c.second)
        }
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "gradlew").exists() }
        val out = File(root, "core/build/auto-compaction-observations.json")
        out.parentFile.mkdirs()
        out.writeText(observations.toString())
        println("[COMPACTION-CONTRACT] observations=${observations}")
    }
}
