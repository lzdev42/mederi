package xyz.mederi.ui.aeroui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.util.ArtifactParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `<mederi artifact>` 协议契约：流式实时统计 / 收尾紧凑标签 / 消息流文档卡与点击。 */
@OptIn(ExperimentalTestApi::class)
class ArArtifactTagUiTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun PARSE1_streaming_live_counts() {
        val parsed = ArtifactParser.parse("<mederi artifact title=\"T\">\na\nb\nc", isStreaming = true)
        val artifact = checkNotNull(parsed.artifact)

        assertFalse(artifact.isCompleted)
        assertEquals(3, artifact.lineCount)
        assertEquals(5, artifact.charCount)
        record("PARSE1_streaming_live_counts", "completed=false,lines=3,chars=5")
    }

    @Test
    fun PARSE2_compact_tag() {
        val parsed = ArtifactParser.parse(
            "<mederi artifact title=\"交付报告\" docId=\"doc_x\" " +
                "url=\"projects/p/documents/2026/doc_x.md\" lines=\"80\" chars=\"6762\"/>",
        )
        val artifact = checkNotNull(parsed.artifact)

        assertTrue(artifact.isReference)
        assertEquals("doc_x", artifact.docId)
        assertEquals("projects/p/documents/2026/doc_x.md", artifact.url)
        assertEquals("", artifact.content)
        assertTrue(artifact.isCompleted)
        assertEquals(80, artifact.lineCount)
        assertEquals(6762, artifact.charCount)
        record("PARSE2_compact_tag", "docId=doc_x,lines=80,chars=6762")
    }

    @Test
    fun PARSE3_gt_in_quoted_title() {
        val parsed = ArtifactParser.parse(
            "<mederi artifact title=\"交付报告 · <mederi artifact> 协议落地\">body</mederi artifact>",
        )
        val artifact = checkNotNull(parsed.artifact)
        val titleOk = artifact.title == "交付报告 · <mederi artifact> 协议落地"
        val contentOk = artifact.content == "body"

        record(
            "PARSE3_gt_in_quoted_title",
            if (titleOk && contentOk) "title_with_gt_ok=true,content_ok=true"
            else "title_ok=$titleOk,content_ok=$contentOk",
        )
        assertTrue(titleOk, "title=${artifact.title}")
        assertTrue(contentOk, "content=${artifact.content}")
    }

    @Test
    fun UI1_card_and_click() = runComposeUiTest {
        val document = ArDocumentRef(
            projectId = "proj-1",
            docId = "doc_x",
            title = "交付报告",
            path = "projects/p/documents/2026/doc_x.md",
            mimeType = "text/markdown",
            lineCount = 80,
            charCount = 6762,
        )
        val message = ArMessageItem(
            id = "msg-doc",
            isUser = false,
            authorName = "Mederi",
            content = "",
            document = document,
            isStreaming = false,
        )
        val actions = mutableListOf<ArWorkspaceIntent>()

        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(message)),
                    listState = rememberLazyListState(),
                    interactions = ArInteractionUiState(),
                    onInteraction = { actions.add(it) },
                )
            }
        }

        onNodeWithText("交付报告").assertIsDisplayed()
        onNode(hasText("80 行", substring = true) or hasText("80 lines", substring = true)).assertIsDisplayed()
        onNodeWithText("交付报告").performClick()
        runOnIdle {
            val opened = actions.single() as ArWorkspaceIntent.OpenDocument
            assertEquals("doc_x", opened.document.docId)
        }
        record("UI1_card_and_click", "card_rendered=true,click_docid=doc_x")
    }

    private fun record(caseId: String, observed: String) {
        val file = File("build/tag-ui-observations.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + (caseId to observed)), Charsets.UTF_8)
    }
}
