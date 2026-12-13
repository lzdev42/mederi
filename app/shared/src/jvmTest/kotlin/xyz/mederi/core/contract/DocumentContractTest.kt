package xyz.mederi.core.contract

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.ChatBlock
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** ST2 文档卡契约：ChatBlock.Document 多态 JSON round-trip（远程端不依赖本地路径）。 */
class DocumentContractTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun chatBlockDocumentRoundTrip() {
        val document = ChatBlock.Document(
            id = "msg-1_doc-1",
            projectId = "proj-1",
            docId = "doc-1",
            title = "设计说明",
            path = "projects/proj-1/documents/2026/doc-1.md",
            mimeType = "text/markdown",
            lineCount = 12,
            charCount = 345,
        )

        val wire = json.encodeToString(ChatBlock.serializer(), document)
        val restored = json.decodeFromString(ChatBlock.serializer(), wire)

        assertEquals(document, restored)
        assertEquals("proj-1", (restored as ChatBlock.Document).projectId)
        record("S3_contract_roundtrip", "docId=${restored.docId},projectId=${restored.projectId},title=${restored.title}")
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S3_contract_roundtrip() = chatBlockDocumentRoundTrip()

    private fun record(caseId: String, observed: String) {
        val file = File("build/document-st2-observations.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + (caseId to observed)), Charsets.UTF_8)
    }
}
