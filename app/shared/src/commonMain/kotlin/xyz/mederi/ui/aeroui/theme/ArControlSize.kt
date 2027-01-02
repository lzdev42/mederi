package xyz.mederi.ui.aeroui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** ArUI 控件三档尺寸（唯一尺寸来源）：调用处只选档位，不写高度数字。 */
enum class ArControlSize(
    val height: Dp,
    val horizontalPadding: Dp,
    val fontSize: TextUnit,
    val iconSize: Dp,
    val radius: Dp,
) {
    S(24.dp, 8.dp, 11.sp, 12.dp, 6.dp),
    M(28.dp, 10.dp, 12.sp, 14.dp, 8.dp),
    L(32.dp, 14.dp, 13.sp, 16.dp, 10.dp),
}
