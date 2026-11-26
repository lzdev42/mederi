package xyz.mederi.ui.aeroui

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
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

@OptIn(ExperimentalTestApi::class)
class ArConversationRunUiTest {
    @Test
    fun workConversationCanSteerStopAndResume() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val viewModel = ArWorkspaceViewModel()
        try {
            runDesktopComposeUiTest(width = 1440, height = 800) {
                setContent { ArMainScreen(viewModel, Modifier.testTag("conversation-run")) }
                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.sessions.isNotEmpty() }
                runOnIdle {
                    viewModel.processIntent(ArWorkspaceIntent.SelectSession(viewModel.uiState.value.sessions.first().id))
                }
                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.timeline.isNotEmpty() }
                val composer = onNode(hasSetTextAction())
                val send = onNode(hasContentDescription("发送") or hasContentDescription("Send"))
                val stop = onNode(hasContentDescription("停止生成") or hasContentDescription("Stop generating"))
                val approval = hasText("批准这一次") or hasText("Approve once")
                onNode(approval).assertIsDisplayed()
                capture("approval")

                composer.performTextInput("检查文档目录")
                send.performClick()
                waitUntil(timeoutMillis = 5_000) { viewModel.uiState.value.run.isRunning }
                stop.assertIsDisplayed()
                composer.performTextInput("同时检查 README")
                stop.assertDoesNotExist()
                send.assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 5_000) {
                    viewModel.uiState.value.timeline.any {
                        it is ArTimelineItem.Message && it.message.content == "同时检查 README"
                    }
                }
                stop.performClick()
                waitUntil(timeoutMillis = 5_000) { !viewModel.uiState.value.run.isRunning }
                stop.assertDoesNotExist()

                composer.performTextInput("/demo interrupt")
                send.performClick()
                waitUntil(timeoutMillis = 8_000) {
                    viewModel.uiState.value.run.feedback?.isStreamInterrupted == true
                }
                onNodeWithText("流式回复中断").assertIsDisplayed()
                val stream = hasScrollToIndexAction() and hasAnyDescendant(hasText("/demo interrupt"))
                onNode(stream).performScrollToIndex(viewModel.uiState.value.timeline.lastIndex)
                onNodeWithText("项目说明和文档目录已检查。", substring = true).assertIsDisplayed()
                capture("interruption")
                onNode(hasText("详细报告") or hasText("Details")).performClick()
                onNode(hasText("错误诊断报告") or hasText("Error diagnostic report")).assertIsDisplayed()
                onNodeWithText("演示 SSE 在收到结束帧前关闭。已收到的正文仍在对话中。").assertIsDisplayed()
                runOnIdle { viewModel.processIntent(ArWorkspaceIntent.CloseConversationDiagnostic) }
                onNode(hasText("继续") or hasText("Continue")).performClick()
                waitUntil(timeoutMillis = 5_000) {
                    val state = viewModel.uiState.value
                    state.run.feedback == null && state.timeline.any {
                        it is ArTimelineItem.Message && it.message.isFinalAnswer == true
                    }
                }
                onNodeWithText("流式回复中断").assertDoesNotExist()
            }
        } finally {
            viewModel.viewModelScope.cancel()
            Locale.setDefault(locale)
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        val output = System.getenv("ARUI_CONVERSATION_FEATURE_PREVIEW_DIR")?.let(::File) ?: return
        output.mkdirs()
        val image = onNodeWithTag("conversation-run").captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(output, "arui-conversation-$name.png"))
    }
}
