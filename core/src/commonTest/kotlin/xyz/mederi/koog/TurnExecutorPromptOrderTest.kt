package xyz.mederi.koog

import kotlin.test.Test
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.project.AgentsFileLoader
import xyz.mederi.prompt.SystemPrompts

/**
 * TurnExecutor 系统提示词装配顺序的契约测试。
 *
 * 装配顺序不变量 = 静态骨架 → skills → AGENTS.md → 动态段。
 * 动态段内部的次序由 [SystemPrompts.composeSystemPrompt] 单点定义：
 * 主代理「计划/todo → 看板 → 环境」，子代理「看板 → 环境 → 计划段（Spec 末位）」。
 * 看板段统一带 "\n\n# Open Kanban Items\n\n" 前缀，避免与静态骨架粘连。
 * 本测试直接调用生产函数锁这两条不变量（OpenAI 按最长前缀缓存，动态内容必须永远在最后）。
 */
class TurnExecutorPromptOrderTest {

    @Test
    fun planSection_comesAfterProjectInstructions() {
        // 与 TurnExecutor 装配顺序一一对应：
        val base = SystemPrompts.build(AgentMode.APPROVAL)
        val withSkills = SystemPrompts.withSkillsAndActive(base, emptyList(), emptyList())
        val agentsFiles = listOf(
            AgentsFileLoader.AgentsFile(
                path = "AGENTS.md",
                relativePath = "AGENTS.md",
                content = "## Root Rules\n- rule"
            )
        )
        val withRules = SystemPrompts.withProjectRules(withSkills, agentsFiles)
        val planContent = "# Active Plan\n- subtask 1"
        val full = withRules + SystemPrompts.dynamicSuffix(planContent, null)

        val projectIdx = full.indexOf("# Project Instructions (AGENTS.md)")
        val planIdx = full.indexOf("# Active Plan")
        assertTrue(projectIdx in 0..full.length, "AGENTS.md 段必须存在")
        assertTrue(projectIdx > 0, "AGENTS.md 段不能在最开头")
        assertTrue(planIdx > 0, "Active Plan 段必须存在")
        assertTrue(projectIdx < planIdx, "AGENTS.md 段必须在 Active Plan 段之前（缓存前缀不变量）")
    }

    @Test
    fun todoSection_comesAfterProjectInstructions() {
        val base = SystemPrompts.build(AgentMode.APPROVAL)
        val withSkills = SystemPrompts.withSkillsAndActive(base, emptyList(), emptyList())
        val agentsFiles = listOf(
            AgentsFileLoader.AgentsFile(
                path = "AGENTS.md",
                relativePath = "AGENTS.md",
                content = "## Root Rules\n- rule"
            )
        )
        val withRules = SystemPrompts.withProjectRules(withSkills, agentsFiles)
        val full = withRules + SystemPrompts.dynamicSuffix(null, "- t")

        val projectIdx = full.indexOf("# Project Instructions (AGENTS.md)")
        val todoIdx = full.indexOf("# Current Todo")
        assertTrue(projectIdx in 0..full.length, "AGENTS.md 段必须存在")
        assertTrue(todoIdx > 0, "Current Todo 段必须存在")
        assertTrue(projectIdx < todoIdx, "AGENTS.md 段必须在 Current Todo 段之前（缓存前缀不变量）")
    }

    @Test
    fun subagentSpec_isTheLastSystemPromptSegment() {
        val base = SystemPrompts.forSubagent(xyz.mederi.domain.model.SubagentRole.EXECUTOR)
        val environment = "\n\n# Runtime Environment\nProject dir: /p"
        val planTodo = SystemPrompts.dynamicSuffix(
            "# Active Plan\n## Task\ndo it\n\n## Spec\n1. step one",
            null,
        )
        val full = SystemPrompts.composeSystemPrompt(
            base = base,
            kanban = "",
            environment = environment,
            planTodo = planTodo,
            planLast = true,
        )

        // 定位**计划段本体**而不是正文里对它的引用：执行器骨架会先提到 "# Active Plan"，
        // dynamicSuffix 产出的段以 "\n\n# Active Plan\n" 开头。
        val planIdx = full.indexOf("\n\n# Active Plan\n")
        val specIdx = full.indexOf("## Spec")
        val envIdx = full.indexOf("# Runtime Environment")
        assertTrue(planIdx > 0 && specIdx > 0 && envIdx > 0, "计划段与 Spec 段必须存在")
        assertTrue(envIdx < planIdx, "子代理：环境段必须在计划段之前")
        assertTrue(planIdx < specIdx, "Spec 在计划段内部")
        // Spec 段之后不得再出现任何顶层段标题（末段不变量）
        val afterSpec = full.substring(specIdx)
        assertTrue(
            !afterSpec.contains("\n# Runtime Environment"),
            "子代理：Spec 之后不得再跟环境段（Spec 必须压在最末）",
        )
    }

    @Test
    fun mainAgent_keepsPlanBeforeEnvironment() {
        val base = SystemPrompts.build(AgentMode.APPROVAL)
        val planTodo = SystemPrompts.dynamicSuffix("# Active Plan\n- subtask 1", null)
        val full = SystemPrompts.composeSystemPrompt(
            base = base,
            kanban = "\n\n# Open Kanban\n- item",
            environment = "\n\n# Runtime Environment\nProject dir: /p",
            planTodo = planTodo,
            planLast = false,
        )

        val planIdx = full.indexOf("\n\n# Active Plan\n")
        val envIdx = full.indexOf("# Runtime Environment")
        assertTrue(planIdx > 0 && envIdx > 0, "计划段与运行环境段必须存在")
        assertTrue(planIdx < envIdx, "主代理：计划段仍在环境段之前（顺序未被改动）")
    }

    @Test
    fun kanbanSection_hasSeparatorAfterStaticSkeleton() {
        val base = SystemPrompts.build(AgentMode.APPROVAL)
        val full = SystemPrompts.composeSystemPrompt(
            base = base,
            kanban = "- [需求] #x 样例\n",
            environment = "\n\n# Runtime Environment\nProject dir: /p",
            planTodo = "",
            planLast = false,
        )
        val separator = "\n\n# Open Kanban Items\n\n- ["
        assertTrue(full.contains(separator), "看板必须以空行 + 顶层标题起始，实际片段: ${full.takeLast(160)}")
        assertTrue(full.indexOf(separator) < full.indexOf("# Runtime Environment"))
    }
}
