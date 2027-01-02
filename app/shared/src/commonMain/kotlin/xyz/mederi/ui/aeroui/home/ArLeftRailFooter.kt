package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.Bell
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Moon
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Sun
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_dismiss_notification
import mederi.app.shared.generated.resources.ar_settings_models_refreshed
import mederi.app.shared.generated.resources.ar_settings_notifications
import mederi.app.shared.generated.resources.ar_settings_topbar_home
import mederi.app.shared.generated.resources.ar_topbar_runtime_warning
import mederi.app.shared.generated.resources.settings_title
import mederi.app.shared.generated.resources.sidebar_toggle_theme
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.AppInfo
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.settings.ArTopBarNotification
import xyz.mederi.ui.aeroui.settings.ArTopBarNotificationKind
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors

private val NotificationMenuWidth = 240.dp

/** 左栏底部 footer：设置 / 首页 / 主题 / 条件通知 / 条件运行时告警（系统资源读数已迁入对话列底部栏）。 */
@Composable
internal fun ArLeftRailFooter(
    themeMode: ArThemeMode,
    notification: ArTopBarNotification?,
    missingRuntimeToolsCount: Int,
    onOpenHome: () -> Unit,
    onOpenSettings: () -> Unit,
    onThemeToggle: () -> Unit,
    onDismissNotification: () -> Unit,
    onOpenWelcomeModal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    Column(modifier.fillMaxWidth().testTag("ar-left-rail-footer")) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.panelHairline)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        ) {
            Row(
                modifier = Modifier
                    .testTag("ar-left-foot-settings")
                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                    .clickable(role = Role.Button, onClick = onOpenSettings)
                    .heightIn(min = 28.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(FeatherIcons.Settings, null, Modifier.size(14.dp), tint = colors.textSecondary)
                Text(stringResource(Res.string.settings_title), fontSize = 12.5.sp, color = colors.textSecondary)
            }
            Spacer(Modifier.width(8.dp))
            // 版本号（对话列底部 dock 栏迁来）：纯文字不可点
            Text(
                text = AppInfo.VERSION,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = colors.textMuted,
                maxLines = 1,
                modifier = Modifier.testTag("ar-left-foot-version"),
            )
            Spacer(Modifier.weight(1f))
            ArIconButton(
                icon = FeatherIcons.Layers,
                onClick = onOpenHome,
                modifier = Modifier.testTag("ar-left-foot-home"),
                contentDescription = stringResource(Res.string.ar_settings_topbar_home),
                size = ArControlSize.L,
                tint = colors.textPrimary,
            )
            ArIconButton(
                icon = if (themeMode == ArThemeMode.LIGHT) FeatherIcons.Sun else FeatherIcons.Moon,
                onClick = onThemeToggle,
                modifier = Modifier.testTag("ar-left-foot-theme"),
                contentDescription = stringResource(Res.string.sidebar_toggle_theme),
                size = ArControlSize.L,
            )
            if (notification != null) {
                ArLeftRailNotificationButton(notification, onDismissNotification)
            }
            if (missingRuntimeToolsCount > 0) {
                ArIconButton(
                    icon = FeatherIcons.AlertCircle,
                    onClick = onOpenWelcomeModal,
                    modifier = Modifier.testTag("ar-left-foot-runtime-warning"),
                    contentDescription = stringResource(Res.string.ar_topbar_runtime_warning, missingRuntimeToolsCount),
                    size = ArControlSize.L,
                    tint = colors.amber,
                    backgroundColor = colors.amberTint,
                )
            }
        }
    }
}

@Composable
private fun ArLeftRailNotificationButton(
    notification: ArTopBarNotification,
    onDismissNotification: () -> Unit
) {
    val colors = LocalArColors.current
    var expanded by remember(notification.id) { mutableStateOf(false) }
    Box {
        ArIconButton(
            icon = FeatherIcons.Bell,
            onClick = { expanded = !expanded },
            modifier = Modifier.testTag("ar-left-foot-notification"),
            contentDescription = stringResource(Res.string.ar_settings_notifications),
            size = ArControlSize.L,
            tint = colors.accentStrong,
            backgroundColor = colors.accentTint
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(max = NotificationMenuWidth),
            shape = RoundedCornerShape(ArDimens.RadiusLg),
            containerColor = colors.bgSurfaceStrong,
            border = BorderStroke(ArDimens.BorderThin, colors.borderSubtle)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = ArDimens.SpacingMd, vertical = ArDimens.SpacingXs),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm)
            ) {
                val text = when (notification.kind) {
                    ArTopBarNotificationKind.MESSAGE -> notification.message
                    ArTopBarNotificationKind.MODELS_REFRESHED ->
                        stringResource(Res.string.ar_settings_models_refreshed, notification.message)
                }
                Text(text, color = colors.textPrimary, fontSize = 13.sp)
                ArButton(
                    text = stringResource(Res.string.ar_settings_dismiss_notification),
                    onClick = {
                        expanded = false
                        onDismissNotification()
                    },
                    variant = ArButtonVariant.GHOST
                )
            }
        }
    }
}
