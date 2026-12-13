package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.subagentui_status_completed
import mederi.app.shared.generated.resources.tool_action_run_target
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/** 工具行头部布局契约：标题吃满可用宽度（不再 200dp 截断），状态文案不被右侧箭头压住。 */
@OptIn(ExperimentalTestApi::class)
class ArTimelineToolRowLayoutTest {

    @Test
    fun toolRowTitleFillsWidthAndStatusStaysBeforeArrow() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                val longCommand = "/Users/liuzhe/Projects/mederi/某个很长的路径/very-long-command-name.sh --with-long-flag"
                var density = 1f
                var title = ""
                var status = ""
                var expandDescription = ""
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        density = LocalDensity.current.density
                        title = stringResource(Res.string.tool_action_run_target, longCommand)
                        status = stringResource(Res.string.subagentui_status_completed)
                        expandDescription = stringResource(Res.string.worktrace_expand)
                        Box(Modifier.width(600.dp).testTag("tool-row-container")) {
                            ArTimelineToolRow(
                                tool = ToolCallUi(
                                    id = "t1",
                                    name = "run_command",
                                    target = longCommand,
                                    state = ToolCallState.Completed(
                                        input = mapOf("command" to longCommand),
                                        output = "ok",
                                    ),
                                ),
                            )
                        }
                    }
                }
                waitForIdle()

                // boundsInRoot 为像素坐标，换算成 dp 后再与布局阈值比较。
                val titleBounds = onNodeWithText(title, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val statusBounds = onNodeWithText(status, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val arrowBounds = onNodeWithContentDescription(expandDescription, useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val titleWidthDp = titleBounds.width / density
                val gapTitleToStatusDp = (statusBounds.left - titleBounds.right) / density
                val gapStatusToArrowDp = (arrowBounds.left - statusBounds.right) / density

                println(
                    "TOOLROW_LAYOUT: titleWidth=$titleWidthDp dp, " +
                        "gapTitleToStatus=$gapTitleToStatusDp dp, gapStatusToArrow=$gapStatusToArrowDp dp",
                )
                assertTrue(titleWidthDp > 200f, "标题宽度应突破旧的 200dp 限宽（实测 $titleWidthDp dp）")
                assertTrue(
                    gapTitleToStatusDp <= 8f,
                    "标题右缘应紧贴状态文案左缘（间距 ≤ SpacingSm=8dp，实测 $gapTitleToStatusDp dp）",
                )
                assertTrue(
                    statusBounds.right <= arrowBounds.left + 1f,
                    "状态文案右缘不得超过右侧箭头左缘（实测距箭头 $gapStatusToArrowDp dp）",
                )

                val dir = File("/Users/liuzhe/Projects/mederi/temp/artifacts").apply { mkdirs() }
                ImageIO.write(
                    onNodeWithTag("tool-row-container").captureToImage().toAwtImage(),
                    "png",
                    File(dir, "toolrow-after.png"),
                )
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
