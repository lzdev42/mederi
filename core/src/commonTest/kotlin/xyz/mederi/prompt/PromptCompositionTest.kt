package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole

/**
 * 提示词分层拼装与编码纪律验证测试。
 * 验证通用原则与编码原则的 SSOT 拼装逻辑。
 */
class PromptCompositionTest {

    /** 顺序断言统一入口：先断存在再比顺序，杜绝 indexOf 恒真（-1 < 正数）式空断言。 */
    private fun assertOrdered(prompt: String, message: String, vararg sections: String) {
        var prev = -1
        for (section in sections) {
            val idx = prompt.indexOf(section)
            assertTrue(idx >= 0, "[$message] 段落缺失: \"$section\"（提示词与测试已漂移，先修漂移再谈顺序）")
            assertTrue(idx > prev, "[$message] 段落顺序错误: \"$section\" 应在 index $prev 之后，实际 $idx")
            prev = idx
        }
    }

    @Test
    fun onlyMainAgentPromptsRequireRepliesBeforeToolsAndUpdatesAfterAnnouncedSteps() {
        val heading = "## Respond before acting"
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertTrue(prompt.contains(heading))
            assertTrue(prompt.contains("including one received while working"))
            assertTrue(prompt.contains("before the next tool call"))
            assertTrue(prompt.contains("report that outcome before moving on"))
        }
        listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).forEach { role ->
            assertFalse(SystemPrompts.forSubagent(role).contains(heading))
        }
    }

    @Test
    fun evidenceGuidanceReachesEveryTurnRoleWithoutDuplicatingIt() {
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        val guidance = GeneralPrompts.EVIDENCE_AND_CAUSAL_REASONING
        prompts.forEach { prompt ->
            val start = prompt.indexOf(guidance)
            assertTrue(start >= 0, "每个角色都应收到完整证据与因果推理引导")
            assertEquals(-1, prompt.indexOf(guidance, start + guidance.length), "同一角色不重复挂载引导")
            if (prompt.contains(GeneralPrompts.PRINCIPLES)) {
                assertTrue(prompt.indexOf(GeneralPrompts.PRINCIPLES) < start)
            }
        }
    }

    @Test
    fun mermaidRulesAppearAtMostOncePerPromptOutput() {
        // SSOT：Mermaid 围栏规范唯一定义在 PromptGuides.MERMAID_GUIDELINES；
        // 其他段落（如 OUTPUT_FORMAT 的 Delivery Surface）不得复述围栏规则，只做指针引用。
        // 挂载与否是各配方的自由（EXECUTOR 不挂）；断言的是"挂了就不超过一份"。
        val keySentence = "info string is exactly `mermaid`"
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        prompts.forEach { prompt ->
            val count = countOccurrences(prompt, keySentence)
            assertTrue(
                count <= 1,
                "Mermaid 围栏规则句 \"$keySentence\" 在单份拼装输出中至多出现 1 次（MERMAID_GUIDELINES 为唯一来源），实际 $count 次"
            )
        }
    }

    private fun countOccurrences(text: String, needle: String): Int {
        var count = 0
        var idx = text.indexOf(needle)
        while (idx >= 0) {
            count++
            idx = text.indexOf(needle, idx + needle.length)
        }
        return count
    }

    @Test
    fun codeChangeTasksRequireSystematicReportArtifactWithScreenshots() {
        // 代码改动任务完成 → 必须产出系统性汇报 artifact（reader 可打开），chat 只留简短结论
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertTrue(
                prompt.contains("## Systematic task report (code changes)"),
                "主代理提示词应要求代码改动任务产出系统性汇报 artifact"
            )
            assertTrue(
                prompt.contains("reader-openable"),
                "系统性汇报必须是 reader 可打开的 artifact"
            )
            assertTrue(
                prompt.contains("the delivery unit is chat text plus the systematic report artifact"),
                "代码改动任务的交付单元 = chat 简短结论 + 系统性汇报 artifact"
            )
            assertTrue(
                prompt.contains("collapsible work record"),
                "汇报 artifact 属交付内容，不算可折叠工作记录（解 self-contained 冲突）"
            )
            assertTrue(
                prompt.contains("expected vs observed value"),
                "汇报须含期望值 vs 实际观察值的验证证据"
            )
            assertTrue(
                prompt.contains("when the change involves UI and the target project can capture screenshots via test"),
                "UI 截图规则应保留在系统性汇报要求中"
            )
            assertTrue(prompt.contains("why if they cannot be produced"), "截图无法产出须说明原因")
        }
        val executor = SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        assertTrue(
            executor.contains("the change involves UI and\nthe project can capture screenshots via test code"),
            "EXECUTOR 汇报行应要求 UI 改动附带截图"
        )
        assertTrue(
            executor.contains("exempt from the plan path's no-test rule"),
            "截图要求须显式豁免计划路径的 no-test 禁令，解规则冲突"
        )
    }

    @Test
    fun everyMainModeIncludesPlanApproachAndPreDispatchReview() {
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertTrue(prompt.contains(PromptGuides.PLAN_OVERVIEW_GUIDE))
            assertTrue(prompt.contains(PromptGuides.PLAN_APPENDIX_GUIDE))
            assertTrue(prompt.contains(PromptGuides.SPEC_WRITING_GUIDE))
            // "Mandatory pre-dispatch self-check" 段已随 a641663d 的 SPEC_WRITING_GUIDE 精简移除；
            // 现行 spec 纪律锚点 = SPEC_WRITING_GUIDE 在 Plan Loop 步骤（含 generate_spec）之前。
            assertOrdered(
                prompt, "main prompt",
                "# Spec Writing Guide — software Plan Loop only", "# Plan Loop — complex software development only"
            )
        }
    }

    @Test
    fun allTurnRolesGroupReadyOperationsAndOnlyMainAgentsGroupPlanCalls() {
        val mainPrompts = AgentMode.entries.map { SystemPrompts.build(it) }
        val subagentPrompts = listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        (mainPrompts + subagentPrompts).forEach { prompt ->
            assertTrue(prompt.contains("put them in one batch and reason over the results"))
        }
        // 写者专属操作纪律（普通并行调用/bash 合并）只挂可写角色；RESEARCHER 只读不挂
        val writerPrompts = mainPrompts + listOf(SystemPrompts.forSubagent(SubagentRole.EXECUTOR))
        writerPrompts.forEach { prompt ->
            assertTrue(prompt.contains("Use ordinary parallel tool calls in the same response"))
            assertTrue(prompt.contains("successful results and revisit only what is missing"))
        }
        val researcherPrompt = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        assertFalse(researcherPrompt.contains("Use ordinary parallel tool calls in the same response"), "研究者无写工具，不应挂写者专属操作段")
        assertFalse(researcherPrompt.contains("one bash call"), "研究者无 shell，不应含 bash 合并调用指导")
        assertFalse(researcherPrompt.contains("Writing-capable agents must"), "研究者不承担地图维护义务段")
        mainPrompts.forEach { prompt ->
            assertTrue(prompt.contains("independent generate_spec calls together in one response"))
            assertTrue(prompt.contains("Send write_plan alone and wait for specs"))
        }
        subagentPrompts.forEach { prompt ->
            assertFalse(prompt.contains(PromptGuides.PLAN_TOOL_GUIDE))
        }
    }

    @Test
    fun requestCountPolicyReplacesSelectiveReadsForEveryTurnRole() {
        for (enabled in listOf(false, true)) {
            val prompts = AgentMode.entries.map { SystemPrompts.build(it, enabled) } +
                listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it, enabled) }
            prompts.forEach { prompt ->
                assertEquals(enabled, prompt.contains("billing is dominated by request count"))
                assertEquals(enabled, prompt.contains("Economize on requests, not on tokens"))
                assertEquals(enabled, prompt.contains("Read together all files you can already locate"))
                assertEquals(!enabled, prompt.contains("Use the project map and targeted searches to pick files and line ranges"))
            }
            // 写者专属段（含后台命令纪律）只挂可写角色；RESEARCHER 只读不挂
            val writerPrompts = AgentMode.entries.map { SystemPrompts.build(it, enabled) } +
                listOf(SystemPrompts.forSubagent(SubagentRole.EXECUTOR, enabled))
            writerPrompts.forEach { prompt ->
                assertTrue(prompt.contains("Keep background commands, overlapping writes, and dependencies out"))
            }
        }
    }

    @Test
    fun mainAgent_containsGeneralAndCodingPrinciples() {
        val prompt = SystemPrompts.build(AgentMode.APPROVAL)
        assertTrue(prompt.contains("# General Principles"), "主代理应包含通用原则")
        assertTrue(prompt.contains("# Coding Principles"), "主代理应包含编码原则")
        assertTrue(prompt.contains("Fix root causes, never suppress symptoms"), "主代理应强化根因解决，严禁掩耳盗铃")
        assertTrue(prompt.contains("Minimal surgical edits"), "主代理应包含最小化修改原则")
        assertTrue(prompt.contains("# Input Verification"), "主代理应包含输入验证原则")
        assertTrue(prompt.contains("do not correct"), "主代理应包含证据门槛——无证据不纠正")
    }

    @Test
    fun executor_hasIndependentPrompt() {
        val prompt = SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        assertTrue(prompt.contains("Executor Subagent"), "Executor 应包含独立身份标识")
        assertTrue(prompt.contains("## Plan-based execution"), "Executor 应区分计划执行规则")
        assertTrue(prompt.contains("SPEC_FEEDBACK"), "Executor 应包含 SPEC_FEEDBACK 格式")
        assertTrue(prompt.contains("do not broadly re-explore") || prompt.contains("Do NOT explore"), "计划执行器应包含读码边界约束")
        // 5 类 SPEC_FEEDBACK 类别必须全部出现
        assertTrue(prompt.contains("SPEC_FEEDBACK(missing)"), "Executor 应包含 missing 类别")
        assertTrue(prompt.contains("SPEC_FEEDBACK(ambiguous)"), "Executor 应包含 ambiguous 类别")
        assertTrue(prompt.contains("SPEC_FEEDBACK(vs-reality)"), "Executor 应包含 vs-reality 类别")
        assertTrue(prompt.contains("SPEC_FEEDBACK(unsatisfiable)"), "Executor 应包含 unsatisfiable 类别")
        assertTrue(prompt.contains("SPEC_FEEDBACK(compile-blocked)"), "Executor 应包含 compile-blocked 类别")
        // 编译限制只适用于计划；无计划的 Office/研究等交付不需要编译。
        assertTrue(prompt.contains("## Ad-hoc execution (no stored spec)"))
        assertTrue(prompt.contains("No compile command is required\nfor non-software work"))
        assertTrue(prompt.contains("do not apply plan-only", ignoreCase = true))
        // 计划执行器不得自行发现编译命令——适用的命令由 spec 指定
        assertTrue(prompt.contains("do NOT discover or select a build command"), "Executor 不得自行发现编译命令")
        assertFalse(prompt.contains("# General Principles"), "Executor 不应包含通用原则（主代理的）")
        assertFalse(prompt.contains("# Coding Principles"), "Executor 不应包含编码原则（主代理的）")
        assertFalse(prompt.contains("do NOT transcribe"), "Executor 不应包含旧 spec 转录约束")
    }

    @Test
    fun researcher_containsGeneralPrinciplesOnly() {
        val prompt = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        assertTrue(prompt.contains("# General Principles"), "Researcher 应包含通用原则")
        assertFalse(prompt.contains("# Coding Principles"), "只读 Researcher 不应包含编码原则")
        assertFalse(prompt.contains("Minimal surgical edits"), "只读 Researcher 不应包含修改代码原则")
    }
}
