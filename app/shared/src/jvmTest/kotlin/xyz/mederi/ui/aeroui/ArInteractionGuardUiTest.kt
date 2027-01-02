package xyz.mederi.ui.aeroui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSendStopButton

/** 发送 / 停止按钮的交互守卫：禁用态不触发回调，启用态只触发对应回调一次。 */
@OptIn(ExperimentalTestApi::class)
class ArInteractionGuardUiTest {

    @Test
    fun emptyDraftClickDoesNothing() = runDesktopComposeUiTest(width = 400, height = 200) {
        var sendCount = 0
        var stopCount = 0
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArSendStopButton(
                    hasContent = false,
                    isRunning = false,
                    onSend = { sendCount++ },
                    onStop = { stopCount++ },
                    modifier = Modifier.testTag("send-stop"),
                )
            }
        }
        waitForIdle()
        onNodeWithTag("send-stop").assertExists()
        onAllNodesWithTag("send-stop").assertCountEquals(1)
        onNodeWithTag("send-stop").performClick()
        onNodeWithTag("send-stop").performClick()
        waitForIdle()
        assertEquals(0, sendCount)
        assertEquals(0, stopCount)
    }

    @Test
    fun sendWithContentFiresExactlyOnce() = runDesktopComposeUiTest(width = 400, height = 200) {
        var sendCount = 0
        var stopCount = 0
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArSendStopButton(
                    hasContent = true,
                    isRunning = false,
                    onSend = { sendCount++ },
                    onStop = { stopCount++ },
                    modifier = Modifier.testTag("send-stop"),
                )
            }
        }
        waitForIdle()
        onNodeWithTag("send-stop").assertExists()
        onAllNodesWithTag("send-stop").assertCountEquals(1)
        onNodeWithTag("send-stop").performClick()
        waitForIdle()
        assertEquals(1, sendCount)
        assertEquals(0, stopCount)
    }

    @Test
    fun runningWithoutDraftStopsInsteadOfSending() = runDesktopComposeUiTest(width = 400, height = 200) {
        var sendCount = 0
        var stopCount = 0
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArSendStopButton(
                    hasContent = false,
                    isRunning = true,
                    onSend = { sendCount++ },
                    onStop = { stopCount++ },
                    modifier = Modifier.testTag("send-stop"),
                )
            }
        }
        waitForIdle()
        onNodeWithTag("send-stop").assertExists()
        onAllNodesWithTag("send-stop").assertCountEquals(1)
        onNodeWithTag("send-stop").performClick()
        waitForIdle()
        assertEquals(1, stopCount)
        assertEquals(0, sendCount)
    }
}
