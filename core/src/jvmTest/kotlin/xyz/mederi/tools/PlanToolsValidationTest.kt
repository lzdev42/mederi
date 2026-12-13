package xyz.mederi.tools

import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.validationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I/O 契约校验 helper 直测（PlanTools companion internal，无需构造 PlanTools 实例）：
 * - 期望形态互斥（Exact / Range / Criteria 只能一种）
 * - banned Exact 字面量 / kind 与 manual / Criteria 配套 / BASELINE 基线引用
 * - 每子任务 cases ≥1、checkCommand 必填、ASCII checkCommand、MANUAL 退役拒绝
 *
 * 旧规则 1/3/4（stdout 字面量/降级检测/并行模块重叠）随双体系一并删除。
 */
class PlanToolsValidationTest {

    private fun arg(
        id: String = "C1",
        kind: String = "DERIVED",
        exact: String? = "42",
        min: String? = null,
        max: String? = null,
        criteria: String? = null,
        baselineId: String? = null,
        manual: Boolean = false
    ) = PlanTools.ContractCaseArg(
        id = id, kind = kind, input = "submit id=m-001", observationSource = "collector stdout JSON",
        detects = "duplicate insertion", expectedExact = exact, expectedMin = min, expectedMax = max,
        expectedCriteria = criteria, baselineId = baselineId, manual = manual
    )

    private fun subtask(
        cases: List<PlanTools.ContractCaseArg> = listOf(arg()),
        checkCommand: String = "collector.sh"
    ) = PlanTools.SubtaskArg(name = "st", cases = cases, checkCommand = checkCommand)

    @Test
    fun `expected shapes are mutually exclusive`() {
        val err = PlanTools.validateContractCaseArg(arg(exact = "42", min = "1"))
        assertNotNull(err)
        assertTrue(err.contains("mutually exclusive"), err)
        assertTrue(err.contains("expectedExact") && err.contains("expectedMin"), err)
    }

    @Test
    fun `a single expected shape passes`() {
        assertNull(PlanTools.validateContractCaseArg(arg(exact = "42")))
        assertNull(PlanTools.validateContractCaseArg(arg(exact = null, min = "1", max = "3")))
    }

    @Test
    fun `cases must be present for every subtask`() {
        val errors = PlanTools.validateSubtaskCases(0, subtask(cases = emptyList()))
        assertTrue(errors.any { it.contains("cases is empty") }, errors.toString())
    }

    @Test
    fun `manual cases are rejected with retired message`() {
        val manual = arg(kind = "MANUAL", exact = null, criteria = "layout stable", manual = true)
        val errors = PlanTools.validateSubtaskCases(0, subtask(cases = listOf(manual)))
        assertTrue(errors.any { it.contains("MANUAL cases are retired") && it.contains("human acceptance lives in kanban review") },
            errors.toString())
    }

    @Test
    fun `mixed manual cases are rejected with retired message`() {
        val manual = arg(id = "M1", kind = "MANUAL", exact = null, criteria = "layout stable", manual = true)
        val errors = PlanTools.validateSubtaskCases(0, subtask(cases = listOf(arg(), manual)))
        assertTrue(errors.any { it.contains("MANUAL cases are retired") }, errors.toString())
    }

    @Test
    fun `checkCommand is required and CJK prose is rejected`() {
        val missing = PlanTools.validateSubtaskCases(0, subtask(checkCommand = ""))
        assertTrue(missing.any { it.contains("checkCommand is required") }, missing.toString())
        val prose = PlanTools.validateSubtaskCases(0, subtask(checkCommand = "跑 pytest 全部通过"))
        assertTrue(prose.any { it.contains("ASCII") }, prose.toString())
        assertTrue(PlanTools.validateSubtaskCases(0, subtask(checkCommand = "python3 collector.py")).isEmpty())
    }

    @Test
    fun `baseline case requires an existing baseline id`() {
        val missing = PlanTools.validateContractCaseArg(arg(kind = "BASELINE", baselineId = null))
        assertNotNull(missing, missing)
        assertTrue(missing.contains("baselineId"))
        val unknown = PlanTools.validateContractCaseArg(
            arg(kind = "BASELINE", exact = null, min = "1", max = "3", baselineId = "b9"), setOf("b1")
        )
        assertNotNull(unknown)
        assertTrue(unknown.contains("not found"), unknown)
        val noBaselines = PlanTools.validateContractCaseArg(
            arg(kind = "BASELINE", exact = null, min = "1", max = "3", baselineId = "b9")
        )
        assertNotNull(noBaselines)
        assertTrue(noBaselines.contains("not found"), noBaselines)
        assertNull(PlanTools.validateContractCaseArg(
            arg(kind = "BASELINE", exact = null, min = "1", max = "3", baselineId = "b1"), setOf("b1")
        ))
    }

    @Test
    fun `non numeric range bounds are named`() {
        val err = PlanTools.validateContractCaseArg(arg(exact = null, min = "abc"))
        assertNotNull(err)
        assertTrue(err.contains("expectedMin") && err.contains("Double"), err)
    }

    @Test
    fun `baselines must have unique ids and required fields`() {
        val errors = PlanTools.validateBaselines(listOf(
            PlanTools.BaselineRecordArg("b1", "flow", "42", "2026-01-01T00:00:00Z"),
            PlanTools.BaselineRecordArg("b1", "", "", "")
        ))
        assertTrue(errors.any { it.contains("unique") }, errors.toString())
        assertTrue(errors.any { it.contains("flow is required") }, errors.toString())
    }

    @Test
    fun `domain contract case validation pins banned literals and kind rules`() {
        val banned = ContractCase("C1", CaseKind.DERIVED, "in", "obs", Expected.Exact("PASS"), detects = "d")
        assertEquals(
            "contract case 'C1': expected='PASS' is a content-free literal " +
                "(banned: PASS / ALL PASS / BUILD SUCCESSFUL / CHECK_PASS / BEHAVIOR_CHECK_PASS) — " +
                "state the concrete observed value that proves the requirement, not a pass marker",
            banned.validationError()
        )
        val wrongManual = ContractCase(
            "C1", CaseKind.MANUAL, "in", "obs", Expected.Exact("1"), detects = "d", manual = false
        )
        assertTrue(wrongManual.validationError()!!.contains("manual=true"), wrongManual.validationError().orEmpty())
        val wrongCriteria = ContractCase(
            "C1", CaseKind.CLARIFIED, "in", "obs", Expected.Criteria("subjective"), detects = "d"
        )
        assertTrue(wrongCriteria.validationError()!!.contains("Exact or Range"))
        val blank = ContractCase("C1", CaseKind.DERIVED, " ", "obs", Expected.Exact("1"), detects = "d")
        assertTrue(blank.validationError()!!.contains("field 'input' is blank"))
        assertNull(ContractCase("C1", CaseKind.DERIVED, "in", "obs", Expected.Range(min = 1.0), detects = "d").validationError())
    }

    @Test
    fun `arg to domain mapping keeps the binding contract fields`() {
        val case = PlanTools.toContractCase(arg(kind = "CLARIFIED", exact = null, min = "1", max = "3"))
        assertEquals("C1", case.id)
        assertEquals(CaseKind.CLARIFIED, case.kind)
        assertEquals("submit id=m-001", case.input)
        assertEquals("collector stdout JSON", case.observationSource)
        assertEquals("duplicate insertion", case.detects)
        assertEquals(Expected.Range(1.0, 3.0), case.expected)
        assertEquals(false, case.manual)
    }
}
