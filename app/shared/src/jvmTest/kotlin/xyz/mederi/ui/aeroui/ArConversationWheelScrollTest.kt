package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 对话页滚轮契约：消息滚动区 = 整个内容容器（容器全宽），对话列（ChatMaxWidth=700dp）以外、
 * 没有挂任何滚动组件的留白区（手风琴与对话列之间的间隙，窗口越宽越大）上滚滚轮也滚动对话消息列表；
 * 阅读器面板自己滚自己的，滚到头也不把对话带走。
 * 观测：对话列表 LazyColumn（testTag `ar-message-stream`）的语义滚动位置 value()。
 */
@OptIn(ExperimentalTestApi::class)
class ArConversationWheelScrollTest {

    private val json = Json

    private val workspace = ArWorkspaceItem(
        id = "ws-wheel-fallback",
        name = "Wheel Fallback",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val session = ArSessionItem(
        id = "sess-wheel-fallback",
        projectId = workspace.id,
        title = "Wheel fallback session",
        updatedAt = "now",
        type = ArSessionType.WORK,
    )

    private fun longTimeline(): List<ArTimelineItem> = projectArConversationTimeline(
        (1..40).map { i ->
            ArMessageItem(
                id = "msg-$i",
                isUser = i % 2 == 0,
                authorName = if (i % 2 == 0) "You" else "Mederi",
                content = "消息 $i：用于撑高对话列表、验证空白区滚轮转发。",
                timestamp = "09:00",
            )
        }
    )

    private fun ComposeUiTest.showWorkspace(dock: ArDockUiState? = null) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.fillMaxSize().testTag("wheel-fallback-preview")) {
                    ArWorkspaceScreen(
                        currentWorkspace = workspace,
                        currentSession = session,
                        requirements = emptyList(),
                        documents = emptyList(),
                        sessions = listOf(session),
                        timeline = longTimeline(),
                        dock = dock ?: ArDockUiState(workspaceId = workspace.id, snapshot = ArDockSnapshot()),
                        interactions = ArInteractionUiState(),
                        onIntent = {},
                        agentJobs = emptyList(),
                        isLeftPaneVisible = true,
                        isRightPaneVisible = true,
                        currentBranch = workspace.branch,
                        currentSandbox = workspace.sandboxMode,
                        currentPlanApproval = workspace.planApprovalMode,
                        currentModel = workspace.model,
                        currentReasoning = workspace.reasoning,
                        overviewExpandedRow = "",
                        usedTokens = 0L,
                        maxTokens = 1000000L,
                        thresholdPercent = 75,
                        bgTasks = emptyList(),
                        plans = emptyList(),
                        todos = emptyList(),
                        mcps = emptyList(),
                        skills = emptyList(),
                        rawMessages = emptyList(),
                        expandedRawSeqs = emptySet(),
                        appMode = ArAppMode.AGENT,
                        assistantSessions = emptyList(),
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.streamScrollValue(): Float {
        val node = onNodeWithTag("ar-message-stream", useUnmergedTree = true).fetchSemanticsNode()
        val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
        return range.value()
    }

    private fun ComposeUiTest.wheelAt(x: Float, y: Float, delta: Float) {
        onRoot().performMouseInput {
            moveTo(Offset(x, y))
            scroll(delta)
        }
        waitForIdle()
    }

    /** 在指定屏幕坐标滚一格，返回滚动位置变化量（绝对值）。方向未知时反向重试一次。 */
    private fun ComposeUiTest.wheelShiftAt(x: Float, y: Float): Float {
        val before = streamScrollValue()
        wheelAt(x, y, -5f)
        var moved = abs(streamScrollValue() - before)
        if (moved < 0.5f) {
            wheelAt(x, y, 5f)
            moved = abs(streamScrollValue() - before)
        }
        return moved
    }

    @Test
    fun blankAreasScrollConversation() = runDesktopComposeUiTest(width = 1920, height = 900) {
        showWorkspace()
        waitForIdle()

        // 1920 宽：左栏 0..360、对话列 610..1310、右栏 1584..1920 → 左空白 360..610、右空白 1310..1584
        val observations = linkedMapOf(
            "blank_left_wheel_scrolls" to "NOT_SCROLLED",
            "blank_right_wheel_scrolls" to "NOT_SCROLLED",
            "list_wheel_still_scrolls" to "NOT_SCROLLED",
            "wheel_step_consistent" to "UNKNOWN",
        )
        val blankLeftShift = wheelShiftAt(480f, 450f)
        val blankRightShift = wheelShiftAt(1440f, 450f)
        val listShift = wheelShiftAt(960f, 450f)
        observations["blank_left_wheel_scrolls"] =
            if (blankLeftShift >= 0.5f) "SCROLLED" else "NOT_SCROLLED"
        observations["blank_right_wheel_scrolls"] =
            if (blankRightShift >= 0.5f) "SCROLLED" else "NOT_SCROLLED"
        observations["list_wheel_still_scrolls"] =
            if (listShift >= 0.5f) "SCROLLED" else "NOT_SCROLLED"
        // 同为一次滚轮：空白区转发与列表自身滚动幅度一致（不叠加双滚）
        val maxShift = maxOf(blankLeftShift, blankRightShift, listShift)
        val minShift = minOf(blankLeftShift, blankRightShift, listShift)
        // 平滑滚动动画逐帧推进，取样时可能未完全静止 → 用相对容差判「同档位移」（转发不是逐像素转发）
        observations["wheel_step_consistent"] =
            if (maxShift > 0f && (maxShift - minShift) / maxShift <= 0.25f) {
                "CONSISTENT"
            } else {
                "MISMATCH(${blankLeftShift}/${blankRightShift}/${listShift})"
            }

        println(
            json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            )
        )
        assertEquals("SCROLLED", observations["blank_left_wheel_scrolls"])
        assertEquals("SCROLLED", observations["blank_right_wheel_scrolls"])
        assertEquals("SCROLLED", observations["list_wheel_still_scrolls"])
        assertEquals("CONSISTENT", observations["wheel_step_consistent"])
    }

    /** READER 面板与对话滚动互不串扰：阅读器自己滚自己的，阅读器滚到头也不把对话带走。 */
    @Test
    fun readerAndConversationDoNotConflict() = runDesktopComposeUiTest(width = 1920, height = 900) {
        val longDoc = (1..120).joinToString("\n\n") { i ->
            "## 第 $i 节\n\n这一段是阅读器正文，用于撑高文档验证滚动归属：第 $i 段内容。"
        }
        val artifact = ArArtifactItem(
            identifier = "doc-reader-probe",
            title = "长文档",
            type = "document",
            content = longDoc,
            isCompleted = true,
            lineCount = 240,
            charCount = longDoc.length,
        )
        showWorkspace(
            dock = ArDockUiState(
                workspaceId = workspace.id,
                snapshot = ArDockSnapshot(),
                tool = ArDockTool.READER,
                readerArtifact = artifact,
            )
        )
        waitForIdle()

        val observations = linkedMapOf(
            "reader_wheel_scrolls" to "NOT_SCROLLED",
            "chat_untouched_while_reader_scrolls" to "UNCHANGED",
            "chat_untouched_at_reader_end" to "UNCHANGED",
        )

        fun readerScrollNodeOrNull(): androidx.compose.ui.semantics.SemanticsNode? {
            return onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                    hasAnyAncestor(hasTestTag("ar-reader-content")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().firstOrNull()
        }

        fun readerScrollValue(): Float {
            if (readerScrollNodeOrNull() == null) {
                // 阅读器正文首帧要等 onSizeChanged → 重组后才出现在语义树里；按时间等而不是空转若干帧（并发负载下更稳）
                runCatching { waitUntil(timeoutMillis = 5_000) { readerScrollNodeOrNull() != null } }
            }
            return (readerScrollNodeOrNull() ?: error("reader scroll node not found"))
                .config[SemanticsProperties.VerticalScrollAxisRange].value()
        }

        // 断言改为交互：移除阅读器中心 x 几何读数，滚轮直接落在阅读器节点中心
        fun wheelOnReader(delta: Float) {
            onNodeWithTag("ar-reader-content", useUnmergedTree = true).performMouseInput {
                moveTo(center)
                scroll(delta)
            }
            waitForIdle()
        }
        onNodeWithTag("ar-reader-content", useUnmergedTree = true).assertExists()

        val chatBefore = streamScrollValue()
        var readerBefore = readerScrollValue()
        // 方向未知：先负向滚一格，没动就正向
        wheelOnReader(-5f)
        if (abs(readerScrollValue() - readerBefore) < 0.5f) wheelOnReader(5f)
        val readerStep = abs(readerScrollValue() - readerBefore)
        observations["reader_wheel_scrolls"] = if (readerStep >= 0.5f) "SCROLLED" else "NOT_SCROLLED"
        observations["chat_untouched_while_reader_scrolls"] =
            if (abs(streamScrollValue() - chatBefore) < 0.5f) "UNCHANGED" else "CHANGED(${streamScrollValue() - chatBefore})"

        // 把阅读器一路滚到头（正负都试，直到连续几格不再变化）
        val chatBeforeEnd = streamScrollValue()
        var stagnant = 0
        var last = readerScrollValue()
        repeat(80) {
            if (stagnant < 6) {
                wheelOnReader(-5f)
                val now = readerScrollValue()
                if (abs(now - last) < 0.5f) {
                    wheelOnReader(5f)
                    val now2 = readerScrollValue()
                    stagnant = if (abs(now2 - now) < 0.5f) stagnant + 1 else 0
                    last = now2
                } else {
                    stagnant = 0
                    last = now
                }
            }
        }
        // 到头后再滚几格，看会不会穿透到对话
        repeat(4) { wheelOnReader(5f) }
        repeat(4) { wheelOnReader(-5f) }
        observations["chat_untouched_at_reader_end"] =
            if (abs(streamScrollValue() - chatBeforeEnd) < 0.5f) "UNCHANGED" else "CHANGED(${streamScrollValue() - chatBeforeEnd})"

        println(
            json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            )
        )
        assertEquals("SCROLLED", observations["reader_wheel_scrolls"])
        assertEquals("UNCHANGED", observations["chat_untouched_while_reader_scrolls"])
        assertEquals("UNCHANGED", observations["chat_untouched_at_reader_end"])
    }
}
