package xyz.mederi.ui.aeroui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 批次 4 ESC 返回通道契约（真实 Compose 键盘事件，非 mock）。
 *
 * 根 onKeyEvent（主阶段，子→父）承接 ArMainScreen 的 ESC→onSystemBack 通道；
 * 深层 onPreviewKeyEvent（捕获阶段，父→子）模拟 composer / media viewer 的局部消费。
 *
 * 实测冒泡顺序：deep onPreviewKeyEvent(KeyDown) 先于 root onKeyEvent(KeyUp)。
 * 深层未消费时 ESC 冒泡到根部触发统一返回；深层消费时局部语义优先生效。
 */
@OptIn(ExperimentalTestApi::class)
class ArEscChannelTest {

    /** ESC 未被深层消费时，根部 onKeyEvent 收到 KeyUp → 触发统一返回（onSystemBack）。 */
    @Test
    fun escBubblesToRootWhenUnconsumed() {
        var rootBack = 0
        runDesktopComposeUiTest(width = 400, height = 300) {
            setContent {
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { fr.requestFocus() }
                Box(
                    Modifier.size(400.dp).onKeyEvent { e ->
                        if (e.type == KeyEventType.KeyUp && e.key == Key.Escape) {
                            rootBack++
                            true
                        } else false
                    }
                ) {
                    Box(Modifier.testTag("esc-child").size(200.dp).focusRequester(fr).focusable())
                }
            }
            onNodeWithTag("esc-child").performKeyInput { pressKey(Key.Escape) }
            runOnIdle { assertEquals(1, rootBack, "未消费的 ESC 应冒泡到根部触发一次统一返回") }
        }
    }

    /** 深层局部消费 ESC 时：局部语义优先生效，且深层 preview 先于根部 onKeyEvent 执行。 */
    @Test
    fun deepPreviewConsumesEscBeforeRoot() {
        val order = mutableListOf<String>()
        var rootBack = 0
        var localCancel = 0
        runDesktopComposeUiTest(width = 400, height = 300) {
            setContent {
                val fr = remember { FocusRequester() }
                LaunchedEffect(Unit) { fr.requestFocus() }
                Box(
                    Modifier.size(400.dp).onKeyEvent { e ->
                        if (e.type == KeyEventType.KeyUp && e.key == Key.Escape) {
                            order += "root"
                            rootBack++
                            true
                        } else false
                    }
                ) {
                    Box(
                        Modifier
                            .testTag("esc-child")
                            .size(200.dp)
                            .focusRequester(fr)
                            .focusable()
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if (e.key == Key.Escape) {
                                    order += "local-preview"
                                    localCancel++
                                    true
                                } else false
                            }
                    )
                }
            }
            onNodeWithTag("esc-child").performKeyInput { pressKey(Key.Escape) }
            runOnIdle {
                assertEquals(1, localCancel, "深层 preview 应本地消费 ESC（composer 回滚 / media viewer 关闭）")
                assertTrue(
                    order.firstOrNull() == "local-preview",
                    "深层 onPreviewKeyEvent 应先于根部 onKeyEvent，实测顺序=$order",
                )
                println("ACCEPTANCE_JSON:{\"esc-bubble-order\":\"$order|rootBack=$rootBack\"}")
            }
        }
    }
}
