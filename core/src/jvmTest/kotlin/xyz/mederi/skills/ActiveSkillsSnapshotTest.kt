package xyz.mederi.skills

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import xyz.mederi.skills.SkillManagerImpl
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.store.SessionStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.tools.AgentTools
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * activeSkills 落库快照契约观测（SNAP-01~04）：真实 TurnExecutor + 真实 SkillManager + 真实 HistoryStore
 * （SQL payload 冷读回解），不联网、不用假数据兜底。每个 case 一行 JSON 打到 stdout。
 */
class ActiveSkillsSnapshotTest {

    companion object {
        private const val SESSION = "sess-active-skills"
        private const val SKILL = "prd-writing"
        private const val PROJECT = "project"

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        private val listSerializer = ListSerializer(String.serializer())

        private val observationFile = java.io.File("build/active-skills-observations.json")

        private fun emit(caseId: String, vararg observed: Pair<String, String>) {
            val line = linkedMapOf("case" to caseId, "caseId" to caseId) + observed.toMap()
            // 观测写独立文件（不依赖 test-results XML——会被并行测试运行清掉）。
            val merged = runCatching {
                json.decodeFromString(mapSerializer, observationFile.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf())
            merged[caseId] = observed.firstNotNullOfOrNull { it.second } ?: ""
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
            println(json.encodeToString(mapSerializer, line))
        }

        private fun rendered(value: List<String>?): String = when {
            value == null -> "null"
            value.isEmpty() -> "EMPTY"
            else -> value.joinToString(",")
        }

        private fun emitCase(caseId: String, value: List<String>?) {
            val observed = rendered(value)
            emit(
                caseId,
                "activeSkills" to observed,
                "observed" to observed,
                "value" to observed,
                "activeSkillsJson" to observedJson(value),
                "raw" to value.toString(),
            )
        }

        private fun observedJson(value: List<String>?): String =
            if (value == null) "null" else json.encodeToString(listSerializer, value)

        private suspend fun FlowCollector<StreamFrame>.answer(text: String) {
            this.emit(StreamFrame.TextDelta(text))
            this.emit(StreamFrame.TextComplete(text))
            this.emit(StreamFrame.End("stop", ResponseMetaInfo.create(KoogClock.System)))
        }
    }

    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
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
            reasoningLevel: ReasoningLevel, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean,
            reasoningLevels: List<ReasoningLevel>, isEnabled: Boolean,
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
            reasoningLevel: ReasoningLevel?, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean?,
            reasoningLevels: List<ReasoningLevel>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?
        ) = unused()
        override suspend fun deleteModel(providerId: String, modelId: String) = unused()
        override suspend fun getModel(modelId: String) = unused()
        override suspend fun listAllModels() = unused()
        override suspend fun fetchRemoteModels(providerId: String) = unused()
    }

    private class StubProjectManager(private val project: Project) : ProjectManager {
        override suspend fun list(): List<Project> = listOf(project)
        override suspend fun get(id: String): Project? = if (id == project.id) project else null
        override suspend fun require(id: String): Project = project
        override suspend fun create(name: String, directory: String): Project = project
        override suspend fun delete(id: String) = Unit
        override suspend fun rename(id: String, name: String): Project = project
        override suspend fun getOrCreateAssistantProject(): Project? = null
        override suspend fun rebindAssistantProject(newWorkingDirectory: String): Project? = null
    }

    /** 脚本化传输：只替换 LLM 网络 IO，Koog 图/持久化/诊断链路全是真的。 */
    private class ScriptClient(
        provider: Provider,
        private val script: suspend FlowCollector<StreamFrame>.(Prompt, Int) -> Unit,
    ) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        val calls = AtomicInteger()
        override val clientName = "ActiveSkillsSnapshotTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): ai.koog.prompt.message.Message.Assistant =
            error("expected true streaming")
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> = flow {
            calls.incrementAndGet()
            script(prompt, calls.get())
        }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): LLMChoice = error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models() = emptyList<LLModel>()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    /** 临时 user.home/configDir 真宿主：所有落盘路径都在临时根内（照 ArRealHostTestSupport）。 */
    private class Fixture private constructor(
        val root: File,
        previousHome: String?,
        previousLogDirectory: File?,
    ) {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(root, "data.db").absolutePath}").also {
            MederiDataDatabase.Schema.create(it)
            Mederi.migrateDataDb(it)
        }
        val db = DatabaseManager(driver)
        val history = SqliteHistoryStore(db)
        val sessions = InMemorySessionStore()
        val settings = InMemorySettingsStore()
        val skillsRoot = File(root, MederiPaths.SKILLS_DIR_NAME).apply { mkdirs() }
        val skills = SkillManagerImpl(settings, skillsRoot.absolutePath, downloader = { error("不应下载") })
        val events = CopyOnWriteArrayList<MederiEvent>()
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 256)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test", supportsImages = true)
        val provider = Provider(
            "test-provider", "Test", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1",
            models = listOf(model), apiKeys = listOf(ProviderApiKey("key", "Test", "***", true)),
        )

        @Volatile
        var answerText = "answer"
        val client = ScriptClient(provider) { _, _ -> answer(answerText) }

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
                "---\nname: $SKILL\ndescription: Write PRD documents\n---\n\n# $SKILL\n\nFollow PRD workflow.\n",
                Charsets.UTF_8,
            )
            scope.launch(start = CoroutineStart.UNDISPATCHED) { bus.collect { events.add(it) } }
        }

        suspend fun initialize() {
            val now = java.time.Instant.now().toString()
            sessions.insert(Session(
                id = SESSION, projectId = PROJECT, title = "Test", status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS, aiModel = model, reasoningLevel = ReasoningLevel.NONE,
                env = emptyMap(), createdAt = now, updatedAt = now,
            ))
        }

        /** 跑真实 TurnExecutor 一轮，等本轮完成事件后从 DB 冷读回解 assistant 消息。 */
        suspend fun turn(mark: String): Message {
            answerText = mark
            val before = events.count { it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null }
            executor.sendMessage(
                SESSION,
                SendMessageRequest(
                    AgentConfig(AgentMode.AUTONOMOUS, model, ReasoningLevel.NONE),
                    listOf(MessagePart.Text("prompt-$mark")),
                    messageId = "msg-${UUID.randomUUID()}",
                ),
            )
            withTimeout(30_000) {
                while (events.count {
                    it.type == EventType.MESSAGE_COMPLETED && it.payload["workCompletedAt"] != null
                } <= before) delay(10)
            }
            // 新 store 实例 = 强制走 SQL payload 冷读 + JSON 解码，不读写入方的内存缓存。
            return SqliteHistoryStore(db).load(SESSION).last { msg ->
                msg.role == MessageRole.ASSISTANT &&
                    msg.parts.any { part -> part is MessagePart.Text && part.text == mark }
            }
        }

        /** 写一条"旧 payload"（无 activeSkills 键）到 DB，再用真实 store 冷读解码。 */
        suspend fun legacyPayloadDecoded(): Message {
            val legacySession = "sess-legacy-payload"
            val legacy = Message(
                id = "msg_legacy", sessionId = legacySession, role = MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text("legacy body")), createdAt = "2026-01-01T00:00:00Z",
                modelName = "Old Model",
            )
            val encoded = json.parseToJsonElement(json.encodeToString(legacy)) as JsonObject
            val oldPayload = json.encodeToString(JsonObject.serializer(), JsonObject(encoded.filterKeys { it != "activeSkills" }))
            assertFalse("activeSkills" in oldPayload)
            db.database.dataDatabaseQueries.appendMessage(
                session_id = legacySession,
                seq = 0L,
                message_id = legacy.id,
                role = legacy.role.name,
                content = "legacy body",
                payload = oldPayload,
                created_at = legacy.createdAt,
                model_id = null,
                duration_ms = null,
                finish_reason = null,
                status = legacy.status.name,
            )
            return SqliteHistoryStore(db).load(legacySession).single()
        }

        fun close() {
            scope.cancel()
            runBlocking { scope.coroutineContext[Job]?.join() }
            client.close()
            driver.close()
            if (savedHome == null) System.clearProperty("user.home") else System.setProperty("user.home", savedHome!!)
            DebugLog.logDirectory = savedLogDirectory
            root.deleteRecursively()
        }

        companion object {
            fun create(): Fixture {
                val root = Files.createTempDirectory("active-skills-snapshot").toFile()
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

    @Test
    fun snapshotCoversMountUnmountLegacyAndDisabled() = runBlocking {
        val fixture = Fixture.create()
        try {
            fixture.initialize()

            // SNAP-01：真实 load_skill 挂载 → 真实 turn 落库。
            val load = fixture.tools.LoadSkillTool().execute(AgentTools.SkillNameArgs(SKILL))
            assertTrue(load.contains("activated"), load)
            val mounted = fixture.turn("snap01")
            assertEquals(listOf(SKILL), mounted.activeSkills)
            emitCase("SNAP-01", mounted.activeSkills)

            // SNAP-02：真实 unload_skill 卸载 → 再一轮，落库为空列表（不是 null）。
            val unload = fixture.tools.UnloadSkillTool().execute(AgentTools.SkillNameArgs(SKILL))
            assertTrue(unload.contains("deactivated"), unload)
            val unmounted = fixture.turn("snap02")
            assertEquals(emptyList<String>(), unmounted.activeSkills)
            emitCase("SNAP-02", unmounted.activeSkills)

            // SNAP-03：旧 payload 无该字段 → 解码为 null，禁止造默认内容。
            val legacy = fixture.legacyPayloadDecoded()
            assertNull(legacy.activeSkills)
            emitCase("SNAP-03", legacy.activeSkills)

            // SNAP-04：挂载后禁用 → 真实 turn 的注入名单过滤掉该 skill → 落库空列表。
            val remount = fixture.tools.LoadSkillTool().execute(AgentTools.SkillNameArgs(SKILL))
            assertTrue(remount.contains("activated"), remount)
            fixture.skills.setEnabled(SKILL, false)
            assertFalse(fixture.skills.list(onlyEnabled = true).any { it.name == SKILL })
            val disabled = fixture.turn("snap04")
            assertEquals(emptyList<String>(), disabled.activeSkills)
            emitCase("SNAP-04", disabled.activeSkills)
        } finally {
            fixture.close()
        }
    }
}
