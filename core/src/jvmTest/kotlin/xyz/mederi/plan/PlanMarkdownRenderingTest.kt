package xyz.mederi.plan

import xyz.mederi.domain.model.AgentMode
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * PlanStore.buildMarkdown Part 1 渲染行为锁定（子任务 0）：
 * - User Review 段彻底移除：字段有值也不渲染
 * - background + problemAnalysis + expectedOutcome 合并为 `## 目标（Goal）` 单段（任一非空才渲染）
 * - `## 实现方案（Approach）` 无条件渲染（空也出段头，让缺失可见）
 * - `## 验证计划（Verification Plan）`（原 测试方法）条件渲染：testMethod 非空才出段
 */
class PlanMarkdownRenderingTest {

    private val tmpDir = File.createTempFile("mederi-plan-render-test", "").apply {
        delete(); mkdirs()
    }
    private val planStore = testPlanStore(tmpDir)

    private fun render(plan: Plan): String {
        planStore.save(plan)
        return File(testProjectPlansRoot(tmpDir), "plans/${plan.id}/plan.md").readText()
    }

    private fun makePlan(
        id: String = "plan_${UUID.randomUUID().toString().take(8)}",
        background: String = "",
        problemAnalysis: String = "",
        approach: String = "",
        expectedOutcome: String = "",
        testMethod: String = "",
        userReviewRequired: List<String> = emptyList(),
        baselines: Map<String, BaselineRecord> = emptyMap(),
    ): Plan = Plan(
        id = id,
        projectId = "test-proj",
        title = "t",
        sessionId = "sess_test",
        background = background,
        problemAnalysis = problemAnalysis,
        approach = approach,
        expectedOutcome = expectedOutcome,
        testMethod = testMethod,
        userReviewRequired = userReviewRequired,
        baselines = baselines,
        subtasks = emptyList(),
        createdAt = "2026-10-01T00:00:00Z",
        agentMode = AgentMode.APPROVAL
    )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `minimal plan renders goal and approach but omits empty sections`() {
        val plan = makePlan(background = "从零搭建一个 Kotlin 服务", approach = "用 Ktor 实现核心 API")
        val md = render(plan)
        assertTrue(md.contains("## 目标（Goal）"))
        assertTrue(md.contains("## 实现方案（Approach）"))
        assertTrue(md.contains(plan.background))
        assertFalse(md.contains("## 需要你确认"))
        assertFalse(md.contains("User Review Required"))
        assertFalse(md.contains("## 背景（Background）"))
        assertFalse(md.contains("## 问题/需求分析"))
        assertFalse(md.contains("## 预期结果"))
        assertFalse(md.contains("## 验证计划（Verification Plan）"))
        assertFalse(md.contains("## 风险"))
        assertFalse(md.contains("## 成功标准"))
        assertFalse(md.contains("## 范围"))
    }

    @Test
    fun `full plan merges background problem analysis and expected outcome under goal`() {
        val plan = makePlan(
            background = "背景：现有系统缺少权限模块",
            problemAnalysis = "问题分析：接口无鉴权导致越权风险",
            expectedOutcome = "预期结果：所有接口均需鉴权通过",
            testMethod = "运行 gradle test 并断言权限用例"
        )
        val md = render(plan)
        assertTrue(md.contains("## 目标（Goal）"))
        assertTrue(md.contains(plan.background))
        assertTrue(md.contains(plan.problemAnalysis))
        assertTrue(md.contains(plan.expectedOutcome))
        assertTrue(md.contains("## 验证计划（Verification Plan）"))
        assertFalse(md.contains("## 测试方法"))
        assertFalse(md.contains("## 需要你确认"))
    }

    @Test
    fun `approach section renders unconditionally even when empty`() {
        val plan = makePlan(approach = "")
        val md = render(plan)
        assertTrue(md.contains("## 实现方案（Approach）"))
    }

    @Test
    fun `user review section is never rendered even when field is populated`() {
        val plan = makePlan(userReviewRequired = listOf("某破坏性项"))
        val md = render(plan)
        assertFalse(md.contains("## 需要你确认"))
    }

