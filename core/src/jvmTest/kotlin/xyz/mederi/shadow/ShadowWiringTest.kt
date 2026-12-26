package xyz.mederi.shadow

import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message.Assistant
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.project.ProjectManagerImpl
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.session.SessionManagerImpl
import xyz.mederi.store.InMemoryDiffStore
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.tools.ToolFactory
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ST0 验收：影子服务经 Mederi → SessionManager → TurnExecutor 注入后，提交严格按 turn 边界发生。 */
class ShadowWiringTest {

    companion object {
        private const val PROJECT_ID = "shadow-wiring-project"
        private val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        private val observationFile = File(repo, "core/build/shadow-wiring-test.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
        private val serializer = MapSerializer(String.serializer(), String.serializer())

        @Synchronized
        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(json.encodeToString(serializer, observations.toMap()), Charsets.UTF_8)
            println("SHADOW_WIRING_JSON=" + json.encodeToString(serializer, observations.toMap()))
        }

        /** 影子仓是 bare 仓，读历史无需 work-tree：直接对 shadow.git 执行只读 git 命令。 */
        private fun git(gitDir: File, vararg args: String): String {
            val p = ProcessBuilder(listOf("git", "--git-dir=${gitDir.absolutePath}") + args)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $out" }
            return out.trim()
        }

        private suspend fun FlowCollector<StreamFrame>.writeFile(path: String, content: String) {
            emit(StreamFrame.TextDelta("writing $path"))
            emit(StreamFrame.TextComplete("writing $path"))
            emit(StreamFrame.ToolCallComplete(
                "call_${UUID.randomUUID().toString().take(8)}",
                "write_file",
                buildJsonObject { put("path", path); put("content", content) }.toString(),
            ))
            emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
        }

        private suspend fun FlowCollector<StreamFrame>.finish(text: String) {
            emit(StreamFrame.TextDelta(text))
            emit(StreamFrame.TextComplete(text))
            emit(StreamFrame.End("stop", ResponseMetaInfo.create(KoogClock.System)))
        }
    }

    /** 真实 SessionManager/TurnExecutor/ToolFactory，仅把外部 LLM 换成确定性 fake（RF-02 同款基建）。 */
    private class Fixture(script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit) {
        val root = Files.createTempDirectory(
            File(repo, "temp/shadow-wiring").apply { mkdirs() }.toPath(), "case-"
        ).toFile().canonicalFile
        val workDir = File(root, "work").apply { mkdirs() }
        // shadowRoot 必须在 workDir 之外，否则基线 add -A 会把影子仓自身收进去。
        val shadow = ShadowRepoService(File(root, "shadow-root"))
        val gitDir get() = shadow.repoDir(PROJECT_ID, workDir.absolutePath)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sessions = InMemorySessionStore()
        val history = InMemoryHistoryStore()
        val diffStore = InMemoryDiffStore()
        val projectStore = InMemoryProjectStore()
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 256)
        val events = CopyOnWriteArrayList<MederiEvent>()
        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test")
        val provider = Provider(
            "test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1",
            models = listOf(model), apiKeys = listOf(ProviderApiKey("key", "Test", "***", true)),
        )
        private val client = ScriptClient(provider, script)
        val projectManager = ProjectManagerImpl(projectStore, sessions, history, diffStore)
        val sessionManager = SessionManagerImpl(
            sessionStore = sessions,
            historyStore = history,
            projectManager = projectManager,
            providerManager = TestProviderManager(provider),
            eventBus = bus,
            diffStore = diffStore,
            llmClientFactory = { _, _ -> client },
            // 生产链路由 Mederi.kt 注入；测试直接在同一构造点注入单例服务。
            shadowRepoService = shadow,
        )

