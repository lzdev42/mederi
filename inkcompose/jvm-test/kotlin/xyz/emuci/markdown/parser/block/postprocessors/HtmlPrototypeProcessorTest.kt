package xyz.emuci.markdown.parser.block.postprocessors

import org.junit.AfterClass
import org.junit.Test
import xyz.emuci.markdown.parser.MarkdownParser
import xyz.emuci.markdown.parser.ast.FencedCodeBlock
import xyz.emuci.markdown.parser.ast.HtmlPrototypeBlock
import xyz.emuci.markdown.parser.ast.Node
import java.io.File
import kotlin.test.assertEquals

class HtmlPrototypeProcessorTest {

    private fun firstBlock(markdown: String): Node =
        MarkdownParser().parse(markdown).children.first()

    @Test
    fun fence_html_converted() {
        val node = firstBlock("```html\n<html><body><button>hi</button></body></html>\n```")
        record("fence_html_converted", node::class.simpleName ?: "null")
        assertEquals(HtmlPrototypeBlock::class, node::class)
    }

    @Test
    fun doctype_codeblock_converted() {
        val node = firstBlock("```html\n<!DOCTYPE html>\n<html><head></head></html>\n```")
        record("doctype_codeblock_converted", node::class.simpleName ?: "null")
        assertEquals(HtmlPrototypeBlock::class, node::class)
    }

    @Test
    fun snippet_not_converted() {
        val node = firstBlock("```html\n<b>bold</b>\n```")
        record("snippet_not_converted", node::class.simpleName ?: "null")
        assertEquals(FencedCodeBlock::class, node::class)
    }

    @Test
    fun height_attribute_parsed() {
        val node = firstBlock("```html height=640\n<html></html>\n```")
        val height = (node as? HtmlPrototypeBlock)?.height
        record("height_attribute_parsed", height ?: "null")
        assertEquals(HtmlPrototypeBlock::class, node::class)
        assertEquals("640", height)
    }

    @Test
    fun file_reference_converted() {
        val node = firstBlock("```html\n/Users/demo/prototypes/login.html\n```")
        val sourceFile = (node as? HtmlPrototypeBlock)?.sourceFile
        record("file_reference_converted", sourceFile ?: "null")
        assertEquals(HtmlPrototypeBlock::class, node::class)
        assertEquals("/Users/demo/prototypes/login.html", sourceFile)
    }

    @Test
    fun file_url_reference_converted() {
        val node = firstBlock("```html\nfile:///Users/demo/prototypes/login.html\n```")
        val sourceFile = (node as? HtmlPrototypeBlock)?.sourceFile
        record("file_url_reference_converted", sourceFile ?: "null")
        assertEquals(HtmlPrototypeBlock::class, node::class)
        assertEquals("file:///Users/demo/prototypes/login.html", sourceFile)
    }

    @Test
    fun relative_path_not_converted() {
        val node = firstBlock("```html\nprototypes/login.html\n```")
        record("relative_path_not_converted", node::class.simpleName ?: "null")
        assertEquals(FencedCodeBlock::class, node::class)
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
            File("/tmp/st1-obs.json").writeText(json)
        }
    }
}
