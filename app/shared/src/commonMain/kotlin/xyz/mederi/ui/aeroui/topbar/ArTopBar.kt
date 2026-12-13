package xyz.mederi.ui.aeroui.topbar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Activity
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.Bell
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Layers
import compose.icons.feathericons.MessageSquare
import compose.icons.feathericons.Moon
import compose.icons.feathericons.Settings
import compose.icons.feathericons.Sun
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_dismiss_notification
import mederi.app.shared.generated.resources.ar_settings_models_refreshed
import mederi.app.shared.generated.resources.ar_settings_notifications
import mederi.app.shared.generated.resources.ar_settings_topbar_assistant
import mederi.app.shared.generated.resources.ar_settings_topbar_home
import mederi.app.shared.generated.resources.ar_settings_topbar_main_session
import mederi.app.shared.generated.resources.ar_settings_topbar_new_session
import mederi.app.shared.generated.resources.ar_settings_topbar_primary_chat
import mederi.app.shared.generated.resources.ar_settings_topbar_resources
import mederi.app.shared.generated.resources.ar_settings_topbar_system
import mederi.app.shared.generated.resources.ar_settings_topbar_work
import mederi.app.shared.generated.resources.ar_topbar_runtime_warning
import mederi.app.shared.generated.resources.settings_title
import mederi.app.shared.generated.resources.sidebar_toggle_theme
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArItemActionKind
import xyz.mederi.ui.aeroui.components.ArItemActionsMenu
import xyz.mederi.ui.aeroui.components.ArSessionDropdownPopup
import xyz.mederi.ui.aeroui.components.arSessionDisplayTitle
import xyz.mederi.ui.aeroui.components.ArWorkspaceDropdownPopup
import xyz.mederi.ui.aeroui.settings.ArSettingsSystem
import xyz.mederi.ui.aeroui.settings.ArTopBarNotification
import xyz.mederi.ui.aeroui.settings.ArTopBarNotificationKind
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors

private val CompactTopBarWidth = 480.dp
private val NavigationMinWidth = 236.dp
private val NotificationMenuWidth = 240.dp
private val TopBarControlSize = 34.dp
private val TopBarToolIconSize = 16.dp

