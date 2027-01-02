package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronUp
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArEventCard(
    headerTag: String,
    bodyTag: String,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    leading: @Composable () -> Unit,
    title: @Composable RowScope.() -> Unit,
    actions: @Composable () -> Unit = {},
    body: @Composable ColumnScope.() -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val colors = LocalArColors.current

    Column(modifier.fillMaxWidth().testTag("ar-event-card")) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .padding(horizontal = 10.dp)
                .testTag(headerTag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading()
                Spacer(Modifier.width(6.dp))
                title()
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) FeatherIcons.ChevronUp else FeatherIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp),
                )
            }
            Row(
                Modifier.testTag("ar-event-card-actions"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                actions()
            }
        }
        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .testTag(bodyTag)
                    .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = body,
            )
        }
    }
}
