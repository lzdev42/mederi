package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mederi.skills.domain.SkillInfo

/**
 * skills 目录全员化的提示词装配测试（原 AgentCapabilitiesTest 随历史能力表退役而改写）。
 *
 * 新判定：工作角色一律有 skills 目录清单，助理主代理（纯聊天面）除外；
 * 已激活 skill 全文对所有角色一律注入——那是 load_skill 的产出本体。
 * MCP 的等价判定由 McpLazyContractTest 的 ML3 锁定（mcp_catalog 全员挂）。
 */
class SystemPromptsSkillsTest {

    @Test
    fun workRolesAlwaysGetSkillCatalog_assistantMainDoesNot() {
        val skill = SkillInfo(name = "csv", description = "Analyze CSV", location = "/skills/csv/SKILL.md")
        val work = SystemPrompts.withSkillsForRole("BASE", listOf(skill), emptyList(), isAssistantMain = false)
        assertTrue("# Available Skills" in work, "工作角色必须拿到 skills 目录")
        assertTrue("**csv**: Analyze CSV" in work)

        val assistant = SystemPrompts.withSkillsForRole("BASE", listOf(skill), emptyList(), isAssistantMain = true)
        assertFalse("# Available Skills" in assistant, "助理主代理不得拿 skills 目录")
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
