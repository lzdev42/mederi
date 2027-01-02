package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.FileText
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.attachment_chars_unit
import mederi.app.shared.generated.resources.attachment_lines
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArArtifactItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 对话流中的文档产物卡片：整行可点击（打开右侧阅读器），流式未完成时尾部转圈。
 */
@Composable
internal fun ArArtifactCard(
    artifact: ArArtifactItem,
    isStreaming: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = false,
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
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
                tint = colors.accentStrong,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = artifact.title,
                    color = colors.textPrimary,
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = artifactMeta(artifact),
                    color = colors.textSecondary,
                    fontSize = ArType.Footnote,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (isStreaming && !artifact.isCompleted) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = colors.accentStrong,
                )
            } else {
                Icon(
                    imageVector = FeatherIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = colors.textSecondary,
                )
            }
        }
    }
}

/** 次级 meta：「12 行 · 3.4k 字符」（复用既有 attachment_lines / attachment_chars_unit 键）。 */
@Composable
private fun artifactMeta(artifact: ArArtifactItem): String {
    val unit = stringResource(Res.string.attachment_chars_unit)
    return listOf(
        stringResource(Res.string.attachment_lines, artifact.lineCount),
        formatArtifactCharCount(artifact.charCount, unit),
    ).joinToString(" · ")
}

/** 字符数简写（≥1000 → "1.2k"）。 */
private fun formatArtifactCharCount(count: Int, unit: String): String =
    if (count >= 1000) {
        val k = count / 1000
        val dec = (count % 1000) / 100
        "${k}.${dec}k $unit"
    } else {
        "$count $unit"
    }
