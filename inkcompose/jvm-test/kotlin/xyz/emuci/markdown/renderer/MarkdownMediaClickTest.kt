package xyz.emuci.markdown.renderer

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import xyz.emuci.inkcompose.MarkdownView
import java.io.File
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@OptIn(ExperimentalTestApi::class)
class MarkdownMediaClickTest {
    @Test
    fun image_click_reports_data() = runComposeUiTest {
        var clicks = 0
        var alt: String? = null
        setContent {
            MarkdownView(
                content = IMAGE_MARKDOWN,
                modifier = Modifier.size(400.dp, 600.dp),
                enableScrollOverride = false,
                onImageClick = { data ->
                    clicks++
                    alt = data.altText
                },
            )
        }
        awaitTaggedNode("ink-md-image-click")
        onNodeWithTag("ink-md-image-click").performClick()
        runOnIdle {
            writeObservation("IMG_CLICK_COUNT", clicks)
            writeObservation("IMG_CLICK_ALT", alt.orEmpty())
        }
    }

    @Test
    fun image_without_callback_has_no_click_tag() = runComposeUiTest {
        setContent {
            MarkdownView(
                content = IMAGE_MARKDOWN,
                modifier = Modifier.size(400.dp, 600.dp),
                enableScrollOverride = false,
            )
        }
        waitForIdle()
        writeObservation(
            "IMG_CLICK_NULL_TAGS",
            onAllNodesWithTag("ink-md-image-click").fetchSemanticsNodes().size,
        )
    }

    @Test
    fun diagram_click_reports_source() = runComposeUiTest {
        var clicks = 0
        var firstLine: String? = null
        setContent {
            MarkdownView(
                content = DIAGRAM_MARKDOWN,
                modifier = Modifier.size(400.dp, 600.dp),
                enableScrollOverride = false,
                onDiagramClick = { source ->
                    clicks++
                    firstLine = source.lineSequence().first()
                },
            )
        }
        // JVM 无 KBrowser：图表会渲染失败并显示源码降级，但 tag 与点击仍然可测。
        awaitTaggedNode("ink-diagram-click")
        onNodeWithTag("ink-diagram-click").performClick()
        runOnIdle {
            writeObservation("DIAGRAM_CLICK_COUNT", clicks)
            writeObservation("DIAGRAM_CLICK_FIRST_LINE", firstLine.orEmpty())
        }
    }

    private companion object {
        // 1x1 的 data URI 在 JVM 上异步解码前尺寸为 0x0，显式尺寸让 clickable 节点有可点击区域。
        const val IMAGE_MARKDOWN =
            "![zoom-me](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg== =120x80)"
        const val DIAGRAM_MARKDOWN = "```mermaid\ngraph TD\nA[Start] --> B[End]\n```"
    }
}

private suspend fun ComposeUiTest.awaitTaggedNode(tag: String) {
    val started = TimeSource.Monotonic.markNow()
    while (true) {
        waitForIdle()
        if (onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()) return
        check(started.elapsedNow() < 5.seconds) { "Timed out waiting for $tag" }
        withContext(Dispatchers.Default) { delay(10) }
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
