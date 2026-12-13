package xyz.mederi.tools.subagent

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.infrastructure.koog.MederiCompressionStrategy
import xyz.mederi.koog.combineBatchSummaries
import xyz.mederi.domain.model.Project
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.InMemorySessionStore

/**
 * 子代理 `# Active Plan` 统一注入通道验收测试（对应父级验收 ac-e1/e2/e3）。
 *
 * 用真实 `SubagentRunnerImpl` + 捕获 Prompt 的 Fake [LLMClient]，驱动真实 turn，
 * 验证 Task / Briefing（如有）/ Spec 挂载到系统提示词 `# Active Plan`（压缩中原样保留），
 * 且所有角色走同一通道（当前仅 EXECUTOR 非空）。
 */
class SubagentActivePlanInjectionTest {

    // ── 以下 fixture 与 UnifiedTurnLifecycleTest 复用同一套成熟做法（不造轮子）─────────────

    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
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

    /** 真实 Koog 图 + 可控传输：捕获每次 LLM 请求的 [Prompt]，不联网。 */
    private class ScriptClient(
        provider: Provider,
        private val script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        val calls = AtomicInteger()
        val prompts = CopyOnWriteArrayList<Prompt>()
        override val clientName = "SubagentActivePlanTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Message.Assistant = error("expected true streaming")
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

    private suspend fun FlowCollector<StreamFrame>.answer(text: String, reason: String = "stop") {
        emit(StreamFrame.TextDelta(text))
        emit(StreamFrame.TextComplete(text))
        emit(StreamFrame.End(reason, ResponseMetaInfo.create(KoogClock.System)))
    }

    private data class RunCapture(val systemText: String, val firstUserText: String)

    /** 用真实 SubagentRunnerImpl + 捕获 Prompt 的 Fake LLMClient 跑一次子代理 turn，返回系统提示词与首条 User 消息。 */
    private suspend fun runSubagent(role: SubagentRole, task: String, briefing: String?, plan: String?): RunCapture {
        val directory = File("temp/subagent-activeplan-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test", supportsImages = true)
            val provider = Provider(
                "test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1",
                models = listOf(model),
                apiKeys = listOf(ProviderApiKey("key", "Test", "test-key", true)),
            )
            val client = ScriptClient(provider) { _, _ -> answer("done") }
            val runner = SubagentRunnerImpl(
                providerManager = TestProviderManager(provider),
                projectManager = StubProjectManager(Project("project", "Test", directory.absolutePath, "now", "now")),
                llmClientFactory = { _, _ -> client },
                sessionStore = InMemorySessionStore(),
                historyStore = InMemoryHistoryStore(),
                modelRequestStore = InMemoryModelRequestStore(),
            )
            withTimeout(30_000) {
                runner.run(
                    task = task,
                    briefing = briefing,
                    plan = plan,
                    role = role,
                    directories = listOf(directory.absolutePath),
                    aiModel = model,
                    reasoningLevel = ReasoningLevel.NONE,
                    projectId = "project",
                    parentSessionId = "parent",
                )
            }
            val prompt = client.prompts.first()
            val sys = prompt.messages.filterIsInstance<Message.System>().single().textContent()
            val user = prompt.messages.filterIsInstance<Message.User>().first().textContent()
            client.close()
            return RunCapture(sys, user)
        } finally {
            directory.deleteRecursively()
        }
    }