/** The project/session controls and system controls have independent layout slots. */
@Composable
internal fun ArTopBar(
    route: ArScreenRoute,
    appMode: ArAppMode,
    themeMode: ArThemeMode,
    currentWorkspace: ArWorkspaceItem,
    workspaces: List<ArWorkspaceItem>,
    currentSession: ArSessionItem?,
    sessions: List<ArSessionItem>,
    isLeftPaneVisible: Boolean,
    isRightPaneVisible: Boolean,
    onNavigateHome: () -> Unit,
    onSwitchAppMode: (ArAppMode) -> Unit,
    onThemeToggle: () -> Unit,
    onToggleLeftPane: () -> Unit,
    onToggleRightPane: () -> Unit,
    onSelectWorkspace: (ArWorkspaceItem) -> Unit,
    onWorkspaceAction: (ArWorkspaceItem, ArItemActionKind) -> Unit,
    onOpenWorkspaceModal: () -> Unit,
    onSelectSession: (ArSessionItem) -> Unit,
    onCreateSession: (String) -> Unit,
    onSessionAction: (ArSessionItem, ArItemActionKind) -> Unit,
    system: ArSettingsSystem?,
    notification: ArTopBarNotification?,
    onOpenSettings: () -> Unit,
    onOpenSystem: () -> Unit,
    onDismissNotification: () -> Unit,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    missingRuntimeToolsCount: Int = 0,
    onOpenWelcomeModal: () -> Unit = {},
) {
    val colors = LocalArColors.current
    val isHome = route == ArScreenRoute.HOME || route == ArScreenRoute.WELCOME
    val defaultSessionTitle = stringResource(Res.string.ar_settings_topbar_main_session)
    val newSessionTitle = stringResource(Res.string.ar_settings_topbar_new_session)

    var isProjectDropdownOpen by remember(route, appMode) { mutableStateOf(false) }
    var isSessionDropdownOpen by remember(route, appMode) { mutableStateOf(false) }

    val navigation: @Composable (Modifier) -> Unit = { navigationModifier ->
        when {
            isHome -> Box(navigationModifier, contentAlignment = Alignment.Center) {
                ArTopBarSegmentControl(
                    selectedMode = appMode,
                    onModeSelect = onSwitchAppMode,
                    reducedMotion = reducedMotion
                )
            }

            appMode == ArAppMode.CHAT -> Box(navigationModifier, contentAlignment = Alignment.Center) {
                Text(
                    text = currentSession?.let { arSessionDisplayTitle(it.title) }
                        ?: stringResource(Res.string.ar_settings_topbar_primary_chat),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            else -> Row(
                modifier = navigationModifier,
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArTopBarNavigationButton(
                            title = currentWorkspace.name,
                            icon = FeatherIcons.Folder,
                            expanded = isProjectDropdownOpen,
                            onClick = { isProjectDropdownOpen = !isProjectDropdownOpen },
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        ArItemActionsMenu(
                            onDeleteRequest = {
                                onWorkspaceAction(currentWorkspace, ArItemActionKind.DELETE)
                            },
                            onRenameRequest = {
                                onWorkspaceAction(currentWorkspace, ArItemActionKind.RENAME)
                            },
                        )
                    }
                    ArWorkspaceDropdownPopup(
                        isOpen = isProjectDropdownOpen,
                        workspaces = workspaces,
                        currentWorkspaceId = currentWorkspace.id,
                        onSelectWorkspace = onSelectWorkspace,
                        onNewWorkspace = onOpenWorkspaceModal,
                        onManageAll = onOpenWorkspaceModal,
                        onActionRequest = onWorkspaceAction,
                        onClose = { isProjectDropdownOpen = false }
                    )
                }
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArTopBarNavigationButton(
                            title = currentSession?.let { arSessionDisplayTitle(it.title) } ?: defaultSessionTitle,
                            icon = FeatherIcons.MessageSquare,
                            expanded = isSessionDropdownOpen,
                            onClick = { isSessionDropdownOpen = !isSessionDropdownOpen },
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        // 无会话时只有占位标题，没有可操作对象，不显示 ⋮
                        if (currentSession != null) {
                            ArItemActionsMenu(
                                onDeleteRequest = {
                                    onSessionAction(currentSession, ArItemActionKind.DELETE)
                                },
                                onRenameRequest = {
                                    onSessionAction(currentSession, ArItemActionKind.RENAME)
                                },
                            )
                        }
                    }
                    ArSessionDropdownPopup(
                        isOpen = isSessionDropdownOpen,
                        sessions = sessions,
                        currentSessionId = currentSession?.id.orEmpty(),
                        onSelectSession = onSelectSession,
                        onNewSession = { onCreateSession(newSessionTitle) },
                        onActionRequest = onSessionAction,
                        onClose = { isSessionDropdownOpen = false }
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor)
    ) {
        val compact = maxWidth < CompactTopBarWidth
        val toolbar: @Composable () -> Unit = {
            ArTopBarTools(
                system = system,
                notification = notification,
                showThemeShortcut = !compact,
                themeMode = themeMode,
                onThemeToggle = onThemeToggle,
                onOpenSettings = onOpenSettings,
                onOpenSystem = onOpenSystem,
                onDismissNotification = onDismissNotification,
                missingRuntimeToolsCount = missingRuntimeToolsCount,
                onOpenWelcomeModal = onOpenWelcomeModal,
            )
        }
        val horizontalPadding = if (compact) ArDimens.SpacingMd else ArDimens.SpacingXl
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding)
        ) {
            if (compact) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = ArDimens.TopBarHeight),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArTopBarHome(onNavigateHome = onNavigateHome)
                        toolbar()
                    }
                    navigation(Modifier.fillMaxWidth().padding(bottom = ArDimens.SpacingSm))
                }
            } else {
                ArTopBarDesktopLayout(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ArDimens.TopBarHeight),
                    leading = { ArTopBarHome(onNavigateHome = onNavigateHome) },
                    navigation = { navigation(Modifier) },
                    trailing = toolbar
                )
            }
        }
    }
}

@Composable
private fun ArTopBarDesktopLayout(
    modifier: Modifier,
    leading: @Composable () -> Unit,
    navigation: @Composable () -> Unit,
    trailing: @Composable () -> Unit
) {
    Layout(
        modifier = modifier,
        content = {
            Box { leading() }
            Box { navigation() }
            Box { trailing() }
        }
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = ArDimens.SpacingMd.roundToPx()
        val minNavigationWidth = NavigationMinWidth.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val brand = measurables[0].measure(loose)
        val tools = measurables[2].measure(
            loose.copy(maxWidth = (width - brand.width - 2 * gap - minNavigationWidth).coerceAtLeast(0))
        )
        val start = brand.width + gap
        val end = (width - tools.width - gap).coerceAtLeast(start)
        // Prefer a symmetric center band; expand it into the free side when the window narrows.
        val centeredWidth = width - 2 * maxOf(start, width - end)
        val navigationWidth = maxOf(centeredWidth, minNavigationWidth).coerceAtMost(end - start)
        val center = measurables[1].measure(loose.copy(maxWidth = navigationWidth))
        val centerX = ((width - center.width) / 2).coerceIn(start, end - center.width)
        val height = maxOf(brand.height, tools.height, center.height).coerceAtLeast(constraints.minHeight)
        layout(width, height) {
            brand.placeRelative(0, (height - brand.height) / 2)
            center.placeRelative(centerX, (height - center.height) / 2)
            tools.placeRelative(width - tools.width, (height - tools.height) / 2)
        }
    }
}