        init {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } }
        }

        suspend fun setupProject() {
            projectStore.save(ProjectStub.of(workDir))
        }

        suspend fun newSession() = sessionManager.create(
            agentConfig = AgentConfig(agentMode = AgentMode.AUTONOMOUS),
            projectId = PROJECT_ID,
            title = "Shadow wiring",
            env = emptyMap(),
        )

        suspend fun send(sessionId: String, messageId: String) {
            events.clear()
            sessionManager.sendMessage(sessionId, SendMessageRequest(
                agentConfig = AgentConfig(AgentMode.AUTONOMOUS, model, ReasoningLevel.NONE),
                parts = listOf(xyz.mederi.domain.model.MessagePart.Text("do the work")),
                messageId = messageId,
            ))
        }

        suspend fun completed(sessionId: String) = withTimeout(30_000) {
            while (events.none {
                it.type == EventType.MESSAGE_COMPLETED && it.sessionId == sessionId &&
                    it.payload["workCompletedAt"] != null
            }) delay(10)
        }

        suspend fun errored(sessionId: String) = withTimeout(30_000) {
            while (events.none { it.type == EventType.MESSAGE_ERROR && it.sessionId == sessionId }) delay(10)
        }

        fun revCount(): Int = git(gitDir, "rev-list", "--count", "HEAD").toInt()

        fun messages(): List<String> = git(gitDir, "log", "--pretty=%s").lines().filter { it.isNotBlank() }

        suspend fun close() {
            scope.cancel()
            client.close()
            root.deleteRecursively()
        }
    }

    /** 与 RF-02 集成测试同构的 ProviderManager 桩：只服务 fake LLM 驱动的 turn。 */
    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in shadow wiring test")
        override suspend fun list() = listOf(provider)
        override suspend fun listWithoutKeys() = listOf(provider)
        override suspend fun get(id: String) = provider
        override suspend fun require(id: String) = provider
        override suspend fun create(name: String, type: ProviderType, baseUrl: String, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, modelsDevKey: String?, type: ProviderType?) = unused()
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

    private object ProjectStub {
        fun of(workDir: File) = xyz.mederi.domain.model.Project(
            PROJECT_ID, "Shadow wiring", workDir.absolutePath, "now", "now"
        )
    }

    /** 确定性 fake LLM：第 n 次 executeStreaming 由脚本决定发工具调用、正文或抛异常。 */
    private class ScriptClient(
        provider: Provider,
        private val script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        val calls = AtomicInteger()
        override val clientName = "ShadowWiringTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ai.koog.agents.core.tools.ToolDescriptor>): Assistant =
            error("expected streaming")
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ai.koog.agents.core.tools.ToolDescriptor>): Flow<StreamFrame> =
            flow { script(prompt, calls.incrementAndGet()) }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ai.koog.agents.core.tools.ToolDescriptor>): LLMChoice = error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models() = emptyList<LLModel>()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    /** A1/A2：首个修改 turn 产出「基线 + 1」= 2 提交；第二个修改 turn = 3 提交。 */
    @Test
    fun a1a2TurnBoundaryCreatesBaselineAndOneCommitPerTurn() = runBlocking {
        val fixture = Fixture { _, call ->
            when (call) {
                1 -> writeFile("first.txt", "first")
                2 -> finish("first done")
                3 -> writeFile("second.txt", "second")
                4 -> finish("second done")
                else -> error("unexpected LLM call $call")
            }
        }
        try {
            fixture.setupProject()
            val session = fixture.newSession()
            File(fixture.workDir, "seed.txt").writeText("seed")

            fixture.send(session.id, "msg-a1")
            fixture.completed(session.id)
            val afterFirst = fixture.revCount()
            assertEquals(2, afterFirst, "基线 1 + 首个 turn 1 = 2 条提交")
            record("A1", afterFirst.toString())

            fixture.send(session.id, "msg-a2")
            fixture.completed(session.id)
            val afterSecond = fixture.revCount()
            assertEquals(3, afterSecond, "第二个 turn 再产出 1 条提交")
            record("A2", afterSecond.toString())
        } finally {
            fixture.close()
        }
    }

    /** A3：异常 turn 不提交；随后正常 turn 写两个文件，最新提交消息含 2 个文件（2 → 3）。 */
    @Test
    fun a3FailedTurnDoesNotCommitAndNextTurnCommitsTwoFiles() = runBlocking {
        val fixture = Fixture { _, call ->
            when (call) {
                1 -> writeFile("seed-turn.txt", "from first turn")
                2 -> finish("first done")
                3 -> error("injected LLM failure")
                4 -> {
                    writeFile("two-a.txt", "a")
                    writeFile("two-b.txt", "b")
                }
                5 -> finish("two files done")
                else -> error("unexpected LLM call $call")
            }
        }
        try {
            fixture.setupProject()
            val session = fixture.newSession()

            fixture.send(session.id, "msg-a3-1")
            fixture.completed(session.id)
            val beforeFailure = fixture.revCount()
            assertEquals(2, beforeFailure)

            fixture.send(session.id, "msg-a3-fail")
            fixture.errored(session.id)
            // 等失败 turn 的 job 收尾完成，再恢复会话进入下一次正常 turn。
            fixture.sessionManager.abortAndJoin(session.id)
            fixture.sessions.update(session.id, SessionStatus.IDLE)
            val afterFailure = fixture.revCount()
            assertEquals(beforeFailure, afterFailure, "异常 turn 不得产生影子提交")

            fixture.send(session.id, "msg-a3-2")
            fixture.completed(session.id)
            val afterSuccess = fixture.revCount()
            assertEquals(beforeFailure + 1, afterSuccess)
            val latest = fixture.messages().first()
            assertTrue(latest.contains("2 files"), "最新 turn 提交消息应含 2 个文件，实际: $latest")
            record("A3", "$beforeFailure-$afterSuccess")
        } finally {
            fixture.close()
        }
    }

    /** B1：研究员 / 助理会话即使注入服务，也不注册任何 shadow_* 工具。 */
    @Test
    fun b1ResearcherAndAssistantSessionsGetNoShadowTools() = runBlocking {
        val root = Files.createTempDirectory(
            File(repo, "temp/shadow-wiring-b1").apply { mkdirs() }.toPath(), "case-"
        ).toFile().canonicalFile
        try {
            val workDir = File(root, "work").apply { mkdirs() }
            val service = ShadowRepoService(File(root, "shadow-root"))
            fun shadowCount(role: SubagentRole?, assistant: Boolean): Int = ToolFactory.build(
                directories = listOf(workDir.absolutePath),
                sessionId = "b1",
                historyStore = InMemoryHistoryStore(),
                eventBus = MutableSharedFlow(extraBufferCapacity = 16),
                modelContextWindow = null,
                newContextWindowFlag = AtomicBoolean(false),
                projectId = PROJECT_ID,
                subagentRole = role,
                isAssistantSession = assistant,
                shadowRepoService = service,
            ).tools.count { it.descriptor.name.startsWith("shadow_") }

            val count = shadowCount(SubagentRole.RESEARCHER, false)
            assertEquals(0, count)
            assertEquals(0, shadowCount(null, true))
            record("B1", count.toString())
        } finally {
            root.deleteRecursively()
        }
    }

    /** B2：连续两个 turn 各改一个不同文件，影子仓恰好出现 2 条 [turn] 提交。 */
    @Test
    fun b2TwoTurnsProduceExactlyTwoTurnCommits() = runBlocking {
        val fixture = Fixture { _, call ->
            when (call) {
                1 -> writeFile("b2-one.txt", "one")
                2 -> finish("one done")
                3 -> writeFile("b2-two.txt", "two")
                4 -> finish("two done")
                else -> error("unexpected LLM call $call")
            }
        }
        try {
            fixture.setupProject()
            val session = fixture.newSession()

            fixture.send(session.id, "msg-b2-1")
            fixture.completed(session.id)
            fixture.send(session.id, "msg-b2-2")
            fixture.completed(session.id)

            val turnCommits = fixture.messages().count { it.startsWith("[turn]") }
            assertEquals(2, turnCommits, "两个 turn 应各留一条 [turn] 提交")
            record("B2", turnCommits.toString())
        } finally {
            fixture.close()
        }
    }
}
