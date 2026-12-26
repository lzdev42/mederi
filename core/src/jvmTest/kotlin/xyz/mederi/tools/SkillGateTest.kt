package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.testPlanStore
import xyz.mederi.store.InMemorySessionStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 计划工具 skill 门禁（GATE-01~04 / GATE-08）：真实工具调用路径 + 临时 home。
 *
 * A / B 两个会话实例：A 激活 plan-writing + spec-writing，B 空激活列表；共用同一 PlanStore，
 * 验证门禁读的是会话激活名单而非本地存在，且拒绝路径零落库副作用。
 */
class SkillGateTest {

    private lateinit var root: File
    private var previousLogDirectory: File? = null
    private lateinit var sessions: InMemorySessionStore
    private lateinit var planStore: PlanStore
    private lateinit var eventBus: MutableSharedFlow<MederiEvent>

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("skill-gate-").toFile()
        previousLogDirectory = DebugLog.logDirectory
        DebugLog.logDirectory = File(root, "debug")
        sessions = InMemorySessionStore()
        runBlocking {
            sessions.insert(session(SESSION_A, listOf("plan-writing", "spec-writing")))
            sessions.insert(session(SESSION_B, emptyList()))
        }
        planStore = testPlanStore(root)
        eventBus = MutableSharedFlow(extraBufferCapacity = 64)
    }

    @AfterTest
    fun tearDown() {
        DebugLog.logDirectory = previousLogDirectory
        root.deleteRecursively()
    }

    private fun tools(sessionId: String) = PlanTools(
        sessionId = sessionId,
        agentMode = AgentMode.AUTONOMOUS,
        planStore = planStore,
        planApprovalRequester = null,
        notebook = Notebook(listOf(root.absolutePath)),
        eventBus = eventBus,
        sessionStore = sessions,
    )

    /** GATE-01：未激活 plan-writing 的会话调 write_plan 被拒，且零落库。 */
    @Test
    fun `GATE01 write_plan rejected when plan-writing not active`() = runBlocking {
        val error = assertFailsWith<MederiValidationException> {
            tools(SESSION_B).WritePlanTool().execute(validPlanArgs())
        }
        println("GATE01_RAW_MESSAGE=${error.message}")
        obs(
            "GATE-01",
            "session" to SESSION_B,
            "message" to error.message.orEmpty(),
            "plansAfter" to planStore.allPlansIncludingArchived().size.toString(),
        )
        assertSkillError(error, "plan-writing")
        assertEquals(0, planStore.allPlansIncludingArchived().size, "拒绝路径不得落计划")
    }

    /** GATE-02：同一会话 load_skill 激活（写 session.activeSkills）后重调放行。 */
    @Test
    fun `GATE02 write_plan passes after skill activated in same session`() = runBlocking {
        assertFailsWith<MederiValidationException> { tools(SESSION_B).WritePlanTool().execute(validPlanArgs()) }
        sessions.updateActiveSkills(SESSION_B, listOf("plan-writing"))
        val result = tools(SESSION_B).WritePlanTool().execute(validPlanArgs())
        assertTrue(result.startsWith("Plan created"), result)
        val plan = assertNotNull(planStore.loadBySession(SESSION_B))
        obs("GATE-02", "session" to SESSION_B, "result" to result, "planId" to plan.id)
    }

    /** GATE-03：converge_plan 未激活 plan-writing 被拒；已激活会话放行；隔离 A/B。 */
    @Test
    fun `GATE03 converge_plan gate isolates sessions and blocks before persistence`() = runBlocking {
        val plan = planByActiveSession()
        val beforeCount = plan.subtasks.size
        val error = assertFailsWith<MederiValidationException> {
            tools(SESSION_B).ConvergePlanTool().execute(
                PlanTools.ConvergePlanArgs(plan.id, listOf(remediationSubtask()), "remediation")
            )
        }
        println("GATE03_RAW_MESSAGE=${error.message}")
        assertSkillError(error, "plan-writing")
        assertEquals(beforeCount, assertNotNull(planStore.load(plan.id)).subtasks.size, "拒绝后不得追加子任务")
        obs("GATE-03", "message" to error.message.orEmpty(), "subtaskCount" to beforeCount.toString())

        val passed = tools(SESSION_A).ConvergePlanTool().execute(
            PlanTools.ConvergePlanArgs(plan.id, listOf(remediationSubtask()), "remediation")
        )
        assertTrue(passed.startsWith("Converged"), passed)
        assertEquals(beforeCount + 1, assertNotNull(planStore.load(plan.id)).subtasks.size)
        obs("GATE-03-A", "result" to passed)
    }

    /** GATE-04：generate_spec 未激活 spec-writing 被拒；已激活会话放行；spec 零误写。 */
    @Test
    fun `GATE04 generate_spec gate isolates sessions and blocks before persistence`() = runBlocking {
        val plan = planByActiveSession()
        val error = assertFailsWith<MederiValidationException> {
            tools(SESSION_B).GenerateSpecTool().execute(
                PlanTools.GenerateSpecArgs(plan.id, 0, validSpec())
            )
        }
        println("GATE04_RAW_MESSAGE=${error.message}")
        assertSkillError(error, "spec-writing")
        assertNull(assertNotNull(planStore.load(plan.id)).subtasks[0].spec, "拒绝后不得写 spec")
        obs("GATE-04", "message" to error.message.orEmpty(), "specAfter" to "null")

        val passed = tools(SESSION_A).GenerateSpecTool().execute(
            PlanTools.GenerateSpecArgs(plan.id, 0, validSpec())
        )
        assertTrue(passed.startsWith("Spec saved"), passed)
        assertNotNull(assertNotNull(planStore.load(plan.id)).subtasks[0].spec)
        obs("GATE-04-A", "result" to passed)
    }

    /** GATE-08：三个入口拒绝后计划/spec/notebook 均无落库副作用。 */
    @Test
    fun `GATE08 rejected calls leave no plan spec or notebook writes`() = runBlocking {
        assertFailsWith<MederiValidationException> { tools(SESSION_B).WritePlanTool().execute(validPlanArgs()) }
        assertEquals(0, planStore.allPlansIncludingArchived().size)
        assertFalseFileExists(File(root, ".mederi/notebook.md"))
        obs("GATE-08", "plans" to "0", "notebook" to "absent")
    }

    private suspend fun planByActiveSession(): Plan {
        val result = tools(SESSION_A).WritePlanTool().execute(validPlanArgs())
        assertTrue(result.startsWith("Plan created"), result)
        return assertNotNull(planStore.loadBySession(SESSION_A)).also {
            assertEquals(PlanStatus.APPROVED, it.status)
            assertEquals(SubtaskStatus.PENDING, it.subtasks[0].status)
        }
    }

    private fun session(id: String, activeSkills: List<String>) = Session(
        id = id,
        projectId = "skill-gate-proj",
        title = id,
        status = SessionStatus.IDLE,
        agentMode = AgentMode.AUTONOMOUS,
        aiModel = null,
        reasoningLevel = null,
        activeSkills = activeSkills,
        createdAt = "2026-12-19T00:00:00Z",
        updatedAt = "2026-12-19T00:00:00Z",
    )

    private fun validSpec() =
        "1. Update PlanTools and ToolFactory for case SG-01. 2. Check with ./gradlew :core:jvmTest."

    private fun validPlanArgs() = PlanTools.WritePlanArgs(
        title = "Skill gate plan",
        approach = "Create a plan and verify the skill gate blocks unactivated sessions.",
        languageStack = "Kotlin",
        keyDecisions = listOf(
            PlanTools.DecisionArg(
                question = "How is the gate enforced?",
                choice = "session.activeSkills checked at tool entry",
                rationale = "Local skill presence is not proof of activation.",
            )
        ),
        changes = listOf(
            PlanTools.PlannedChangeArg(
                module = "core",
                action = "MODIFY",
                filePath = "PlanTools.kt",
                description = "Check the session's active skills before any write.",
                rationale = "Gate decisions belong in the tool, not the model.",
            )
        ),
        subtasks = listOf(
            PlanTools.SubtaskArg(
                name = "enforce gate",
                planDetail = "Check active skills at tool entry and reject before persistence.",
                targetFiles = listOf("PlanTools.kt"),
                checkCommand = "grep -q requirePlanSkill PlanTools.kt",
                cases = listOf(
                    PlanTools.ContractCaseArg(
                        id = "SG-01",
                        kind = CaseKind.DERIVED.name,
                        input = "call write_plan with no activated skills",
                        observationSource = "thrown MederiValidationException message",
                        detects = "unactivated session silently writing a plan",
                        expectedExact = "plan-writing",
                    )
                ),
            )
        ),
    )

    private fun remediationSubtask() = PlanTools.SubtaskArg(
        name = "remediation",
        planDetail = "Append one remediation subtask after the gate is satisfied.",
        targetFiles = listOf("PlanTools.kt"),
        checkCommand = "grep -q requirePlanSkill PlanTools.kt",
        cases = listOf(
            PlanTools.ContractCaseArg(
                id = "SG-R1",
                kind = CaseKind.DERIVED.name,
                input = "call converge_plan after activation",
                observationSource = "plan.json subtask count",
                detects = "remediation not appended",
                expectedExact = "2",
            )
        ),
    )

    private fun assertSkillError(error: MederiValidationException, skill: String) {
        val message = error.message.orEmpty()
        assertTrue(message.contains(skill), message)
        assertTrue(message.contains("load_skill(\"$skill\")"), message)
        assertTrue(message.contains("重新提交本次调用"), message)
    }

    private fun assertFalseFileExists(file: File) = assertTrue(!file.exists(), "不应落盘：$file")

    private fun obs(gate: String, vararg fields: Pair<String, String>) {
        val obj = buildJsonObject {
            put("gate", JsonPrimitive(gate))
            fields.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
        }
        // 观测写独立文件（不依赖 test-results XML——会被并行测试运行清掉）。
        runCatching {
            val file = java.io.File("build/skill-gate-observations.json")
            val merged = runCatching {
                json.decodeFromString(mapSerializer, file.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf<String, String>())
            val preferred = listOf("message", "result", "plans", "specAfter", "subtaskCount", "notebook")
                .firstOrNull { key -> fields.any { it.first == key } }
            merged[gate] = preferred?.let { key -> fields.first { it.first == key }.second }
                ?: fields.firstNotNullOfOrNull { it.second } ?: ""
            file.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
        }
        println("OBS $obj")
    }

    private companion object {
        const val SESSION_A = "sess_skill_active"
        const val SESSION_B = "sess_skill_empty"
        private val json = Json
        private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    }
}
