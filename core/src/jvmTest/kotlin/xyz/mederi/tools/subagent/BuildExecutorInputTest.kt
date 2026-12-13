package xyz.mederi.tools.subagent

import xyz.mederi.domain.model.SubagentRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [SubagentRunnerImpl.buildSubagentActivePlan]（经 EXECUTOR 分支）与
 * [SubagentRunnerImpl.buildExecutorInput] 确定性测试。
 *
 * 验证：
 * - EXECUTOR：Task / Briefing（如有）/ Spec 组装成 `# Active Plan` 段（缺失字段省略对应段落）；
 * - 非 EXECUTOR 角色（RESEARCHER / WORKER）经统一通道返回 null；
 * - 首条 User 触发句不再把整份 spec/briefing 重复塞进 User 消息。
 */
class BuildExecutorInputTest {

    // ── buildSubagentActivePlan：EXECUTOR 组装 ## Task / ## Briefing / ## Spec ─────────────
    @Test
    fun executorActivePlan_includesAllThreeSections() {
        val ap = SubagentRunnerImpl.buildSubagentActivePlan(
            SubagentRole.EXECUTOR, "Implement X", "Keep Y intact", "1. Edit Foo.kt\n2. Compile"
        )
        assertNotNull(ap, "EXECUTOR active plan must be non-null")
        assertTrue(ap.contains("## Task") && ap.contains("Implement X"), "must contain ## Task with task text")
        assertTrue(ap.contains("## Briefing") && ap.contains("Keep Y intact"), "must contain ## Briefing with briefing text")
        assertTrue(ap.contains("## Spec") && ap.contains("1. Edit Foo.kt\n2. Compile"), "must contain ## Spec with spec text")
    }

    @Test
    fun executorActivePlan_omitsMissingSections() {
        // 只有 task → 只挂 ## Task
        val taskOnly = SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.EXECUTOR, "Do it", null, null)
        assertNotNull(taskOnly)
        assertTrue(taskOnly.contains("## Task") && taskOnly.contains("Do it"))
        assertFalse(taskOnly.contains("## Briefing"), "blank briefing must omit ## Briefing")
        assertFalse(taskOnly.contains("## Spec"), "null spec must omit ## Spec")

        // 只有 spec → 只挂 ## Spec（空 task 省略 ## Task）
        val specOnly = SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.EXECUTOR, "", null, "1. A")
        assertNotNull(specOnly)
        assertFalse(specOnly.contains("## Task"), "blank task must omit ## Task")
        assertTrue(specOnly.contains("## Spec") && specOnly.contains("1. A"))
    }

    @Test
    fun executorActivePlan_allBlank_returnsNull() {
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.EXECUTOR, "", null, null))
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.EXECUTOR, "   ", "  ", "  "))
    }

    // ── 统一通道：非 EXECUTOR 角色返回 null（不添加任何内容）──────────────────────────────
    @Test
    fun nonExecutorRoles_viaUnifiedChannel_returnNull() {
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.RESEARCHER, "t", "b", "s"))
        assertNull(SubagentRunnerImpl.buildSubagentActivePlan(SubagentRole.WORKER, "t", "b", "s"))
    }

    // ── buildExecutorInput：简洁触发句，不重复 spec/briefing/task ─────────────────────────
    @Test
    fun executorInput_planPath_isConciseTriggerNotSpecOrBriefingOrTask() {
        val spec = "1. Edit Foo.kt\n2. Compile"
        val briefing = "some extra processing context"
        val task = "Execute subtask 0"

        val input = SubagentRunnerImpl.buildExecutorInput(task, briefing, spec)

        assertTrue(input.contains("# Active Plan"), "plan-path trigger must point to # Active Plan")
        assertFalse(input.contains(spec), "plan-path trigger must NOT re-embed the full spec")
        assertFalse(input.contains(briefing), "plan-path trigger must NOT re-embed the briefing")
        assertFalse(input.contains(task), "plan-path trigger must NOT re-embed the task")
        assertFalse(input.contains("Spec checklist"), "plan-path trigger must not use the old spec header")
    }

    @Test
    fun executorInput_adhocPath_isConciseTriggerNotTaskOrBriefing() {
        val task = "Fix typo in README.md"
        val briefing = "the word 'recieve' should be 'receive'"

        val input = SubagentRunnerImpl.buildExecutorInput(task, briefing, null)

        assertTrue(input.contains("# Active Plan"), "ad-hoc trigger must point to # Active Plan")
        assertFalse(input.contains(task), "ad-hoc trigger must NOT re-embed the task")
        assertFalse(input.contains(briefing), "ad-hoc trigger must NOT re-embed the briefing")
        assertFalse(input.contains("Additional info:"), "ad-hoc trigger must not use the old ad-hoc briefing label")
    }

    @Test
    fun executorInput_isSingleConciseLineAndDiffersByPath() {
        val planPath = SubagentRunnerImpl.buildExecutorInput("t", "b", "s")
        val adhocPath = SubagentRunnerImpl.buildExecutorInput("t", "b", null)
        assertTrue(planPath != adhocPath, "plan path and ad-hoc path use different trigger wording")
        assertEquals(0, planPath.count { it == '\n' }, "plan-path trigger must be a single concise line")
        assertEquals(0, adhocPath.count { it == '\n' }, "ad-hoc trigger must be a single concise line")
    }

    // ── buildResearcherInput：触发句 + 任务正文 + briefing 尾注，角色约束只在系统提示词 ──────
    @Test
    fun researcherInput_isTriggerPlusTaskPlusBriefing() {
        val task = "Compare prompt assembly in SystemPrompts.kt and PromptGuides.kt"
        val briefing = "Only read-only roles are in scope"

        val input = SubagentRunnerImpl.buildResearcherInput(task, briefing)

        assertTrue(input.startsWith("Investigate the research task below"), "first line is a pure trigger")
        assertTrue(input.contains(task), "RESEARCHER has no # Active Plan, task must be in the User message")
        assertTrue(input.contains("Background info from the parent:\n$briefing"), "briefing is a trailing note")
        assertFalse(input.contains("You are a research subagent"), "role constraint lives only in the system prompt")
        assertFalse(input.contains("Do not modify files"), "tool boundary lives only in the system prompt")
    }

    @Test
    fun researcherInput_blankTaskStillProducesNonEmptyMessage() {
        val input = SubagentRunnerImpl.buildResearcherInput("", null)
        assertTrue(input.isNotBlank(), "LLM APIs require a non-empty first User message")
    }
}
