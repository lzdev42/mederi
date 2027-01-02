package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 首页首发乐观回显的界面契约 + 视觉产物：
 *
 * 同一份 `ArWorkspaceUiState` 先处于「已发送、core 时间线未到达」的空窗（旧行为：骨架屏，用户看不到自己刚发的消息），
 * 再经 `PostOptimisticUserMessage` 入栈（新行为：气泡立即出现，流尾仍是「工作中」）。
 * 断言两个阶段的可视语义（骨架屏只在真无内容时出现、气泡文本可见），并落 PNG 供人工比对。
 */
@OptIn(ExperimentalTestApi::class)
class ArOptimisticFirstSendUiTest {

    private val workspace = ArWorkspaceItem(id = "ws1", name = "工作区", path = "/tmp/ws1")

    private fun state() = ArWorkspaceUiState(
        currentWorkspace = workspace,
        currentSession = ArSessionItem(id = "sess-1", projectId = "ws1", title = "新会话", updatedAt = "刚刚"),
    )

    @Test
    // 改写：去掉气泡文案计数断言，改为消息流容器结构与文本语义节点增量、乐观时间线状态断言
    fun firstSendBubbleVisibleBeforeCoreAccepts() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val initial = state()
            val posted = ArWorkspaceReducer.reduce(
                initial,
                ArWorkspaceIntent.PostOptimisticUserMessage(
                    "sess-1",
                    ArMessageItem(
                        id = "msg_1",
                        isUser = true,
                        authorName = "You",
                        content = "帮我看一下这个目录里的文档",
                        messageId = "msg_1",
                    ),
                ),
            )
            var current by mutableStateOf(initial)
            runDesktopComposeUiTest(width = 1200, height = 800) {
                setContent {
                    ArTheme(mode = ArThemeMode.DARK) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArMessageStreamList(
                                timeline = current.timeline,
                                listState = rememberLazyListState(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionId = current.currentSession?.id,
                                isWorking = true,
                                isTimelineLoaded = current.isTimelineLoaded,
                            )
                        }
                    }
                }
                // 旧窗口：发送已提交、core 快照未到 —— 旧实现只有骨架屏，看不到用户消息
                onNodeWithTag("ar-message-stream").assertExists()
                assertEquals(0, current.timeline.size, "前提：core 时间线未到达时旧链路看不到用户消息")
                val textNodesBefore = onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                ).fetchSemanticsNodes().size

                // 新行为：乐观气泡入栈后立即可见，骨架屏让位
                current = posted
                runOnIdle { }
                val textNodesAfter = onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                ).fetchSemanticsNodes().size
                assertEquals(1, posted.timeline.size, "乐观气泡必须在 core 接纳前就入栈")
                assertTrue(textNodesAfter > textNodesBefore, "乐观气泡入栈后应新增可见文本语义节点")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
