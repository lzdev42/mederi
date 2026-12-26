package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 标题文字：最多 2 行、自动换行、高度自适应；2 行仍放不下时，鼠标悬停（桌面）或长按（触控）弹出气泡显示全文。
 *
 * 换行优先于截断——不给标题加固定宽度上限，父布局给多宽就占多宽，放得下就完整显示。
 */
@Composable
fun ArWrapTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalArColors.current.textPrimary,
    fontSize: TextUnit = 12.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
) {
    ArOverflowBubbleText(
        text = text,
        maxLines = 2,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = TextUnit.Unspecified,
    )
}

/**
 * Aero 描述文字：固定 1 行省略；放不下时鼠标悬停（桌面）或长按（触控）弹出气泡显示全文。
 *
 * 单行是刻意的——描述挤占列表高度，读全文的通道是气泡，不是把行撑高。
 */
@Composable
fun ArOneLineDesc(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalArColors.current.textSecondary,
    fontSize: TextUnit = 11.sp,
    fontWeight: FontWeight? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    ArOverflowBubbleText(
        text = text,
        maxLines = 1,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = lineHeight,
    )
}

/**
 * 溢出才开气泡的文字实现：
 * - 用 `TextLayoutResult.hasVisualOverflow` 实测是否真的被截断，没截断就不开气泡（气泡会跟着文字一起变，不会误弹）；
 * - 气泡用 Material3 [TooltipBox]：它内部按指针类型分流——鼠标移入显示、触控长按显示，
 *   不需要在代码里判断设备（对齐 docs/design/mobile/README.md 的 R0：形态只由输入推导，不做设备判定）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArOverflowBubbleText(
    text: String,
    maxLines: Int,
    modifier: Modifier,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight?,
    lineHeight: TextUnit,
) {
    var overflowed by remember(text) { mutableStateOf(false) }

    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        state = rememberTooltipState(isPersistent = false),
        enableUserInput = overflowed,
        tooltip = { ArTextTooltipBubble(text) },
        modifier = modifier,
    ) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            lineHeight = lineHeight,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { overflowed = it.hasVisualOverflow },
        )
    }
}

/** 全文气泡：与 ArHelpTooltip 同族外观，只承载被截断的原文，不设标题行。 */
@Composable
private fun ArTextTooltipBubble(text: String) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .testTag("ar-text-tooltip")
            .widthIn(max = 320.dp)
            .shadow(10.dp, RoundedCornerShape(ArDimens.RadiusMd))
            .clip(RoundedCornerShape(ArDimens.RadiusMd))
            .background(colors.bgSurfaceStrong)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = colors.textPrimary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}
