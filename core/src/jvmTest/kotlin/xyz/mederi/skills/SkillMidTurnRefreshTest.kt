package xyz.mederi.skills

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.Mederi
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.config.MederiPaths
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.*
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.skills.domain.SkillInfo
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.tools.AgentTools
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Skill 中途装卸即时生效契约（方案 A，2027-01 用户拍板）：
 * load_skill / unload_skill 只写会话激活列表；每次向 LLM 发请求前重算 skills 段——
 * 同一 turn 内下一请求即携带装卸后的 skill 全文（不再等下一 turn / 子代理不再永不生效）。
 *
 * 观测点 = 脚本化 LLM 客户端捕获每次请求的 system 消息：Call 1 激活 skill（工具调用），
 * Call 2 的 system 必须已含该 skill 全文；Call 2 卸载，Call 3 的 system 必须已不含。
 * 未装卸的请求间 system 保持字节级一致（前缀缓存不变量）。
 */
class SkillMidTurnRefreshTest {

    private companion object {
        const val SESSION = "sess-skill-midturn"
        const val SKILL = "csv-analysis"
        const val PROJECT = "proj"
    }

    /** 逐请求记录 system 全文。 */
    private class PromptCaptureClient(provider: Provider) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        val calls = AtomicInteger()
        val systems = CopyOnWriteArrayList<String>()

        override val clientName = "SkillMidTurnRefreshTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Message.Assistant =
            error("expected true streaming")
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> = flow {
            val call = calls.incrementAndGet()
            systems.add(prompt.messages.filterIsInstance<Message.System>().joinToString("\n") { it.textContent() })
            when (call) {
                1 -> { // 要求激活 skill
                    emit(StreamFrame.ToolCallComplete("t1", "load_skill", buildJsonObject { put("name", SKILL) }.toString()))
                    emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
                }
                2 -> { // 要求卸载 skill
                    emit(StreamFrame.ToolCallComplete("t2", "unload_skill", buildJsonObject { put("name", SKILL) }.toString()))
                    emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
                }
                else -> { // 收尾
                    emit(StreamFrame.TextDelta("done"))
                    emit(StreamFrame.TextComplete("done"))
                    emit(StreamFrame.End("stop", ResponseMetaInfo.create(KoogClock.System)))
                }
            }
        }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): LLMChoice =
            error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models() = emptyList<LLModel>()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    private class StubProjectManager(private val project: Project) : ProjectManager {
        override suspend fun list(): List<Project> = listOf(project)
        override suspend fun get(id: String): Project? = if (id == project.id) project else null
        override suspend fun require(id: String): Project = project
        override suspend fun create(name: String, directory: String): Project = project
        override suspend fun delete(id: String): Unit = Unit
        override suspend fun rename(id: String, name: String): Project = project
        override suspend fun getOrCreateAssistantProject(): Project? = null
        override suspend fun rebindAssistantProject(newWorkingDirectory: String): Project? = null
    }

    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used")
        override suspend fun list() = listOf(provider)
        override suspend fun listWithoutKeys() = listOf(provider)
        override suspend fun get(id: String) = provider
        override suspend fun require(id: String) = provider
        override suspend fun create(
            name: String, type: ProviderType, baseUrl: String,
            reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?,
            responseSanitization: Boolean, modelsDevKey: String?
        ) = unused()
        override suspend fun update(
            id: String, name: String?, baseUrl: String?,
            reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?,
            modelsDevKey: String?, type: ProviderType?
        ) = unused()
        override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = unused()
        override suspend fun delete(id: String) = unused()
        override suspend fun listKeys(providerId: String) = provider.apiKeys
        override suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean) = unused()
        override suspend fun deleteKey(providerId: String, keyId: String) = unused()
        override suspend fun setDefaultKey(providerId: String, keyId: String) = unused()
        override suspend fun getDefaultKeyValue(providerId: String) = "test-key"
        override suspend fun getKeyValue(providerId: String, keyId: String) = "test-key"
        override suspend fun listModels(providerId: String) = unused()
        override suspend fun addModel(
            providerId: String, providerModelId: String, name: String, supportsReasoning: Boolean,
            reasoningLevel: xyz.mederi.provider.domain.model.ReasoningLevel, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean,
            reasoningLevels: List<xyz.mederi.provider.domain.model.ReasoningLevel>, isEnabled: Boolean,
            inputPricePerMillion: Double?, outputPricePerMillion: Double?
        ) = unused()
        override suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean) = unused()
        override suspend fun applyRemoteMetadata(
            providerId: String, modelId: String,
            endpoint: xyz.mederi.provider.domain.model.RemoteModelInfo?,
            catalog: xyz.mederi.metadata.ModelMetadata?
        ) = unused()
        override suspend fun updateUserModel(
            providerId: String, modelId: String, name: String?, supportsReasoning: Boolean?,
            reasoningLevel: xyz.mederi.provider.domain.model.ReasoningLevel?, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean?,
            reasoningLevels: List<xyz.mederi.provider.domain.model.ReasoningLevel>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?
        ) = unused()
        override suspend fun deleteModel(providerId: String, modelId: String) = unused()
        override suspend fun getModel(modelId: String) = unused()
        override suspend fun listAllModels() = unused()
        override suspend fun fetchRemoteModels(providerId: String) = unused()
    }

    private class Fixture private constructor(
        val root: File,
        previousHome: String?,
        previousLogDirectory: File?,
    ) {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(root, "data.db").absolutePath}").also {
            MederiDataDatabase.Schema.create(it)
            Mederi.migrateDataDb(it)
        }
        val sessions = InMemorySessionStore()
        val history = InMemoryHistoryStore()
        val settings = InMemorySettingsStore()
        val skillsRoot = File(root, MederiPaths.SKILLS_DIR_NAME).apply { mkdirs() }
        val skills = SkillManagerImpl(settings, skillsRoot.absolutePath, downloader = { error("不应下载") })
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 256)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val events = CopyOnWriteArrayList<MederiEvent>()

        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test", supportsImages = true)
        val provider = Provider(
            "test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1",
            models = listOf(model), apiKeys = listOf(ProviderApiKey("key", "Test", "***", true)),
        )
        val client = PromptCaptureClient(provider)

        val executor = TurnExecutor(
            sessions, history, bus, TestProviderManager(provider),
            StubProjectManager(Project(PROJECT, "Test", File(root, "project").apply { mkdirs() }.absolutePath, "now", "now")),
            skills = skills,
            scope = scope,
            llmClientFactory = { _, _ -> client },
            modelRequestStore = InMemoryModelRequestStore(),
            projectsDir = File(root, "projects"),
        )
        val tools = AgentTools(
            sessionId = SESSION, historyStore = history, sessionStore = sessions, eventBus = bus,
            modelContextWindow = null, newContextWindowFlag = AtomicBoolean(false), skills = skills,
        )

        private var savedHome: String? = previousHome
        private var savedLogDirectory: File? = previousLogDirectory

        init {
            val skillDir = File(skillsRoot, SKILL).apply { mkdirs() }
            File(skillDir, "SKILL.md").writeText(
                "---\nname: $SKILL\ndescription: Parse CSV files\n---\n\n# $SKILL\n\nUnique workflow body MARKER_CSV_WORKFLOW.\n",
                Charsets.UTF_8,
            )
            scope.launch { bus.collect { events.add(it) } }
        }

        suspend fun initialize() {
            val now = java.time.Instant.now().toString()
            sessions.insert(Session(
                id = SESSION, projectId = PROJECT, title = "Test", status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS, aiModel = model,
                reasoningLevel = xyz.mederi.provider.domain.model.ReasoningLevel.NONE,
                env = emptyMap(), createdAt = now, updatedAt = now,
            ))
        }

        suspend fun turn(): xyz.mederi.domain.model.Message? {
            val before = events.count { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }
            executor.sendMessage(
                SESSION,
                SendMessageRequest(
                    AgentConfig(AgentMode.AUTONOMOUS, model, xyz.mederi.provider.domain.model.ReasoningLevel.NONE),
                    listOf(MessagePart.Text("run skill mid-turn refresh")),
                    messageId = "msg-${UUID.randomUUID()}",
                ),
            )
            withTimeout(30_000) {
                while (events.count {
                    it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null
                } <= before) delay(10)
            }
            return history.load(SESSION).lastOrNull { it.role == MessageRole.ASSISTANT }
        }

        fun close() {
            scope.cancel()
            runBlocking { scope.coroutineContext[kotlinx.coroutines.Job]?.join() }
            client.close()
            driver.close()
            if (savedHome == null) System.clearProperty("user.home") else System.setProperty("user.home", savedHome!!)
            DebugLog.logDirectory = savedLogDirectory
            root.deleteRecursively()
        }

        companion object {
            fun create(): Fixture {
                val root = Files.createTempDirectory("skill-mid-turn").toFile()
                val previousHome = System.getProperty("user.home")
                val previousLogDirectory = DebugLog.logDirectory
                System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
                return try {
                    Fixture(root, previousHome, previousLogDirectory)
                } catch (t: Throwable) {
                    if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
                    DebugLog.logDirectory = previousLogDirectory
                    root.deleteRecursively()
                    throw t
                }
            }
        }
    }

    private var fixture: Fixture? = null

    @BeforeTest
    fun setUp() {
        fixture = Fixture.create()
        runBlocking { fixture?.initialize() }
    }

    @AfterTest
    fun tearDown() {
        fixture?.close()
        fixture = null
    }

    @Test
    fun midTurnLoadAndUnload_takeEffectOnNextRequest() = runBlocking {
        val f = fixture!!
        val assistant = f.turn()
        assertTrue(assistant != null, "turn 必须完成并落库")

        val systems = f.client.systems
        assertTrue(systems.size >= 3, "至少 3 次 LLM 请求（激活/卸载/收尾），实际 ${systems.size}")

        // Call 1：目录存在、全文不存在
        assertTrue("MARKER_CSV_WORKFLOW" !in systems[0], "激活前不得有 skill 全文")
        assertTrue("Unique workflow body" !in systems[0])

        // Call 2：load_skill 之后——同一 turn 内下一请求必须已含全文（方案 A 核心断言）
        assertTrue("MARKER_CSV_WORKFLOW" in systems[1], "load_skill 后下一请求必须携带 skill 全文（即时生效）")
        assertTrue("# Active Skill Workflows" in systems[1])

        // Call 3：unload_skill 之后——下一请求必须已不含全文
        assertTrue("MARKER_CSV_WORKFLOW" !in systems[2], "unload_skill 后下一请求必须移除 skill 全文")

        // 前缀缓存不变量：装卸之间的稳定请求，system 非动态部分字节级一致（首段骨架相同）
        if (systems.size >= 4) {
            val head1 = systems[2].substringBefore("# Active Skill Workflows").substringBefore("# Available Skills")
            val head2 = systems[3].substringBefore("# Active Skill Workflows").substringBefore("# Available Skills")
            assertEquals(head1, head2, "未装卸时 system 前缀必须字节级一致（缓存不变量）")
        }

        // 落库诊断快照：最终消息记录最新（已卸载→空）名单
        assertEquals(emptyList<String>(), assistant!!.activeSkills, "中途装卸后落库快照应为最终态（空列表）")
    }
}
