package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_status_compacting
import mederi.app.shared.generated.resources.ar_status_working
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 会话流尾两态标签：[compacting] = true 显示「正在压缩上下文...」（覆盖等待态），否则显示
 * 「工作中...」——主模型请求在途且首个输出未到达时挂在消息流末尾；AI 正文/推理开始流式即由
 * [shouldShowArWorkingIndicator] 收起，避免与 ArReasoningRow / ArAssistantBubble 流式占位重复。
 *
 * 视觉：单行「工作中」文案（消息头像删除后已去图标，与消息正文左缘对齐）——
 * 默认 1400ms 线性扫光（Brush.linearGradient 三档 textMuted→textPrimary→textMuted）；
 * [reducedMotion] = true 时退化为静态 textSecondary 文本。
 */
@Composable
fun ArWorkingIndicator(
    reducedMotion: Boolean = false,
    compacting: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val text = stringResource(if (compacting) Res.string.ar_status_compacting else Res.string.ar_status_working)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar-working-indicator"),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (reducedMotion) {
            WorkingLabelText(text = text, color = colors.textSecondary)
        } else {
            WorkingLabelShimmer(text = text, dim = colors.textMuted, highlight = colors.textPrimary)
        }
    }
}

@Composable
private fun WorkingLabelText(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        style = TextStyle(),
    )
}

@Composable
private fun WorkingLabelShimmer(text: String, dim: Color, highlight: Color) {
    // 实测文本宽度（Row 剩余宽度 ≠ 文本宽，色带必须按真实宽度横扫）
    var textWidth by remember { mutableFloatStateOf(0f) }
    val transition = rememberInfiniteTransition(label = "ar-working-shimmer")
    val sweep by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ar-working-sweep",
    )
    val width = textWidth.coerceAtLeast(1f)
    // 三档色带（dim→highlight→dim，带宽 2×文本宽）整体横扫：左缘暗 → 中部亮 → 右缘暗
    val bandCenter = sweep * width
    Text(
        text = text,
        color = dim,
        style = TextStyle(
            brush = Brush.linearGradient(
                colors = listOf(dim, highlight, dim),
                start = Offset(bandCenter - width, 0f),
                end = Offset(bandCenter + width, 0f),
            ),
        ),
        modifier = Modifier.onSizeChanged { textWidth = it.width.toFloat() },
    )
}
