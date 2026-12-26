package xyz.mederi.ui.workspace

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.*
import xyz.mederi.theme.AppTheme
import xyz.mederi.ui.WorkspacePresenter
import xyz.mederi.ui.appstate.ProjectPermissionState
import xyz.mederi.ui.components.PermissionPlanSelectorContent
import xyz.mederi.ui.components.WorkspaceSelectorContent

@OptIn(ExperimentalTestApi::class)
class WorkspaceControlsTest {

    private fun SemanticsNodeInteraction.assertWidthAtMost(max: Dp, density: Float): SemanticsNodeInteraction {
        assertTrue(fetchSemanticsNode().boundsInRoot.width <= max.value * density + 1f)
        return this
    }

    @Test
    fun keepsPermissionAndPlanControlsCompactAndIndependent() = runComposeUiTest {
        val state = ProjectPermissionState(projectId = "p1", settings = SandboxSettings())
        val executions = mutableListOf<ExecutionPermissionMode>()
        val plans = mutableListOf<AgentMode>()
        var sandboxLabel = ""
        var planLabel = ""
        var fullAccess = ""
        var manualApprove = ""
        var density = 1f

        setContent {
            AppTheme {
                density = LocalDensity.current.density
                fullAccess = stringResource(Res.string.settings_sandbox_full_access)
                manualApprove = stringResource(Res.string.plan_approval_manual)
                sandboxLabel = stringResource(
                    Res.string.composer_sandbox_mode, stringResource(Res.string.settings_sandbox_needs_approval)
                )
                planLabel = stringResource(
                    Res.string.composer_plan_approval_mode, stringResource(Res.string.plan_approval_automatic)
                )

                FlowRow(Modifier.width(320.dp)) {
                    PermissionPlanSelectorContent(
                        state = state,
                        planMode = AgentMode.AUTONOMOUS,
                        onExecution = { executions.add(it) },
                        onPlan = { plans.add(it) },
                        onReload = {},
                        onProjectSettings = {}
                    )
                }
            }
        }

        onNodeWithText(sandboxLabel).assertIsDisplayed().assertWidthAtMost(320.dp, density)
        onNodeWithText(planLabel).assertIsDisplayed().assertWidthAtMost(320.dp, density)
        onNodeWithText(sandboxLabel).performClick()
        onNodeWithText(manualApprove).assertDoesNotExist()

        // 点击更改执行权限为完全访问，计划模式不改变
        onNodeWithText(fullAccess).performClick()
        runOnIdle {
            assertEquals(listOf(ExecutionPermissionMode.FULL_ACCESS), executions)
            assertTrue(plans.isEmpty())
        }

        // 打开计划菜单，选择手动审批。
        onNodeWithText(planLabel).performClick()
        onNodeWithText(fullAccess).assertDoesNotExist()
        onNodeWithText(manualApprove).performClick()
        runOnIdle {
            assertEquals(listOf(AgentMode.APPROVAL), plans)
            assertEquals(1, executions.size)
        }
    }

}
