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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_status_compacting
import mederi.app.shared.generated.resources.ar_status_working
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 会话流尾两态标签：[compacting] = true 显示「正在压缩上下文...」（覆盖等待态），否则显示
 * 「等待 AI 回复中...」——主模型请求在途且首个输出未到达时挂在消息流末尾；AI 正文/推理开始流式即由
 * [shouldShowArWorkingIndicator] 收起，避免与 ArReasoningRow / ArAssistantBubble 流式占位重复。
 *
 * 视觉：单行「等待 AI 回复中...」文案（消息头像删除后已去图标，与消息正文左缘对齐）——
 * 默认 1400ms 线性扫光（Brush.linearGradient 三档 textMuted→textPrimary→textMuted）；
 */
@Composable
fun ArWorkingIndicator(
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
        ArSweepText(text = text, dim = colors.textMuted, highlight = colors.textPrimary)
    }
}

/**
 * 扫光文字（流尾等待标签与「工作中」过程块标题共用）：1400ms 线性色带（dim→highlight→dim，
 * 带宽 2×实测文本宽）自左向右横扫。
 */
@Composable
internal fun ArSweepText(
    text: String,
    dim: Color,
    highlight: Color,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle(fontSize = ArType.Footnote),
    /** 最多行数：折叠行标题与普通标题同规则（默认 1 行起、放不下换行、最多 3 行）。 */
    maxLines: Int = Int.MAX_VALUE,
) {
    // 实测文本宽度（Row 剩余宽度 ≠ 文本宽，色带必须按真实宽度横扫）
    var textWidth by remember { mutableFloatStateOf(0f) }
    // 换行后行距稍微放开（与 ArWrapTitle 同规则）：单行吃字体自身行高，多行按 MULTI_LINE_HEIGHT_FACTOR 倍字号
    var lineCount by remember { mutableIntStateOf(1) }
    val effectiveStyle = if (style.lineHeight != TextUnit.Unspecified) {
        style
    } else if (lineCount > 1 && style.fontSize != TextUnit.Unspecified) {
        style.copy(lineHeight = style.fontSize * MULTI_LINE_HEIGHT_FACTOR)
    } else {
        style
    }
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
        style = effectiveStyle.copy(
            brush = Brush.linearGradient(
                colors = listOf(dim, highlight, dim),
                start = Offset(bandCenter - width, 0f),
                end = Offset(bandCenter + width, 0f),
            ),
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { lineCount = it.lineCount },
        modifier = modifier.onSizeChanged { textWidth = it.width.toFloat() },
    )
}
