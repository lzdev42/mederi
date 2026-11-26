package xyz.mederi.ui.aeroui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArWorkspaceDockTest {
    @Test
    fun workSessionDockKeepsTheConversationBetweenTheToolPanes() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val viewModel = ArWorkspaceViewModel()
        try {
            runDesktopComposeUiTest(width = 1600, height = 840) {
                setContent {
                    ArMainScreen(viewModel, Modifier.testTag("workspace-dock"))
                }
                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.sessions.isNotEmpty() }
                runOnIdle {
                    viewModel.processIntent(ArWorkspaceIntent.SelectSession(viewModel.uiState.value.sessions.first().id))
                }
                val terminal = (hasText("终端") or hasText("Terminal")) and hasClickAction()
                val resources = (hasText("资源") or hasText("Resources")) and hasClickAction()
                val browser = (hasText("浏览器") or hasText("Browser")) and hasClickAction()
                val close = onNode(hasContentDescription("关闭工具") or hasContentDescription("Close tool"))

                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.timeline.isNotEmpty() }
                onNodeWithText("活跃会话").assertIsDisplayed()
                onNode(hasContentDescription("新会话") or hasContentDescription("New session")).assertDoesNotExist()
                onNode(hasContentDescription("重命名会话") or hasContentDescription("Rename session")).assertDoesNotExist()
                onNode(hasContentDescription("删除会话") or hasContentDescription("Delete session")).assertDoesNotExist()

                onNode(hasSetTextAction()).performTextInput("保留这条草稿")
                val composerBottomBeforeStreamExpand = onNode(hasText("展开") or hasText("Expand"))
                    .fetchSemanticsNode().boundsInRoot.bottom
                onNode(terminal).performClick()
                val command = onNode(
                    hasContentDescription("输入命令并按回车") or hasContentDescription("Enter a command and press Return"),
                )
                command.performTextInput("help")
                command.performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.dock.snapshot.terminalLines.any { it == "$ help" } }
                command.assertIsDisplayed()
                val entryTop = onNode(terminal).fetchSemanticsNode().boundsInRoot.top
                assertTrue(command.fetchSemanticsNode().boundsInRoot.bottom <= entryTop)
                capture("terminal")
                onNode(terminal).performClick()
                command.assertDoesNotExist()

                onNode(resources).performClick()
                onNodeWithText("README.md").assertIsDisplayed()
                onNodeWithText("上下文占用").assertIsDisplayed()
                close.assertDoesNotExist()
                onNodeWithText("ui").performClick()
                onNodeWithText("ArTopBar.kt").assertIsDisplayed()
                close.assertDoesNotExist()
                capture("explorer")
                onNodeWithText("ArTopBar.kt").performClick()
                close.assertIsDisplayed()
                onNodeWithText("资源查看器").assertIsDisplayed()
                val handle = onNode(hasContentDescription("调整右侧面板宽度") or hasContentDescription("Resize right panel"))
                val beforeDrag = handle.fetchSemanticsNode().boundsInRoot.left
                handle.performTouchInput { swipe(center, center - Offset(110f, 0f)) }
                val afterDrag = handle.fetchSemanticsNode().boundsInRoot.left
                assertTrue(afterDrag < beforeDrag - 40f)
                capture("files")
                close.performClick()
                onNodeWithText("README.md").assertIsDisplayed()
                onNodeWithText("上下文占用").assertIsDisplayed()

                // 收起资源侧栏后，测试对话流折叠变更卡片与多 Tab Diff 审阅
                onAllNodes(resources).onLast().performClick()
                onNodeWithText("活跃会话").assertIsDisplayed()

                val turnDiff = (hasText("本轮变更", substring = true) or hasText("Turn changes", substring = true))
                onNodeWithText("+3").assertIsDisplayed()
                onNodeWithText("-2").assertIsDisplayed()
                onNodeWithText("docs/resources.md").assertDoesNotExist()

                // 逐帧展开对话流卡片，确认底部输入框底边锚定不变、不发生向下挤压再回弹
                mainClock.autoAdvance = false
                onNode(turnDiff).performClick()
                repeat(12) {
                    mainClock.advanceTimeByFrame()
                    val currentBottom = onNode(hasText("展开") or hasText("Expand"))
                        .fetchSemanticsNode().boundsInRoot.bottom
                    assertTrue(
                        kotlin.math.abs(currentBottom - composerBottomBeforeStreamExpand) <= 1f,
                        "Composer bottom shifted while expanding stream accordion: expected ~$composerBottomBeforeStreamExpand, got $currentBottom",
                    )
                }
                mainClock.autoAdvance = true
                waitForIdle()

                onNodeWithText("ui/ArTopBar.kt").assertIsDisplayed()
                onNodeWithText("+2").assertIsDisplayed()
                onNodeWithText("docs/resources.md").assertIsDisplayed()
                onNodeWithText("+1").assertIsDisplayed()
                onAllNodesWithText("-1").assertCountEquals(2)

                // 点击变更文件：只打开右侧多 Tab Diff 审阅，不打开左侧资源管理器
                onNodeWithText("docs/resources.md").performClick()
                close.assertIsDisplayed()
                onNodeWithText("变更审阅").assertIsDisplayed()
                onNodeWithText("上下文占用").assertDoesNotExist()
                onNodeWithText("活跃会话").assertIsDisplayed()
                val draft = onNodeWithText("保留这条草稿").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val secondDiff = onNodeWithText("Process memory and JVM heap are shown separately.", substring = true)
                    .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(draft.right < secondDiff.left)

                // 切换多 Tab
                onNodeWithText("ArTopBar.kt").assertIsDisplayed().performClick()
                onNodeWithText("    showResource(\"Process memory\", rss)").assertIsDisplayed()
                capture("diff")
                close.performClick()
                onNodeWithText("上下文占用").assertIsDisplayed()
                onNodeWithText("保留这条草稿").assertIsDisplayed()

                onNode(browser).performClick()
                onNodeWithText("Mederi · Resource dashboard").assertIsDisplayed()
                onNodeWithText("活跃会话").assertIsDisplayed()
                close.assertIsDisplayed()
                val address = onNode(hasContentDescription("输入网址") or hasContentDescription("Enter a URL"))
                address.performTextReplacement("https://mederi.example/notes")
                address.performKeyInput { pressKey(Key.Enter) }
                waitUntil(timeoutMillis = 5_000) {
                    viewModel.uiState.value.dock.snapshot.browser?.address == "https://mederi.example/notes"
                }
                onNode(hasContentDescription("返回") or hasContentDescription("Back")).performClick()
                waitUntil(timeoutMillis = 5_000) {
                    viewModel.uiState.value.dock.snapshot.browser?.address == "https://mederi.example/resources"
                }
                onNodeWithText("自动化记录", substring = true).assertDoesNotExist()
                capture("browser")
                onNode(hasContentDescription("前进") or hasContentDescription("Forward")).performClick()
                waitUntil(timeoutMillis = 5_000) {
                    viewModel.uiState.value.dock.snapshot.browser?.address == "https://mederi.example/notes"
                }
                onNodeWithText("Resource notes").assertIsDisplayed()
                address.performTextReplacement("https://mederi.example/unsent")
                onNode(hasContentDescription("刷新") or hasContentDescription("Reload")).performClick()
                onNodeWithText("https://mederi.example/notes").assertIsDisplayed()
                close.performClick()
                onNodeWithText("保留这条草稿").assertIsDisplayed()

                onNode(terminal).performClick()
                onNodeWithText("$ help").assertIsDisplayed()
            }
        } finally {
            viewModel.viewModelScope.cancel()
            Locale.setDefault(locale)
        }
    }

    private fun ComposeUiTest.capture(tool: String) {
        val directory = System.getenv("ARUI_DOCK_PREVIEW_DIR")?.let(::File) ?: return
        directory.mkdirs()
        ImageIO.write(onNodeWithTag("workspace-dock").captureToImage().toAwtImage(), "png", File(directory, "arui-dock-$tool.png"))
    }
}
