package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.ui.aeroui.board.ArProjectCenterPane
import xyz.mederi.ui.aeroui.board.computeProjectCenterDashboard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import androidx.compose.ui.test.assertCountEquals

/** ST3 项目中心「作废待批」徽标 + 拒绝后不重复申请提示词约束。观测写 build/plan-void-center-obs.json。 */
@OptIn(ExperimentalTestApi::class)
class PlanVoidCenterUiTest {

    private companion object {
        val observationFile = File("build/plan-void-center-obs.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        val VOID_PENDING_PLAN = ProjectPlanItem(
            id = "plan_void_center_1",
            title = "计划中心作废待批验证",
            version = 2,
            status = "IN_PROGRESS",
            summary = "执行中且有待批作废请求",
            updatedAt = 0L,
            subtasks = emptyList(),
            sessionId = "session-void-center",
            voidRequestPending = true,
        )
    }

    @Test
    // 改写：去掉徽标文案兜底匹配，改为作废待批徽标 testTag 计数断言
    fun st3_project_center_void_badge() = runComposeUiTest {
        val dashboard = computeProjectCenterDashboard(emptyList(), listOf(VOID_PENDING_PLAN))
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.size(900.dp, 1600.dp)) {
                    ArProjectCenterPane(
                    docCenterItems = emptyList(),
                    plans = listOf(VOID_PENDING_PLAN),
                    dashboard = dashboard,
                    projectUsage = null,
                    projectUsageLoading = false,
                    projectUsageError = null,
                    onOpenDocument = {},
                    onCreateDocument = {},
                    onOpenPlan = {},
                    onOpenRequirement = {},
                    onOpenQuestion = { _, _ -> },
                        onRetryUsage = {},
                    )
                }
            }
        }
        val badgeByTag = onAllNodesWithTag("ar-project-center-void-pending", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
        onAllNodesWithTag("ar-project-center-void-pending", useUnmergedTree = true).assertCountEquals(1)
        val badgePresent = badgeByTag
        assertTrue(badgePresent, "执行中计划的作废待批徽标必须真实渲染")
        record("st3_project_center_void_badge", if (badgePresent) "PRESENT" else "ABSENT")
    }

    @Test
    fun st3_prompt_no_repeat_after_reject() {
        val suffix = SystemPrompts.activePlansSuffix(listOf("#p1 Example | IN_PROGRESS | summary"))
        val hasDeclinedVoidConstraint = suffix.contains("declined", ignoreCase = true) &&
            suffix.contains("do not request the void again for the same plan", ignoreCase = true) &&
            suffix.contains("unless the user asks for it", ignoreCase = true)
        assertTrue(hasDeclinedVoidConstraint, "活跃计划段必须包含拒绝后不重复申请作废的约束")
        record("st3_prompt_no_repeat_after_reject", if (hasDeclinedVoidConstraint) "PRESENT" else "ABSENT")
    }
}
