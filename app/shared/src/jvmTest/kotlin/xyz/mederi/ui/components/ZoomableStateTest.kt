package xyz.mederi.ui.components

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [ZoomableState] 纯逻辑单测：夹紧、复位与指针锚点不变性（无组合环境）。 */
class ZoomableStateTest {

    /** st3_zoomable_state_clamps_and_resets：放大撞上限 → 平移 → 复位。 */
    @Test
    fun `双击复位后回到一倍`() {
        val state = ZoomableState()
        state.zoomAt(Offset(100f, 50f), 10f)
        assertEquals(8f, state.scale, "放大应撞上限 8x")
        state.pan(Offset(500f, 500f))
        assertTrue(state.offset != Offset.Zero, "平移后偏移应非零")
        state.reset()
        assertEquals(1f, state.scale, "复位后回到一倍")
        assertEquals(Offset.Zero, state.offset, "复位后偏移归零")
    }

    /** st3_zoom_not_below_floor：连续缩小精确停在下限，不得低于。 */
    @Test
    fun `缩放下限夹紧`() {
        val state = ZoomableState()
        repeat(10) { state.zoomAt(Offset(20f, 20f), 0.1f) }
        assertEquals(0.2f, state.scale, "缩放下限应精确夹紧到 0.2x")
        assertTrue(state.scale >= 0.2f, "缩放不得低于下限")
    }

    /** 判别力：指针下的内容点前后一致，公式不能被写死成纯 offset 平移。 */
    @Test
    fun `zoomAt 指针锚点不变性`() {
        val state = ZoomableState()
        val pointer = Offset(60f, 40f)
        state.zoomAt(pointer, 2f)
        assertEquals(Offset(-60f, -40f), state.offset, "2x 缩放后指针锚点应不漂移")
        assertEquals(2f, state.scale)
    }
}
