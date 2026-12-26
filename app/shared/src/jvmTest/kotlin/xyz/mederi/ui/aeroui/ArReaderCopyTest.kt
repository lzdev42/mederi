package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import xyz.mederi.ui.aeroui.components.ArAssistantBubble
import xyz.mederi.ui.aeroui.mvi.ArDocumentReaderState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockToolPane
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.util.readPlainTextFromClip

/**
 * ArUI 阅读器「复制全文」+ 助理气泡流式结构图折叠栏隐藏验收。
 *
 * 观测写入 build/test-obs/（Gradle Test cwd = app/shared）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderCopyTest {

    private val fixture = "# Title\n\n```mermaid\ngraph TD\nA-->B\n```\n\nTail."

    private val readerDock = ArDockUiState(
        tool = ArDockTool.READER,
        readerDocument = ArDocumentReaderState.Content(
            document = ArDocumentRef(
                projectId = "proj_t",
                docId = "doc_t",
                title = "T",
                path = "p.md",
                mimeType = "text/markdown",
                lineCount = 1,
                charCount = 1,
            ),
            markdown = fixture,
        ),
    )

    @OptIn(ExperimentalComposeUiApi::class)
    private class FakeClipboard : Clipboard {
        var copiedEntry: ClipEntry? = null

        override suspend fun getClipEntry(): ClipEntry? = copiedEntry

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            copiedEntry = clipEntry
        }
    }

    @Test
    fun readerCopyButton() = runDesktopComposeUiTest {
        val clipboard = FakeClipboard()
        setReaderContent(clipboard, readerDock)
        waitForIdle()
        val count = onAllNodesWithTag("ar-dock-reader-copy").fetchSemanticsNodes().size
        writeObservation("READER_COPY_BUTTON", count)
        assertEquals(1, count)
    }

    @Test
    fun readerCopyHasFence() = runDesktopComposeUiTest {
        val clipboard = FakeClipboard()
        setReaderContent(clipboard, readerDock)
        waitForIdle()
        onNodeWithTag("ar-dock-reader-copy").performClick()
        waitUntil(timeoutMillis = 3_000) { clipboard.copiedEntry != null }
        val copied = runBlocking { readPlainTextFromClip(clipboard.copiedEntry) }
        val hasFence = if (copied?.contains("```mermaid") == true) 1 else 0
        writeObservation("READER_COPY_HAS_FENCE", hasFence)
        assertEquals(1, hasFence)
    }

    @Test
    fun readerCopyButtonHiddenFiles() = runDesktopComposeUiTest {
        val clipboard = FakeClipboard()
        setReaderContent(clipboard, ArDockUiState(tool = ArDockTool.FILES))
        waitForIdle()
        val count = onAllNodesWithTag("ar-dock-reader-copy").fetchSemanticsNodes().size
        writeObservation("READER_COPY_BUTTON_HIDDEN_FILES", count)
        assertEquals(0, count)
    }

    @Test
    fun bubbleStreamingBarHidden() = runDesktopComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArAssistantBubble(
                    ArMessageItem(
                        id = "m1",
                        isUser = false,
                        authorName = "AI",
                        content = "```mermaid\ngraph TD\nA-->B\n```",
                        isStreaming = true,
                    )
                )
            }
        }
        waitForIdle()
        val count = onAllNodesWithTag("ink-diagram-bar").fetchSemanticsNodes().size
        writeObservation("BUBBLE_STREAMING_BAR_HIDDEN", count)
        assertEquals(0, count)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun ComposeUiTest.setReaderContent(clipboard: FakeClipboard, dock: ArDockUiState) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    ArDockToolPane(
                        dock = dock,
                        sessionId = "sess-test",
                        reducedMotion = true,
                        onIntent = {},
                        modifier = Modifier.size(800.dp, 900.dp),
                    )
                }
            }
        }
    }
}

/** Gradle Test 的 cwd 是 app/shared/，所以相对路径落在 app/shared/build/test-obs/。 */
private fun writeObservation(id: String, value: Any) {
    val dir = File("build/test-obs").apply { mkdirs() }
    val jsonValue = if (value is String) "\"${escapeJson(value)}\"" else value.toString()
    File(dir, "$id.json").writeText("{\"$id\":$jsonValue}\n", Charsets.UTF_8)
}

private fun escapeJson(value: String): String = value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r")
    .replace("\t", "\\t")
