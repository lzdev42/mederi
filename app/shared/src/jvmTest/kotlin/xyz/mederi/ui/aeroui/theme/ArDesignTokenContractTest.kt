package xyz.mederi.ui.aeroui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 「安静画布」设计令牌契约：纯 JVM 读取运行时取值，观测写入 stdout 最后一行 JSON。 */
class ArDesignTokenContractTest {

    private fun hex(c: Color): String = c.toArgb().toUInt().toString(16).uppercase()

    @Test
    fun designTokens() {
        val observations = linkedMapOf(
            "dark_canvas" to hex(ArDarkColors.bgBase),
            "dark_panel" to hex(ArDarkColors.bgPanel),
            "dark_text_primary" to hex(ArDarkColors.textPrimary),
            "dark_accent" to hex(ArDarkColors.accent),
            "light_canvas" to hex(ArLightColors.bgBase),
            "light_accent" to hex(ArLightColors.accent),
        )
        println(
            Json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            ),
        )

        assertEquals("FF131618", observations["dark_canvas"])
        assertEquals("FF171A1D", observations["dark_panel"])
        assertEquals("FFB9BCBB", observations["dark_text_primary"])
        assertEquals("FF7DA593", observations["dark_accent"])
        assertEquals("FFF4F5F3", observations["light_canvas"])
        assertEquals("FF3F7A63", observations["light_accent"])
        // 断言改为状态：移除 roundToInt 数值串观测，直接比对设计令牌 Dp 常量
        assertEquals(360.dp, ArDimens.ProjectPaneWidth)
        assertEquals(336.dp, ArDimens.SessionOverviewWidth)
        assertEquals(808.dp, ArDimens.ChatMaxWidth)
    }
}
