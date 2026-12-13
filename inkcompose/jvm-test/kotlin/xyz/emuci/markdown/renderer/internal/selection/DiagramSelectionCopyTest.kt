package xyz.emuci.markdown.renderer.internal.selection

import xyz.emuci.markdown.renderer.internal.core.identity.RenderIdentity
import xyz.emuci.markdown.renderer.internal.core.model.DiagramBlockModel
import xyz.emuci.markdown.renderer.internal.core.model.DiagramBlockWidgetModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiagramSelectionCopyTest {
    @Test
    fun diagram_code_is_selected_as_plain_text() {
        val identity = RenderIdentity(
            stableId = 7,
            contentRevision = 1,
            layoutRevision = 1,
            paintRevision = 0,
        )
        val code = "graph TD\nA-->B"
        val model = DiagramBlockModel(
            identity = identity,
            diagramType = "mermaid",
            code = code,
            widget = DiagramBlockWidgetModel(
                identity = identity,
                hostKey = 1,
                diagramType = "mermaid",
                code = code,
            ),
        )
        val index = buildSelectionIndex(listOf(model))
        val range = SelectionRange(index.firstAnchor!!, index.lastAnchor!!)
        val text = extractSelectedText(index, range)
        val firstLine = text.lineSequence().first()

        writeObservation("SELECTCOPY_DIAGRAM_CODE", firstLine)
        assertEquals("graph TD", firstLine)
        assertTrue(text.contains("A-->B"))
    }
}

/** Gradle Test 的 cwd 是 inkcompose/，所以相对路径落在 inkcompose/build/test-obs/。 */
private fun writeObservation(id: String, value: String) {
    val dir = File("build/test-obs").apply { mkdirs() }
    File(dir, "$id.json").writeText("{\"$id\":\"${escapeJson(value)}\"}\n", Charsets.UTF_8)
}

private fun escapeJson(value: String): String = value
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r")
    .replace("\t", "\\t")
