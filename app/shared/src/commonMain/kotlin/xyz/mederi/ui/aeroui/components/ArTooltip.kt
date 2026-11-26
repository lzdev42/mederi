package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.HelpCircle
import compose.icons.feathericons.Info
import compose.icons.feathericons.Zap
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_tooltip_chat_title
import mederi.app.shared.generated.resources.ar_tooltip_main_chat_desc
import mederi.app.shared.generated.resources.ar_tooltip_main_chat_title
import mederi.app.shared.generated.resources.ar_tooltip_shared_memory
import mederi.app.shared.generated.resources.ar_tooltip_side_chat_desc
import mederi.app.shared.generated.resources.ar_tooltip_side_chat_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 风格通用悬浮信息气泡（Tooltip）
 *
 * 交互规格：
 * - 桌面端：光标移入（Hover）经 150ms 延迟自动弹出，移出经 150ms 缓冲后淡出；
 * - 触控端：轻触点击即可固定切换展开/收起；
 * - 视觉语言：完全继承 LocalArColors、深浅主题自适应、精细半透明卡片与细腻描边。
 */
@Composable
fun ArHelpTooltip(
    tooltipTitle: String,
    modifier: Modifier = Modifier,
    iconSize: Dp = 13.dp,
    touchTargetSize: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    var isTapped by remember { mutableStateOf(false) }
    var hoverVisible by remember { mutableStateOf(false) }
    var hideJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val colors = LocalArColors.current

    fun hoverShow() {
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(120)
            hoverVisible = true
        }
    }

    fun hoverHideDelayed() {
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(160)
            hoverVisible = false
        }
    }

    val isVisible = hoverVisible || isTapped

    Box(
        modifier = modifier
            .sizeIn(minWidth = touchTargetSize, minHeight = touchTargetSize)
            .clip(RoundedCornerShape(ArDimens.RadiusXs))
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> hoverShow()
                            PointerEventType.Exit -> hoverHideDelayed()
                        }
                    }
                }
            }
            .clickable {
                hideJob?.cancel()
                isTapped = !isTapped
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = FeatherIcons.HelpCircle,
            contentDescription = tooltipTitle,
            tint = if (isVisible) colors.accentStrong else colors.muted,
            modifier = Modifier.size(iconSize)
        )

        if (isVisible) {
            Popup(
                popupPositionProvider = remember(density) {
                    ArTooltipPositionProvider(with(density) { 8.dp.roundToPx() })
                },
                onDismissRequest = { isTapped = false; hoverVisible = false },
                properties = PopupProperties(focusable = false, dismissOnClickOutside = true)
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .shadow(12.dp, RoundedCornerShape(ArDimens.RadiusMd))
                        .clip(RoundedCornerShape(ArDimens.RadiusMd))
                        .background(colors.surface)
                        .border(1.dp, colors.line, RoundedCornerShape(ArDimens.RadiusMd))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = FeatherIcons.Info,
                                contentDescription = null,
                                tint = colors.accentStrong,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = tooltipTitle,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink
                            )
                        }

                        content()
                    }
                }
            }
        }
    }
}

/**
 * 计算浮层弹出位置（优先居中下方弹出，若触底则贴靠上方）
 */
internal class ArTooltipPositionProvider(
    private val spacingPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val preferredX = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val clampedX = preferredX.coerceIn(8, (windowSize.width - popupContentSize.width - 8).coerceAtLeast(0))

        val belowY = anchorBounds.bottom + spacingPx
        val aboveY = anchorBounds.top - popupContentSize.height - spacingPx

        val preferredY = if (belowY + popupContentSize.height <= windowSize.height - 8) {
            belowY
        } else if (aboveY >= 8) {
            aboveY
        } else {
            belowY.coerceIn(8, (windowSize.height - popupContentSize.height - 8).coerceAtLeast(0))
        }

        return IntOffset(clampedX, preferredY)
    }
}
