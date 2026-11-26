package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_doc_drawer_eyebrow
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 项目文档详情抽屉（完全对齐 mederi.html 原型 docDrawer）
 */
@Composable
fun ArDocDrawer(
    document: ArDocumentItem?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    if (document == null) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.5f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.CenterEnd
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(ArDimens.DocDrawerWidth)
                .background(colors.bgSurfaceStrong)
                .border(
                    width = ArDimens.BorderThin,
                    color = colors.borderStrong,
                    shape = RoundedCornerShape(ArDimens.RadiusLg, 0.dp, 0.dp, ArDimens.RadiusLg)
                )
                .clickable(enabled = false) {}
                .padding(ArDimens.SpacingXl)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 抽屉顶栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_doc_drawer_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )

                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        size = 26.dp
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 标签与元数据
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ArBadge(text = document.category.label)
                    Text(
                        text = "${document.author} · ${document.time}",
                        fontSize = 11.sp,
                        color = colors.textMuted
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 文档标题
                Text(
                    text = document.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    lineHeight = 24.sp
                )

                if (document.description.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = document.description,
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        lineHeight = 17.sp
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(14.dp))

                // 文档 Markdown 正文
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        ArMarkdown(
                            content = document.content,
                            style = RenderStyle.Document,
                            enableScrollOverride = false
                        )
                    }
                }
            }
        }
    }
}
