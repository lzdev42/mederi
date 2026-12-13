package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole

/**
 * SystemPrompts.build / dynamicSuffix 行为测试：
 * 验证静态前缀不含动态段，动态段互斥规则正确，缓存前缀不变量成立。
 */
class SystemPromptsTest {

    @Test
    fun turnPromptsDoNotAdvertiseBrowserToolsOrCapabilities() {
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        prompts.forEach { prompt ->
            assertFalse(prompt.contains("browser", ignoreCase = true), "通用角色的提示词不宣传浏览器，能力由实际工具声明提供")
        }
    }

    @Test
    fun build_doesNotContainDynamicSections() {
        val prompt = SystemPrompts.build(AgentMode.APPROVAL)
        assertFalse(prompt.contains("# Active Plan"), "build() 不应包含 Active Plan 段")
        assertFalse(prompt.contains("# Current Todo"), "build() 不应包含 Current Todo 段")
    }

    @Test
    fun dynamicSuffix_appendPlan() {
        val result = SystemPrompts.dynamicSuffix("## Plan\n- s1", null)
        assertTrue(result.contains("# Active Plan"), "有 plan 时应包含 Active Plan 段")
        assertTrue(result.contains("## Plan"), "应包含 plan 内容")
        assertFalse(result.contains("# Current Todo"), "有 plan 时不应包含 Current Todo 段")
    }

    @Test
    fun dynamicSuffix_appendTodo() {
        val result = SystemPrompts.dynamicSuffix(null, "- item")
        assertTrue(result.contains("# Current Todo"), "无 plan 有 todo 时应挂 Current Todo 段")
        assertTrue(result.contains("- item"), "应包含 todo 内容")
        assertFalse(result.contains("# Active Plan"), "无 plan 时不应包含 Active Plan 段")
    }

    @Test
    fun dynamicSuffix_mutualExclusion() {
        val result = SystemPrompts.dynamicSuffix("plan", "- todo")
        assertTrue(result.contains("# Active Plan"), "有 plan 时应挂 plan")
        assertFalse(result.contains("# Current Todo"), "互斥：有 plan 就不挂 todo")
    }

    @Test
    fun dynamicSuffix_bothNull_returnsEmpty() {
        assertEquals("", SystemPrompts.dynamicSuffix(null, null))
    }

    @Test
    fun dynamicSuffix_blankTodo_returnsEmpty() {
        assertEquals("", SystemPrompts.dynamicSuffix(null, "  "))
    }

    @Test
    fun dispatchEndTurnGuidance_isOwnedByAssistantPromptAndToolDescriptions() {
        val guidance = SystemPrompts.DISPATCH_END_TURN_GUIDANCE
        val assistant = SystemPrompts.forAssistantMain()
        assertTrue(assistant.contains(guidance), "助理提示词必须持有派发后结束 turn 的措辞")
        assertEquals(1, assistant.countOccurrences(guidance), "同一提示词内不应重复派发纪律")
        listOf(
            SystemPrompts.build(AgentMode.APPROVAL),
            SystemPrompts.forSubagent(SubagentRole.EXECUTOR),
            SystemPrompts.forSubagent(SubagentRole.RESEARCHER),
        ).forEach { prompt ->
            assertFalse(prompt.contains(guidance), "静态骨架不再重复工具描述中的派发纪律")
        }
    }

    @Test
    fun allTurnPromptsAreEnglishOnly() {
        val cjk = Regex("[\\u3400-\\u9fff\\u3000-\\u303f]")
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(
                SystemPrompts.forAssistantMain(),
                SystemPrompts.forSubagent(SubagentRole.EXECUTOR),
                SystemPrompts.forSubagent(SubagentRole.RESEARCHER),
            )
        prompts.forEach { prompt ->
            assertFalse(cjk.containsMatchIn(prompt), "进入模型上下文的提示词不应含中文渲染段名")
        }
    }

    private fun String.countOccurrences(needle: String): Int =
        if (needle.isEmpty()) 0 else (0..length - needle.length).count { substring(it, it + needle.length) == needle }
}
