package xyz.mederi.ui.aeroui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.graphics.toAwtImage
import xyz.mederi.ui.aeroui.components.ArAssistantBubble
import xyz.mederi.ui.aeroui.components.ArUserBubble
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/** AeroUI 消息一键复制验收：用户/AI 气泡写原文到剪贴板，点击出现「已复制」反馈，空正文不出按钮。 */
@OptIn(ExperimentalTestApi::class)
class ArMessageCopyButtonTest {

    @OptIn(ExperimentalComposeUiApi::class)
    private class RecordingClipboard : Clipboard {
        var copied: String? = null

        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            copied = (clipEntry?.nativeClipEntry as? Transferable)
                ?.getTransferData(DataFlavor.stringFlavor) as? String
        }
    }

    @Test
    fun userBubbleCopiesExactContent() = withChineseLocale {
        val clipboard = RecordingClipboard()
        val text = "检查 **docs 目录**\n并汇报结果"
        runDesktopComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    ArTheme(ArThemeMode.DARK) {
                        ArUserBubble(msg = ArMessageItem(id = "u1", isUser = true, authorName = "你", content = text))
                    }
                }
            }
            onNodeWithTag("ar-message-copy").performClick()
            assertEquals(text, clipboard.copied)
            assertEquals(1, onAllNodesWithContentDescription("已复制").fetchSemanticsNodes().size)
            capture("user-bubble-copied.png")
        }
    }

    @Test
    fun assistantBubbleCopiesRawMarkdownAndHidesForEmptyBody() = withChineseLocale {
        val clipboard = RecordingClipboard()
        val raw = "**结论**：可用\n\n- 第一项\n- 第二项"
        runDesktopComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    ArTheme(ArThemeMode.DARK) {
                        ArAssistantBubble(msg = ArMessageItem(id = "a1", isUser = false, authorName = "Mederi", content = raw))
                    }
                }
            }
            onNodeWithTag("ar-message-copy").performClick()
            assertEquals(raw, clipboard.copied)
            assertEquals(1, onAllNodesWithContentDescription("已复制").fetchSemanticsNodes().size)
            capture("assistant-bubble-copied.png")
        }

        runDesktopComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalClipboard provides RecordingClipboard()) {
                    ArTheme(ArThemeMode.DARK) {
                        ArAssistantBubble(msg = ArMessageItem(id = "a2", isUser = false, authorName = "Mederi", content = ""))
                    }
                }
            }
            onNodeWithTag("ar-message-copy").assertDoesNotExist()
        }
    }

    private inline fun withChineseLocale(block: () -> Unit) {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(locale)
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        val dir = File("build/reports/arui-message-copy").apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "PNG", File(dir, name))
    }
}
