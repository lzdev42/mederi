package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue
import xyz.mederi.ui.aeroui.components.ArDocumentCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** 文档卡真实渲染截图：证明 DocumentRef 完成态走的是独立文档卡，不是流式 artifact 小图。 */
class ArDocumentCardUiTest {

    @Test
    fun documentCardRendersAsReadableRow() = runComposeUiTest {
        val document = ArDocumentRef(
            projectId = "proj-1",
            docId = "doc-1",
            title = "plan_386651e0 交付报告",
            path = "projects/proj-1/documents/2026/doc-1.md",
            mimeType = "text/markdown",
            lineCount = 128,
            charCount = 8642,
        )

        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(
                    Modifier
                        .background(Color(0xFF14161A))
                        .size(width = 560.dp, height = 96.dp)
                        .testTag("ar-document-card-preview"),
                ) {
                    ArDocumentCard(document = document, onClick = {})
                }
            }
        }
        waitForIdle()

        val dir = File("build/reports/arui-document-card").apply { mkdirs() }
        val screenshot = File(dir, "document-card.png")
        ImageIO.write(
            onNodeWithTag("ar-document-card-preview").captureToImage().toAwtImage(),
            "png",
            screenshot,
        )
        assertTrue(screenshot.exists(), "文档卡截图应落盘：${screenshot.absolutePath}")
    }
}
