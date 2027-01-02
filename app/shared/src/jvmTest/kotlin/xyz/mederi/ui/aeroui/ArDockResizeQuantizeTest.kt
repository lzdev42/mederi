package xyz.mederi.ui.aeroui

import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.quantizeDockWidth
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 右面板拖拽宽度量化（quantizeDockWidth，4dp 步进网格）纯函数验证：
 * 步进内小 delta 死区、跨步进按网格取整、越界 clamp 与退化区间防护。
 */
class ArDockResizeQuantizeTest {

    // ── 1. 步进内小 delta：量化后宽度不变（死区）──

    @Test
    fun subStepDeltaKeepsWidth() {
        var width = quantizeDockWidth(480.dp, 1.dp, 320.dp, 800.dp)
        assertEquals(480.dp, width)
        width = quantizeDockWidth(width, 1.dp, 320.dp, 800.dp)
        assertEquals(480.dp, width)
        width = quantizeDockWidth(width, 1.dp, 320.dp, 800.dp)
        assertEquals(480.dp, width)
    }

    // ── 2. 跨步进：按 4dp 网格 round 半步进（485 → 484）──

    @Test
    fun crossingStepUpdatesWidth() {
        val crossed = quantizeDockWidth(480.dp, 5.dp, 320.dp, 800.dp)
        assertEquals(484f, crossed.value)
    }

    // ── 3. clamp 到 [min, max]；退化区间 min > max 时 max 优先不抛异常 ──

    @Test
    fun clampsToBounds() {
        val upper = quantizeDockWidth(480.dp, 500.dp, 320.dp, 800.dp)
        assertEquals(800f, upper.value)
        assertEquals(320.dp, quantizeDockWidth(480.dp, (-500).dp, 320.dp, 800.dp))
        val degenerate = quantizeDockWidth(480.dp, 0.dp, 900.dp, 800.dp)
        assertEquals(800f, degenerate.value)
    }
}
