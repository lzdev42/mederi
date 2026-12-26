package xyz.mederi.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole
import java.io.File

/**
 * SystemPrompts.build / dynamicSuffix 行为测试：
 * 验证静态前缀不含动态段，动态段互斥规则正确，缓存前缀不变量成立。
 */
class SystemPromptsTest {

    @Test
    fun turnPromptsDoNotAdvertiseBrowserToolsOrCapabilities() {
        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).map { SystemPrompts.forSubagent(it) }
        // RENDERING 的 Display sizing 段是唯一允许的浏览器措辞（仅展示用 action=OPEN，非自动化）。
        val displaySizingRule = Regex("Display sizing:.*?(?=\\n# |\\z)", RegexOption.DOT_MATCHES_ALL)
        prompts.forEach { prompt ->
            val withoutDisplayRule = displaySizingRule.replace(prompt, "")
            assertFalse(
                withoutDisplayRule.contains("browser", ignoreCase = true),
                "通用角色的提示词除内置浏览器展示规则外不宣传浏览器，能力由实际工具声明提供"
            )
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

    /** C1：SHADOW_SNAPSHOT 段挂在主代理与执行器，研究员不挂。 */
    @Test
    fun shadowSnapshotMountedOnMainAndExecutorButNotResearcher() {
        val main = SystemPrompts.build(AgentMode.AUTONOMOUS, false)
        val executor = SystemPrompts.forSubagent(SubagentRole.EXECUTOR, false)
        val researcher = SystemPrompts.forSubagent(SubagentRole.RESEARCHER, false)

        listOf("main" to main, "executor" to executor).forEach { (role, prompt) ->
            assertTrue(prompt.contains("# Shadow Snapshots"), "$role profile must expose the Shadow Snapshots section")
            assertTrue(prompt.contains("shadow_restore"), "$role profile must mention shadow_restore rollback")
        }
        assertFalse(researcher.contains("# Shadow Snapshots"), "researcher profile must not expose Shadow Snapshots")
        assertFalse(researcher.contains("shadow_restore"), "researcher profile must not mention shadow_restore")

        recordC1("profiles-correct")
    }

    companion object {
        private val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        private val observationFile = File(repo, "core/build/shadow-trio-test.json")
        private val json = Json { prettyPrint = true }
        private val serializer = MapSerializer(String.serializer(), String.serializer())

        /** 只 put 键 C1，写前读合并，避免覆盖子任务 0/1 已落盘的 A1-A5、B1/B2。 */
        @Synchronized
        private fun recordC1(observed: String) {
            val merged = linkedMapOf<String, String>()
            if (observationFile.exists()) {
                runCatching { json.decodeFromString(serializer, observationFile.readText(Charsets.UTF_8)) }
                    .getOrNull()?.let { merged.putAll(it) }
            }
            merged["C1"] = observed
            val text = json.encodeToString(serializer, merged.toMap())
            observationFile.apply { parentFile?.mkdirs() }.writeText(text, Charsets.UTF_8)
            println("SHADOW_TRIO_JSON=$text")
        }
    }

    private fun String.countOccurrences(needle: String): Int =
        if (needle.isEmpty()) 0 else (0..length - needle.length).count { substring(it, it + needle.length) == needle }
}
