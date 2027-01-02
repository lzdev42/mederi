package xyz.mederi.ui.common

import androidx.compose.runtime.Composable
import kotlin.math.roundToLong
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.reasoning_level_high
import mederi.app.shared.generated.resources.reasoning_level_low
import mederi.app.shared.generated.resources.reasoning_level_max
import mederi.app.shared.generated.resources.reasoning_level_medium
import mederi.app.shared.generated.resources.reasoning_level_minimal
import mederi.app.shared.generated.resources.reasoning_level_none
import mederi.app.shared.generated.resources.reasoning_level_xhigh
import org.jetbrains.compose.resources.stringResource

/**
 * Token 短格式（自动切换单位，两位小数）：
 * ≥1e9 → b（1_500_000_000 → 1.50b）、≥1e6 → m（4_250_000 → 4.25m）、
 * ≥1000 → k（42_850 → 42.85k），否则原值；进位边界四舍五入收敛（999_999 → 1.00m）。
 */
internal fun formatTokenShort(tokens: Long): String {
    if (tokens < 1_000) return tokens.toString()
    // divisions = 已除以 1000 的次数（1→k、2→m、3→b、4→t）
    var scaled = tokens.toDouble() / 1_000.0
    var divisions = 1
    while (divisions < TokenCountUnits.size && scaled >= 1_000.0) {
        scaled /= 1_000.0
        divisions++
    }
    var hundredths = (scaled * 100).roundToLong()
    // 四舍五入进位到 1000.00 时收敛到下一单位（如 999_999 → 1.00m）
    if (hundredths >= 100_000 && divisions < TokenCountUnits.size) {
        scaled /= 1_000.0
        divisions++
        hundredths = (scaled * 100).roundToLong()
    }
    return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}${TokenCountUnits[divisions - 1]}"
}

private val TokenCountUnits = arrayOf("k", "m", "b", "t")

/** 推理档位显示名（唯一映射点，桌面下拉与移动端抽屉共用；未知档位回显原始值）。 */
@Composable
fun formatReasoningLevelLabel(level: String): String = when (level.uppercase()) {
    "MINIMAL" -> stringResource(Res.string.reasoning_level_minimal)
    "LOW" -> stringResource(Res.string.reasoning_level_low)
    "MEDIUM" -> stringResource(Res.string.reasoning_level_medium)
    "HIGH" -> stringResource(Res.string.reasoning_level_high)
    "XHIGH" -> stringResource(Res.string.reasoning_level_xhigh)
    "MAX" -> stringResource(Res.string.reasoning_level_max)
    "NONE", "OFF" -> stringResource(Res.string.reasoning_level_none)
    else -> level
}
