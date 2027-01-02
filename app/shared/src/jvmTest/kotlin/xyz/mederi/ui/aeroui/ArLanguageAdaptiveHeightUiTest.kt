// ui-test-policy: allow-height
package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import xyz.mederi.ui.aeroui.components.ArWrapTitle
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** 切语言后标题高度自适应：只做相对高度比较，不锁具体像素。 */
@OptIn(ExperimentalTestApi::class)
class ArLanguageAdaptiveHeightUiTest {

    private val shortTitle = "待办"
    private val longTitle =
        "Review the remaining workspace settings and confirm every pending task is recorded before the next scheduled sync begins."

    @Test
    fun shortTitleIsShorterThanLongTitleAtSameWidth() = runDesktopComposeUiTest(width = 600, height = 400) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column {
                    Box(modifier = Modifier.width(160.dp)) {
                        ArWrapTitle(text = shortTitle, modifier = Modifier.testTag("short-title"))
                    }
                    Box(modifier = Modifier.width(160.dp)) {
                        ArWrapTitle(text = longTitle, modifier = Modifier.testTag("long-title"))
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithTag("short-title").assertExists()
        onNodeWithTag("long-title").assertExists()
        onAllNodesWithTag("short-title").assertCountEquals(1)
        onAllNodesWithTag("long-title").assertCountEquals(1)

        val shortHeight = onNodeWithTag("short-title").fetchSemanticsNode().boundsInRoot.height
        val longHeight = onNodeWithTag("long-title").fetchSemanticsNode().boundsInRoot.height
        assertTrue(longHeight > shortHeight, "长标题在相同宽度下应比短标题更高")
    }

    @Test
    fun switchingLanguageChangesTitleHeight() = runDesktopComposeUiTest(width = 600, height = 400) {
        var setText: (String) -> Unit = {}
        setContent {
            ArTheme(ArThemeMode.DARK) {
                var text by remember { mutableStateOf(shortTitle) }
                setText = { text = it }
                Box(modifier = Modifier.width(160.dp)) {
                    ArWrapTitle(text = text, modifier = Modifier.testTag("live-title"))
                }
            }
        }
        waitForIdle()
        onNodeWithTag("live-title").assertExists()
        onAllNodesWithTag("live-title").assertCountEquals(1)
        val before = onNodeWithTag("live-title").fetchSemanticsNode().boundsInRoot.height

        setText(longTitle)
        waitForIdle()
        val after = onNodeWithTag("live-title").fetchSemanticsNode().boundsInRoot.height
        assertTrue(after > before, "切到长文案后标题高度应增加")

        setText(shortTitle)
        waitForIdle()
        val restored = onNodeWithTag("live-title").fetchSemanticsNode().boundsInRoot.height
        assertTrue(abs(restored - before) <= 0.5f, "切回原文案后标题高度应恢复")
    }
}
