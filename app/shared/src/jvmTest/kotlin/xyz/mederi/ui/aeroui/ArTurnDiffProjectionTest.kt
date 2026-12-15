package xyz.mederi.ui.aeroui

import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.FileDiffSummaryUi
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.data.projectArMessages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ArTurnDiffProjectionTest {

    private val summary = TurnDiffSummaryUi(
        files = listOf(FileDiffSummaryUi("subagent.txt", "ADDED", 3, 0)),
        totalAdditions = 3,
        totalDeletions = 0,
    )

    private fun snapshot(messages: List<ChatMessage>) = ConversationSnapshot(
        conversation = Conversation(
            id = "conv",
            projectId = "proj",
            title = "会话",
            status = ConversationStatus.Idle,
            createdAt = 1L,
            updatedAt = 1L,
        ),
        messages = messages,
        tokenUsage = TokenUsage(),
        contextUsedTokens = 0L,
        requestCount = 0,
        cost = CostSummary(),
    )

    private fun assistant(id: String, block: ChatBlock) = ChatMessage(
        id = id,
        conversationId = "conv",
        role = ChatRole.Assistant,
        blocks = listOf(block),
        createdAt = 2L,
        completedAt = 2L,
        parentMessageId = null,
        model = null,
        agent = null,
        turnDiffSummary = summary,
        isFinalAnswer = true,
    )

    @Test
    fun documentCardDeliveryKeepsTurnDiffSummary() {
        val item = projectArMessages(snapshot(listOf(
            assistant("m-doc", ChatBlock.Document(
                id = "m-doc_0",
                projectId = "proj",
                docId = "doc-1",
                title = "报告",
                path = "projects/proj/documents/2026/doc-1.md",
                mimeType = "text/markdown",
                lineCount = 5,
                charCount = 50,
            )),
        ))).single()

        assertNotNull(item.document, "交付消息应投影成文档卡")
        assertEquals(summary, item.turnDiffSummary, "Diff 摘要必须挂在文档卡条目上，不能丢")
    }

    @Test
    fun artifactOnlyDeliveryKeepsTurnDiffSummary() {
        val tag = "<mederi artifact title=\"报告\" docId=\"doc_x\" " +
            "url=\"projects/p/documents/2026/doc_x.md\" lines=\"80\" chars=\"6762\"/>"
        val items = projectArMessages(snapshot(listOf(
            assistant("m-art", ChatBlock.Text("m-art_0", tag)),
        )))

        val docItem = items.single { it.document != null }
        assertEquals("doc_x", docItem.document?.docId)
        assertEquals(summary, docItem.turnDiffSummary, "artifact 标签交付也必须保留 Diff 摘要")
    }

    @Test
    fun timelineKeepsOnlyLatestDiffSummaryPerUserTurn() {
        fun item(id: String, turnId: String, summary: TurnDiffSummaryUi?, final: Boolean = true) = ArMessageItem(
            id = id,
            isUser = false,
            authorName = "Mederi",
            content = if (final) "交付 $id" else "阶段 $id",
            turnId = turnId,
            isFinalAnswer = final,
            turnDiffSummary = summary,
            messageId = id,
        )
        val first = summary.copy(files = listOf(FileDiffSummaryUi("a.txt", "MODIFIED", 1, 1)))
        val second = summary.copy(files = listOf(FileDiffSummaryUi("a.txt", "MODIFIED", 2, 1), FileDiffSummaryUi("b.txt", "ADDED", 2, 0)))
        val later = summary.copy(files = listOf(FileDiffSummaryUi("c.txt", "ADDED", 1, 0)))
        val messages = listOf(
            ArMessageItem(id = "u1", isUser = true, authorName = "用户", content = "第一轮"),
            item("stage", "t1", first, final = false),
            item("final", "t1", second),
            ArMessageItem(id = "u2", isUser = true, authorName = "用户", content = "第二轮"),
            item("next", "t2", later),
        )

        val timeline = projectArConversationTimeline(messages)
        val byId = timeline.filterIsInstance<ArTimelineItem.Message>()
            .associateBy { it.message.id }
            .mapValues { it.value.message }

        // 同一用户轮次的旧摘要被清掉，只保留最新一份（累计全部文件改动）。
        assertEquals(listOf("a.txt", "b.txt"), byId.getValue("final").turnDiffSummary?.files?.map { it.path })
        // 阶段交付消息可能被并入 Process，但即使作为 Message 出现也不得重复带 Diff。
        timeline.forEach { row ->
            when (row) {
                is ArTimelineItem.Message -> if (row.message.id == "stage") {
                    assertNull(row.message.turnDiffSummary)
                }
                is ArTimelineItem.Process -> row.items.forEach { child ->
                    if (child is ArTimelineItem.Message && child.message.id == "stage") {
                        assertNull(child.message.turnDiffSummary)
                    }
                }
                else -> {}
            }
        }
        assertEquals(listOf("c.txt"), byId.getValue("next").turnDiffSummary?.files?.map { it.path })
    }
}
