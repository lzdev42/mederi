package xyz.mederi.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.plan_version_label
import mederi.app.shared.generated.resources.plan_version_reapproval
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.theme.AppTheme
import xyz.mederi.ui.aeroui.components.ArPlanApprovalCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.components.PlanApprovalCard
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/** ST2 审批卡版本投影：老 UI 与 ArUI 都要显示「第 N 版 · 修订后待重新批准」，并留官方截图。 */
@OptIn(ExperimentalTestApi::class)
class PlanReapprovalCardUiTest {

    private fun SemanticsNodeInteractionsProvider.screenshot(tag: String, fileName: String) {
        val dir = File("build/reports/plan-reapproval-cards").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$fileName.png"),
        )
    }

    private val revisedPending = PlanApprovalRequest(
        id = "plan_st2",
        conversationId = "conv_st2",
        planPath = "plan.md",
        title = "修订计划",
        summary = "修订后等待重新批准",
        status = "PENDING",
        version = 2,
    )

    @Test
    fun legacyCardShowsRevisionVersion() = runComposeUiTest {
        val label = mutableStateOf("")
        setContent {
            AppTheme {
                label.value = if (revisedPending.version > 1) {
                    stringResource(Res.string.plan_version_reapproval, revisedPending.version)
                } else stringResource(Res.string.plan_version_label, revisedPending.version)
                Box(Modifier.width(360.dp)) {
                    PlanApprovalCard(
                        request = revisedPending,
                        onApprove = {},
                        onOpenInExtension = {},
                        modifier = Modifier.testTag("legacy-plan-card"),
                    )
                }
            }
        }
        onNodeWithText(label.value).assertIsDisplayed()
        screenshot("legacy-plan-card", "legacy-reapproval-v2")
    }

    @Test
    fun arCardShowsRevisionVersion() = runComposeUiTest {
        val label = mutableStateOf("")
        setContent {
            ArTheme {
                label.value = if (revisedPending.version > 1) {
                    stringResource(Res.string.plan_version_reapproval, revisedPending.version)
                } else stringResource(Res.string.plan_version_label, revisedPending.version)
                Box(Modifier.width(360.dp)) {
                    ArPlanApprovalCard(
                        request = revisedPending,
                        submitting = false,
                        failed = false,
                        onView = {},
                        onDecision = {},
                        modifier = Modifier.testTag("ar-plan-card"),
                    )
                }
            }
        }
        onNodeWithText(label.value).assertIsDisplayed()
        screenshot("ar-plan-card", "ar-reapproval-v2")
    }
}
