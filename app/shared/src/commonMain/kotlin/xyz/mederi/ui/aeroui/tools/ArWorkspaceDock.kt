package xyz.mederi.ui.aeroui.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Terminal
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_browser
import mederi.app.shared.generated.resources.ar_dock_files
import mederi.app.shared.generated.resources.ar_dock_terminal
import mederi.app.shared.generated.resources.ar_settings_topbar_resources
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.settings.ArSettingsSystem
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.arConversationColumnWidth

@Composable
internal fun ArWorkspaceDock(
    dock: ArDockUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
    modifier: Modifier = Modifier,
    system: ArSettingsSystem? = null,
    conversation: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val terminalHeight = (maxHeight * 0.36f).coerceAtMost(260.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                conversation(Modifier.fillMaxSize())
            }
            AnimatedVisibility(
                visible = dock.terminalOpen,
                modifier = Modifier.arConversationColumnWidth(),
                enter = expandVertically(tween(220), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom) + fadeOut(tween(140)),
            ) {
                ArDockTerminal(
                    lines = dock.snapshot.terminalLines,
                    onSubmit = { onIntent(ArWorkspaceIntent.SubmitDockCommand(it)) },
                    onClose = { onIntent(ArWorkspaceIntent.ToggleDockTerminal) },
                    modifier = Modifier.fillMaxWidth().height(terminalHeight),
                )
            }
            ArDockBar(
                dock = dock,
                onIntent = onIntent,
                system = system,
            )
        }
    }
}

@Composable
private fun ArDockBar(
    dock: ArDockUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
    system: ArSettingsSystem? = null,
) {
    val colors = LocalArColors.current
    // 安静画布：底栏不再包在卡片里（无外框无底色），工具是 ghost 图标文字按钮；
    // 系统资源读数放左侧（可点进设置-系统），无数据时整块不渲染。
    Row(
        modifier = Modifier
            .arConversationColumnWidth()
            .fillMaxWidth()
            .testTag("ar-dock-bar")
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
    ) {
        if (system != null) {
            val usage = stringResource(
                Res.string.ar_settings_topbar_resources,
                system.physicalMemoryRssMb,
                system.jvmHeapUsedMb,
                system.jvmHeapMaxMb,
            )
            // 版本号已迁入左栏底部 footer（设置右边），这里只留平台 / 物理内存 / JVM 堆
            val resourceText = listOf(system.platform, usage)
                .filter(String::isNotBlank)
                .joinToString(" · ")
            Row(
                modifier = Modifier
                    .testTag("ar-dock-resources")
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) {
                        onIntent(ArWorkspaceIntent.OpenSettings(ArSettingsTab.SYSTEM))
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = resourceText,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("ar-dock-resources-text"),
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        ArDockToolButton(
            label = stringResource(Res.string.ar_dock_files),
            icon = FeatherIcons.Folder,
            isAccent = dock.explorerOpen,
            onClick = { onIntent(ArWorkspaceIntent.ToggleDockExplorer) },
        )
        ArDockToolButton(
            label = stringResource(Res.string.ar_dock_terminal),
            icon = FeatherIcons.Terminal,
            isAccent = dock.terminalOpen,
            onClick = { onIntent(ArWorkspaceIntent.ToggleDockTerminal) },
        )
        ArDockToolButton(
            label = stringResource(Res.string.ar_dock_browser),
            icon = FeatherIcons.Globe,
            isAccent = dock.tool == ArDockTool.BROWSER,
            onClick = { onIntent(ArWorkspaceIntent.ToggleDockBrowser) },
        )
    }
}

/** 无框图标文字按钮：无描边无底色，hover 才亮淡底，选中用强调色。 */
@Composable
private fun ArDockToolButton(
    label: String,
    icon: ImageVector,
    isAccent: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalArColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isAccent -> colors.accentTint
                    hovered -> colors.bgHover
                    else -> Color.Transparent
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .semantics { selected = isAccent }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isAccent) colors.accent else colors.textMuted,
            modifier = Modifier.size(12.5.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = if (isAccent) colors.accent else if (hovered) colors.textSecondary else colors.textMuted,
            maxLines = 1,
        )
    }
}
