package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentCapabilities
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.skills.domain.SkillInfo

/**
 * 中心化代理能力表 + skills 提示词注入测试。
 * 新增子代理角色时改 AgentCapabilities.of 一个分支即可，这里锁定语义。
 */
class AgentCapabilitiesTest {

    @Test
    fun of_mapsRoles() {
        assertEquals(AgentCapabilities.MAIN, AgentCapabilities.of(null))
        assertEquals(AgentCapabilities.EXECUTOR, AgentCapabilities.of(SubagentRole.EXECUTOR))
        assertEquals(AgentCapabilities.RESEARCHER, AgentCapabilities.of(SubagentRole.RESEARCHER))
        assertEquals(AgentCapabilities.BROWSER, AgentCapabilities.of(SubagentRole.BROWSER_OPERATOR))
        assertEquals(AgentCapabilities.BROWSER, AgentCapabilities.of(SubagentRole.BROWSER_BRAIN))
        assertEquals(AgentCapabilities.WORKER, AgentCapabilities.of(SubagentRole.WORKER))
    }

    @Test
    fun browser_mapsToBrowserCapabilities() {
        assertTrue(AgentCapabilities.BROWSER.inheritMcp, "浏览器角色继承 MCP")
        assertTrue(AgentCapabilities.BROWSER.injectSkillCatalog, "浏览器角色注入 skills 目录清单")
    }

    @Test
    fun mainDoesNotInheritMcpOrCatalog_workerDoes() {
        // 2026-12-09 成本裁定：主代理 turn 不开 MCP 会话、不自动挂 skills 目录清单
        assertFalse(AgentCapabilities.MAIN.inheritMcp, "主代理不继承 MCP")
        assertFalse(AgentCapabilities.MAIN.injectSkillCatalog, "主代理不自动注入 skills 目录清单")
        // WORKER = 助理模式任务级主代理化身，保留完整工作档（MCP + 目录清单）
        assertTrue(AgentCapabilities.WORKER.inheritMcp, "WORKER 继承 MCP（主代理化身）")
        assertTrue(AgentCapabilities.WORKER.injectSkillCatalog, "WORKER 注入 skills 目录清单")
    }

    @Test
    fun executorAndResearcher_doNotInheritMcp_catalogOnlyForExecutor() {
        // 2026-12-09 用户裁定：执行器只写代码（读写+bash+skills），研究员只读调研——
        // 都不继承 MCP；研究员也不注入目录清单，执行器保留目录清单。
        assertFalse(AgentCapabilities.EXECUTOR.inheritMcp, "执行者不继承 MCP")
        assertTrue(AgentCapabilities.EXECUTOR.injectSkillCatalog, "执行者注入 skills 目录清单")
        assertFalse(AgentCapabilities.RESEARCHER.inheritMcp, "研究者不继承 MCP")
        assertFalse(AgentCapabilities.RESEARCHER.injectSkillCatalog, "研究者不注入 skills 目录清单")
    }

    @Test
    fun withSkills_appendsSectionWhenSkillsExist() {
        val base = "BASE PROMPT"
        val skills = listOf(
            SkillInfo(name = "csv-analysis", description = "Parse CSV files", location = "/skills/csv-analysis/SKILL.md"),
            SkillInfo(name = "latex-format", description = "Format LaTeX", location = "/skills/latex-format/SKILL.md")
        )
        val result = SystemPrompts.withSkillsAndActive(base, skills, emptyList())
        assertTrue(result.startsWith("BASE PROMPT"))
        assertTrue(result.contains("# Available Skills"))
        assertTrue(result.contains("**csv-analysis**: Parse CSV files (SKILL.md at `/skills/csv-analysis/SKILL.md`)"))
        assertTrue(result.contains("**latex-format**: Format LaTeX"))
        assertTrue(result.contains("csv-analysis/SKILL.md`)\n- **latex-format**"), "每个 skill 必须独立成行")
    }

    @Test
    fun withSkills_separatesCatalogFromActiveWorkflow() {
        val skill = SkillInfo(name = "csv", description = "Analyze CSV", location = "/skills/csv/SKILL.md")
        val result = SystemPrompts.withSkillsAndActive("BASE", listOf(skill), listOf("csv" to "Workflow body"))
        assertTrue(result.contains("csv/SKILL.md`)\n\n# Active Skill Workflows"), "已激活正文必须与清单分段")
        assertTrue(result.contains("## csv\n\nWorkflow body"))
    }

    @Test
    fun withSkills_returnsBaseUnchangedWhenEmpty() {
        val base = "BASE PROMPT"
        assertEquals(base, SystemPrompts.withSkillsAndActive(base, emptyList(), emptyList()))
    }

    @Test
    fun withSkills_catalogCanBeDisabledWithoutDroppingActiveWorkflow() {
        val base = "BASE PROMPT"
        val skill = SkillInfo(name = "csv", description = "Analyze CSV", location = "/skills/csv/SKILL.md")
        val active = listOf("csv" to "Workflow body")

        val withoutCatalog = SystemPrompts.withSkillsAndActive(base, listOf(skill), active, includeCatalog = false)
        assertFalse(withoutCatalog.contains("# Available Skills"), "目录清单按角色关闭后不应注入")
        assertFalse(withoutCatalog.contains("**csv**: Analyze CSV"), "目录行不得泄漏")
        assertTrue(withoutCatalog.contains("# Active Skill Workflows"), "已激活正文对所有角色保留")
        assertTrue(withoutCatalog.contains("## csv\n\nWorkflow body"), "SKILL.md 全文仍是本体")

        val withCatalog = SystemPrompts.withSkillsAndActive(base, listOf(skill), active, includeCatalog = true)
        assertTrue(withCatalog.contains("# Available Skills"), "默认目录清单仍可注入")
    }
}
