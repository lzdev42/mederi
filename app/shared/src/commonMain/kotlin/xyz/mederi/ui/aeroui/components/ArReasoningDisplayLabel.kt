package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.reasoning_level_high
import mederi.app.shared.generated.resources.reasoning_level_low
import mederi.app.shared.generated.resources.reasoning_level_max
import mederi.app.shared.generated.resources.reasoning_level_medium
import mederi.app.shared.generated.resources.reasoning_level_none
import org.jetbrains.compose.resources.stringResource

internal val ArReasoningOptionKeys = listOf("最大", "高", "中", "低", "关闭")

@Composable
internal fun arReasoningDisplayLabel(value: String): String = when (value.trim().uppercase()) {
    "最大", "MAX" -> stringResource(Res.string.reasoning_level_max)
    "高", "HIGH" -> stringResource(Res.string.reasoning_level_high)
    "中", "MEDIUM" -> stringResource(Res.string.reasoning_level_medium)
    "低", "LOW" -> stringResource(Res.string.reasoning_level_low)
    "关闭", "NONE", "OFF" -> stringResource(Res.string.reasoning_level_none)
    else -> value
}
