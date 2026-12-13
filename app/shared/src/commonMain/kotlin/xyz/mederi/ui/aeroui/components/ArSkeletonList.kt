package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 会话加载骨架：数据到达前以与真实气泡同排版的占位条盖住空窗（左右交替圆角条 + 头像方块），
 * 扫光参数与 [ArWorkingIndicator] 同源（1400ms 线性、三档 bgSubtle→borderStrong→bgSubtle，带宽按容器宽）；
 * [reducedMotion] 时退化为静态占位条。占位条高/宽按气泡排版取近似行高，
 * 数据到达后由调用方先滚到底再撤骨架，避免高度跳变。
 */
@Composable
fun ArSkeletonList(
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val brush: Brush = if (reducedMotion) {
            Brush.linearGradient(listOf(colors.bgSubtle, colors.bgSubtle))
        } else {
            val transition = rememberInfiniteTransition(label = "ar-skeleton-sweep")
            val sweep by transition.animateFloat(
                initialValue = -1f,
                targetValue = 2f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1400, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "ar-skeleton-sweep-value",
            )
            val w = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val bandCenter = sweep * w
            Brush.linearGradient(
                colors = listOf(colors.bgSubtle, colors.borderStrong, colors.bgSubtle),
                start = Offset(bandCenter - w, 0f),
                end = Offset(bandCenter + w, 0f),
            )
        }
        val barShape = RoundedCornerShape(12.dp)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("ar-skeleton-list")
                .padding(horizontal = 4.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            repeat(2) {
                // 消息头像已删除（T0）：骨架与真实气泡同排版，占位条从列表左缘起排，无头像方块
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .widthIn(max = 420.dp)
                                .fillMaxWidth(0.72f)
                                .height(14.dp)
                                .clip(barShape)
                                .background(brush),
                        )
                        Box(
                            Modifier
                                .widthIn(max = 420.dp)
                                .fillMaxWidth(0.5f)
                                .height(14.dp)
                                .clip(barShape)
                                .background(brush),
                        )
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .widthIn(max = 320.dp)
                        .fillMaxWidth(0.55f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp))
                        .background(brush),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth(0.62f)
                        .height(14.dp)
                        .clip(barShape)
                        .background(brush),
                )
            }
            Spacer(Modifier.weight(1f))
        }
    }
}
