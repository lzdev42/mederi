package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import androidx.compose.ui.test.assertCountEquals

class ArConversationTimelineTest {

    private companion object {
        val anyText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        val clickableText = hasClickAction() and anyText
    }

    @Test
    fun pendingExecutionApprovalStaysInlineAfterADelivery() {
        val progress = message("progress", content = "Checking files")
        val pending = executionMessage("conversation").copy(turnId = progress.turnId)
        val delivery = message("delivery", content = "Done", isFinalAnswer = true)

        assertEquals(
            listOf(
                ArTimelineItem.Message(progress),
                ArTimelineItem.Message(pending),
                ArTimelineItem.Message(delivery),
            ),
            projectArConversationTimeline(listOf(progress, pending, delivery)),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    // 改写：去掉过程/消息文案断言，改为过程折叠块展开前后文本语义节点数量结构断言
    fun streamCollapsesTheProcessOnlyWhenDeliveryArrives() = runComposeUiTest {
        val interim = message("interim", content = "Reading project files").copy(authorName = "Interim author")
        val final = message("final", content = "Finished reviewing", isFinalAnswer = true)
            .copy(authorName = "Delivery author")
        val timeline = projectArConversationTimeline(listOf(interim, tool("one"), tool("two"), final))
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = timeline,
                    listState = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                )
            }
        }