    @Test
    fun `contract cases baselines and per-case verdicts are rendered`() {
        val baseline = BaselineRecord("b1", "repeat measured flow", "2", "2026-12-08T00:00:00Z", "cold cache")
        val cases = listOf(
            ContractCase("C1", CaseKind.DERIVED, "submit id=m-001", "checker JSON C1",
                Expected.Exact("1"), detects = "duplicate insertion"),
            ContractCase("C2", CaseKind.BASELINE, "repeat flow", "checker JSON C2",
                Expected.Range(1.0, 3.0), baselineId = "b1", detects = "latency regression"),
            ContractCase("C3", CaseKind.MANUAL, "open rendered page", "operator inspection",
                Expected.Criteria("layout is stable"), detects = "visual regression", manual = true)
        )
        val run = AcceptanceRun(
            id = "run-1", timestamp = "2026-12-09T00:00:00Z", exitCode = 0, detail = "compared all cases",
            observations = listOf(
                AcceptanceObservation("C1", "1", "1", AcceptanceVerdict.PASS),
                AcceptanceObservation("C2", "1.0..3.0", "2", AcceptanceVerdict.PASS),
                AcceptanceObservation("C3", "layout is stable", null, AcceptanceVerdict.INSUFFICIENT_EVIDENCE)
            )
        )
        val task = Subtask(
            index = 0, name = "verify contract", status = SubtaskStatus.COMPLETED, planDetail = "check I/O",
            cases = cases, check = CheckSpec("printf json", cwd = "sub", timeoutSeconds = 7),
            verificationResult = VerificationResult(VerifyStatus.PASS, "all machine cases matched",
                commandExitCode = 0, commandOutput = """{"C1":"1","C2":"2"}"""),
            acceptanceRuns = listOf(run)
        )
        val md = render(makePlan(baselines = mapOf("b1" to baseline)).copy(subtasks = listOf(task)))
        assertTrue(md.contains("## 契约用例（Contract Cases）"), md)
        assertTrue(md.contains("## 基线（Baselines）"), md)
        assertTrue(md.contains("**b1** · 流程：repeat measured flow · 实测：2"), md)
        assertTrue(md.contains("条件：cold cache"), md)
        assertTrue(md.contains("### 任务验收 · T-1 · verify contract"), md)
        assertTrue(md.contains("- 取证命令：printf json"), md)
        assertTrue(md.contains("- 取证超时：7 秒"), md)
        assertTrue(md.contains("#### C1 · DERIVED"), md)
        assertTrue(md.contains("Exact（严格相等）·1"), md)
        assertTrue(md.contains("Range（闭区间）·1.0..3.0"), md)
        assertTrue(md.contains("Criteria（人工标准）·layout is stable"), md)
        assertTrue(md.contains("**基线参照**　b1"), md)
        assertTrue(md.contains("**基线实测**　2（2026-12-08T00:00:00Z）"), md)
        assertTrue(md.contains("**能发现的问题**　duplicate insertion"), md)
        assertTrue(md.contains("#### 验证结果（Verification Result）"), md)
        assertTrue(md.contains("- C1：预期 Exact（严格相等）·1 · 实测 1 · 判定 PASS · 来源 DERIVED（需求推导）"), md)
        assertTrue(md.contains("- C2：预期 Range（闭区间）·1.0..3.0 · 实测 2 · 判定 PASS · 来源 BASELINE←b1（基线实测）"), md)
        assertTrue(md.contains("- C3：预期 Criteria（人工标准）·layout is stable · 实测 (无) · 判定 INSUFFICIENT_EVIDENCE · 来源 MANUAL（legacy 存量用例，签认已退役）"), md)
    }

    @Test
    fun `legacy verification section is kept but marked unverifiable`() {
        val task = Subtask(
            index = 0, name = "legacy", planDetail = "old contract",
            verification = VerificationSpec(command = "gradle test", expected = "3 passed",
                expectStdoutContains = listOf("3 passed"))
        )
        val md = render(makePlan().copy(subtasks = listOf(task)))
        assertTrue(md.contains("#### 验证（Verification）"), md)
        assertTrue(md.contains("gradle test"), md)
        assertTrue(md.contains("预期结果：3 passed"), md)
        assertTrue(md.contains("机器校验·输出必须包含：3 passed"), md)
        assertTrue(md.contains("不可再 verify"), md)
        assertFalse(md.contains("## 契约用例（Contract Cases）"), md)
    }
}
