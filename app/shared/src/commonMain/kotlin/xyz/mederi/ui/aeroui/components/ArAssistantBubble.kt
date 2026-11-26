package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import compose.icons.feathericons.Layers
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * AI 智能体助理普通消息气泡
 */
@Composable
fun ArAssistantBubble(
    msg: ArMessageItem,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentTint),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FeatherIcons.Layers,
                contentDescription = null,
                tint = colors.accentStrong,
                modifier = Modifier.size(14.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = msg.authorName,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = msg.timestamp,
                    fontSize = 10.sp,
                    color = colors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            ArMarkdown(
                content = msg.content,
                enableScrollOverride = false
            )
        }
    }
}
