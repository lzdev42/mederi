package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.ArrowRight
import compose.icons.feathericons.Globe
import compose.icons.feathericons.RotateCw
import kotlinx.coroutines.launch
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_browser_address
import mederi.app.shared.generated.resources.ar_dock_browser_back
import mederi.app.shared.generated.resources.ar_dock_browser_empty
import mederi.app.shared.generated.resources.ar_dock_browser_forward
import mederi.app.shared.generated.resources.ar_dock_browser_reload
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.inkcompose.SelectionMenuAction
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Immutable
data class ArDockBrowserPage(
    val address: String,
    val title: String,
    val text: String,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

@Composable
internal fun ArDockBrowser(
    page: ArDockBrowserPage?,
    onNavigate: (String) -> Unit,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    var address by rememberSaveable(page?.address) { mutableStateOf(page?.address.orEmpty()) }
    val documentScroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(page?.address) { documentScroll.scrollTo(0) }

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArBrowserNavigationButton(
                icon = FeatherIcons.ArrowLeft,
                label = stringResource(Res.string.ar_dock_browser_back),
                enabled = page?.canGoBack == true,
                onClick = onBack,
            )
            ArBrowserNavigationButton(
                icon = FeatherIcons.ArrowRight,
                label = stringResource(Res.string.ar_dock_browser_forward),
                enabled = page?.canGoForward == true,
                onClick = onForward,
            )
            ArBrowserNavigationButton(
                icon = FeatherIcons.RotateCw,
                label = stringResource(Res.string.ar_dock_browser_reload),
                enabled = page != null,
                onClick = {
                    address = page?.address.orEmpty()
                    scope.launch { documentScroll.scrollTo(0) }
                    onReload()
                },
            )
            ArDockTextField(
                value = address,
                onValueChange = { address = it },
                label = stringResource(Res.string.ar_dock_browser_address),
                onSubmit = {
                    val target = address.trim()
                    if (target.isNotEmpty()) onNavigate(target)
                },
                modifier = Modifier.weight(1f),
                icon = FeatherIcons.Globe,
            )
        }

        ArSurface(Modifier.weight(1f).fillMaxWidth(), color = colors.bgSurfaceStrong) {
            if (page != null && page.text.isNotBlank()) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(documentScroll).padding(ArDimens.SpacingXl),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                ) {
                    if (page.title.isNotBlank()) {
                        Text(page.title, color = colors.textPrimary, style = MaterialTheme.typography.titleLarge)
                    }
                    ArMarkdown(
                        content = page.text,
                        style = RenderStyle.Document,
                        sessionKey = page.address,
                        onLinkClick = onNavigate,
                        selectionMenuActions = listOf(SelectionMenuAction.Copy),
                        enableScrollOverride = false,
                    )
                }
            } else {
                Box(Modifier.fillMaxSize().padding(ArDimens.SpacingXl)) {
                    Text(
                        stringResource(Res.string.ar_dock_browser_empty),
                        modifier = Modifier.align(Alignment.Center),
                        color = colors.textMuted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArBrowserNavigationButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalArColors.current
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = colors.textSecondary,
            disabledContentColor = colors.textMuted.copy(alpha = 0.5f),
        ),
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp))
    }
}