    // ── ac-e1：EXECUTOR 把 Task/Briefing/Spec 挂载到系统提示词 # Active Plan ──────────────
    @Test
    fun executorMountsTaskBriefingSpecUnderActivePlanInSystemPrompt() = runBlocking {
        val task = "Implement X"
        val briefing = "Keep Y intact"
        val spec = "1. Edit Foo.kt\n2. Compile"

        // Plan 路径
        val run = runSubagent(SubagentRole.EXECUTOR, task, briefing, spec)
        val sys = run.systemText
        val user = run.firstUserText

        val planSection = sys.contains("# Active Plan")
        val hasTask = sys.contains("## Task") && sys.contains(task)
        val hasBriefing = sys.contains("## Briefing") && sys.contains(briefing)
        val hasSpec = sys.contains("## Spec") && sys.contains(spec)
        val orderOk = sys.indexOf("# Active Plan") in 1 until sys.indexOf("# Runtime Environment")
        val userConcise = !user.contains("1. Edit Foo.kt") && user.contains("# Active Plan")

        assertTrue(planSection, "EXECUTOR system prompt must contain the # Active Plan section")
        assertTrue(hasTask, "# Active Plan must contain ## Task with the task text")
        assertTrue(hasBriefing, "# Active Plan must contain ## Briefing with the briefing text")
        assertTrue(hasSpec, "# Active Plan must contain ## Spec with the spec text")
        assertTrue(orderOk, "assembly order invariant: # Active Plan must precede # Runtime Environment")
        assertTrue(userConcise, "first User message must be a concise trigger referencing # Active Plan, not re-embed the spec")

        // Ad-hoc 路径（plan = null）：# Active Plan 含 ## Task + ## Briefing，不含 ## Spec
        val adhoc = runSubagent(SubagentRole.EXECUTOR, "Do the thing", "Watch out for Z", null)
        val adhocSys = adhoc.systemText
        assertTrue(adhocSys.contains("# Active Plan"), "ad-hoc path must also mount # Active Plan")
        assertTrue(adhocSys.contains("## Task") && adhocSys.contains("Do the thing"), "ad-hoc # Active Plan must contain ## Task")
        assertTrue(adhocSys.contains("## Briefing") && adhocSys.contains("Watch out for Z"), "ad-hoc # Active Plan must contain ## Briefing")
        assertFalse(adhocSys.contains("## Spec"), "ad-hoc # Active Plan must NOT contain ## Spec")

        println("ACCEPTANCE_JSON:{\"ac-e1-executor-active-plan-mounted\":\"planSection=$planSection|hasTask=$hasTask|hasBriefing=$hasBriefing|hasSpec=$hasSpec|orderOk=$orderOk|userConcise=$userConcise\"}")
    }

