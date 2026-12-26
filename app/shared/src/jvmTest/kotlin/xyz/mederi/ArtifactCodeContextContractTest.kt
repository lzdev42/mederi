package xyz.mederi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.util.ArtifactParser
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 解析器跳过 Markdown 代码上下文中的 artifact 标签示例，观测写入 app/shared/build/artifact-code-context-obs.json。 */
class ArtifactCodeContextContractTest {

    private val output = File("build/artifact-code-context-obs.json")
    private val json = Json { prettyPrint = true }

    /**
     * 写前先读旧文件合并：JUnit 每个测试方法各建实例，内存 map 不跨方法共享，
     * 直接整文件覆盖会丢掉先前方法写入的 case（观测文件必须按 case 幂等累积）。
     */
    private fun record(caseId: String, value: String) {
        val observations = linkedMapOf<String, String>()
        if (output.exists()) {
            runCatching { json.decodeFromString<Map<String, String>>(output.readText(Charsets.UTF_8)) }
                .getOrNull()?.let { observations.putAll(it) }
        }
        observations[caseId] = value
        output.parentFile.mkdirs()
        output.writeText(
            json.encodeToString(buildJsonObject { observations.forEach { (k, v) -> put(k, v) } }),
            Charsets.UTF_8,
        )
    }

    @Test
    fun sharedFencedExampleNotParsed() {
        val caseId = "SHARED_FENCED_EXAMPLE_NOT_PARSED"
        record(caseId, "0")
        val example = "<mederi artifact title=\"示例\" docId=\"doc_fence\" lines=\"1\" chars=\"2\"/>"
        val text = buildString {
            appendLine("说明文字：")
            appendLine("```text")
            appendLine(example)
            appendLine("```")
            appendLine("~~~markdown")
            appendLine("    $example")
            appendLine("~~~")
            appendLine("结尾文字。")
        }

        val result = ArtifactParser.parse(text, isStreaming = false)

        assertNull(result.artifact)
        assertEquals(text, result.preamble)
        record(caseId, "1")
    }

    @Test
    fun sharedInlineExampleNotParsed() {
        val caseId = "SHARED_INLINE_EXAMPLE_NOT_PARSED"
        record(caseId, "0")
        val text = "用法：`<mederi artifact title=\"示例\" docId=\"doc_yyy\" lines=\"1\" chars=\"2\"/>` 表示引用。"

        val result = ArtifactParser.parse(text, isStreaming = false)

        assertNull(result.artifact)
        assertEquals(text, result.preamble)
        record(caseId, "1")
    }

    @Test
    fun sharedRealAfterCodeExampleParsed() {
        val caseId = "SHARED_REAL_AFTER_CODE_EXAMPLE_PARSED"
        record(caseId, "0")
        val text = buildString {
            appendLine("参考写法：`<mederi artifact title=\"示例\" docId=\"doc_ex\" lines=\"1\" chars=\"2\"/>`")
            appendLine()
            appendLine("<mederi artifact title=\"真文档\" type=\"text/markdown\">")
            appendLine("# 真文档")
            appendLine()
            appendLine("正文")
            appendLine("</mederi artifact>")
            appendLine("后记")
        }

        val result = ArtifactParser.parse(text, isStreaming = false)
        val artifact = assertNotNull(result.artifact)

        assertEquals("真文档", artifact.title)
        assertTrue(artifact.content.contains("正文"))
        assertTrue(artifact.isCompleted)
        assertTrue(result.preamble.contains("doc_ex"))
        assertFalse(result.preamble.contains("<mederi artifact title=\"真文档\""))
        record(caseId, "1")
    }

    @Test
    fun sharedRealReferenceAfterCodeExampleParsed() {
        val caseId = "SHARED_REAL_REFERENCE_AFTER_CODE_EXAMPLE_PARSED"
        record(caseId, "0")
        val text = "示例 `<mederi artifact title=\"示例\" docId=\"doc_ex_ref\"/>` 之后：" +
            "<mederi artifact title=\"真引用\" docId=\"doc_real_ref\"/> 后记"

        val result = ArtifactParser.parse(text, isStreaming = false)
        val artifact = assertNotNull(result.artifact)

        assertTrue(artifact.isReference)
        assertEquals("doc_real_ref", artifact.docId)
        assertTrue(result.preamble.contains("doc_ex_ref"))
        record(caseId, "1")
    }
}
