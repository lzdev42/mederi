package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.File
import compose.icons.feathericons.RotateCcw
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_rollback_begin
import mederi.app.shared.generated.resources.input_pending_image_thumbnail
import mederi.app.shared.generated.resources.input_text_meta
import mederi.app.shared.generated.resources.input_text_n
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.InkImage
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 用户消息气泡
 *
 * 正文之上渲染剪贴板图片缩略图（InkImage 直传 base64 data URI / 远程 URL）与粘贴大文本卡片；
 * 正文已剥离 `<pasted_text>` 原始标签（见 ArCoreProjection），仅卡片化展示元信息，不显示原始 XML。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArUserBubble(
    msg: ArMessageItem,
    modifier: Modifier = Modifier,
    isRollbackTarget: Boolean = false,
    onBeginRollback: (() -> Unit)? = null,
) {
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
    val rollbackAction = onBeginRollback?.takeIf {
        msg.content.isNotBlank() || msg.userImages.isNotEmpty() || msg.userPastedTexts.isNotEmpty()
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs, Alignment.End),
        verticalAlignment = Alignment.Bottom,
    ) {
        if (rollbackAction != null) {
            ArButton(
                onClick = rollbackAction,
                variant = ArButtonVariant.GHOST,
                leadingIcon = FeatherIcons.RotateCcw,
                text = stringResource(Res.string.ar_rollback_begin),
            )
        }
        ArMessageCopyButton(text = msg.content)
        Box(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .clip(shape)
                .background(if (isRollbackTarget) colors.accentTint else colors.bgSurfaceStrong)
                .border(
                    ArDimens.BorderThin,
                    if (isRollbackTarget) colors.accent.copy(alpha = 0.65f) else colors.borderSubtle,
                    shape,
                )
                .then(
                    if (rollbackAction != null) Modifier.semantics(mergeDescendants = true) { selected = isRollbackTarget }
                    else Modifier,
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (msg.userImages.isNotEmpty()) {
                    ArUserBubbleImageThumbs(msg)
                }
                if (msg.userPastedTexts.isNotEmpty()) {
                    ArUserBubblePastedTexts(msg)
                }
                if (msg.content.isNotBlank()) {
                    Text(
                        text = msg.content,
                        fontSize = ArType.Prose,
                        color = colors.textPrimary,
                        lineHeight = ArType.ProseLineHeight
                    )
                }
            }
        }
    }
}

/** 用户消息图片缩略图行（InkImage 直传 base64 data URI / 远程 URL，ContentScale.Crop 填满 56dp 方块）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArUserBubbleImageThumbs(msg: ArMessageItem) {
    val colors = LocalArColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        msg.userImages.forEach { img ->
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.bgSubtle)
                    .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(8.dp)),
            ) {
                InkImage(
                    model = img.url,
                    contentDescription = stringResource(Res.string.input_pending_image_thumbnail),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** 用户消息粘贴大文本卡片行（File 图标 + 序号 + 行/字数元信息，无删除按钮——历史消息不可编辑）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArUserBubblePastedTexts(msg: ArMessageItem) {
    val colors = LocalArColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        msg.userPastedTexts.forEach { item ->
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .widthIn(min = 140.dp, max = 200.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.bgSubtle)
                    .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = FeatherIcons.File,
                            contentDescription = null,
                            tint = colors.amber,
                            modifier = Modifier.size(11.dp),
                        )
                        Text(
                            text = stringResource(Res.string.input_text_n, item.index),
                            color = colors.textPrimary,
                            fontSize = ArType.Footnote,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(Res.string.input_text_meta, item.lineCount, item.charCount),
                        color = colors.textMuted,
                        fontSize = ArType.Caption,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
