package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveBy
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.theme.advanceDragWidth
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer

/**
 * 拖拽「跟手」契约：拖动期宽度严格 1:1 跟随指针，量化只在松手提交时做一次。
 *
 * 历史缺陷：每帧 delta 都走 `quantizeDockWidth`（4dp 步进取整），小于一个步进的位移被静默丢弃，
 * 拖得越久手柄与指针偏离越大（用户感知：不跟手、鼠标与拖拽按钮飘逸）。
 *
 * 共 2 个 @Test：
 * 1. advanceDragWidthIsOneToOne —— 纯函数：亚步进 delta 累加不被吞、min>max 时 max 优先；
 * 2. drawerHandleFollowsPointerOnSmallDeltas —— 真实手势：20 次 1px 小位移后手柄位移≈指针位移
 *    （旧实现恒为 0，新实现≈20px）；并断言不超调（飘逸的反方向）。
 * 观测写 `app/shared/build/ar-drag-follow-observations.json`。
 */
@OptIn(ExperimentalTestApi::class)
class ArDragFollowTest {

    @Test
    fun advanceDragWidthIsOneToOne() {
        var width = 300.dp
        repeat(30) { width = advanceDragWidth(width, 0.7.dp, 240.dp, 600.dp) }
        assertEquals(321f, width.value, 0.02f, "亚步进 delta 必须累加，不得被量化吞掉")
        val upperClamped = advanceDragWidth(500.dp, 400.dp, 240.dp, 600.dp)
        assertEquals(600f, upperClamped.value, "上限钳制")
        val degenerateClamped = advanceDragWidth(500.dp, 10.dp, 620.dp, 600.dp)
        assertEquals(600f, degenerateClamped.value, "退化区间 max 优先")
    }

    @Test
    fun drawerHandleFollowsPointerOnSmallDeltas() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val observations = linkedMapOf<String, String>()
        val hostedWidth = mutableStateOf(300.dp)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-drag-follow-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                side = ArDrawerSide.END,
                                initialWidth = 300.dp,
                                minWidth = 240.dp,
                                maxWidth = 600.dp,
                                hostedWidth = hostedWidth.value,
                                onWidthChange = { hostedWidth.value = it },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("阅读器内容")
                            }
                        }
                    }
                }
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true).assertExists()
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true).performTouchInput {
                    down(center)
                    // 先越过触摸抖动阈值，再用 20 次 1px 小位移验证跟手（旧实现每帧被 4dp 量化吞掉）。
                    moveBy(Offset(-20f, 0f))
                    repeat(20) { moveBy(Offset(-1f, 0f)) }
                    up()
                }
                waitForIdle()
                // 断言改为状态：移除手柄 bounds 位移，改判 onWidthChange 回写的宿主宽度增量
                val widened = hostedWidth.value - 300.dp
                val follows = widened >= 12.dp
                val noOvershoot = widened <= 30.dp
                observations["DRAG_FOLLOWS_POINTER"] = if (follows) "1" else "0"
                observations["DRAG_NO_OVERSHOOT"] = if (noOvershoot) "1" else "0"
                assertTrue(follows, "小步长拖动必须跟手：宿主宽度增量 $widened 应≥12dp（旧实现≈0）")
                assertTrue(noOvershoot, "拖拽不得超调：宿主宽度增量 $widened 应≤30dp（指针共移动 40dp，含触摸抖动阈值）")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
        val file = File("build/ar-drag-follow-observations.json").apply { parentFile.mkdirs() }
        val payload = Json.encodeToString(
            kotlinx.serialization.json.JsonObject.serializer(),
            buildJsonObject {
                observations.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
            },
        )
        file.writeText(payload, Charsets.UTF_8)
        // 断言改为状态标量：数字串观测改为整型比对
        assertEquals(1, observations["DRAG_FOLLOWS_POINTER"]?.toInt())
        assertEquals(1, observations["DRAG_NO_OVERSHOOT"]?.toInt())
    }
}
