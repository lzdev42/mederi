package xyz.emuci.markdown.renderer.block

import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Test
import xyz.emuci.inkcompose.MarkdownExporter
import xyz.emuci.markdown.parser.MarkdownParser
import xyz.emuci.markdown.renderer.internal.core.compile.DefaultRenderModelCompiler
import xyz.emuci.markdown.renderer.internal.core.compile.RenderCompileEnvironment
import xyz.emuci.markdown.renderer.internal.core.model.HtmlPrototypeBlockModel
import xyz.emuci.markdown.renderer.internal.core.model.HtmlPrototypeWidgetModel
import java.io.File
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HtmlPrototypeBlockRendererTest {

    private val markdown = "```html\n<html><body>hi</body></html>\n```"

    @Test
    fun render_model_compiled() {
        val document = MarkdownParser().parse(markdown)
        val renderDocument = DefaultRenderModelCompiler.compile(document, RenderCompileEnvironment())
        val block = assertIs<HtmlPrototypeBlockModel>(renderDocument.blocks.first())
        val widget = assertIs<HtmlPrototypeWidgetModel>(block.widget)
        assertTrue(widget.html.contains("<html", ignoreCase = true))
        assertTrue(block.html.contains("<html", ignoreCase = true))
        record("render_model_compiled", "html-prototype")
    }

    @Test
    fun export_contains_source() = runBlocking {
        val html = MarkdownExporter.toHtml(markdown)
        assertTrue(html.contains("<pre class=\"html-prototype\">"))
        assertTrue(html.contains("&lt;html"))
        record("export_contains_source", "yes")
    }

    companion object {
        private val observations = linkedMapOf<String, String>()

        private fun record(caseId: String, value: String) {
            observations[caseId] = value
        }

        @JvmStatic
        @AfterClass
        fun writeObservations() {
            val json = buildString {
                append("{\n")
                observations.entries.forEachIndexed { index, (key, value) ->
                    append("  \"").append(key).append("\": \"")
                        .append(value.replace("\\", "\\\\").replace("\"", "\\\""))
                        .append("\"")
                    if (index < observations.size - 1) append(",")
                    append("\n")
                }
                append("}\n")
            }
            File("/tmp/st2-obs.json").writeText(json)
        }
    }
}
