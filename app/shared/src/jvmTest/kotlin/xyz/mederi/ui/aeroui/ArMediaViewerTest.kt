package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** ArUI 模态媒体浏览器：点击图片 / 结构图打开、点关闭按钮收起的真实组合测试。 */
@OptIn(ExperimentalTestApi::class)
class ArMediaViewerTest {

    @Test
    fun viewerOpensOnImage() = runDesktopComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMarkdown(content = IMAGE_MARKDOWN, enableScrollOverride = false)
            }
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ink-md-image-click").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("ink-md-image-click").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().isNotEmpty()
        }
        val viewerCount = onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().size
        writeObservation("VIEWER_OPEN_ON_IMAGE", viewerCount)
        assertEquals(1, viewerCount)
    }

    @Test
    fun viewerOpensOnDiagram() = runDesktopComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMarkdown(content = DIAGRAM_MARKDOWN, enableScrollOverride = false)
            }
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ink-diagram-click").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("ink-diagram-click").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().isNotEmpty()
        }
        val viewerCount = onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().size
        writeObservation("VIEWER_OPEN_ON_DIAGRAM", viewerCount)
        assertEquals(1, viewerCount)
    }

    @Test
    fun viewerClosesOnCloseButton() = runDesktopComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMarkdown(content = IMAGE_MARKDOWN, enableScrollOverride = false)
            }
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ink-md-image-click").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("ink-md-image-click").performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("ar-media-viewer-close").performClick()
        waitForIdle()
        val viewerCount = onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().size
        writeObservation("VIEWER_CLOSED_ON_CLOSE", viewerCount)
        assertEquals(0, viewerCount)
    }

    private companion object {
        const val IMAGE_MARKDOWN =
            "![zoom-me](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg== =120x80)"
        const val DIAGRAM_MARKDOWN = "```mermaid\ngraph TD\nA[Start] --> B[End]\n```"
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
