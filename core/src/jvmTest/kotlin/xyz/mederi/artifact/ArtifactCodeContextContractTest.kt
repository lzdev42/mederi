package xyz.mederi.artifact

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 扫描器跳过 Markdown 代码上下文中的 artifact 标签示例，观测写入 core/build/artifact-code-context-obs.json。 */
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

    private fun restored(text: String, segments: List<ArtifactSegment>): String = segments.joinToString("") { segment ->
        when (segment) {
            is ArtifactSegment.Text -> segment.text
            is ArtifactSegment.Artifact -> text.substring(segment.rawStart, segment.rawEnd)
            is ArtifactSegment.Reference -> text.substring(segment.rawStart, segment.rawEnd)
        }
    }

    @Test
    fun coreFencedExampleSkipped() {
        val caseId = "CORE_FENCED_EXAMPLE_SKIPPED"
        record(caseId, "0")
        val example = "<mederi artifact title=\"示例\" docId=\"doc_xxx\" lines=\"1\" chars=\"2\"/>"
        val text = buildString {
            appendLine("说明文字：下面只是写法示例。")
            appendLine("```text")
            appendLine(example)
            appendLine("```")
            appendLine("波浪号围栏也一样：")
            appendLine("~~~markdown")
            appendLine("    $example")
            appendLine("~~~")
            append("CRLF 围栏：\r\n")
            append("  ```text\r\n")
            append("  $example\r\n")
            append("  ```\r\n")
            appendLine("结尾文字。")
        }

        val segments = ArtifactScanner.scan(text)

        assertEquals(0, segments.filterIsInstance<ArtifactSegment.Artifact>().size)
        assertEquals(0, segments.filterIsInstance<ArtifactSegment.Reference>().size)
        assertTrue(segments.all { it is ArtifactSegment.Text })
        assertEquals(text, restored(text, segments))
        record(caseId, "1")
    }

    @Test
    fun coreInlineExampleSkipped() {
        val caseId = "CORE_INLINE_EXAMPLE_SKIPPED"
        record(caseId, "0")
        val text = "写法：`<mederi artifact title=\"示例\" docId=\"doc_yyy\" lines=\"1\" chars=\"2\"/>` 只是示例。"

        val segments = ArtifactScanner.scan(text)

        assertEquals(0, segments.filterIsInstance<ArtifactSegment.Artifact>().size)
        assertEquals(0, segments.filterIsInstance<ArtifactSegment.Reference>().size)
        assertEquals(text, restored(text, segments))
        record(caseId, "1")
    }

    @Test
    fun coreRealEnvelopeKept() {
        val caseId = "CORE_REAL_ENVELOPE_KEPT"
        record(caseId, "0")
        val example = "<mederi artifact title=\"示例\" docId=\"doc_zzz\" lines=\"1\" chars=\"2\"/>"
        val text = buildString {
            appendLine("<mederi artifact title=\"真文档\" type=\"text/markdown\">")
            appendLine("# 真文档")
            appendLine()
            appendLine("```text")
            appendLine(example)
            appendLine("```")
            appendLine()
            appendLine("正文结束")
            appendLine("</mederi artifact>")
        }

        val segments = ArtifactScanner.scan(text)
        val artifacts = segments.filterIsInstance<ArtifactSegment.Artifact>()

        assertEquals(1, artifacts.size)
        assertEquals(0, segments.filterIsInstance<ArtifactSegment.Reference>().size)
        val artifact = artifacts.single()
        assertEquals("真文档", artifact.title)
        assertTrue(artifact.body.contains("doc_zzz"))
        assertTrue(artifact.body.contains("```"))
        val raw = text.substring(artifact.rawStart, artifact.rawEnd)
        assertTrue(raw.startsWith("<mederi artifact"))
        assertTrue(raw.endsWith("</mederi artifact>"))
        record(caseId, "1")
    }
}
