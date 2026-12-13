package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.*
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSettingsScreen(state: ArSettingsScreenState, onIntent: (ArWorkspaceIntent) -> Unit) {
    val tab = state.tab ?: return
    val data = state.data
    val colors = LocalArColors.current
    var query by remember { mutableStateOf("") }
    val goToTab: (ArSettingsTab) -> Unit = {
        query = ""
        onIntent(ArWorkspaceIntent.OpenSettings(it))
    }
    val close = { onIntent(ArWorkspaceIntent.CloseSettings) }
    val command: (ArSettingsCommand) -> Unit = { onIntent(ArWorkspaceIntent.ChangeSettings(it)) }

    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(ArDimens.SpacingLg), contentAlignment = Alignment.Center) {
            val compact = maxWidth < 690.dp
            ArSurface(
                modifier = Modifier.widthIn(max = 970.dp).fillMaxWidth().heightIn(max = 670.dp).fillMaxHeight(),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgPanel,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingXl, vertical = ArDimens.SpacingSm),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(Res.string.settings_title), color = colors.textPrimary,
                            fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        ArIconButton(icon = FeatherIcons.X, onClick = close, contentDescription = stringResource(Res.string.close))
                    }
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    if (state.saveFailed) {
                        Text(
                            stringResource(Res.string.ar_settings_update_failed), color = colors.red,
                            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingMd)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    val navigation: @Composable () -> Unit = {
                        ArSettingsTab.entries.forEach { entry ->
                            ArSettingsNavItem(entry, tab == entry, compact) { goToTab(entry) }
                        }
                    }
                    val content: @Composable () -> Unit = {
                        key(tab) {
                            val scroll = rememberScrollState()
                            LaunchedEffect(state.providerId, query.isBlank()) { scroll.scrollTo(0) }
                            val providerListOwnsScroll = tab == ArSettingsTab.PROVIDERS &&
                                state.providerId == null && query.isBlank()
                            val scrollModifier = if (providerListOwnsScroll) Modifier else Modifier.verticalScroll(scroll)
                            Column(
                                Modifier.fillMaxSize().then(scrollModifier).padding(ArDimens.SpacingXl),
                                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingLg),
                            ) {
                                if (query.isNotBlank()) {
                                    ArSettingsSearchResults(query.trim(), goToTab)
                                } else {
                                    Text(arSettingsTabTitle(tab), fontSize = 24.sp, fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary)
                                    when (tab) {
                                        ArSettingsTab.GENERAL -> ArGeneralSettings(
                                            theme = state.themeMode,
                                            reducedMotion = data.reducedMotion,
                                            language = data.language,
                                            onCommand = command,
                                            workingDirectory = state.workingDirectory,
                                            legacyDataDirectoryHint = state.legacyDataDirectoryHint,
                                            onSetWorkingDirectory = { onIntent(ArWorkspaceIntent.SetWorkingDirectory(it)) },
                                        )
                                        ArSettingsTab.PROVIDERS -> ArProviderSettings(
                                            data.providers, state.providerId,
                                            { onIntent(ArWorkspaceIntent.SelectSettingsProvider(it)) }, command,
                                            builtinPresets = data.builtinPresets,
                                        )
                                        ArSettingsTab.AGENTS -> ArAgentSettings(data, command, parentModel = data.providers
                                            .asSequence().flatMap { it.models.asSequence() }
                                            .firstOrNull { it.id == state.currentModel || it.providerModelId == state.currentModel || it.name == state.currentModel })
                                        ArSettingsTab.SANDBOX -> {
                                            val projects = state.workspaces.ifEmpty { listOf(state.currentWorkspace) }
                                            val project = projects.firstOrNull { it.id == state.sandboxProjectId }
                                                ?: state.currentWorkspace
                                            ArSandboxSettings(
                                                project.id, project.name, data.sandboxes[project.id] ?: SandboxSettings(),
                                                data.sandboxStatuses[project.id], command, projects,
                                                { onIntent(ArWorkspaceIntent.SelectSettingsSandboxProject(it)) },
                                            )
                                        }
                                        ArSettingsTab.REMOTE -> ArRemoteSettings(data.remote, command)
                                        ArSettingsTab.SYSTEM -> data.system?.let {
                                            ArSystemSettings(
                                                system = it,
                                                usageStatistics = state.usageStatistics,
                                                onRefreshUsage = { onIntent(ArWorkspaceIntent.LoadUsageStatistics) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val search: @Composable () -> Unit = {
                        ArSettingsSearchField(query, { query = it })
                    }
                    if (compact) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingMd)) { search() }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(ArDimens.SpacingMd),
                            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                        ) { navigation() }
                        HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                        Box(Modifier.weight(1f)) { content() }
                    } else {
                        Row(Modifier.fillMaxSize()) {
                            Box(
                                Modifier.width(210.dp).fillMaxHeight().background(colors.bgBase.copy(alpha = 0.24f))
                            ) {
                                Column(
                                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ArDimens.SpacingLg),
                                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                                ) {
                                    search()
                                    Spacer(Modifier.height(ArDimens.SpacingSm))
                                    navigation()
                                }
                            }
                            Box(Modifier.fillMaxHeight().width(ArDimens.BorderThin).background(colors.borderSubtle))
                            Box(Modifier.weight(1f)) { content() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArSettingsNavItem(tab: ArSettingsTab, active: Boolean, compact: Boolean, onClick: () -> Unit) {
    val colors = LocalArColors.current
    val tone = if (active) colors.accentStrong else colors.textSecondary
    val icon = when (tab) {
        ArSettingsTab.GENERAL -> FeatherIcons.Droplet
        ArSettingsTab.PROVIDERS -> FeatherIcons.Cpu
        ArSettingsTab.AGENTS -> FeatherIcons.Users
        ArSettingsTab.SANDBOX -> FeatherIcons.Shield
        ArSettingsTab.REMOTE -> FeatherIcons.Sliders
        ArSettingsTab.SYSTEM -> FeatherIcons.Activity
    }
    ArSelectableRow(
        active, onClick,
        modifier = (if (compact) Modifier else Modifier.fillMaxWidth())
            .semantics { role = Role.Tab; selected = active },
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        selectedBg = colors.accentTint,
    ) {
        Row(
            Modifier.heightIn(min = 39.dp).padding(horizontal = ArDimens.SpacingMd, vertical = ArDimens.SpacingXs),
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(15.dp))
            Text(arSettingsTabTitle(tab), color = tone, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ArSettingsSearchField(query: String, onChange: (String) -> Unit) {
    val colors = LocalArColors.current
    val label = stringResource(Res.string.ar_settings_search)
    var focused by remember { mutableStateOf(false) }
    ArSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        color = colors.bgInput,
        borderColor = if (focused) colors.accent else colors.borderStrong,
    ) {
        BasicTextField(
            query, onChange,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = label },
            singleLine = true,
            cursorBrush = SolidColor(colors.accentStrong),
            textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
            decorationBox = { inner ->
                Row(
                    Modifier.heightIn(min = 36.dp).padding(horizontal = ArDimens.SpacingSm),
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FeatherIcons.Search, contentDescription = null, tint = colors.textMuted,
                        modifier = Modifier.size(14.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(label, fontSize = 13.sp, color = colors.textMuted)
                        inner()
                    }
                }
            },
        )
    }
}

@Composable
private fun ArSettingsSearchResults(query: String, onSelect: (ArSettingsTab) -> Unit) {
    val topics = mapOf(
        ArSettingsTab.GENERAL to listOf(stringResource(Res.string.settings_language_title), stringResource(Res.string.settings_motion_title)),
        ArSettingsTab.PROVIDERS to listOf(stringResource(Res.string.settings_panel_base_url_label), stringResource(Res.string.ar_settings_provider_models), "API Key"),
        ArSettingsTab.AGENTS to listOf(stringResource(Res.string.settings_tab_agents)),
        ArSettingsTab.SANDBOX to listOf(stringResource(Res.string.settings_sandbox_title), stringResource(Res.string.settings_sandbox_whitelist_title)),
        ArSettingsTab.REMOTE to listOf(stringResource(Res.string.settings_remote_password_label), stringResource(Res.string.settings_tunnel_title)),
        ArSettingsTab.SYSTEM to listOf(
            stringResource(Res.string.ar_settings_topbar_system),
            stringResource(Res.string.ar_settings_system_physical_memory),
            stringResource(Res.string.sysinfo_heap),
        ),
    )
    val matches = ArSettingsTab.entries.mapNotNull { tab ->
        val title = arSettingsTabTitle(tab)
        val matching = topics[tab].orEmpty().filter { it.contains(query, ignoreCase = true) }
        if (title.contains(query, ignoreCase = true) || matching.isNotEmpty()) Triple(tab, title, matching) else null
    }
    ArSettingsGroup(stringResource(Res.string.ar_settings_search)) {
        if (matches.isEmpty()) {
            ArSettingsRow(stringResource(Res.string.ar_settings_search_empty))
        }
        matches.forEach { (tab, title, matching) ->
            ArSelectableRow(false, { onSelect(tab) }, Modifier.fillMaxWidth()) {
                Box(Modifier.padding(ArDimens.SpacingSm)) {
                    ArSettingsRow(title, matching.joinToString(" · ").takeIf { it.isNotEmpty() })
                }
            }
        }
    }
}

@Composable
private fun arSettingsTabTitle(tab: ArSettingsTab) = stringResource(when (tab) {
    ArSettingsTab.GENERAL -> Res.string.ar_settings_general
    ArSettingsTab.PROVIDERS -> Res.string.ar_settings_providers
    ArSettingsTab.AGENTS -> Res.string.settings_tab_agents
    ArSettingsTab.SANDBOX -> Res.string.ar_settings_sandbox
    ArSettingsTab.REMOTE -> Res.string.settings_tab_remote
    ArSettingsTab.SYSTEM -> Res.string.settings_tab_system
})
