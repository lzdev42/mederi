package xyz.mederi.ui.aeroui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.emuci.inkcompose.MarkdownColors
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.syntax.ast.TokenType
import xyz.emuci.syntax.theme.CodeTheme
import xyz.emuci.syntax.theme.GithubLightTheme
import xyz.emuci.syntax.theme.OneDarkProTheme

internal fun ArColors.toCodeBlockBackground(): Color = when {
    !this.isDark -> Color(0xFFF0F2EF)
    this.bgBase == ArBlackColors.bgBase -> Color(0xFF0A0B0C)
    else -> Color(0xFF151718)
}

/**
 * 将 Aero 配色系统映射为 InkCompose 的代码语法高亮主题 [CodeTheme]。
 */
fun ArColors.toCodeTheme(backgroundOverride: Color? = null): CodeTheme {
    val palette = if (this.isDark) OneDarkProTheme else GithubLightTheme
    val resolvedBackground = backgroundOverride ?: this.toCodeBlockBackground()
    return object : CodeTheme {
        override val background: Color = resolvedBackground
        override val isDark: Boolean = this@toCodeTheme.isDark

        override fun colorFor(type: TokenType): Color = when (type) {
            TokenType.PLAIN, TokenType.IDENTIFIER, TokenType.PUNCTUATION -> this@toCodeTheme.textPrimary
            TokenType.COMMENT -> this@toCodeTheme.textMuted
            else -> {
                val token = palette.colorFor(type)
                val dim = this@toCodeTheme.codeTokenDim
                if (dim > 0f) lerp(token, resolvedBackground, dim) else token
            }
        }

        override val highlightedLineBackground: Color = this@toCodeTheme.accentTint.copy(alpha = 0.55f)
        override val diffAddedLineBackground: Color = this@toCodeTheme.diffAddedBg
        override val diffRemovedLineBackground: Color = this@toCodeTheme.diffRemovedBg
        override val diffMetaLineBackground: Color = Color.Transparent
        override val diffGutterTextColor: Color = this@toCodeTheme.textMuted
        override val diffGutterActionColor: Color = this@toCodeTheme.accentStrong
        override val diffExpanderBackground: Color = this@toCodeTheme.bgSubtle
        override val diffExpanderBorderColor: Color = this@toCodeTheme.borderStrong
        override val diffExpanderTextColor: Color = this@toCodeTheme.textSecondary
        override val diffHeaderBackground: Color = Color.Transparent
        override val diffHeaderTextColor: Color = this@toCodeTheme.textPrimary
        override val diffHeaderMutedTextColor: Color = this@toCodeTheme.textSecondary
        override val diffAddedTextColor: Color = this@toCodeTheme.diffAddedText
        override val diffRemovedTextColor: Color = this@toCodeTheme.diffRemovedText
    }
}

/**
 * 将 Aero 配色系统映射为 InkCompose 的 [MarkdownColors] 皮肤。
 * 遵循 Aero 原型：清透纸感、低对比度护眼黑、鼠尾草墨绿强调色与 1px 细线边框。
 */
fun ArColors.toMarkdownColors(): MarkdownColors = MarkdownColors(
    textPrimary = this.ink,
    textSecondary = this.text,
    textMuted = this.muted,
    link = this.accentStrong,
    divider = this.line,
    inlineCodeBackground = this.soft,
    codeBlockBackground = this.toCodeBlockBackground(),
    blockQuoteBorder = this.accentStrong,
    tableBorder = this.line,
    tableHeaderBackground = this.soft,
    taskCheckedColor = this.accentStrong,
    taskUncheckedColor = this.lineStrong,
    highlightColor = this.tint,
    isDark = this.isDark
)

/**
 * 获取适配当前 Aero 主题模式的 [MarkdownColors]。
 */
@Composable
fun rememberArMarkdownColors(): MarkdownColors {
    val colors = LocalArColors.current
    return remember(colors) {
        colors.toMarkdownColors()
    }
}

/**
 * 根据 Aero 原型视觉规范定制的排版版式 [RenderStyle]。
 *
 * 核心特征：
 * - 字体排版：对话流正文 15sp / 行高 24sp（ArType，取自 Claude 的 prose 档与中文行高规则）；
 * - 空间感：紧凑但呼吸感舒适，段落间距 8dp；
 * - 盒模型：代码块 10dp 圆角、行内代码 4dp 胶囊、关闭实线硬分割线；
 * - 引用块：3dp 鼠尾草墨绿侧边实线。
 */
@Composable
fun rememberArRenderStyle(
    style: RenderStyle = RenderStyle.Chat,
    compact: Boolean = false
): RenderStyle {
    return remember(style, compact) {
        if (compact) {
            // 适用于思维链/执行步骤等紧凑狭窄容器
            style.copy(
                bodyStyle = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Normal
                ),
                headingStyles = listOf(
                    TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 19.sp),
                    TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp),
                    TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp),
                    TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
                    TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, lineHeight = 15.sp),
                    TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 15.sp),
                ),
                inlineCodeStyle = SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                ),
                codeBlockStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                ),
                blockSpacing = 4.dp,
                listIndent = 14.dp,
                tableCellPadding = 4.dp,
                codeBlockPadding = 8.dp,
                blockQuotePadding = 6.dp,
                blockQuoteBorderWidth = 2.dp,
                showHeadingDividers = false,
                inlineCodeShape = RoundedCornerShape(ArDimens.RadiusXs),
                codeBlockShape = RoundedCornerShape(ArDimens.RadiusSm)
            )
        } else if (style == RenderStyle.Document) {
            // 适用于文档抽屉阅读器
            style.copy(
                bodyStyle = TextStyle(
                    fontSize = 14.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Normal
                ),
                headingStyles = listOf(
                    TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
                    TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
                    TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp),
                    TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
                    TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp),
                    TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
                ),
                inlineCodeStyle = SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp
                ),
                codeBlockStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                ),
                blockSpacing = 12.dp,
                listIndent = 20.dp,
                tableCellPadding = 6.dp,
                codeBlockPadding = 12.dp,
                blockQuotePadding = 10.dp,
                blockQuoteBorderWidth = 3.dp,
                showHeadingDividers = false,
                inlineCodeShape = RoundedCornerShape(ArDimens.RadiusXs),
                codeBlockShape = RoundedCornerShape(ArDimens.RadiusMd)
            )
        } else {
            // 对话流消息气泡主版式：字阶取 ArType（Claude 的 12 / 13 / 14 / 15），正文 15 / 行高 24
            style.copy(
                bodyStyle = TextStyle(
                    fontSize = ArType.Prose,
                    lineHeight = ArType.ProseLineHeight,
                    fontWeight = FontWeight.Normal
                ),
                headingStyles = listOf(
                    TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 25.sp),
                    TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
                    TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp),
                    TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
                    TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 21.sp),
                    TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
                ),
                inlineCodeStyle = SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = ArType.Code
                ),
                codeBlockStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = ArType.Code,
                    lineHeight = 19.sp
                ),
                blockSpacing = 8.dp,
                listIndent = 16.dp,
                tableCellPadding = 5.dp,
                codeBlockPadding = 10.dp,
                blockQuotePadding = 8.dp,
                blockQuoteBorderWidth = 3.dp,
                showHeadingDividers = false,
                inlineCodeShape = RoundedCornerShape(ArDimens.RadiusXs),
                codeBlockShape = RoundedCornerShape(ArDimens.RadiusMd)
            )
        }
    }
}
