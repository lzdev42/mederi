package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole

/**
 * 提示词骨架组装验证：工具用法已从静态提示词摘除，按 section/profile 拼装的角色边界仍需锁定。
 */
class PromptCompositionTest {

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
    fun onlyMainAgentPromptsCarryCollaborationWorkflow() {
        val heading = "# How You Work"
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertTrue(prompt.contains(heading))
            assertTrue(prompt.contains("Clarify first. When the user raises a requirement"))
            assertTrue(prompt.contains("Nothing happens before the understanding is confirmed"))
            assertTrue(prompt.contains("After execution, report in business language"))
        }
        listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).forEach { role ->
            assertFalse(SystemPrompts.forSubagent(role).contains(heading))
        }
    }

    @Test
    fun evidenceGuidanceReachesReasoningRolesWithoutDuplicatingIt() {
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        val anchor = "Support causal claims with inspected code"
        prompts.forEach { prompt ->
            assertEquals(1, countOccurrences(prompt, anchor), "每个推理角色都应收到一份证据与因果推理引导")
        }
    }

    @Test
    fun mermaidRulesAppearAtMostOncePerPromptOutput() {
        // 渲染规则收敛到主代理骨架的 RENDERING 三行，其他段落不得重复。
        val keySentence = "info string is exactly `mermaid`"
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        prompts.forEach { prompt ->
            assertTrue(
                countOccurrences(prompt, keySentence) <= 1,
                "Mermaid 围栏规则句在单份拼装输出中至多出现 1 次，实际 ${countOccurrences(prompt, keySentence)} 次"
            )
        }
    }

    @Test
    fun mainSkeletonDoesNotMandateSystematicReportsButKeepsArtifactEnvelope() {
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertFalse(prompt.contains("Systematic task report"))
            assertFalse(prompt.contains("reader-openable"))
            assertFalse(prompt.contains("the delivery unit is chat text plus the systematic report artifact"))
            assertFalse(prompt.contains("collapsible work record"))
            assertFalse(prompt.contains("expected vs observed value"))
            assertTrue(prompt.contains("<mederi artifact title="), "长文档信封语法须迁入 COMMUNICATION")
            assertTrue(prompt.contains("</mederi artifact>"))
        }
        val executor = SystemPrompts.forSubagent(SubagentRole.EXECUTOR).replace(Regex("\\s+"), " ")
        assertTrue(
            executor.contains("smoke-level only"),
            "EXECUTOR 测试边界 = 冒烟级（能跑通不报错），不负责测试/验收"
        )
        assertTrue(
            executor.contains("the parent verifies independently and does not trust claimed success"),
            "EXECUTOR 须知：验收由父代理独立执行，不信任声称的成功"
        )
        assertFalse(
            executor.contains("run the screenshot facility"),
            "截图不是子代理职责，不得要求子代理跑截图设施"
        )
        AgentMode.entries.forEach { mode ->
            val main = SystemPrompts.build(mode).replace(Regex("\\s+"), " ")
            assertTrue(
                main.contains("deliver the screenshots to the user") &&
                    main.contains("directly in chat for changes that did not go through a plan"),
                "主代理截图交付：未走计划的改动直接在对话里发，写报告时随报告"
            )
            assertTrue(
                main.contains("omit them without explanation"),
                "主代理不能截图时省略即可，不要求说明原因"
            )
            assertTrue(
                main.contains("a subagent's report is a claim, not acceptance"),
                "主代理不信任子代理结果：报告是声称，不是验收"
            )
            assertTrue(
                main.contains("record success only from your own machine evidence"),
                "验收只认主代理自己跑出的机器证据"
            )
            assertTrue(
                main.contains("Screenshots:") &&
                    main.contains("900x600") &&
                    main.contains("gallery paragraph"),
                "RENDERING 须承载截图排版（一段一图/显式尺寸/图集），对话与报告通用"
            )
            assertFalse(
                main.contains("state why if they cannot be produced"),
                "不得再要求为无法截图说明原因"
            )
        }
    }

    @Test
    fun everyMainModeDeclaresItsApprovalPolicy() {
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode)
            assertTrue(prompt.contains("# Current Configuration"))
            assertEquals(
                mode == AgentMode.AUTONOMOUS,
                prompt.contains("auto-approved"),
                "只有 AUTONOMOUS 变体声明 auto-approved"
            )
        }
        assertTrue(SystemPrompts.build(AgentMode.APPROVAL).contains("plans you create wait for user approval"))
        assertTrue(SystemPrompts.build(AgentMode.AUTONOMOUS).contains("plans you create are auto-approved"))
    }

    @Test
    fun explorationGuidanceIsWriterAware() {
        val subagentPrompts = listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        subagentPrompts.forEach { prompt ->
            assertTrue(prompt.contains("put them in one batch and reason over the results"))
        }
        val writerPrompt = SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        assertTrue(writerPrompt.contains("Use ordinary parallel tool calls in the same response"))
        assertTrue(writerPrompt.contains("successful results and revisit only what is missing"))
        val researcherPrompt = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        assertFalse(researcherPrompt.contains("Use ordinary parallel tool calls in the same response"), "研究者无写工具，不应挂写者专属操作段")
        assertFalse(researcherPrompt.contains("one bash call"), "研究者无 shell，不应含 bash 合并调用指导")
        assertFalse(researcherPrompt.contains("Writing-capable agents must"), "研究者不承担地图维护义务段")
        AgentMode.entries.map { SystemPrompts.build(it) }.forEach { prompt ->
            assertFalse(prompt.contains("put them in one batch and reason over the results"), "主代理骨架不再挂载探索策略")
            assertFalse(prompt.contains("Use ordinary parallel tool calls in the same response"))
        }
    }

    @Test
    fun requestCountPolicyAppliesToSubagentExplorationOnly() {
        for (enabled in listOf(false, true)) {
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it, enabled) }
                .forEach { prompt ->
                    assertEquals(enabled, prompt.contains("billing is dominated by request count"))
                    assertEquals(enabled, prompt.contains("Economize on requests, not on tokens"))
                    assertEquals(enabled, prompt.contains("Read together all files you can already locate"))
                    assertEquals(!enabled, prompt.contains("Use the project map and targeted searches to pick files and line ranges"))
                }
            assertTrue(
                SystemPrompts.forSubagent(SubagentRole.EXECUTOR, enabled)
                    .contains("Keep background commands, overlapping writes, and dependencies out")
            )
            AgentMode.entries.map { SystemPrompts.build(it, enabled) }.forEach { prompt ->
                assertFalse(prompt.contains("billing is dominated by request count"), "模式开关不再影响主代理骨架")
                assertFalse(prompt.contains("Use the project map and targeted searches to pick files and line ranges"))
            }
        }
    }

    @Test
    fun mainAgent_containsSkeletonSections() {
        val prompt = SystemPrompts.build(AgentMode.APPROVAL)
        assertTrue(prompt.contains("Mederi provides tools, conversation history, project rules, and task management."))
        assertTrue(prompt.contains("Fix root causes, not symptoms"))
        assertTrue(prompt.contains("Support causal claims with inspected code"))
        assertTrue(prompt.contains("Before answering, think about what the user actually needs right now"))
        assertTrue(prompt.contains("Explanations the user can see are written at the business level"))
        assertTrue(prompt.contains("# How You Work"))
        assertTrue(prompt.contains("# Rendering"))
        assertTrue(prompt.contains("# Safety"))
        assertFalse(prompt.contains("# Tool Guidelines"), "工具用法由工具描述承载")
        assertFalse(prompt.contains("# Coding Principles"))
        assertFalse(prompt.contains("# General Principles"))
        assertFalse(prompt.contains("# Discussion & Execution"))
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
        assertFalse(prompt.contains("apply_patch"), "编辑器用法从提示词摘除，由工具描述承载")
        assertFalse(prompt.contains("do NOT transcribe"), "Executor 不应包含旧 spec 转录约束")
    }

    @Test
    fun researcher_hasReadOnlyResearchSkeleton() {
        val prompt = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        assertTrue(prompt.contains("Role: RESEARCH SUBAGENT"))
        assertTrue(prompt.contains("# Research Assignment"))
        assertTrue(prompt.contains("# Research Discipline"))
        assertTrue(prompt.contains("Support causal claims with inspected code"))
        assertTrue(prompt.contains("Return a concise Markdown report"))
        assertFalse(prompt.contains("# Delivery Surface"))
        assertFalse(prompt.contains("# Tool Guidelines"))
        assertFalse(prompt.contains("# Coding Principles"))
        assertFalse(prompt.contains("checkCommand"))
    }

    @Test
    fun mainSkeletonCarriesDivisionOfLaborAndReferenceFormat() {
        AgentMode.entries.forEach { mode ->
            val prompt = SystemPrompts.build(mode).replace(Regex("\\s+"), " ")
            assertTrue(
                prompt.contains("kanban cards state WHAT the user needs") &&
                    prompt.contains("a plan states HOW to meet it"),
                "分工总纲必须常驻主代理骨架：卡=WHAT 需求、plan=HOW 方案+契约"
            )
            assertTrue(
                prompt.contains("refer to kanban cards, plans, and subagents by real name with the ID in parentheses"),
                "用户可见文本按「名字(ID)」引用看板卡/计划/子代理，禁裸 ID"
            )
        }
        // 子代理/研究者不挂协作分工总纲（那是主代理的分诊模型）
        listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).forEach { role ->
            assertFalse(SystemPrompts.forSubagent(role).contains("kanban cards state WHAT"))
        }
    }

    @Test
    fun mainSkeletonCarriesKanbanLifecycleGlue() {
        AgentMode.entries.forEach { mode ->
            val main = SystemPrompts.build(mode).replace(Regex("\\s+"), " ")
            assertTrue(
                main.contains("check the kanban for an existing card"),
                "方案讨论阶段先查有没有相关卡"
            )
            assertTrue(
                main.contains("record the requirement on the kanban") &&
                    main.contains("create a card for something new, or update the existing card"),
                "讨论收敛后新建或更新卡"
            )
            assertTrue(
                main.contains("Keep the card current as work progresses"),
                "随进展及时维护卡（状态/验收回写）"
            )
            assertTrue(
                main.contains("a report appended after direct changes made without a plan"),
                "无计划直接改动后留 report"
            )
        }
    }
}
