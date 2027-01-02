package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.FileText
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.attachment_chars_unit
import mederi.app.shared.generated.resources.attachment_lines
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 对话流中的项目文档卡：整行可点击（打开右侧 reader 按 docId 拉正文），尾部为「打开」入口。
 * 正文流式生成中（streaming=true）只展示实时统计，不响应点击、不提示可打开；
 * 标签收尾落成文档引用后恢复可点击。本卡没有内嵌正文，只有 docId 与统计信息。
 */
@Composable
internal fun ArDocumentCard(
    document: ArDocumentRef,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = false,
        onClick = { if (!streaming) onClick() },
        modifier = modifier.fillMaxWidth().testTag("ar-document-card-${document.docId}"),
        shape = RoundedCornerShape(ArDimens.RadiusMd),
        selectedBg = colors.bgSurfaceStrong,
        hoverBg = colors.bgHover,
        unselectedBg = colors.bgSurface,
        unselectedBorderColor = colors.borderSubtle,
        borderWidth = ArDimens.BorderThin,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = ArDimens.SpacingSm, vertical = ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Icon(
                imageVector = FeatherIcons.FileText,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (streaming) colors.textSecondary else colors.accentStrong,
            )
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = document.title,
                    color = colors.textPrimary,
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOf(
                        stringResource(Res.string.attachment_lines, document.lineCount),
                        formatDocumentCharCount(
                            document.charCount,
                            stringResource(Res.string.attachment_chars_unit),
                        ),
                    ).joinToString(" · "),
                    color = colors.textSecondary,
                    fontSize = ArType.Footnote,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "打开",
                color = if (streaming) colors.textSecondary else colors.accentStrong,
                fontSize = ArType.Footnote,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 字符数简写（与 [ArArtifactCard] 同口径：≥1000 → "1.2k"）。 */
private fun formatDocumentCharCount(count: Int, unit: String): String =
    if (count >= 1000) "${count / 1000}.${(count % 1000) / 100}k $unit" else "$count $unit"