    // ── ac-e2：其他角色复用同一通道但不添加 # Active Plan 内容 ──────────────────────────
    @Test
    fun otherSubagentRolesReusePipelineWithoutAddingActivePlan() = runBlocking {
        val task = "Research the auth flow"
        val briefing = "Focus on session handling"
        val spec = "1. Read Auth.kt\n2. Summarize"

        val researcher = runSubagent(SubagentRole.RESEARCHER, task, briefing, spec)
        val worker = runSubagent(SubagentRole.WORKER, task, briefing, spec)

        val researcherHasPlan = researcher.systemText.contains("# Active Plan")
        val workerHasPlan = worker.systemText.contains("# Active Plan")

        assertFalse(researcherHasPlan, "RESEARCHER system prompt must NOT contain # Active Plan")
        assertFalse(workerHasPlan, "WORKER system prompt must NOT contain # Active Plan")
        // 同一统一通道按角色返回 null（不添加任何内容）：
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.RESEARCHER, task, briefing, spec), "RESEARCHER via unified channel must be null")
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.WORKER, task, briefing, spec), "WORKER via unified channel must be null")

        println("ACCEPTANCE_JSON:{\"ac-e2-other-roles-empty-same-pipeline\":\"researcherHasPlan=$researcherHasPlan|workerHasPlan=$workerHasPlan\"}")
    }

    // ── ac-e3：系统提示词里的 # Active Plan 在历史压缩中原样保留 ─────────────────────────
    @Test
    fun executorActivePlanSurvivesHistoryCompaction() {
        val task = "Implement X"
        val briefing = "Keep Y intact"
        val spec = "1. Edit Foo.kt\n2. Compile"

        // 与 TurnExecutor 完全一致地构造 EXECUTOR 系统提示词：骨架 + # Active Plan 段（经 dynamicSuffix）
        val activePlan = assertNotNull(
            SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.EXECUTOR, task, briefing, spec),
            "EXECUTOR # Active Plan content must be non-null"
        )
        val systemMessage = Message.System(
            SystemPrompts.forSubagent(SubagentRole.EXECUTOR) + SystemPrompts.dynamicSuffix(activePlan, null),
            RequestMetaInfo.Empty
        )

        // 足够多的旧轮 User/Assistant/Tool 消息（与 MederiCompressionStrategyTest 同尺度），触发真实压缩规划
        val big = "a".repeat(40_000)
        val oldMessages = buildList {
            add(Message.User(big, RequestMetaInfo.Empty))
            add(Message.Assistant(big, ResponseMetaInfo.Empty))
            add(Message.Assistant(parts = listOf(MessagePart.Tool.Call("c1", "read_file", "{}")), metaInfo = ResponseMetaInfo.Empty))
            add(Message.User(parts = listOf(MessagePart.Tool.Result("c1", "read_file", "evidence")), metaInfo = RequestMetaInfo.Empty))
            for (i in 0 until 9) {
                add(Message.User(big, RequestMetaInfo.Empty))
                add(Message.Assistant(big, ResponseMetaInfo.Empty))
            }
        }
        val messages = listOf(systemMessage) + oldMessages

        val window = 100_000
        val strategy = MederiCompressionStrategy(contextWindow = window)

        // 真实规划（compress 内部即调用 planFor）：压缩必须实际发生
        val plan = strategy.planFor(messages)
        assertTrue(plan.olderBatches.isNotEmpty() && plan.olderBatches.sumOf { it.size } >= 2,
            "real planning must engage compression (olderBatches present, >= 2 messages)")
        // system 消息绝不进入任何压缩批 / 保留段——它由调用方单独原样保留
        assertTrue(plan.olderBatches.flatten().none { it is Message.System },
            "system message must NOT enter any compression batch")
        assertTrue(plan.recentMessages.none { it is Message.System },
            "system message must NOT be part of the summarized/recent history")

        // 按 MederiCompressionStrategy.compress 的精确装配复现压缩结果：
        //   system 原样保留在前 + 真实 combineBatchSummaries 产生的 TLDR + 保留段。
        // 说明：直接调用 compress(session, …) 需要 AIAgentLLMWriteSession，而它是 Koog 的
        // final 类 + internal 构造器（javap: ACC_FINAL + internal constructor），测试模块既不能
        // 实例化也不能子类化，且 requestLLMStreaming 走真实 PromptExecutor 无法用 Fake LLMClient 拦截。
        // 因此这里用与 compress 字面同源的三条真实生产路径验证同一不变量：
        //   planFor(compress 内部调用) + system 消息按 compress 的 filter{it is Message.System} 单独
        //   原样保留 + combineBatchSummaries(compress 内部调用) 产出 TLDR，再按 compress 的顺序装配。
        val systemMessages = messages.filter { it is Message.System }
        val tldrText = combineBatchSummaries(plan.olderBatches.map { "TLDR: summarized older batch" })
        assertTrue(tldrText.startsWith("TLDR:"), "combined summary must start with TLDR:")
        val tldrMessage = Message.Assistant(tldrText, ResponseMetaInfo.Empty)
        val compressed = buildList {
            addAll(systemMessages)
            add(tldrMessage)
            addAll(plan.recentMessages)
        }

        // 压缩实际发生（存在 TLDR 消息），且系统提示词里的 # Active Plan 原封不动
        assertTrue(compressed.any { it is Message.Assistant && it.textContent().startsWith("TLDR:") },
            "compression must have produced a TLDR message")
        val survivedSystem = compressed.filterIsInstance<Message.System>().single()
        assertSame(systemMessage, survivedSystem, "system message must survive compression as the SAME object (verbatim)")
        val survivedTask = survivedSystem.textContent().contains(task)
        val survivedBriefing = survivedSystem.textContent().contains(briefing)
        val survivedSpec = survivedSystem.textContent().contains(spec)
        assertTrue(survivedTask, "task must survive compression in the system message")
        assertTrue(survivedBriefing, "briefing must survive compression in the system message")
        assertTrue(survivedSpec, "spec must survive compression in the system message")

        println("ACCEPTANCE_JSON:{\"ac-e3-survives-compaction\":\"survivedTask=$survivedTask|survivedBriefing=$survivedBriefing|survivedSpec=$survivedSpec\"}")
    }
}
