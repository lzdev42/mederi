package xyz.mederi.prompt

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Todo 提示词契约观测：写 `core/build/todo-prompt-observations.json` 的固定键。
 *
 * update_todo 使用规则常驻主代理静态骨架，动态段只保留列表数据。
 */
class TodoPromptContractTest {

    companion object {
        private val observationFile = File("build/todo-prompt-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private fun String.countOccurrences(needle: String, ignoreCase: Boolean = false): Int {
            var count = 0
            var idx = indexOf(needle, ignoreCase = ignoreCase)
            while (idx >= 0) {
                count++
                idx = indexOf(needle, startIndex = idx + needle.length, ignoreCase = ignoreCase)
            }
            return count
        }
    }

    @Test
    fun todoPromptContract() {
        val approval = SystemPrompts.build(AgentMode.APPROVAL)
        val autonomous = SystemPrompts.build(AgentMode.AUTONOMOUS)
        val executor = SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        val researcher = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)
        val assistantMain = SystemPrompts.forAssistantMain()
        val dynamic = SystemPrompts.dynamicSuffix(null, "- [PENDING] x")

        val ruleAnchor = "track the steps with the update_todo tool"
        val tp1 = (approval.countOccurrences(ruleAnchor) + autonomous.countOccurrences(ruleAnchor)).toString()
        val tp2 = (executor.countOccurrences(ruleAnchor) +
            researcher.countOccurrences(ruleAnchor) +
            assistantMain.countOccurrences(ruleAnchor)).toString()
        val tp3 = dynamic.countOccurrences("Keep it current via update_todo").toString()
        val tp4 = approval.countOccurrences("mark it failed and append a corrective item").toString()
        val tp5 = (dynamic.contains("# Current Todo") && dynamic.contains("- [PENDING] x")).toString()
        val tp6 = approval.countOccurrences("apply_patch").toString()
        val tp7 = dynamic.countOccurrences("primary task tracker").toString()
        val tp8 = Regex("[\\u3400-\\u9fff]").containsMatchIn(approval).toString()

        record("TP1_main_rule_count", tp1)
        record("TP2_non_main_rule_hits", tp2)
        record("TP3_dynamic_rules_removed", tp3)
        record("TP4_rule_has_failed_recovery", tp4)
        record("TP5_todo_section_still_mounted", tp5)
        record("TP6_guardrail_main_zero_apply_patch", tp6)
        record("TP7_dynamic_segment_has_progress_line_free", tp7)
        record("TP8_main_static_has_no_cjk", tp8)

        assertEquals("2", tp1)
        assertEquals("0", tp2)
        assertEquals("0", tp3)
        assertEquals("1", tp4)
        assertEquals("true", tp5)
        assertEquals("0", tp6)
        assertEquals("0", tp7)
        assertEquals("false", tp8)
    }
}
