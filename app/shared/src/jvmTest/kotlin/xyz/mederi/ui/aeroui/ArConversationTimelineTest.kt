package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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

class ArConversationTimelineTest {
    @Test
    fun pendingExecutionApprovalStaysInlineAfterADelivery() {
        val progress = message("progress", content = "Checking files")
        val pending = executionMessage("conversation").copy(turnId = progress.turnId)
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

        // 顶部标题头已删（T0–T3）：作者名不再渲染任何文本，改断言正文内容 + 标题头删除回归防线
        val process = hasText("工作过程") or hasText("Work")
        val tools = hasText("2 次工具调用") or hasText("2 tool calls")
        onNode(process).assertDoesNotExist()
        onNodeWithText("Reading project files", substring = true).assertIsDisplayed()
        onNode(tools).assertIsDisplayed()
        onNodeWithText("read_file").assertDoesNotExist()
        onNodeWithText("Interim author").assertDoesNotExist()

        runOnIdle { timeline.value = projectArConversationTimeline(active + final.copy(isStreaming = true)) }
        waitForIdle()
        // 流式正文进入合并语义树需要一帧以上：等待节点出现，避免负载下偶发取空。
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText("Finished reviewing", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithText("Finished reviewing", substring = true).assertIsDisplayed()
        onNodeWithText("Reading project files", substring = true).assertIsDisplayed()
        onNode(process).assertDoesNotExist()

        runOnIdle { timeline.value = projectArConversationTimeline(active + final) }
        waitForIdle()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(process).fetchSemanticsNodes().isNotEmpty()
        }

        onNode(process).assertIsDisplayed()
        onNodeWithText("Finished reviewing", substring = true).assertIsDisplayed()
        onNodeWithText("Reading project files", substring = true).assertDoesNotExist()
        onNode(tools).assertDoesNotExist()
        onNodeWithText("Interim author").assertDoesNotExist()

        onNode(process).performClick()
        onNodeWithText("Reading project files", substring = true).assertIsDisplayed()
        onNode(tools).assertIsDisplayed()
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

    @OptIn(ExperimentalTestApi::class)
    @Test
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

        val label = hasText("已深度思考") or hasText("Thought")
        // 折叠态：标题显示，完整推理全文不可见
        onNode(label).assertIsDisplayed()
        onNodeWithText("RZQ7", substring = true).assertDoesNotExist()

        // 点击标题展开：推理全文可见
        onNode(label).performClick()
        onNodeWithText("RZQ7", substring = true).assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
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

        // 标题完整单行显示在预览存在的同时：竖排回归时标题文本节点会按「已\n深\n度…」
        // 逐字拆分节点，完整「已深度思考」四字合并文本节点即不存在 → 断言失败。
        val label = hasText("已深度思考") or hasText("Thought")
        onNode(label).assertIsDisplayed()
        // 尾部预览同样可见（折叠行头部右侧）
        onNode(hasText("深度思考内容", substring = true)).assertIsDisplayed()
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
