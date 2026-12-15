package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.mederi.core.contract.models.FileDiffSummaryUi
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test
import kotlin.test.assertTrue

/** 真 UI 契约：以文档卡收尾的交付消息仍须渲染本轮 Diff 卡（不能被纯正文气泡分支吃掉）。 */
@OptIn(ExperimentalTestApi::class)
class ArTurnDiffUiTest {

    @Test
    fun documentCardDeliveryRendersTurnDiffCard() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val message = ArMessageItem(
                id = "document_doc-1",
                isUser = false,
                authorName = "Mederi",
                content = "",
                turnId = "t1",
                isFinalAnswer = true,
                messageId = "m1",
                document = ArDocumentRef(
                    projectId = "proj",
                    docId = "doc-1",
                    title = "交付报告",
                    path = "projects/proj/documents/2026/doc-1.md",
                    mimeType = "text/markdown",
                    lineCount = 10,
                    charCount = 100,
                ),
                turnDiffSummary = TurnDiffSummaryUi(
                    files = listOf(FileDiffSummaryUi("subagent.txt", "ADDED", 3, 0)),
                    totalAdditions = 3,
                    totalDeletions = 0,
                ),
            )
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 480.dp).background(LocalArColors.current.bgBase)) {
                            ArMessageStreamList(
                                timeline = listOf(ArTimelineItem.Message(message)),
                                listState = LazyListState(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                showTurnDiff = true,
                            )
                        }
                    }
                }
                waitForIdle()
                val diffVisible = onAllNodesWithText("本轮变更 · 1 个文件").fetchSemanticsNodes().isNotEmpty()
                val documentVisible = onAllNodesWithText("交付报告").fetchSemanticsNodes().isNotEmpty()
                assertTrue(documentVisible, "文档卡应正常渲染")
                assertTrue(diffVisible, "文档卡交付消息下方应渲染本轮变更 Diff 卡")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
