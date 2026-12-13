package xyz.emuci.markdown.renderer

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.emuci.inkcompose.MarkdownView
import java.awt.datatransfer.DataFlavor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class DiagramSourceBarTest {
    @Test
    fun bar_collapsed_has_no_code() = runComposeUiTest {
        val clipboard = recordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MarkdownView(
                    content = MERMAID,
                    modifier = Modifier.size(480.dp, 800.dp),
                    enableScrollOverride = false,
                )
            }
        }
        awaitBar()
        val count = onAllNodesWithTag("ink-diagram-code").fetchSemanticsNodes().size
        writeObservation("BAR_COLLAPSED_CODE_NODES", count)
        assertEquals(0, count)
    }

    @Test
    fun bar_expanded_shows_code() = runComposeUiTest {
        val clipboard = recordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MarkdownView(
                    content = MERMAID,
                    modifier = Modifier.size(480.dp, 800.dp),
                    enableScrollOverride = false,
                )
            }
        }
        awaitBar()
        onNodeWithTag("ink-diagram-bar").performClick()
        waitForIdle()
        val count = onAllNodesWithTag("ink-diagram-code").fetchSemanticsNodes().size
        writeObservation("BAR_EXPANDED_CODE_NODES", count)
        assertEquals(1, count)
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class)
    fun bar_copy_writes_source_code() = runComposeUiTest {
        var copiedEntry: ClipEntry? = null
        val clipboard = object : Clipboard {
            override suspend fun getClipEntry(): ClipEntry? = copiedEntry
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                copiedEntry = clipEntry
            }
        }
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MarkdownView(
                    content = MERMAID,
                    modifier = Modifier.size(480.dp, 800.dp),
                    enableScrollOverride = false,
                )
            }
        }
        awaitBar()
        onNodeWithTag("ink-diagram-copy").performClick()
        waitUntil(timeoutMillis = 3_000) { copiedEntry != null }
        val text = copiedEntry?.asAwtTransferable
            ?.getTransferData(DataFlavor.stringFlavor) as? String
            ?: ""
        val firstLine = text.lineSequence().first()
        writeObservation("BAR_COPY_FIRST_LINE", firstLine)
        writeObservation("BAR_COPY_LINE_COUNT", text.lineSequence().count())
        assertEquals("graph TD", firstLine)
        assertEquals(2, text.lineSequence().count())
    }

    @Test
    fun bar_hidden_while_streaming() = runComposeUiTest {
        val clipboard = recordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MarkdownView(
                    content = MERMAID,
                    modifier = Modifier.size(480.dp, 800.dp),
                    isStreaming = true,
                    enableScrollOverride = false,
                )
            }
        }
        waitForIdle()
        val count = onAllNodesWithTag("ink-diagram-bar").fetchSemanticsNodes().size
        writeObservation("BAR_STREAMING_HIDDEN", count)
        assertEquals(0, count)
    }

    private companion object {
        const val MERMAID = "```mermaid\ngraph TD\nA[Start] --> B[End]\n```"

        fun recordingClipboard(): Clipboard {
            var entry: ClipEntry? = null
            return object : Clipboard {
                override suspend fun getClipEntry(): ClipEntry? = entry
                override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                    entry = clipEntry
                }
            }
        }
    }
}

private suspend fun ComposeUiTest.awaitBar() {
    waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithTag("ink-diagram-bar").fetchSemanticsNodes().isNotEmpty()
    }
}

/** Gradle Test 的 cwd 是 inkcompose/，所以相对路径落在 inkcompose/build/test-obs/。 */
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
