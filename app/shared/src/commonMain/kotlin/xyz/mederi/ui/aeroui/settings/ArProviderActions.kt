package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import xyz.mederi.ui.aeroui.theme.ArDimens

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArProviderActions(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
