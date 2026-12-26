package xyz.mederi.shadow

import ai.koog.agents.core.tools.ToolRegistry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.tools.ShadowTools
import xyz.mederi.tools.ToolFactory
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ST3：shadow_* 工具的角色门禁与提交查询契约观测（kotlinx.serialization 落档，禁手拼 JSON）。 */
class ShadowToolsTest {

    companion object {
        private const val PROJECT_ID = "shadow-tools-project"
        private val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        private val observationFile = File(repo, "core/build/shadow-tools-test.json")
        private val observations = linkedMapOf<String, String>()
        private val trioObservationFile = File(repo, "core/build/shadow-trio-test.json")
        private val trioObservations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
        private val serializer = MapSerializer(String.serializer(), String.serializer())

        @Synchronized
        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(json.encodeToString(serializer, observations.toMap()), Charsets.UTF_8)
        }

        /** B1/B2 与子任务 0（A1-A5）共用 shadow-trio-test.json：写前读合并，只 put 自己的键。 */
        @Synchronized
        private fun recordTrio(caseId: String, observed: String) {
            if (trioObservationFile.exists()) {
                runCatching {
                    json.decodeFromString(serializer, trioObservationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { trioObservations.putAll(it) }
            }
            trioObservations[caseId] = observed
            val text = json.encodeToString(serializer, trioObservations.toMap())
            trioObservationFile.apply { parentFile?.mkdirs() }.writeText(text, Charsets.UTF_8)
            println("SHADOW_TRIO_JSON=$text")
        }

        private fun ToolRegistry.shadowToolCount(): Int =
            tools.count { it.descriptor.name.startsWith("shadow_") }
    }

    private val parent = File(repo, "temp/shadow-tools/fixtures").apply { mkdirs() }
    private val workDir = Files.createTempDirectory(parent.toPath(), "case-").toFile().canonicalFile
    private val service = ShadowRepoService(File(workDir, "shadow-root"))

    private fun registry(
        subagentRole: SubagentRole? = null,
        isAssistantSession: Boolean = false,
        withService: Boolean = true,
    ): ToolRegistry =
        ToolFactory.build(
            directories = listOf(workDir.absolutePath),
            sessionId = "shadow-tools-contract",
            historyStore = InMemoryHistoryStore(),
            eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16),
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            projectId = PROJECT_ID,
            subagentRole = subagentRole,
            isAssistantSession = isAssistantSession,
            shadowRepoService = if (withService) service else null,
        )

    @Test
    fun mainAgentGetsAllSixShadowTools() {
        val mainRegistry = registry()
        val count = mainRegistry.shadowToolCount()
        record("main_agent_shadow_tool_count", count.toString())
        assertEquals(6, count, "main agent must see all six shadow_* tools")
        assertEquals(
            setOf("shadow_status", "shadow_log", "shadow_show", "shadow_diff", "shadow_restore", "shadow_reset"),
            mainRegistry.tools.map { it.descriptor.name }.filter { it.startsWith("shadow_") }.toSet(),
        )
        assertEquals(6, registry(SubagentRole.EXECUTOR).shadowToolCount(), "EXECUTOR must have shadow tools")
    }

    @Test
    fun researcherGetsNoShadowTools() {
        val count = registry(SubagentRole.RESEARCHER).shadowToolCount()
        record("researcher_shadow_tool_count", count.toString())
        assertEquals(0, count, "RESEARCHER is a read-only research face with no shadow tooling")
        assertEquals(0, registry(isAssistantSession = true).shadowToolCount(), "assistant chat face must have no shadow tools")
        assertEquals(0, registry(withService = false).shadowToolCount(), "no service means no shadow tools")
    }

    /** B1：canShadow 满足时注册 shadow_reset；研究员 / 助理 / 无服务路径均不含。 */
    @Test
    fun resetToolIsRegisteredForMainAndExecutorOnly() {
        val mainNames = registry().tools.map { it.descriptor.name }
        assertTrue("shadow_reset" in mainNames, "main agent must see shadow_reset: $mainNames")
        assertTrue("shadow_reset" in registry(SubagentRole.EXECUTOR).tools.map { it.descriptor.name },
            "EXECUTOR must see shadow_reset")
        assertTrue("shadow_reset" !in registry(SubagentRole.RESEARCHER).tools.map { it.descriptor.name },
            "RESEARCHER must not see shadow_reset")
        assertTrue("shadow_reset" !in registry(isAssistantSession = true).tools.map { it.descriptor.name },
            "assistant chat face must not see shadow_reset")
        assertTrue("shadow_reset" !in registry(withService = false).tools.map { it.descriptor.name },
            "no service means no shadow_reset")
        recordTrio("B1", "reset-registered")
    }

    /** B2：未建仓返回诚实提示；已建仓删除后仓目录确实消失。 */
    @Test
    fun resetToolReportsHonestNotInitializedThenDeletesInitializedRepo() = runBlocking {
        try {
            val tools = ShadowTools(service, PROJECT_ID, listOf(workDir.absolutePath))
            val missing = tools.ResetTool().execute(ShadowTools.ResetArgs())
            assertTrue(missing.contains("no shadow repo initialized"), missing)

            val gitDir = service.ensureRepo(PROJECT_ID, workDir.absolutePath)
            val container = gitDir.parentFile
            assertTrue(container.exists())
            val deleted = tools.ResetTool().execute(ShadowTools.ResetArgs())
            assertTrue(deleted.contains("deleted"), deleted)
            assertTrue(deleted.contains(workDir.absolutePath), deleted)
            assertTrue(!container.exists(), "shadow repo container survived reset")
            recordTrio("B2", "honest-not-initialized")
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun shadowLogListsBaselineCommit() = runBlocking {
        try {
            File(workDir, "a.txt").writeText("alpha\n", Charsets.UTF_8)
            service.ensureRepo(PROJECT_ID, workDir.absolutePath)
            File(workDir, "a.txt").writeText("beta\n", Charsets.UTF_8)
            service.commitTurn("session-1", "assistant", workDir.absolutePath)

            val tools = ShadowTools(service, PROJECT_ID, listOf(workDir.absolutePath))
            val log = tools.LogTool().execute(ShadowTools.LogArgs())
            val hit = if (log.contains("[baseline]")) "1" else "0"
            record("log_lists_commit", hit)
            assertEquals("1", hit, "shadow_log must list the baseline commit, actual output: $log")
            assertTrue(log.contains("a.txt"), "shadow_log must list changed files: $log")

            val missing = tools.RestoreTool().execute(ShadowTools.RestoreArgs("0".repeat(40), listOf("a.txt")))
            assertTrue(missing.startsWith("Error:"), "a failed restore must report the raw failure, not success: $missing")
        } finally {
            workDir.deleteRecursively()
        }
    }
}
