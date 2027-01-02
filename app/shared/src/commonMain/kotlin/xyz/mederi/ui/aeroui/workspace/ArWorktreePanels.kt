package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_worktree_env_actions_title
import mederi.app.shared.generated.resources.ar_worktree_env_conflict
import mederi.app.shared.generated.resources.ar_worktree_env_empty
import mederi.app.shared.generated.resources.ar_worktree_env_log_title
import mederi.app.shared.generated.resources.ar_worktree_env_platform_hint
import mederi.app.shared.generated.resources.ar_worktree_env_run
import mederi.app.shared.generated.resources.ar_worktree_env_save
import mederi.app.shared.generated.resources.ar_worktree_env_setup_label
import mederi.app.shared.generated.resources.ar_worktree_env_title
import mederi.app.shared.generated.resources.ar_worktree_env_version
import mederi.app.shared.generated.resources.ar_worktree_handoff_affected_title
import mederi.app.shared.generated.resources.ar_worktree_handoff_branch_label
import mederi.app.shared.generated.resources.ar_worktree_handoff_conflicts_title
import mederi.app.shared.generated.resources.ar_worktree_handoff_execute
import mederi.app.shared.generated.resources.ar_worktree_handoff_expired
import mederi.app.shared.generated.resources.ar_worktree_handoff_preview
import mederi.app.shared.generated.resources.ar_worktree_handoff_running
import mederi.app.shared.generated.resources.ar_worktree_handoff_source
import mederi.app.shared.generated.resources.ar_worktree_handoff_stop_confirm_confirm
import mederi.app.shared.generated.resources.ar_worktree_handoff_stop_confirm_desc
import mederi.app.shared.generated.resources.ar_worktree_handoff_stop_confirm_title
import mederi.app.shared.generated.resources.ar_worktree_handoff_target
import mederi.app.shared.generated.resources.ar_worktree_handoff_target_local
import mederi.app.shared.generated.resources.ar_worktree_handoff_target_managed
import mederi.app.shared.generated.resources.ar_worktree_load_failed
import mederi.app.shared.generated.resources.ar_worktree_manage
import mederi.app.shared.generated.resources.ar_worktree_recovery_empty
import mederi.app.shared.generated.resources.ar_worktree_recovery_execute
import mederi.app.shared.generated.resources.ar_worktree_recovery_expired
import mederi.app.shared.generated.resources.ar_worktree_recovery_operations_title
import mederi.app.shared.generated.resources.ar_worktree_recovery_preview
import mederi.app.shared.generated.resources.ar_worktree_recovery_snapshots_title
import mederi.app.shared.generated.resources.ar_worktree_recovery_strategy_keep
import mederi.app.shared.generated.resources.ar_worktree_recovery_strategy_new_managed
import mederi.app.shared.generated.resources.ar_worktree_retry
import mederi.app.shared.generated.resources.ar_worktree_settings_cleanup
import mederi.app.shared.generated.resources.ar_worktree_settings_invalid_max
import mederi.app.shared.generated.resources.ar_worktree_settings_loading
import mederi.app.shared.generated.resources.ar_worktree_settings_max
import mederi.app.shared.generated.resources.ar_worktree_settings_root
import mederi.app.shared.generated.resources.ar_worktree_settings_save
import mederi.app.shared.generated.resources.ar_worktree_settings_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArModalShell
import xyz.mederi.ui.aeroui.components.ArSwitch
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 交接面板：仅渲染 [state.handoff] 真值，所有交互以 [onIntent] 上抛。 */
@Composable
fun ArWorktreeHandoffPanel(
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    val handoff = state.handoff
    val preview = handoff.preview
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        ArPanelCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                ArHandoffKindOption(
                    tag = "ar-wt-handoff-kind-local",
                    label = stringResource(Res.string.ar_worktree_handoff_target_local),
                    selected = handoff.targetKind == WorkspaceKind.LOCAL,
                    onClick = { onIntent(ArWorkspaceIntent.UpdateHandoffTarget(WorkspaceKind.LOCAL)) },
                    modifier = Modifier.weight(1f),
                )
                ArHandoffKindOption(
                    tag = "ar-wt-handoff-kind-managed",
                    label = stringResource(Res.string.ar_worktree_handoff_target_managed),
                    selected = handoff.targetKind == WorkspaceKind.MANAGED_WORKTREE,
                    onClick = { onIntent(ArWorkspaceIntent.UpdateHandoffTarget(WorkspaceKind.MANAGED_WORKTREE)) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (handoff.targetKind == WorkspaceKind.MANAGED_WORKTREE) {
                Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
                Text(
                    text = stringResource(Res.string.ar_worktree_handoff_branch_label),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                )
                Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
                OutlinedTextField(
                    value = handoff.taskBranchName,
                    onValueChange = { onIntent(ArWorkspaceIntent.UpdateHandoffBranchName(it)) },
                    modifier = Modifier.fillMaxWidth().testTag("ar-wt-handoff-branch-input"),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.borderStrong,
                    ),
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArButton(
                onClick = { onIntent(ArWorkspaceIntent.PreviewHandoff) },
                modifier = Modifier.testTag("ar-wt-handoff-preview-btn"),
                enabled = !(handoff.targetKind == WorkspaceKind.MANAGED_WORKTREE && handoff.taskBranchName.trim().isEmpty()),
                variant = ArButtonVariant.OUTLINE,
                text = stringResource(Res.string.ar_worktree_handoff_preview),
                size = ArControlSize.S,
            )
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingMd))

        if (preview != null) {
            ArPanelCard {
                ArWorktreeMetaLine(
                    label = stringResource(Res.string.ar_worktree_handoff_source),
                    value = arHandoffWorkspaceLabel(preview.source),
                )
                ArWorktreeMetaLine(
                    label = stringResource(Res.string.ar_worktree_handoff_target),
                    value = arHandoffWorkspaceLabel(preview.target),
                )
                if (preview.affectedSessions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
                    Text(
                        text = stringResource(Res.string.ar_worktree_handoff_affected_title),
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Column(modifier = Modifier.testTag("ar-wt-handoff-affected")) {
                        preview.affectedSessions.forEach { session ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ar-wt-handoff-affected-row")
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = session.title,
                                    color = colors.textPrimary,
                                    fontSize = 10.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (session.running) {
                                    Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
                                    Text(
                                        text = stringResource(Res.string.ar_worktree_handoff_running),
                                        color = colors.amber,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                        }
                    }
                }
                if (preview.conflicts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
                    Text(
                        text = stringResource(Res.string.ar_worktree_handoff_conflicts_title),
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    preview.conflicts.forEach { conflict ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ar-wt-handoff-conflict-row")
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = conflict.path,
                                color = colors.textPrimary,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
                            Text(text = conflict.reason.name, color = colors.red, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        handoff.previewError?.let { error ->
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(text = error, color = colors.red, fontSize = 10.5.sp)
        }
        if (handoff.expired) {
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            Text(
                text = stringResource(Res.string.ar_worktree_handoff_expired),
                color = colors.amber,
                fontSize = 10.5.sp,
            )
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
        ArButton(
            onClick = { onIntent(ArWorkspaceIntent.ExecuteHandoff) },
            modifier = Modifier.testTag("ar-wt-handoff-exec-btn"),
            enabled = preview != null && !handoff.expired && !handoff.pendingStopConfirm,
            variant = ArButtonVariant.PRIMARY,
            text = stringResource(Res.string.ar_worktree_handoff_execute),
            size = ArControlSize.S,
        )
    }

    if (handoff.pendingStopConfirm) {
        ArModalShell(
            eyebrow = stringResource(Res.string.ar_worktree_manage),
            onClose = { onIntent(ArWorkspaceIntent.DismissHandoffPreview) },
            modifier = Modifier.testTag("ar-wt-handoff-stop-confirm"),
        ) {
            Text(
                text = stringResource(Res.string.ar_worktree_handoff_stop_confirm_title),
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(
                text = stringResource(Res.string.ar_worktree_handoff_stop_confirm_desc),
                color = colors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingLg))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.DismissHandoffPreview) },
                    modifier = Modifier.testTag("ar-wt-handoff-stop-confirm-cancel"),
                    variant = ArButtonVariant.GHOST,
                    text = stringResource(Res.string.ar_common_cancel),
                )
                Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.ConfirmStopAffectedSessions) },
                    modifier = Modifier.testTag("ar-wt-handoff-stop-confirm-ok"),
                    variant = ArButtonVariant.PRIMARY,
                    text = stringResource(Res.string.ar_worktree_handoff_stop_confirm_confirm),
                )
            }
        }
    }
}

/** 灾难恢复面板：仅列出 RECOVERY_REQUIRED 操作，所有交互以 [onIntent] 上抛。 */
@Composable
fun ArWorktreeRecoveryPanel(
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    val recovery = state.recovery
    val candidates = state.operations.filter { it.state == WorkspaceOperationState.RECOVERY_REQUIRED }
    if (candidates.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ar-wt-rec-empty"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(Res.string.ar_worktree_recovery_empty),
                color = colors.textMuted,
                fontSize = 12.sp,
            )
        }
        return
    }
    val preview = recovery.preview
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        ArPanelCard {
            Text(
                text = stringResource(Res.string.ar_worktree_recovery_operations_title),
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            candidates.forEach { op ->
                ArRecoveryOption(
                    tag = "ar-wt-rec-op-${op.id}",
                    title = "${arWorktreeOpKindLabel(op.kind)} · ${arWorktreeOpStateLabel(op.state)}",
                    subtitle = op.id,
                    selected = recovery.operationId == op.id,
                    onClick = { onIntent(ArWorkspaceIntent.SelectRecoveryOperation(op.id)) },
                )
                Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArRecoveryOption(
                tag = "ar-wt-rec-strategy-${RecoveryStrategy.KEEP_VERIFIED_CURRENT.name}",
                title = stringResource(Res.string.ar_worktree_recovery_strategy_keep),
                subtitle = null,
                selected = recovery.strategy == RecoveryStrategy.KEEP_VERIFIED_CURRENT,
                onClick = { onIntent(ArWorkspaceIntent.SelectRecoveryStrategy(RecoveryStrategy.KEEP_VERIFIED_CURRENT)) },
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            ArRecoveryOption(
                tag = "ar-wt-rec-strategy-${RecoveryStrategy.RESTORE_TO_NEW_MANAGED.name}",
                title = stringResource(Res.string.ar_worktree_recovery_strategy_new_managed),
                subtitle = null,
                selected = recovery.strategy == RecoveryStrategy.RESTORE_TO_NEW_MANAGED,
                onClick = { onIntent(ArWorkspaceIntent.SelectRecoveryStrategy(RecoveryStrategy.RESTORE_TO_NEW_MANAGED)) },
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArButton(
                onClick = { onIntent(ArWorkspaceIntent.PreviewRecovery) },
                modifier = Modifier.testTag("ar-wt-rec-preview-btn"),
                variant = ArButtonVariant.OUTLINE,
                text = stringResource(Res.string.ar_worktree_recovery_preview),
                size = ArControlSize.S,
            )
        }
        if (preview != null && preview.eligibleSnapshots.isNotEmpty()) {
            Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
            ArPanelCard {
                Text(
                    text = stringResource(Res.string.ar_worktree_recovery_snapshots_title),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
                preview.eligibleSnapshots.forEach { snapshot ->
                    ArRecoveryOption(
                        tag = "ar-wt-rec-snapshot-${snapshot.snapshotId}",
                        title = snapshot.snapshotId,
                        subtitle = "${snapshot.createdAt} · ${snapshot.reason}",
                        selected = recovery.selectedSnapshotId == snapshot.snapshotId,
                        onClick = { onIntent(ArWorkspaceIntent.SelectRecoverySnapshot(snapshot.snapshotId)) },
                    )
                    Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
                }
            }
        }
        recovery.previewError?.let { error ->
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(text = error, color = colors.red, fontSize = 10.5.sp)
        }
        if (recovery.expired) {
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            Text(
                text = stringResource(Res.string.ar_worktree_recovery_expired),
                color = colors.amber,
                fontSize = 10.5.sp,
            )
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
        ArButton(
            onClick = { onIntent(ArWorkspaceIntent.ExecuteRecovery) },
            modifier = Modifier.testTag("ar-wt-rec-exec-btn"),
            enabled = preview != null && !recovery.expired &&
                (recovery.strategy != RecoveryStrategy.RESTORE_TO_NEW_MANAGED || recovery.selectedSnapshotId != null),
            variant = ArButtonVariant.PRIMARY,
            text = stringResource(Res.string.ar_worktree_recovery_execute),
            size = ArControlSize.S,
        )
    }
}

/** 项目环境脚本与自定义动作面板：仅渲染 [state] 真值，空环境不造默认配置。 */
@Composable
fun ArWorktreeEnvironmentPanel(
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(Res.string.ar_worktree_env_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        if (state.environmentsError != null) {
            ArWorktreeEnvSettingsErrorLine(state.environmentsError, onIntent)
        }
        val env = state.environments.firstOrNull()
        if (env == null) {
            if (state.environmentsError == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ar-wt-env-empty"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.ar_worktree_env_empty),
                        color = colors.textMuted,
                        fontSize = 12.sp,
                    )
                }
            }
            return@Column
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
        ArPanelCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = env.name,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
                Text(
                    text = stringResource(Res.string.ar_worktree_env_version, env.version),
                    color = colors.textMuted,
                    fontSize = 10.sp,
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(
                text = stringResource(Res.string.ar_worktree_env_setup_label),
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            OutlinedTextField(
                value = state.environmentDraft,
                onValueChange = { onIntent(ArWorkspaceIntent.EditEnvironmentScript(it)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ar-wt-env-editor"),
                minLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.borderStrong,
                ),
            )
            val platformScripts = listOfNotNull(
                env.setup?.macos?.takeIf { it.isNotBlank() }?.let { "macOS: $it" },
                env.setup?.linux?.takeIf { it.isNotBlank() }?.let { "Linux: $it" },
                env.setup?.windows?.takeIf { it.isNotBlank() }?.let { "Windows: $it" },
            )
            if (platformScripts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ar-wt-env-platform-hint"),
                ) {
                    Text(
                        text = stringResource(Res.string.ar_worktree_env_platform_hint),
                        color = colors.amber,
                        fontSize = 10.5.sp,
                    )
                    platformScripts.forEach { script ->
                        Text(
                            text = script,
                            color = colors.textSecondary,
                            fontSize = 10.5.sp,
                        )
                    }
                }
            }
            if (state.environmentConflict) {
                Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
                Text(
                    text = stringResource(Res.string.ar_worktree_env_conflict),
                    color = colors.red,
                    fontSize = 10.5.sp,
                    modifier = Modifier.testTag("ar-wt-env-conflict"),
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArButton(
                onClick = { onIntent(ArWorkspaceIntent.SaveEnvironment) },
                modifier = Modifier.testTag("ar-wt-env-save"),
                enabled = state.environmentDraftDirty,
                variant = ArButtonVariant.PRIMARY,
                text = stringResource(Res.string.ar_worktree_env_save),
                size = ArControlSize.S,
            )
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
        Text(
            text = stringResource(Res.string.ar_worktree_env_actions_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        env.actions.forEach { action ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = action.name,
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.RunEnvironmentAction(action.id)) },
                    modifier = Modifier.testTag("ar-wt-env-run-${action.id}"),
                    variant = ArButtonVariant.OUTLINE,
                    text = stringResource(Res.string.ar_worktree_env_run),
                    size = ArControlSize.S,
                )
            }
        }
        if (state.environmentLogText.isNotBlank()) {
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
                    .testTag("ar-wt-env-log")
                    .padding(ArDimens.SpacingSm),
            ) {
                Text(
                    text = stringResource(Res.string.ar_worktree_env_log_title),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
                Text(text = state.environmentLogText, color = colors.textPrimary, fontSize = 10.5.sp)
            }
        }
    }
}

/** 宿主工作树设置面板：仅渲染 [state.settings] 真值，未加载时只显示读取态。 */
@Composable
fun ArWorktreeSettingsPanel(
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    val settings = state.settings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(Res.string.ar_worktree_settings_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        if (state.settingsError != null) {
            ArWorktreeEnvSettingsErrorLine(state.settingsError, onIntent)
        }
        if (settings == null) {
            if (state.settingsError == null) {
                Text(
                    text = stringResource(Res.string.ar_worktree_settings_loading),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                )
            }
            return@Column
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
        ArPanelCard {
            Column(modifier = Modifier.fillMaxWidth().testTag("ar-wt-set-root")) {
                ArWorktreeMetaLine(
                    label = stringResource(Res.string.ar_worktree_settings_root),
                    value = settings.rootPath,
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Text(
                text = stringResource(Res.string.ar_worktree_settings_max),
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
            OutlinedTextField(
                value = state.settingsMaxDraft,
                onValueChange = { onIntent(ArWorkspaceIntent.EditSettingsMaxManaged(it)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ar-wt-set-max"),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.borderStrong,
                ),
            )
            val validMax = state.settingsMaxDraft.trim().toIntOrNull()?.let { it > 0 } == true
            if (!validMax) {
                Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
                Text(
                    text = stringResource(Res.string.ar_worktree_settings_invalid_max),
                    color = colors.red,
                    fontSize = 10.5.sp,
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.ar_worktree_settings_cleanup),
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                ArSwitch(
                    checked = state.settingsAutoCleanupDraft,
                    onCheckedChange = { onIntent(ArWorkspaceIntent.EditSettingsAutoCleanup(it)) },
                    modifier = Modifier.testTag("ar-wt-set-cleanup"),
                )
            }
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArButton(
                onClick = { onIntent(ArWorkspaceIntent.SaveWorktreeSettings) },
                modifier = Modifier.testTag("ar-wt-set-save"),
                enabled = validMax,
                variant = ArButtonVariant.PRIMARY,
                text = stringResource(Res.string.ar_worktree_settings_save),
                size = ArControlSize.S,
            )
        }
    }
}

@Composable
private fun ArWorktreeEnvSettingsErrorLine(
    error: String?,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.ar_worktree_load_failed),
            color = colors.red,
            fontSize = 10.5.sp,
        )
        if (!error.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
            Text(
                text = error,
                color = colors.red,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        ArButton(
            onClick = { onIntent(ArWorkspaceIntent.RefreshWorktreeData) },
            variant = ArButtonVariant.GHOST,
            text = stringResource(Res.string.ar_worktree_retry),
            size = ArControlSize.S,
        )
    }
}

@Composable
private fun ArPanelCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .padding(ArDimens.SpacingSm),
        content = content,
    )
}

@Composable
private fun ArHandoffKindOption(
    tag: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    Box(
        modifier = modifier
            .background(
                if (selected) colors.accentTint else colors.bgSurfaceStrong,
                RoundedCornerShape(ArDimens.RadiusSm),
            )
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(vertical = ArDimens.SpacingSm, horizontal = ArDimens.SpacingXs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) colors.accent else colors.textSecondary,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArRecoveryOption(
    tag: String,
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) colors.accentTint else colors.bgSurfaceStrong,
                RoundedCornerShape(ArDimens.RadiusSm),
            )
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(ArDimens.SpacingSm),
    ) {
        Text(
            text = title,
            color = if (selected) colors.accent else colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun arHandoffWorkspaceLabel(info: WorkspaceInfo): String {
    val branch = info.branch?.takeIf { it.isNotBlank() } ?: "-"
    val root = info.workspace.checkoutRoot.takeIf { it.isNotBlank() } ?: "-"
    return "$branch · $root"
}
