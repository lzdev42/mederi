package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.testPlanStore
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * write_plan 入参容错化回归测试：DTO 全字段默认值化 → 解码永不因缺字段失败，
 * 缺字段到 validatePlan/更新路径一次性全部点名（fix ALL + retry once）。
 *
 * 新语义：cases / checkCommand / baselines 均为 DTO 字段；
 * 缺字段在 I/O 契约校验期逐字段点名，不再在解码期炸。
 */
class WritePlanArgsLeniencyTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val tmpDir = File.createTempFile("mederi-plan-leniency-test", "").apply {
        delete()
        mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)
    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
    private val planApprovalRequester = PlanApprovalRequester("sess_leniency", eventBus)

    private fun planTools() = PlanTools(
        sessionId = "sess_leniency",
        agentMode = AgentMode.AUTONOMOUS,
        planStore = planStore,
        planApprovalRequester = planApprovalRequester,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = eventBus
    )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    private val validChangeJson = """{"module":"core","action":"MODIFY","filePath":"a.kt","description":"d","rationale":"r"}"""

    private val validCaseJson = """{"id":"case1","kind":"DERIVED","input":"i","observationSource":"obs","expectedExact":"exp","detects":"det"}"""

    private val validSubtaskJson = """{"name":"s0","planDetail":"d","targetFiles":["f.kt"],"checkCommand":"./gradlew test","cases":[$validCaseJson]}"""

    private fun planJson(
        titleJson: String? = "\"t\"",
        changesJson: String = "[$validChangeJson]",
        subtasksJson: String = "[$validSubtaskJson]"
    ): String {
        val titlePart = titleJson?.let { "\"title\":$it," } ?: ""
        return """{$titlePart"summary":"s","approach":"a","languageStack":"Kotlin","keyDecisions":[{"question":"q","choice":"c","rationale":"r"}],"changes":$changesJson,"subtasks":$subtasksJson}"""
    }

    @Test
    fun `decodes without title and subtasks (partial update shape)`() {
        val args = json.decodeFromString<PlanTools.WritePlanArgs>("""{"planId":"plan_x","summary":"new summary"}""")
        assertEquals("plan_x", args.planId)
        assertEquals("new summary", args.summary)
        assertEquals("", args.title)
        assertTrue(args.subtasks.isEmpty())
        assertTrue(args.baselines.isEmpty())
    }

    @Test
    fun `decodes changes with repeated missing rationale (incident shape)`() {
        val args = json.decodeFromString<PlanTools.WritePlanArgs>(
            """{"title":"t","subtasks":[],"changes":[{"module":"core","action":"MODIFY","filePath":"a.kt","description":"d"},{"module":"core","action":"NEW","filePath":"b.kt","description":"d"}]}"""
        )
        assertEquals(2, args.changes.size)
        assertEquals("", args.changes[0].rationale)
        assertEquals("", args.changes[1].rationale)
    }

    @Test
    fun `execute reports all missing rationales in one validation error`() = runBlocking {
        val changesJson = """[
            {"module":"core","action":"MODIFY","filePath":"a.kt","description":"d"},
            {"module":"core","action":"MODIFY","filePath":"b.py","description":"d"},
            {"module":"core","action":"MODIFY","filePath":"c.rs","description":"d","rationale":"r"}
        ]"""
        val result = planTools().WritePlanTool().execute(
            json.decodeFromString<PlanTools.WritePlanArgs>(planJson(changesJson = changesJson))
        )
        assertTrue(result.startsWith("Error: Plan validation failed"), result)
        assertTrue(result.contains("fix ALL"), result)
        assertEquals(2, result.split("rationale is required").size - 1, result)
        assertTrue(result.contains("a.kt") && result.contains("b.py"), result)
        assertFalse(result.contains("failed to parse arguments"), result)
    }

    @Test
    fun `execute reports missing title and subtask name together`() = runBlocking {
        val subtaskNoName = """{"planDetail":"d","targetFiles":["f.kt"],"checkCommand":"./gradlew test","cases":[$validCaseJson]}"""
        val result = planTools().WritePlanTool().execute(
            json.decodeFromString<PlanTools.WritePlanArgs>(
                planJson(titleJson = null, subtasksJson = "[$subtaskNoName]")
            )
        )
        assertTrue(result.startsWith("Error: Plan validation failed"), result)
        assertTrue(result.contains("Title is required"), result)
        assertTrue(result.contains("name is required"), result)
    }

    @Test
    fun `valid plan still passes validation`() = runBlocking {
        val result = planTools().WritePlanTool().execute(
            json.decodeFromString<PlanTools.WritePlanArgs>(planJson())
        )
        assertFalse(result.contains("Plan validation failed"), result)
        assertFalse(result.contains("failed to parse arguments"), result)
    }

    @Test
    fun `contract case missing detects decodes and validation names it`() {
        val case = json.decodeFromString<PlanTools.ContractCaseArg>(
            """{"id":"c1","kind":"DERIVED","input":"i","observationSource":"obs","expectedExact":"exp"}"""
        )
        assertEquals("", case.detects)
        val err = PlanTools.validateContractCaseArg(case)
        assertNotNull(err)
        assertEquals(true, err.contains("field 'detects' is blank"))
    }

    @Test
    fun `execute reports banned literal in contract case and names it`() = runBlocking {
        val bannedCase = """{"id":"case1","kind":"DERIVED","input":"i","observationSource":"obs","expectedExact":"PASS","detects":"det"}"""
        val subtaskBannedCase = """{"name":"s0","planDetail":"d","targetFiles":["f.kt"],"checkCommand":"./gradlew test","cases":[$bannedCase]}"""
        val result = planTools().WritePlanTool().execute(
            json.decodeFromString<PlanTools.WritePlanArgs>(planJson(subtasksJson = "[$subtaskBannedCase]"))
        )
        assertTrue(result.contains("banned: PASS"), result)
        assertTrue(result.contains("Subtask 0 (s0)"), result)
    }

    @Test
    fun `execute reports duplicate case ids`() = runBlocking {
        val subtask = """{"name":"s0","planDetail":"d","targetFiles":["f.kt"],"checkCommand":"./gradlew test","cases":[$validCaseJson,$validCaseJson]}"""
        val result = planTools().WritePlanTool().execute(
            json.decodeFromString<PlanTools.WritePlanArgs>(planJson(subtasksJson = "[$subtask]"))
        )
        assertTrue(result.contains("Contract case ID 'case1' must be unique"), result)
    }
}
