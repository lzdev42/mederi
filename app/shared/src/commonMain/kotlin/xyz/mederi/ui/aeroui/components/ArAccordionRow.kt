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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
                    .clickable(onClick = onToggle)
                    .padding(horizontal = if (borderless) 0.dp else 11.dp, vertical = headPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (leadingContent != null) {
                    leadingContent()
                    Spacer(modifier = Modifier.width(6.dp))
                }
                // 标题非加权 + 限宽（对齐 ProcessRow 成熟模式）：Row 先量非 weighted 子项，
                // 若标题挂 weight(1f) 而长摘要（如推理预览 softWrap=false 单行）先量吃光宽度，
                // 标题会分到 0 宽逐字换行（竖排假象）。标题限 200dp 内自适应、单行省略；
                // 剩余宽度全部留给 summaryContent（Box weight(1f) 弹性）。
                // 因此默认分支必须保留旧布局（推理行长预览需要占满剩余宽度）；工具行另走
                // titleFillsWidth：状态文案短且需贴紧箭头，改由标题加权吃满。
                Text(
                    text = title,
                    modifier = if (titleFillsWidth) {
                        Modifier
                            .weight(1f)
                            .padding(end = ArDimens.SpacingSm)
                    } else {
                        Modifier
                            .widthIn(max = 200.dp)
                            .padding(end = ArDimens.SpacingSm)
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isExpanded) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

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
