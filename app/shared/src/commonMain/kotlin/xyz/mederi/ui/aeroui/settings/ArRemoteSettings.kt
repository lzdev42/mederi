package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.settings_hide
import mederi.app.shared.generated.resources.settings_panel_save_config
import mederi.app.shared.generated.resources.settings_remote_lan_address_title
import mederi.app.shared.generated.resources.settings_remote_no_lan
import mederi.app.shared.generated.resources.settings_remote_password_label
import mederi.app.shared.generated.resources.settings_remote_password_note
import mederi.app.shared.generated.resources.settings_remote_port_fallback
import mederi.app.shared.generated.resources.settings_remote_port_invalid
import mederi.app.shared.generated.resources.settings_remote_port_label
import mederi.app.shared.generated.resources.settings_remote_port_note
import mederi.app.shared.generated.resources.settings_remote_port_save
import mederi.app.shared.generated.resources.settings_remote_state_failed
import mederi.app.shared.generated.resources.settings_remote_state_idle
import mederi.app.shared.generated.resources.settings_remote_state_running
import mederi.app.shared.generated.resources.settings_remote_state_starting
import mederi.app.shared.generated.resources.settings_remote_title
import mederi.app.shared.generated.resources.settings_remote_unsupported_platform
import mederi.app.shared.generated.resources.settings_retry
import mederi.app.shared.generated.resources.settings_show
import mederi.app.shared.generated.resources.settings_tunnel_api_token_label
import mederi.app.shared.generated.resources.settings_tunnel_api_token_note
import mederi.app.shared.generated.resources.settings_tunnel_desc
import mederi.app.shared.generated.resources.settings_tunnel_domain_label
import mederi.app.shared.generated.resources.settings_tunnel_domain_required_label
import mederi.app.shared.generated.resources.settings_tunnel_invalid_domain
import mederi.app.shared.generated.resources.settings_tunnel_no_token
import mederi.app.shared.generated.resources.settings_tunnel_public_url_title
import mederi.app.shared.generated.resources.settings_tunnel_running
import mederi.app.shared.generated.resources.settings_tunnel_start
import mederi.app.shared.generated.resources.settings_tunnel_stop
import mederi.app.shared.generated.resources.settings_tunnel_title
import mederi.app.shared.generated.resources.settings_tunnel_token_label
import mederi.app.shared.generated.resources.settings_tunnel_token_note
import mederi.app.shared.generated.resources.settings_tunnel_url_unknown
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArSwitch
import xyz.mederi.ui.aeroui.theme.ArDimens

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArRemoteSettings(remote: ArRemoteSettingsData, onCommand: (ArSettingsCommand) -> Unit) {
    if (!remote.supported) {
        ArSettingDetail(stringResource(Res.string.settings_remote_unsupported_platform))
        return
    }
    var password by remember(remote.password) { mutableStateOf(remote.password) }
    var apiToken by remember(remote.apiToken) { mutableStateOf(remote.apiToken) }
    var tunnelToken by remember(remote.tunnelToken) { mutableStateOf(remote.tunnelToken) }
    var domain by remember(remote.domain) { mutableStateOf(remote.domain) }
    var tunnelError by remember { mutableStateOf<StringResource?>(null) }
    var portText by remember(remote.port) {
        mutableStateOf(if (remote.port > 0) remote.port.toString() else "")
    }
    var portError by remember { mutableStateOf<StringResource?>(null) }
    val label = stringResource(Res.string.settings_remote_title)
    val remoteAddress = remote.lanAddress
    fun save(value: ArRemoteSettingsData) {
        onCommand(ArSettingsCommand.SaveRemote(value))
    }
    val stateText = stringResource(
        when (remote.serverState) {
            ArRemoteServerState.Idle -> Res.string.settings_remote_state_idle
            ArRemoteServerState.Starting -> Res.string.settings_remote_state_starting
            is ArRemoteServerState.Running -> Res.string.settings_remote_state_running
            is ArRemoteServerState.Failed -> Res.string.settings_remote_state_failed
        },
    )
    ArSettingsGroup(label) {
        ArSettingsRow(label, stateText) {
            ArSwitch(
                checked = remote.enabled,
                onCheckedChange = { save(remote.copy(enabled = it, password = password)) },
                modifier = Modifier.semantics {
                    role = Role.Switch
                    contentDescription = label
                    toggleableState = ToggleableState(remote.enabled)
                },
            )
        }
        val portLabel = stringResource(Res.string.settings_remote_port_label)
        ArSettingsRow(portLabel, stringResource(Res.string.settings_remote_port_note)) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArSettingsField(
                        value = portText,
                        onValueChange = { portText = it; portError = null },
                        label = portLabel,
                        modifier = Modifier.weight(1f),
                        inputTestTag = "ar-remote-port-field",
                    )
                    ArButton(
                        text = stringResource(Res.string.settings_remote_port_save),
                        onClick = {
                            val parsed = portText.trim().toIntOrNull()
                            if (parsed == null || parsed !in 1..65535) {
                                portError = Res.string.settings_remote_port_invalid
                            } else {
                                portError = null
                                save(remote.copy(port = parsed))
                            }
                        },
                        variant = ArButtonVariant.GHOST,
                        modifier = Modifier.testTag("ar-remote-port-save"),
                    )
                }
                portError?.let { ArSettingDetail(stringResource(it), error = true) }
            }
        }
        when (val server = remote.serverState) {
            ArRemoteServerState.Idle, ArRemoteServerState.Starting -> Unit
            is ArRemoteServerState.Running -> {
                if (server.portFallback) {
                    ArSettingDetail(stringResource(Res.string.settings_remote_port_fallback, server.port))
                }
                if (remoteAddress.isNullOrBlank()) {
                    ArSettingDetail(stringResource(Res.string.settings_remote_no_lan))
                } else {
                    ArCopyableSettingRow(
                        stringResource(Res.string.settings_remote_lan_address_title),
                        "http://$remoteAddress:${server.port}",
                    )
                }
            }
            is ArRemoteServerState.Failed -> {
                ArSettingDetail(
                    stringResource(server.reason.key, *server.reason.args.toTypedArray()),
                    error = true,
                )
                ArButton(
                    text = stringResource(Res.string.settings_retry),
                    onClick = { onCommand(ArSettingsCommand.RetryRemote) },
                    variant = ArButtonVariant.OUTLINE,
                    modifier = Modifier.testTag("ar-remote-retry"),
                )
            }
        }
        if (remote.enabled) {
            ArSettingsSecretField(
                label = stringResource(Res.string.settings_remote_password_label),
                value = password,
                onChange = { password = it },
                hint = stringResource(Res.string.settings_remote_password_note),
            )
            if (password != remote.password) {
                ArButton(
                    text = stringResource(Res.string.settings_panel_save_config),
                    onClick = { save(remote.copy(password = password)) },
                    variant = ArButtonVariant.GHOST,
                )
            }
        }
    }
    if (!remote.enabled) return

    ArSettingsGroup(stringResource(Res.string.settings_tunnel_title)) {
        if (remote.tunnelRunning) {
            val publicUrl = remote.publicUrl
            ArSettingsRow(stringResource(Res.string.settings_tunnel_running)) {
                ArButton(
                    text = stringResource(Res.string.settings_tunnel_stop),
                    onClick = { save(remote.copy(tunnelRunning = false)) },
                    variant = ArButtonVariant.OUTLINE,
                )
            }
            if (publicUrl.isNullOrBlank()) ArSettingDetail(stringResource(Res.string.settings_tunnel_url_unknown))
            else ArCopyableSettingRow(stringResource(Res.string.settings_tunnel_public_url_title), publicUrl)
        } else {
            ArSettingDetail(stringResource(Res.string.settings_tunnel_desc))
            ArSettingsSecretField(
                label = stringResource(Res.string.settings_tunnel_api_token_label),
                value = apiToken,
                onChange = { apiToken = it; tunnelError = null },
                hint = stringResource(Res.string.settings_tunnel_api_token_note),
            )
            if (apiToken.isBlank()) {
                ArSettingsSecretField(
                    label = stringResource(Res.string.settings_tunnel_token_label),
                    value = tunnelToken,
                    onChange = { tunnelToken = it; tunnelError = null },
                    hint = stringResource(Res.string.settings_tunnel_token_note),
                )
            }
            ArSettingsField(
                value = domain,
                onValueChange = { domain = it; tunnelError = null },
                label = stringResource(if (apiToken.isBlank()) Res.string.settings_tunnel_domain_label else Res.string.settings_tunnel_domain_required_label),
                modifier = Modifier.fillMaxWidth(),
            )
            tunnelError?.let { ArSettingDetail(stringResource(it), error = true) }
            val draft = remote.copy(apiToken = apiToken.trim(), tunnelToken = tunnelToken.trim(), domain = domain.trim())
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
            ) {
                if (draft != remote) {
                    ArButton(
                        text = stringResource(Res.string.settings_panel_save_config),
                        onClick = {
                            if (draft.domain.isEmpty() || isTunnelHost(draft.domain)) save(draft)
                            else tunnelError = Res.string.settings_tunnel_invalid_domain
                        },
                        variant = ArButtonVariant.GHOST,
                    )
                }
                ArButton(
                    text = stringResource(Res.string.settings_tunnel_start),
                    onClick = {
                        tunnelError = when {
                            draft.apiToken.isBlank() && draft.tunnelToken.isBlank() -> Res.string.settings_tunnel_no_token
                            (draft.apiToken.isNotBlank() || draft.domain.isNotEmpty()) && !isTunnelHost(draft.domain) -> Res.string.settings_tunnel_invalid_domain
                            else -> null
                        }
                        if (tunnelError == null) save(draft.copy(tunnelRunning = true))
                    },
                )
            }
        }
    }
}

private fun isTunnelHost(value: String): Boolean =
    value.length <= 253 && value.split('.').let { labels ->
        labels.size >= 3 && labels.all { label ->
            label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
                label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
        }
    }

@Composable
private fun ArSettingsSecretField(label: String, value: String, onChange: (String) -> Unit, hint: String) {
    var reveal by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm), verticalAlignment = Alignment.CenterVertically) {
            ArSettingsField(value, onChange, label, Modifier.weight(1f), secret = !reveal)
            ArButton(
                text = stringResource(if (reveal) Res.string.settings_hide else Res.string.settings_show),
                onClick = { reveal = !reveal },
                variant = ArButtonVariant.GHOST,
            )
        }
        ArSettingDetail(hint)
    }
}