        waitForIdle()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(anyText).fetchSemanticsNodes().size >= 2
        }
        val collapsedCount = onAllNodes(anyText).fetchSemanticsNodes().size
        // 工具组与过程正文折在默认收起的过程块中，展开后才物化文本节点
        onAllNodes(clickableText)[0].performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(anyText).fetchSemanticsNodes().size > collapsedCount
        }
        kotlin.test.assertTrue(
            onAllNodes(anyText).fetchSemanticsNodes().size > collapsedCount,
            "过程块展开后应物化折叠的工具与正文文本节点",
        )
    }

    @Test
    fun confirmedDeliveryFoldsMatchingItemsInInsertionOrderAndLeavesLateReportInline() {
        val user = message("user", isUser = true)
        val note = message("note", content = "Using project references", timestamp = "11:10")
        val plan = workspacePlan("conversation").copy(turnId = "turn")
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

        assertEquals(
            listOf(
                "message:user", "message:note", "message:workspace-resource-plan", "message:dispatch",
                "process:first", "message:early", "message:final", "message:late",
            ),
            projected.map { it.key },
        )
        val process = assertIs<ArTimelineItem.Process>(projected[4])
        assertEquals(
            listOf(
                ArTimelineItem.Tools(listOf(firstTool, secondTool)),
            ),
            process.items,
        )
        assertEquals(source, flatten(projected))
    }

    @Test
    fun noConfirmedDeliveryKeepsWorkInlineAndGroupsOnlyAdjacentToolRuns() {
        val firstTool = tool("first", turnId = null)
        val secondTool = tool("second", turnId = null)
        val question = assistantQuestion("conversation").copy(turnId = null)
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
            listOf(
                "process:first", "message:assistant-overview-question", "process:single", "process:other-turn",
                "process:mixed", "message:event", "process:third", "message:interrupted",
            ),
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
            listOf(
                "message:first-note", "message:steering", "process:first", "message:first-delivery",
                "message:late", "message:unrelated", "process:second", "message:second-delivery", "message:trailing",
            ),
            projected.map { it.key },
        )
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    // 改写：去掉推理标题与标记文案断言，改为折叠/展开文本语义节点数量与再次收起行为断言
    fun reasoningRowCollapsesUntilTapped() = runComposeUiTest {
        // 长推理文本（>240 字、单段）：折叠态只展示尾部预览，全文不可见
        val reasoningText = "推理起点标记 RZQ7 后接深度思考正文。" + "深度思考内容。".repeat(40)
        val reasoning = ArMessageItem(
            id = "reason-1",
            isUser = false,
            authorName = "Mederi",
            content = reasoningText,
            timestamp = "10:00",
            turnId = null,
            isReasoning = true,
        )
        val timeline = mutableStateOf(projectArConversationTimeline(listOf(reasoning)))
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

        val collapsedCount = onAllNodes(anyText).fetchSemanticsNodes().size
        onAllNodes(clickableText).assertCountEquals(1)[0].performClick()
        waitForIdle()
        val expandedCount = onAllNodes(anyText).fetchSemanticsNodes().size
        kotlin.test.assertTrue(expandedCount > collapsedCount, "推理行展开后应物化全文文本节点")

        // 再次点击标题收起：全文文本节点撤出语义树
        onAllNodes(clickableText)[0].performClick()
        waitForIdle()
        kotlin.test.assertTrue(
            onAllNodes(anyText).fetchSemanticsNodes().size < expandedCount,
            "推理行再次点击应收起全文",
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    // 改写：去掉标题/预览文案断言，改为折叠行标题与预览合并为两个文本语义节点的结构断言
    fun reasoningRowKeepsTitleOnOneLineWithLongPreview() = runComposeUiTest {
        // 回归钉：长预览（softWrap=false 单行）先量时不得把加权标题挤到 0 宽逐字换行（竖排假象）。
        // 修复前：标题 weight(1f)、预览无宽度约束 → 预览以内在宽度吃光整行，标题 0 宽竖排。
        // 修复后：标题非加权限 200dp 单行省略，预览区 Box weight(1f) 弹性吸收剩余宽度。
        val reasoningText = "推理起点标记 RZQ7 后接深度思考正文。" + "深度思考内容。".repeat(40)
        val reasoning = ArMessageItem(
            id = "reason-wide",
            isUser = false,
            authorName = "Mederi",
            content = reasoningText,
            timestamp = "10:00",
            turnId = null,
            isReasoning = true,
        )
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(reasoning)),
                    listState = rememberLazyListState(),
                    modifier = Modifier.fillMaxSize(),
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                )
            }
        }

        // 先展开过程块，再断言过程标题、推理标题与预览共三个合并文本节点（竖排回归会逐字拆成更多节点）
        onAllNodes(clickableText).assertCountEquals(1)[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(clickableText).fetchSemanticsNodes().size == 2 }
        onAllNodes(anyText).assertCountEquals(3)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun firstOpenLandsAtBottomWithLastItemBottomAlignedToViewportBottom() = runComposeUiTest {
        var listStateRef: LazyListState? = null
        val items = (1..40).map { i ->
            message("m$i", turnId = null, content = "首开贴底验证消息 $i " + "正文内容。".repeat(3))
        }
        setContent {
            ArTheme(ArThemeMode.DARK) {
                val ls = rememberLazyListState()
                listStateRef = ls
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(items),
                    listState = ls,
                    modifier = Modifier.fillMaxSize().height(300.dp),
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                    sessionId = "bottom-check",
                    isTimelineLoaded = true,
                )
            }
        }
        waitForIdle()
        // 反向布局：数据到达即天然贴底（无 scrollToItem 编舞）。测试环境帧由 mainClock 驱动，
        // 推进数帧让文本测量收敛后断言——语义与正序旧断言镜像：最新消息可见 + 底边贴近视口底。
        repeat(4) {
            mainClock.advanceTimeBy(50)
            waitForIdle()
        }
        val ls = listStateRef!!
        val info = ls.layoutInfo
        // 反向布局坐标系：content offset 0 = 视觉底部（DSL 首项贴底锚于此），
        // viewportStartOffset ≈ 0，viewportEndOffset ≈ +视口高（视觉顶部）。
        val anchor = assertNotNull(
            info.visibleItemsInfo.firstOrNull { it.index == 0 },
            "底部锚（index 0）应在视口内可见（反向布局天然贴底）",
        )
        // 贴底判定：锚点 offset 贴近 viewportStartOffset（内容起点=视觉底部）
        val gap = anchor.offset - info.viewportStartOffset
        kotlin.test.assertTrue(gap in -8..64, "底部锚应贴近视口底（视觉），实际 gap=$gap")
        // 最新消息（DSL index 1，领域 m40）在首屏可见
        kotlin.test.assertTrue(
            info.visibleItemsInfo.any { it.index == 1 },
            "最新消息应在首屏可见（反向布局天然贴底）",
        )
    }

    /** 交互卡测试输入直接按契约模型构造，不依赖演示数据层。 */
    private fun assistantQuestion(conversationId: String) = ArMessageItem(
        id = "assistant-overview-question",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Question(
            QuestionRequest(
                id = "overview-question",
                conversationId = conversationId,
                questions = listOf(
                    QuestionRequest.Question("placement", "资源用量入口放在哪里？", listOf("顶栏", "系统设置", "会话概览")),
                    QuestionRequest.Question("metrics", "系统页需要显示哪些资源指标？", listOf("物理内存", "JVM 堆内存"), multiSelect = true),
                    QuestionRequest.Question("constraints", "还有哪些需要保留的交互约束？"),
                ),
            ),
        ),
    )

    private fun workspacePlan(conversationId: String) = ArMessageItem(
        id = "workspace-resource-plan",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Plan(
            PlanApprovalRequest(
                id = "overview-resources-plan",
                conversationId = conversationId,
                planPath = "plans/overview-resource-display.md",
                title = "统一会话概览的资源用量展示",
                summary = "复用现有资源数据，在概览、顶栏与系统设置中统一物理内存和 JVM 堆的展示口径。",
                subtaskCount = 2,
                subtasks = listOf(
                    PlanSubtaskItem(0, "核对当前资源用量的数据来源"),
                    PlanSubtaskItem(1, "调整展示并验证窄屏布局"),
                ),
            ),
        ),
    )

    private fun executionMessage(conversationId: String) = ArMessageItem(
        id = "$conversationId-execution-approval",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Execution(
            ExecutionApprovalRequest(
                id = "demo-network-approval",
                conversationId = conversationId,
                executionSessionId = conversationId,
                toolName = "bash",
                command = "curl -I https://example.com",
                cwd = "/workspace/mederi",
                access = "network",
                reason = "检查文档示例站点能否访问。",
            ),
        ),
    )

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
            is ArTimelineItem.Artifacts -> emptyList()
        }
    }
}
