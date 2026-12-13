package xyz.mederi.ui.aeroui

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.ui.aeroui.data.projectArMessages
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** ST2 投影契约：ChatBlock.Document 只出文档卡条目，content 空且不走 ArtifactParser。 */
class ArDocumentProjectionTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun assistantDocumentProjectsToDocumentItem() {
        val document = ChatBlock.Document(
            id = "msg-1_0",
            projectId = "proj-1",
            docId = "doc-1",
            title = "设计说明",
            path = "projects/proj-1/documents/2026/doc-1.md",
            mimeType = "text/markdown",
            lineCount = 12,
            charCount = 345,
        )
        val message = ChatMessage(
            id = "msg-1",
            conversationId = "conv-1",
            role = ChatRole.Assistant,
            blocks = listOf(document),
            createdAt = 1_765_500_000_000L,
            completedAt = 1_765_500_000_000L,
            parentMessageId = null,
            model = null,
            agent = null,
        )
        val snapshot = ConversationSnapshot(
            conversation = Conversation(
                id = "conv-1",
                projectId = "proj-1",
                title = "会话",
                status = ConversationStatus.Idle,
                createdAt = 1_765_500_000_000L,
                updatedAt = 1_765_500_000_000L,
            ),
            messages = listOf(message),
            tokenUsage = TokenUsage(),
            contextUsedTokens = 0L,
            requestCount = 0,
            cost = CostSummary(),
        )

        val items = projectArMessages(snapshot)

        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("", item.content)
        assertNull(item.artifact)
        assertEquals("doc-1", item.document?.docId)
        assertEquals("proj-1", item.document?.projectId)
        assertEquals(12, item.document?.lineCount)
        assertEquals("document_doc-1", item.id)
        record("S3_projection", "items=${items.size},contentEmpty=${item.content.isEmpty()},docId=${item.document?.docId}")
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S3_projection() = assistantDocumentProjectsToDocumentItem()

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
