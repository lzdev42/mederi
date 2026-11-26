package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Zap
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
 * 专门针对主聊与旁聊释义的定制 Tooltip
 */
@Composable
fun ArChatTypeHelpTooltip(
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    ArHelpTooltip(
        tooltipTitle = stringResource(Res.string.ar_tooltip_chat_title),
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "•",
                    fontSize = 11.sp,
                    color = colors.accentStrong,
                    fontWeight = FontWeight.Bold
                )
                Column {
                    Text(
                        text = stringResource(Res.string.ar_tooltip_main_chat_title),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink
                    )
                    Text(
                        text = stringResource(Res.string.ar_tooltip_main_chat_desc),
                        fontSize = 11.sp,
                        color = colors.muted,
                        lineHeight = 15.sp
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "•",
                    fontSize = 11.sp,
                    color = colors.purple,
                    fontWeight = FontWeight.Bold
                )
                Column {
                    Text(
                        text = stringResource(Res.string.ar_tooltip_side_chat_title),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink
                    )
                    Text(
                        text = stringResource(Res.string.ar_tooltip_side_chat_desc),
                        fontSize = 11.sp,
                        color = colors.muted,
                        lineHeight = 15.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                    .background(colors.tint)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = FeatherIcons.Zap,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(Res.string.ar_tooltip_shared_memory),
                    fontSize = 10.sp,
                    color = colors.accentStrong,
                    lineHeight = 14.sp
                )
            }
        }
    }
}
