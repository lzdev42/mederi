package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronRight
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.worktrace_collapse
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 通用手风琴行
 */
@Composable
fun ArAccordionRow(
    title: String,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    headPadding: Dp = 9.dp,
    bodyPadding: Dp = 10.dp,
    borderless: Boolean = false,
    /** 工具行专用：状态文案按自然宽度先量，标题 weight(1f) 吃满剩余宽度；默认布局不变。 */
    titleFillsWidth: Boolean = false,
    /** 「工作中」过程块专用：标题文字改用 1400ms 扫光。 */
    titleSweep: Boolean = false,
    /** 标题字号：默认 12 保持既有调用点（概览面板等）；对话流传 ArType.Body（14，Claude 的 body 档）。 */
    titleFontSize: TextUnit = 12.sp,
    /** 标题配色覆盖（失败 / 中断标红）；null = 按展开态取默认灰阶。 */
    titleColor: Color? = null,
    /** 行头 Row 追加修饰（如运行中底色扫光）；展开体不受影响。 */
    headModifier: Modifier = Modifier,
    leadingContent: @Composable (RowScope.() -> Unit)? = null,
    summaryContent: @Composable (RowScope.() -> Unit)? = null,
    headActionContent: @Composable (RowScope.() -> Unit)? = null,
    bodyContent: @Composable () -> Unit
) {
    val colors = LocalArColors.current

    // 过程项（工具行 / 推理行 / 工具组 / 过程折叠组）用 borderless：无边框、展开态无背景，融进会话流
    ArSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        color = when {
            borderless -> Color.Transparent
            isExpanded -> colors.bgSurface
            else -> Color.Transparent
        },
        borderColor = when {
            borderless -> Color.Transparent
            isExpanded -> colors.borderStrong
            else -> colors.borderSubtle
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 水平内边距按模式分流：有边框模式（概览面板等）保留 11dp；
            // borderless（会话流内过程行）贴齐正文左缘 0dp，消除删除头像后的假头像位
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(headModifier)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = if (borderless) 0.dp else 11.dp, vertical = headPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leadingContent != null) {
                    leadingContent()
                    Spacer(modifier = Modifier.width(6.dp))
                }
                // 标题非加权 + 限宽（对齐 ProcessRow 成熟模式）：Row 先量非 weighted 子项，
                // 若标题挂 weight(1f) 而长摘要（如推理预览）先量吃光宽度，
                // 标题会分到 0 宽逐字换行（竖排假象）。标题限 200dp 内自适应，最多换 3 行；
                // 剩余宽度全部留给 summaryContent（Box weight(1f) 弹性）。
                // 因此默认分支必须保留旧布局（推理行长预览需要占满剩余宽度）；工具行另走
                // titleFillsWidth：标题加权吃满剩余宽度（行尾只剩箭头）。
                //
                // weight 必须挂在我们自己包的这层 Box 上：ArWrapTitle 内部是 Material3 TooltipBox，
                // 它先套一层不带 modifier 的 Box、把调用方的 modifier 挂到里层，Row 的 weight 会被吞掉
                // ——标题退回普通子项按满宽量完，右邻元素被挤成 0 宽（实测状态文字 0×72px 挤成竖排三行）。
                Box(
                    modifier = if (titleFillsWidth) {
                        Modifier
                            .weight(1f)
                            .padding(end = ArDimens.SpacingSm)
                    } else {
                        Modifier
                            .widthIn(max = 200.dp)
                            .padding(end = ArDimens.SpacingSm)
                    },
                ) {
                    if (titleSweep) {
                        ArSweepText(
                            text = title,
                            dim = colors.textMuted,
                            highlight = colors.textPrimary,
                            modifier = Modifier.testTag("ar-worktrace-active-title"),
                            style = TextStyle(fontSize = titleFontSize, fontWeight = FontWeight.SemiBold),
                            maxLines = 3,
                        )
                    } else {
                        ArWrapTitle(
                            text = title,
                            fontSize = titleFontSize,
                            color = titleColor
                                ?: if (isExpanded) colors.textPrimary else colors.textSecondary,
                        )
                    }
                }

                if (summaryContent != null) {
                    if (titleFillsWidth) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            summaryContent()
                        }
                    } else {
                        Box(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                summaryContent()
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }

                if (headActionContent != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        headActionContent()
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                }

                Icon(
                    imageVector = if (isExpanded) FeatherIcons.ChevronDown else FeatherIcons.ChevronRight,
                    contentDescription = stringResource(if (isExpanded) Res.string.worktrace_collapse else Res.string.worktrace_expand),
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp)
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(spring(dampingRatio = 0.85f)) + fadeIn(),
                exit = shrinkVertically(spring(dampingRatio = 0.85f)) + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (borderless) 0.dp else 11.dp, vertical = bodyPadding)
                ) {
                    bodyContent()
                }
            }
        }
    }
}