@Composable
private fun ArTopBarHome(onNavigateHome: () -> Unit) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .clickable(role = Role.Button, onClick = onNavigateHome)
            .padding(ArDimens.SpacingXs),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                .background(colors.accentTint),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FeatherIcons.Layers,
                contentDescription = stringResource(Res.string.ar_settings_topbar_home),
                tint = colors.accentStrong,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = "Mederi",
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            color = colors.textPrimary
        )
    }
}

@Composable
private fun ArTopBarNavigationButton(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .background(if (expanded) colors.bgHover else colors.bgSubtle)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = TopBarControlSize)
            .padding(horizontal = ArDimens.SpacingSm),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = colors.accentStrong)
        Text(
            text = title,
            modifier = Modifier.weight(1f, fill = false),
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Icon(FeatherIcons.ChevronDown, null, Modifier.size(12.dp), tint = colors.textMuted)
    }
}

@Composable
private fun ArTopBarTools(
    system: ArSettingsSystem?,
    notification: ArTopBarNotification?,
    showThemeShortcut: Boolean,
    themeMode: ArThemeMode,
    onThemeToggle: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSystem: () -> Unit,
    onDismissNotification: () -> Unit,
    missingRuntimeToolsCount: Int = 0,
    onOpenWelcomeModal: () -> Unit = {},
) {
    val colors = LocalArColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (missingRuntimeToolsCount > 0) {
            ArIconButton(
                icon = FeatherIcons.AlertCircle,
                onClick = onOpenWelcomeModal,
                contentDescription = stringResource(Res.string.ar_topbar_runtime_warning, missingRuntimeToolsCount),
                size = TopBarControlSize,
                iconSize = TopBarToolIconSize,
                tint = colors.amber,
                backgroundColor = colors.amberTint,
            )
        }
        // system == null（如遥控端无 ProcessStats / 拉取失败）时该位置不渲染：
        // 设置页永远可达（齿轮按钮），降级图标与摘要点击行为重复，无存在价值。
        if (system != null) {
            ArTopBarSystemSummary(system, onOpenSystem, Modifier.weight(1f, fill = false))
        }
        if (showThemeShortcut) {
            ArIconButton(
                icon = if (themeMode == ArThemeMode.LIGHT) FeatherIcons.Sun else FeatherIcons.Moon,
                onClick = onThemeToggle,
                contentDescription = stringResource(Res.string.sidebar_toggle_theme),
                size = TopBarControlSize,
                iconSize = TopBarToolIconSize
            )
        }
        if (notification != null) {
            ArTopBarNotificationButton(notification, onDismissNotification)
        }
        ArIconButton(
            icon = FeatherIcons.Settings,
            onClick = onOpenSettings,
            contentDescription = stringResource(Res.string.settings_title),
            size = TopBarControlSize,
            iconSize = TopBarToolIconSize,
            tint = colors.textPrimary
        )
    }
}

@Composable
private fun ArTopBarSystemSummary(
    system: ArSettingsSystem,
    onOpenSystem: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val usage = stringResource(
        Res.string.ar_settings_topbar_resources,
        system.physicalMemoryRssMb,
        system.jvmHeapUsedMb,
        system.jvmHeapMaxMb
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(ArDimens.RadiusSm))
            .clickable(role = Role.Button, onClick = onOpenSystem)
            .heightIn(min = TopBarControlSize)
            .padding(horizontal = ArDimens.SpacingXs),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = FeatherIcons.Activity,
            contentDescription = stringResource(Res.string.ar_settings_topbar_system),
            tint = colors.textMuted,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = listOf(system.version, system.platform, usage).filter(String::isNotBlank).joinToString(" · "),
            fontSize = 11.sp,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ArTopBarNotificationButton(
    notification: ArTopBarNotification,
    onDismissNotification: () -> Unit
) {
    val colors = LocalArColors.current
    var expanded by remember(notification.id) { mutableStateOf(false) }
    Box {
        ArIconButton(
            icon = FeatherIcons.Bell,
            onClick = { expanded = !expanded },
            contentDescription = stringResource(Res.string.ar_settings_notifications),
            size = TopBarControlSize,
            iconSize = TopBarToolIconSize,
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
