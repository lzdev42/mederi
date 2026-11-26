package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_current_project
import mederi.app.shared.generated.resources.ar_settings_sandbox_absolute_path
import mederi.app.shared.generated.resources.settings_add
import mederi.app.shared.generated.resources.settings_remove
import mederi.app.shared.generated.resources.settings_sandbox_allowed_commands_desc
import mederi.app.shared.generated.resources.settings_sandbox_allowed_commands_placeholder
import mederi.app.shared.generated.resources.settings_sandbox_allowed_commands_title
import mederi.app.shared.generated.resources.settings_sandbox_bypassed
import mederi.app.shared.generated.resources.settings_sandbox_denied_commands_desc
import mederi.app.shared.generated.resources.settings_sandbox_denied_commands_placeholder
import mederi.app.shared.generated.resources.settings_sandbox_denied_commands_title
import mederi.app.shared.generated.resources.settings_sandbox_denied_paths_desc
import mederi.app.shared.generated.resources.settings_sandbox_denied_paths_placeholder
import mederi.app.shared.generated.resources.settings_sandbox_denied_paths_title
import mederi.app.shared.generated.resources.settings_sandbox_enabled
import mederi.app.shared.generated.resources.settings_sandbox_full_access
import mederi.app.shared.generated.resources.settings_sandbox_full_access_desc
import mederi.app.shared.generated.resources.settings_sandbox_needs_approval
import mederi.app.shared.generated.resources.settings_sandbox_needs_approval_desc
import mederi.app.shared.generated.resources.settings_sandbox_permissions_scope
import mederi.app.shared.generated.resources.settings_sandbox_permissions_title
import mederi.app.shared.generated.resources.settings_sandbox_retry
import mederi.app.shared.generated.resources.settings_sandbox_select_project
import mederi.app.shared.generated.resources.settings_sandbox_shell
import mederi.app.shared.generated.resources.settings_sandbox_title
import mederi.app.shared.generated.resources.settings_sandbox_unavailable
import mederi.app.shared.generated.resources.settings_sandbox_unknown
import mederi.app.shared.generated.resources.settings_sandbox_whitelist_desc
import mederi.app.shared.generated.resources.settings_sandbox_whitelist_placeholder
import mederi.app.shared.generated.resources.settings_sandbox_whitelist_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant

