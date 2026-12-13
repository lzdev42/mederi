package xyz.emuci.markdown.renderer.internal.selection

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import xyz.emuci.markdown.renderer.Markdown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SelectionAutoScrollTest {
    @Test
    fun edge_velocity_is_directional_gradual_and_capped() {
        assertEquals(0f, selectionAutoScrollVelocity(100f, 0f, 200f, 40f, 1000f))
        assertEquals(-500f, selectionAutoScrollVelocity(20f, 0f, 200f, 40f, 1000f))
        assertEquals(500f, selectionAutoScrollVelocity(180f, 0f, 200f, 40f, 1000f))
        assertEquals(1000f, selectionAutoScrollVelocity(500f, 0f, 200f, 40f, 1000f))
        assertEquals(0f, selectionAutoScrollVelocity(20f, 0f, 0f, 40f, 1000f))
    }

    @Test
    fun allowance_requires_content_to_overflow_the_visible_edges() {
        // 静态模式：内容完整可见 → 气泡边缘不是视口边缘，两个方向都不滚。
        assertEquals(
            SelectionScrollAllowance(allowUpward = false, allowDownward = false),
            selectionScrollAllowance(150f, 202f, 150f, 202f, enableScroll = false),
        )
        // 静态模式：内容从视口顶边开始、向下溢出 → 上方没有隐藏内容，只允许向下滚。
        assertEquals(
            SelectionScrollAllowance(allowUpward = false, allowDownward = true),
            selectionScrollAllowance(0f, 2000f, 0f, 400f, enableScroll = false),
        )
        // 静态模式：内容上下都溢出可见区 → 两侧都允许。
        assertEquals(
            SelectionScrollAllowance(allowUpward = true, allowDownward = true),
            selectionScrollAllowance(-300f, 2000f, 0f, 400f, enableScroll = false),
        )
        // 静态模式：只被祖先裁掉顶部（底部完整可见）→ 只允许向上滚。
        assertEquals(
            SelectionScrollAllowance(allowUpward = true, allowDownward = false),
            selectionScrollAllowance(0f, 400f, 100f, 400f, enableScroll = false),
        )
        // 内部 LazyColumn 模式：根节点即视口，恒定双向允许。
        assertEquals(
            SelectionScrollAllowance(allowUpward = true, allowDownward = true),
            selectionScrollAllowance(0f, 400f, 0f, 400f, enableScroll = true),
        )
    }

    @Test
    fun velocity_respects_direction_allowance() {
        assertEquals(0f, selectionAutoScrollVelocity(180f, 0f, 200f, 40f, 1000f, allowDownward = false))
        assertEquals(500f, selectionAutoScrollVelocity(180f, 0f, 200f, 40f, 1000f, allowDownward = true))
        assertEquals(0f, selectionAutoScrollVelocity(20f, 0f, 200f, 40f, 1000f, allowUpward = false))
        assertEquals(-500f, selectionAutoScrollVelocity(20f, 0f, 200f, 40f, 1000f, allowUpward = true))
    }

    @Test
    fun internal_list_scrolls_with_stationary_pointer_and_stops_after_release() = runComposeUiTest {
        mainClock.autoAdvance = false
        var scrollOffset: (() -> Int)? = null
        var controllerRef: MarkdownSelectionController? = null
        setContent {
            val controller = rememberMarkdownSelectionController(rememberCoroutineScope(), rememberTextMeasurer())
            val list = rememberLazyListState()
            val dispatcher = remember { NestedScrollDispatcher() }
            val connection = remember { object : NestedScrollConnection {} }
            val pointerInitialized = remember { booleanArrayOf(false) }
            val pointerY = with(LocalDensity.current) { 178.dp.toPx() }
            controllerRef = controller
            scrollOffset = { list.firstVisibleItemScrollOffset }
            Box(
                Modifier.height(180.dp).fillMaxWidth()
                    .nestedScroll(connection, dispatcher)
                    .onGloballyPositioned {
                        controller.registry.setRoot(it)
                        if (!pointerInitialized[0]) {
                            pointerInitialized[0] = true
                            controller.state.dragPointerInWindow = it.localToWindow(Offset(20f, it.size.height - 2f))
                        }
                    },
            ) {
                LazyColumn(state = list) { item { Box(Modifier.height(2000.dp).fillMaxWidth()) } }
                SelectionAutoScrollHost(controller, list, true, dispatcher)
            }
        }
        mainClock.advanceTimeBy(500)
        runOnIdle {
            assertTrue(requireNotNull(scrollOffset).invoke() > 0, "stationary edge pointer must scroll internal list")
            requireNotNull(controllerRef).state.dragPointerInWindow = null
        }
        val stoppedAt = requireNotNull(scrollOffset).invoke()
        mainClock.advanceTimeBy(200)
        runOnIdle { assertEquals(stoppedAt, requireNotNull(scrollOffset).invoke()) }
    }

    @Test
    fun static_document_dispatches_scroll_to_parent_list() = runComposeUiTest {
        mainClock.autoAdvance = false
        var scrollOffset: (() -> Int)? = null
        var controllerRef: MarkdownSelectionController? = null
        setContent {
            val parent = rememberLazyListState()
            val unusedInnerList = rememberLazyListState()
            val controller = rememberMarkdownSelectionController(rememberCoroutineScope(), rememberTextMeasurer())
            val dispatcher = remember { NestedScrollDispatcher() }
            val connection = remember { object : NestedScrollConnection {} }
            val pointerInitialized = remember { booleanArrayOf(false) }
            val pointerY = with(LocalDensity.current) { 178.dp.toPx() }
            controllerRef = controller
            scrollOffset = { parent.firstVisibleItemScrollOffset }
            LazyColumn(Modifier.height(180.dp).fillMaxWidth(), state = parent) {
                item {
                    Box(
                        Modifier.height(2000.dp).fillMaxWidth()
                            .nestedScroll(connection, dispatcher)
                            .onGloballyPositioned {
                                controller.registry.setRoot(it)
                                if (!pointerInitialized[0]) {
                                    pointerInitialized[0] = true
                                    // Fixed window point at the bottom of the parent viewport.
                                    controller.state.dragPointerInWindow = it.localToWindow(Offset(20f, pointerY))
                                }
                            },
                    ) {
                        SelectionAutoScrollHost(controller, unusedInnerList, false, dispatcher)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        runOnIdle {
            assertTrue(requireNotNull(scrollOffset).invoke() > 0, "static markdown must scroll ancestor list")
            requireNotNull(controllerRef).state.dragPointerInWindow = null
        }
    }

    /**
     * 短消息气泡完整可见时，气泡自身的上下边缘不是阅读视口边缘：
     * 指针还在气泡内、屏幕中部拖选时不得带动外层列表滚动。
     * 修复前该用例失败：气泡底边被当成视口底边，指针进入 48dp 边缘带即触发逐帧自动滚。
     */
    @Test
    fun fully_visible_static_markdown_does_not_scroll_parent_list() = runComposeUiTest {
        lateinit var parent: LazyListState
        var controller: MarkdownSelectionController? = null
        setContent {
            parent = rememberLazyListState()
            LazyColumn(Modifier.width(400.dp).height(400.dp).testTag("list"), state = parent) {
                item { Box(Modifier.height(150.dp).fillMaxWidth()) }
                item {
                    Markdown(
                        markdown = "alpha line\n\nbeta line",
                        modifier = Modifier.fillMaxWidth().testTag("bubble"),
                        enableScroll = false,
                        header = {
                            val selection = LocalMarkdownSelectionController.current
                            SideEffect { controller = selection }
                        },
                    )
                }
                item { Box(Modifier.height(2000.dp).fillMaxWidth()) }
            }
        }
        awaitSelectionTestContent("markdown bubble") {
            runCatching { onNodeWithTag("bubble").fetchSemanticsNode().size.height > 0 }.getOrDefault(false)
        }
        mainClock.autoAdvance = false
        onNodeWithTag("bubble").performMouseInput {
            moveTo(Offset(0f, 8f))
            press()
            moveTo(Offset(380f, 40f))
        }
        mainClock.advanceTimeBy(200)
        val offsetEarly = parent.firstVisibleItemScrollOffset
        mainClock.advanceTimeBy(600)
        val offsetLate = parent.firstVisibleItemScrollOffset
        onNodeWithTag("bubble").performMouseInput { release() }
        runOnIdle {
            assertEquals(0, offsetEarly, "dragging inside a fully visible bubble must not scroll the parent list")
            assertEquals(0, offsetLate, "a stationary drag pointer must not keep scrolling the parent list")
            assertEquals("alpha line\nbeta line", requireNotNull(controller).selectedText)
        }
    }

    /** 反向保证：长消息被祖先列表裁切时，指针拖到可见区底部仍要带动外层列表滚动。 */
    @Test
    fun clipped_static_markdown_still_scrolls_parent_list_at_viewport_edge() = runComposeUiTest {
        lateinit var parent: LazyListState
        val longContent = (1..15).joinToString("\n\n") {
            "Paragraph $it wraps over a couple of lines so the item grows taller than the viewport."
        }
        setContent {
            parent = rememberLazyListState()
            LazyColumn(Modifier.width(400.dp).height(300.dp).testTag("list"), state = parent) {
                // 先占位一条，避免首帧 markdown 高度为 0 时 LazyColumn 把首可见项锚定到下一项。
                item { Box(Modifier.height(20.dp).fillMaxWidth()) }
                item {
                    Markdown(
                        markdown = longContent,
                        modifier = Modifier.fillMaxWidth().testTag("long"),
                        enableScroll = false,
                    )
                }
                item { Box(Modifier.height(2000.dp).fillMaxWidth()) }
            }
        }
        awaitSelectionTestContent("long markdown") {
            runCatching { onNodeWithTag("long").fetchSemanticsNode().size.height > 0 }.getOrDefault(false)
        }
        mainClock.autoAdvance = false
        onNodeWithTag("long").performMouseInput {
            moveTo(Offset(20f, 10f))
            press()
            moveTo(Offset(20f, 270f))
        }
        mainClock.advanceTimeBy(400)
        val offsetAtEdge = parent.firstVisibleItemScrollOffset
        onNodeWithTag("long").performMouseInput { release() }
        runOnIdle {
            assertTrue(offsetAtEdge > 0, "clipped static markdown must scroll the ancestor list at the viewport edge")
        }
    }
}
