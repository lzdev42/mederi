package xyz.mederi.prompt

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 提示词骨架契约观测：写 `core/build/prompt-skeleton-observations.json` 的固定键。
 *
 * 骨架只承载协作规则；工具用法、系统化汇报强制、看板粘连与 WORKER 角色的移除都在此锁定。
 * 观测文件写法参照 `xyz.mederi.koog.ActivePlanSuffixContractTest`。
 */
class PromptSkeletonContractTest {

    companion object {
        private val observationFile = File("build/prompt-skeleton-observations.json")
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
    fun skeletonContract() {
        val approval = SystemPrompts.build(AgentMode.APPROVAL)
        val autonomous = SystemPrompts.build(AgentMode.AUTONOMOUS)
        val researcher = SystemPrompts.forSubagent(SubagentRole.RESEARCHER)

        val staticChars = approval.length
        val applyPatch = approval.countOccurrences("apply_patch")
        val checkCommand = approval.countOccurrences("checkCommand")
        val reportMandate = approval.countOccurrences("systematic report", ignoreCase = true)
        val autonomousAutoApproved = autonomous.countOccurrences("auto-approved")
        val approvalAutoApproved = approval.countOccurrences("auto-approved")
        val researcherDelivery = researcher.countOccurrences("Delivery Surface")
        val composed = SystemPrompts.composeSystemPrompt(
            base = "base",
            kanban = "- [需求] #x 样例\n",
            environment = "",
            planTodo = "",
            planLast = false,
            activePlans = "",
        )
        val kanbanSeparated = composed.contains("\n\n- [")
        // WORKER 枚举值已删除，forSubagent 的 WORKER 分支随之消失——结构性保证不再生成该提示词。
        val workerRemoved = SubagentRole.entries.none { it.name == "WORKER" }
        val vlrInMain = approval.countOccurrences("vlr")
        val htmlPrototypeInMain = approval.countOccurrences("HTML prototype")
        val reportingInMain = approval.contains("how it was verified")

        record("SK1_main_static_chars", staticChars.toString())
        record("SK2_main_zero_apply_patch", applyPatch.toString())
        record("SK3_main_zero_checkCommand", checkCommand.toString())
        record("SK4_main_zero_report_mandate", reportMandate.toString())
        record("SK5_autonomous_auto_approved", autonomousAutoApproved.toString())
        record("SK6_approval_no_auto_approved", approvalAutoApproved.toString())
        record("SK7_researcher_zero_delivery", researcherDelivery.toString())
        record("SK8_kanban_separator", kanbanSeparated.toString())
        record("SK9_worker_prompt_removed", if (workerRemoved) "removed" else "not_removed")
        record("SK10_vlr_in_main", vlrInMain.toString())
        record("SK12_html_prototype_in_main", htmlPrototypeInMain.toString())
        record("SK11_reporting_in_main", reportingInMain.toString())

        assertTrue(staticChars > 0, "主代理骨架不得为空")
        assertEquals(0, applyPatch, "工具用法不得常驻静态骨架")
        assertEquals(0, checkCommand, "计划验证工具说明不得常驻静态骨架")
        assertEquals(0, reportMandate, "系统化汇报强制不得常驻静态骨架")
        assertEquals(1, autonomousAutoApproved, "AUTONOMOUS 变体必须且只能声明一次 auto-approved")
        assertEquals(0, approvalAutoApproved, "APPROVAL 变体不得出现 auto-approved")
        assertEquals(0, researcherDelivery, "研究者不得挂载交付面整段")
        assertTrue(kanbanSeparated, "看板段必须以空行与顶层标题起始: $composed")
        assertTrue(workerRemoved, "WORKER 角色必须从枚举移除（提示词分支随之消失）")
        assertTrue(vlrInMain >= 1, "vlr 竖排渲染规则必须常驻主代理骨架（无工具承载，只有提示词）")
        assertTrue(htmlPrototypeInMain >= 1, "html 原型活 webview 渲染规则必须常驻主代理骨架（无工具承载，只有提示词）")
        assertTrue(reportingInMain, "验收汇报四要素格式必须常驻主代理骨架（无工具承载，只有提示词）")
    }
}
