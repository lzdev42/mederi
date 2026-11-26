package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.data.ArInteractionFixtures
import xyz.mederi.ui.aeroui.data.ArExecutionApprovalFixtures
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ArConversationTimelineTest {
    @Test
    fun pendingExecutionApprovalStaysInlineAfterADelivery() {
        val progress = message("progress", content = "Checking files")
        val pending = ArExecutionApprovalFixtures.message("conversation").copy(turnId = progress.turnId)
        val delivery = message("delivery", content = "Done", isFinalAnswer = true)

        assertEquals(
            listOf(
                ArTimelineItem.Process(listOf(ArTimelineItem.Message(progress))),
                ArTimelineItem.Message(pending),
                ArTimelineItem.Message(delivery),
            ),
            projectArConversationTimeline(listOf(progress, pending, delivery)),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun streamCollapsesTheProcessOnlyWhenDeliveryArrives() = runComposeUiTest {
        val interim = message("interim", content = "Reading project files").copy(authorName = "Interim author")
        val active = listOf(interim, tool("one"), tool("two"))
        val final = message("final", content = "Finished reviewing", isFinalAnswer = true)
            .copy(authorName = "Delivery author")
        val timeline = mutableStateOf(projectArConversationTimeline(active))
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = timeline.value,
                    listState = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                )
            }
        }

        val process = hasText("工作过程") or hasText("Work")
        val tools = hasText("2 次工具调用") or hasText("2 tool calls")
        onNode(process).assertDoesNotExist()
        onNodeWithText("Interim author").assertIsDisplayed()
        onNode(tools).assertIsDisplayed()
        onNodeWithText("read_file").assertDoesNotExist()

        runOnIdle { timeline.value = projectArConversationTimeline(active + final.copy(isStreaming = true)) }

        onNodeWithText("Delivery author").assertIsDisplayed()
        onNodeWithText("Interim author").assertIsDisplayed()
        onNode(process).assertDoesNotExist()

        runOnIdle { timeline.value = projectArConversationTimeline(active + final) }

        onNode(process).assertIsDisplayed()
        onNodeWithText("Delivery author").assertIsDisplayed()
        onNodeWithText("Interim author").assertDoesNotExist()
        onNode(tools).assertDoesNotExist()

        onNode(process).performClick()
        onNodeWithText("Interim author").assertIsDisplayed()
        onNode(tools).assertIsDisplayed()
    }

    @Test
    fun confirmedDeliveryFoldsMatchingItemsInInsertionOrderAndLeavesLateReportInline() {
        val user = message("user", isUser = true)
        val note = message("note", content = "Using project references", timestamp = "11:10")
        val plan = ArInteractionFixtures.workspacePlan("conversation").copy(turnId = "turn")
        val dispatch = message("dispatch").copy(
            subagentEvent = ArSubagentEvent.Dispatched(listOf(ArAgentDispatchItem("job", "Review", "RESEARCHER"))),
        )
        val firstTool = tool("first")
        val secondTool = tool("second")
        val earlyReport = report("early")
        val final = message("final", content = "Delivered", isFinalAnswer = true)
        val lateReport = report("late")
        val source = listOf(user, note, plan, dispatch, firstTool, secondTool, earlyReport, final, lateReport)

        val projected = projectArConversationTimeline(source)

        assertEquals(listOf("message:user", "process:note", "message:final", "message:late"), projected.map { it.key })
        val process = assertIs<ArTimelineItem.Process>(projected[1])
        assertEquals(
            listOf(
                ArTimelineItem.Message(note),
                ArTimelineItem.Message(plan),
                ArTimelineItem.Message(dispatch),
                ArTimelineItem.Tools(listOf(firstTool, secondTool)),
                ArTimelineItem.Message(earlyReport),
            ),
            process.items,
        )
        assertEquals(source, flatten(projected))
    }

    @Test
    fun noConfirmedDeliveryKeepsWorkInlineAndGroupsOnlyAdjacentToolRuns() {
        val firstTool = tool("first", turnId = null)
        val secondTool = tool("second", turnId = null)
        val question = ArInteractionFixtures.assistantQuestion("conversation").copy(turnId = null)
        val single = tool("single", turnId = null)
        val unrelated = tool("other-turn", turnId = "other")
        val mixed = tool("mixed").copy(content = "A tool with accompanying text")
        val report = report("event")
        val thirdTool = tool("third")
        val fourthTool = tool("fourth")
        val interrupted = message("interrupted", content = "Incomplete", isFinalAnswer = false)
        val source = listOf(firstTool, secondTool, question, single, unrelated, mixed, report, thirdTool, fourthTool, interrupted)

        val projected = projectArConversationTimeline(source)

        assertEquals(
            listOf("tools:first", "message:${question.id}", "message:single", "message:other-turn", "message:mixed",
                "message:event", "tools:third", "message:interrupted"),
            projected.map { it.key },
        )
        assertEquals(source, flatten(projected))
    }

    @Test
    fun deliveriesFoldEachEarlierWorkSegmentInPlaceAcrossInterruptions() {
        val firstNote = message("first-note", content = "Investigating")
        val user = message("steering", isUser = true)
        val firstTool = tool("first")
        val firstDelivery = message("first-delivery", content = "Early results", isFinalAnswer = true)
        val lateReport = report("late")
        val otherTurn = message("unrelated", turnId = "other", content = "External update")
        val secondTool = tool("second")
        val thirdTool = tool("third")
        val secondDelivery = message("second-delivery", content = "Final results", isFinalAnswer = true)
        val trailing = message("trailing", content = "Follow-up")
        val source = listOf(firstNote, user, firstTool, firstDelivery, lateReport, otherTurn, secondTool, thirdTool,
            secondDelivery, trailing)

        val projected = projectArConversationTimeline(source)

        assertEquals(
            listOf("process:first-note", "message:steering", "process:first", "message:first-delivery", "message:late",
                "message:unrelated", "process:second", "message:second-delivery", "message:trailing"),
            projected.map { it.key },
        )
        assertEquals(listOf(ArTimelineItem.Message(firstNote)), assertIs<ArTimelineItem.Process>(projected[0]).items)
        val first = assertIs<ArTimelineItem.Process>(projected[2])
        assertEquals(listOf(ArTimelineItem.Message(firstTool)), first.items)
        val second = assertIs<ArTimelineItem.Process>(projected[6])
        assertEquals(listOf(ArTimelineItem.Tools(listOf(secondTool, thirdTool))), second.items)
        assertEquals(source, flatten(projected))
    }

    @Test
    fun legacyHistoryWithoutTurnIdsKeepsPreviouslyShownWorkInlineEvenWithDeliveryFlag() {
        val note = message("note", turnId = null, content = "Progress")
        val final = message("final", turnId = null, content = "Delivered", isFinalAnswer = true)

        assertEquals(
            listOf(ArTimelineItem.Message(note), ArTimelineItem.Message(final)),
            projectArConversationTimeline(listOf(note, final)),
        )
    }

    private fun message(
        id: String,
        turnId: String? = "turn",
        content: String = "",
        isUser: Boolean = false,
        isFinalAnswer: Boolean? = null,
        timestamp: String = "10:00",
    ) = ArMessageItem(
        id = id,
        isUser = isUser,
        authorName = if (isUser) "User" else "Mederi",
        content = content,
        timestamp = timestamp,
        turnId = turnId,
        isFinalAnswer = isFinalAnswer,
    )

    private fun tool(id: String, turnId: String? = "turn") = message(id, turnId).copy(
        toolCall = ToolCallUi(id, "read_file", ToolCallState.Completed(output = "File contents")),
    )

    private fun report(id: String) = message(id).copy(
        subagentEvent = ArSubagentEvent.Reported(ArAgentJob(id, "Review", "RESEARCHER", status = ArAgentStatus.SUCCESS)),
    )

    private fun flatten(items: List<ArTimelineItem>): List<ArMessageItem> = items.flatMap { item ->
        when (item) {
            is ArTimelineItem.Message -> listOf(item.message)
            is ArTimelineItem.Tools -> item.messages
            is ArTimelineItem.Process -> flatten(item.items)
        }
    }
}
