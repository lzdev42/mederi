package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/**
 * 对话流滚动跟随状态机行为测试（官方 CMP ui-test）：
 * - A1 贴底跟随：贴底时新消息到达，视口保持底部（index 0）；
 * - A2 上滑停跟随：用户滚离底部后，新消息不拽动阅读位置；
 * - A3 滚回底部恢复跟随：滚回底部后，后续新消息恢复贴底；
 * - A5 发送恢复：时间线出现新的用户消息时无条件恢复跟随。
 *
 * 用户滚动用组合作用域里的 animateScrollBy 模拟（跨帧动画滚动，与真实滚轮/惯性 fling 同构：
 * isScrollInProgress 在多帧间保持 true，滚动结束翻转 false——同步 scrollBy 会被快照流合并，
 * 无法产生「滚动结束」事件；桌面滚轮路径 NonTouchScrollingLogic.userScroll 亦为跨帧滚动，
 * 已按 CMP 1.13.0 源码核实）。
 */
@OptIn(ExperimentalTestApi::class)
class ArScrollFollowTest {

    private fun msg(id: String, isUser: Boolean = false, content: String = "消息正文 $id") = ArMessageItem(
        id = id,
        isUser = isUser,
        authorName = if (isUser) "You" else "Mederi",
        content = if (isUser) "用户消息 $id" else content,
    )

    /** 每条 4 行正文：40+ 条远超 500dp 视口，保证内容溢出可滚动 */
    private fun overflowTimeline(count: Int): List<ArMessageItem> = buildList {
        add(msg("u0", isUser = true))
        repeat(count) { add(msg("m$it", content = "消息正文内容 $it\n".repeat(4))) }
    }

    private fun LazyListState.assertNotAtBottom() {
        assertTrue(canScrollBackward, "预期已离开底部（canScrollBackward 应为 true）")
    }

    /** 组合作用域句柄：测试体内用它发起跨帧动画滚动 */
    private class Handle(var scope: CoroutineScope? = null)

    @Test
    fun followsBottomWhenNewMessagesArrive() = runComposeUiTest {
        val timeline = mutableStateOf(overflowTimeline(40))
        val state = LazyListState()
        val handle = Handle()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                handle.scope = rememberCoroutineScope()
                Box(Modifier.size(400.dp, 500.dp)) {
                    ArMessageStreamList(
                        timeline = projectArConversationTimeline(timeline.value),
                        listState = state,
                        modifier = Modifier.fillMaxSize(),
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                        sessionId = "scroll-follow",
                    )
                }
            }
        }
        waitForIdle()
        // 首开贴底
        assertEquals(0, state.firstVisibleItemIndex, "首开应在底部（reverseLayout index 0）")
        // 新消息到达：仍贴底
        runOnIdle { timeline.value = overflowTimeline(41) }
        waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex, "贴底时新消息到达应保持底部")
    }

    @Test
    fun stopsFollowingWhenUserScrollsUp() = runComposeUiTest {
        val timeline = mutableStateOf(overflowTimeline(40))
        val state = LazyListState()
        val handle = Handle()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                handle.scope = rememberCoroutineScope()
                Box(Modifier.size(400.dp, 500.dp)) {
                    ArMessageStreamList(
                        timeline = projectArConversationTimeline(timeline.value),
                        listState = state,
                        modifier = Modifier.fillMaxSize(),
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                        sessionId = "scroll-follow",
                    )
                }
            }
        }
        waitForIdle()
        // 用户上滑（reverseLayout：向后滚动 = firstVisibleItemIndex 增大）
        handle.scope!!.launch { state.animateScrollBy(600f) }
        waitForIdle()
        state.assertNotAtBottom()
        assertTrue(state.firstVisibleItemIndex > 0, "上滑后应离开底部，实际 index=${state.firstVisibleItemIndex}")
        // 新消息到达：阅读位置不被拽回底部
        runOnIdle { timeline.value = overflowTimeline(42) }
        waitForIdle()
        state.assertNotAtBottom()
        assertTrue(
            state.firstVisibleItemIndex > 0,
            "停跟随后新消息不得把视口拽回底部，实际 index=${state.firstVisibleItemIndex}",
        )
    }

    @Test
    fun resumesFollowingWhenScrolledBackToBottom() = runComposeUiTest {
        val timeline = mutableStateOf(overflowTimeline(40))
        val state = LazyListState()
        val handle = Handle()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                handle.scope = rememberCoroutineScope()
                Box(Modifier.size(400.dp, 500.dp)) {
                    ArMessageStreamList(
                        timeline = projectArConversationTimeline(timeline.value),
                        listState = state,
                        modifier = Modifier.fillMaxSize(),
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                        sessionId = "scroll-follow",
                    )
                }
            }
        }
        waitForIdle()
        // 上滑停跟随
        handle.scope!!.launch { state.animateScrollBy(600f) }
        waitForIdle()
        state.assertNotAtBottom()
        // 滚回底部（用户主动滚回）
        handle.scope!!.launch { state.animateScrollToItem(0) }
        waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex, "滚回底部应恢复贴底")
        // 后续新消息恢复跟随
        runOnIdle { timeline.value = overflowTimeline(43) }
        waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex, "恢复跟随后新消息应保持底部")
    }

    @Test
    fun resumesFollowingOnNewUserMessage() = runComposeUiTest {
        val timeline = mutableStateOf(overflowTimeline(40))
        val state = LazyListState()
        val handle = Handle()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                handle.scope = rememberCoroutineScope()
                Box(Modifier.size(400.dp, 500.dp)) {
                    ArMessageStreamList(
                        timeline = projectArConversationTimeline(timeline.value),
                        listState = state,
                        modifier = Modifier.fillMaxSize(),
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                        sessionId = "scroll-follow",
                    )
                }
            }
        }
        waitForIdle()
        // 用户上滑停跟随
        handle.scope!!.launch { state.animateScrollBy(600f) }
        waitForIdle()
        state.assertNotAtBottom()
        // 用户发送新消息（时间线尾部追加用户消息 + 回复）→ 恢复跟随贴底
        runOnIdle {
            timeline.value = overflowTimeline(44) + listOf(
                msg("u1", isUser = true), msg("m-reply", content = "回复内容"),
            )
        }
        waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex, "发送新用户消息后应恢复贴底跟随")
    }
}