@Composable
internal fun ArSandboxSettings(
    projectId: String,
    projectName: String,
    settings: SandboxSettings,
    status: SandboxStatusInfo?,
    onCommand: (ArSettingsCommand) -> Unit,
    projects: List<ArWorkspaceItem> = emptyList(),
    onSelectProject: (String) -> Unit = {},
) {
    if (projectId.isBlank()) {
        ArSettingDetail(stringResource(Res.string.settings_sandbox_select_project))
        return
    }
    val save: (SandboxSettings) -> Unit = { onCommand(ArSettingsCommand.SaveSandbox(projectId, it)) }
    val scope = stringResource(Res.string.settings_sandbox_permissions_scope, projectName)
    ArSettingsGroup(stringResource(Res.string.settings_sandbox_permissions_title)) {
        if (projects.size > 1) {
            ArSettingsRow(stringResource(Res.string.ar_settings_current_project)) {
                ArSettingChoiceMenu(
                    projectId,
                    projects.map { SettingChoice(it.id, it.name) },
                    missingLabel = projectName,
                    onSelect = onSelectProject,
                )
            }
        }
        ArSettingsRow(projectName, scope) {
            ArSettingSegments(
                current = settings.mode,
                choices = listOf(
                    SettingChoice(ExecutionPermissionMode.NEEDS_APPROVAL, stringResource(Res.string.settings_sandbox_needs_approval)),
                    SettingChoice(ExecutionPermissionMode.FULL_ACCESS, stringResource(Res.string.settings_sandbox_full_access)),
                ),
                onSelect = { if (it != settings.mode) save(settings.copy(mode = it)) },
            )
        }
        val modeDetail = when (settings.mode) {
            ExecutionPermissionMode.NEEDS_APPROVAL -> Res.string.settings_sandbox_needs_approval_desc
            ExecutionPermissionMode.FULL_ACCESS -> Res.string.settings_sandbox_full_access_desc
        }
        ArSettingDetail(stringResource(modeDetail))
    }
    ArSettingsGroup(
        title = stringResource(Res.string.settings_sandbox_title),
        action = {
            ArButton(
                text = stringResource(Res.string.settings_sandbox_retry),
                onClick = { onCommand(ArSettingsCommand.RefreshSandbox(projectId)) },
                variant = ArButtonVariant.GHOST,
            )
        },
    ) {
        val statusText = when {
            settings.mode == ExecutionPermissionMode.FULL_ACCESS -> stringResource(Res.string.settings_sandbox_bypassed)
            status == null -> stringResource(Res.string.settings_sandbox_unknown)
            status.available -> stringResource(Res.string.settings_sandbox_enabled, status.backend)
            else -> stringResource(Res.string.settings_sandbox_unavailable)
        }
        ArSettingsRow(statusText, status?.detail?.takeIf(String::isNotBlank))
        status?.shell?.takeIf(String::isNotBlank)?.let { ArSettingDetail(stringResource(Res.string.settings_sandbox_shell, it)) }
    }
    key(projectId) {
        ArSandboxRuleEditor(
            strings = SandboxRuleStrings(
                Res.string.settings_sandbox_whitelist_title, Res.string.settings_sandbox_whitelist_desc,
                Res.string.settings_sandbox_whitelist_placeholder, absolutePath = true,
            ),
            values = settings.extraWritablePaths,
            onChange = { save(settings.copy(extraWritablePaths = it)) },
        )
        ArSandboxRuleEditor(
            strings = SandboxRuleStrings(
                Res.string.settings_sandbox_denied_paths_title, Res.string.settings_sandbox_denied_paths_desc,
                Res.string.settings_sandbox_denied_paths_placeholder, absolutePath = true,
            ),
            values = settings.deniedPaths,
            onChange = { save(settings.copy(deniedPaths = it)) },
        )
        ArSandboxRuleEditor(
            strings = SandboxRuleStrings(
                Res.string.settings_sandbox_allowed_commands_title, Res.string.settings_sandbox_allowed_commands_desc,
                Res.string.settings_sandbox_allowed_commands_placeholder,
            ),
            values = settings.allowedCommands,
            onChange = { save(settings.copy(allowedCommands = it)) },
        )
        ArSandboxRuleEditor(
            strings = SandboxRuleStrings(
                Res.string.settings_sandbox_denied_commands_title, Res.string.settings_sandbox_denied_commands_desc,
                Res.string.settings_sandbox_denied_commands_placeholder,
            ),
            values = settings.deniedCommands,
            onChange = { save(settings.copy(deniedCommands = it)) },
        )
    }
}

private data class SandboxRuleStrings(
    val title: StringResource,
    val description: StringResource,
    val field: StringResource,
    val absolutePath: Boolean = false,
)

@Composable
private fun ArSandboxRuleEditor(strings: SandboxRuleStrings, values: List<String>, onChange: (List<String>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val title = stringResource(strings.title)
    ArSettingsGroup(
        title = title,
        action = {
            ArButton(
                text = stringResource(Res.string.settings_add),
                onClick = { draft = ""; adding = true },
                variant = ArButtonVariant.GHOST,
            )
        },
    ) {
        ArSettingDetail(stringResource(strings.description))
        values.forEach { value ->
            key(value) {
                ArSettingsRow(value) {
                    ArButton(
                        text = stringResource(Res.string.settings_remove),
                        onClick = { onChange(values - value) },
                        variant = ArButtonVariant.GHOST,
                    )
                }
            }
        }
    }
    if (adding) {
        val value = draft.trim()
        val validPath = !strings.absolutePath || isAbsoluteSettingsPath(value)
        ArSettingsForm(
            title = title,
            onDismiss = { adding = false },
            onConfirm = { onChange(values + value); adding = false },
            canConfirm = value.isNotEmpty() && value !in values && validPath,
        ) {
            ArSettingsField(draft, { draft = it }, stringResource(strings.field), Modifier.fillMaxWidth())
            if (value.isNotEmpty() && !validPath) ArSettingDetail(stringResource(Res.string.ar_settings_sandbox_absolute_path))
        }
    }
}

private fun isAbsoluteSettingsPath(path: String): Boolean =
    path.startsWith('/') || path.startsWith("\\\\") ||
        (path.length >= 3 && path[0].isLetter() && path[1] == ':' && path[2] in listOf('/', '\\'))
