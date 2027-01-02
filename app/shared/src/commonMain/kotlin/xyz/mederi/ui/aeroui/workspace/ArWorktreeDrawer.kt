package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_worktree_action_archive
import mederi.app.shared.generated.resources.ar_worktree_action_branch
import mederi.app.shared.generated.resources.ar_worktree_action_restore
import mederi.app.shared.generated.resources.ar_worktree_branch_confirm
import mederi.app.shared.generated.resources.ar_worktree_branch_dialog_title
import mederi.app.shared.generated.resources.ar_worktree_branch_placeholder
import mederi.app.shared.generated.resources.ar_worktree_close
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_confirm
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_desc
import mederi.app.shared.generated.resources.ar_worktree_confirm_archive_title
import mederi.app.shared.generated.resources.ar_worktree_confirm_restore_confirm
import mederi.app.shared.generated.resources.ar_worktree_confirm_restore_desc
import mederi.app.shared.generated.resources.ar_worktree_confirm_restore_title
import mederi.app.shared.generated.resources.ar_worktree_drawer_title
import mederi.app.shared.generated.resources.ar_worktree_load_failed
import mederi.app.shared.generated.resources.ar_worktree_log_empty
import mederi.app.shared.generated.resources.ar_worktree_log_eof
import mederi.app.shared.generated.resources.ar_worktree_log_title
import mederi.app.shared.generated.resources.ar_worktree_manage
import mederi.app.shared.generated.resources.ar_worktree_op_cancel
import mederi.app.shared.generated.resources.ar_worktree_op_kind_action
import mederi.app.shared.generated.resources.ar_worktree_op_kind_archive
import mederi.app.shared.generated.resources.ar_worktree_op_kind_create
import mederi.app.shared.generated.resources.ar_worktree_op_kind_handoff
import mederi.app.shared.generated.resources.ar_worktree_op_kind_restore
import mederi.app.shared.generated.resources.ar_worktree_op_kind_setup
import mederi.app.shared.generated.resources.ar_worktree_op_log
import mederi.app.shared.generated.resources.ar_worktree_op_retry
import mederi.app.shared.generated.resources.ar_worktree_op_state_cancelled
import mederi.app.shared.generated.resources.ar_worktree_op_state_cancelling
import mederi.app.shared.generated.resources.ar_worktree_op_state_failed
import mederi.app.shared.generated.resources.ar_worktree_op_state_pending
import mederi.app.shared.generated.resources.ar_worktree_op_state_recovery_required
import mederi.app.shared.generated.resources.ar_worktree_op_state_running
import mederi.app.shared.generated.resources.ar_worktree_op_state_succeeded
import mederi.app.shared.generated.resources.ar_worktree_op_state_waiting_approval
import mederi.app.shared.generated.resources.ar_worktree_operations_empty
import mederi.app.shared.generated.resources.ar_worktree_operations_title
import mederi.app.shared.generated.resources.ar_worktree_refresh
import mederi.app.shared.generated.resources.ar_worktree_repo_branch
import mederi.app.shared.generated.resources.ar_worktree_repo_not_git
import mederi.app.shared.generated.resources.ar_worktree_repo_path
import mederi.app.shared.generated.resources.ar_worktree_repository_title
import mederi.app.shared.generated.resources.ar_worktree_retry
import mederi.app.shared.generated.resources.ar_worktree_tab_environment
import mederi.app.shared.generated.resources.ar_worktree_tab_handoff
import mederi.app.shared.generated.resources.ar_worktree_tab_recovery
import mederi.app.shared.generated.resources.ar_worktree_tab_settings
import mederi.app.shared.generated.resources.ar_worktree_tab_workspaces
import mederi.app.shared.generated.resources.ar_worktree_workspaces_empty
import mederi.app.shared.generated.resources.ar_worktree_workspaces_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.WorkspaceCapability
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArModalShell
import xyz.mederi.ui.aeroui.mvi.ArWorktreeTab
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer

/** 托管工作区管理抽屉：只渲染 [state] 真值，所有交互以 [onIntent] 上抛。 */
@Composable
fun ArWorktreeDrawer(
    state: ArWorktreeUiState,
    projectName: String,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    ArResizableDrawer(
        visible = state.drawerOpen,
        onClose = { onIntent(ArWorkspaceIntent.CloseWorktreeDrawer) },
        side = ArDrawerSide.END,
        initialWidth = 420.dp,
        widthKey = "ar_worktree_drawer_width",
        scrim = false,
    ) {
        Column(modifier = Modifier.fillMaxSize().testTag("ar-wt-drawer")) {
            ArWorktreeDrawerHeader(
                projectName = projectName,
                onRefresh = { onIntent(ArWorkspaceIntent.RefreshWorktreeData) },
                onClose = { onIntent(ArWorkspaceIntent.CloseWorktreeDrawer) },
            )
            Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
            ArWorktreeDrawerTabs(tab = state.tab, onIntent = onIntent)
            Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
            when (state.tab) {
                ArWorktreeTab.WORKSPACES -> ArWorktreeWorkspacesPane(state = state, onIntent = onIntent)
                ArWorktreeTab.HANDOFF -> ArWorktreeHandoffPanel(state = state, onIntent = onIntent)
                ArWorktreeTab.RECOVERY -> ArWorktreeRecoveryPanel(state = state, onIntent = onIntent)
                ArWorktreeTab.ENVIRONMENT -> ArWorktreeEnvironmentPanel(state = state, onIntent = onIntent)
                ArWorktreeTab.SETTINGS -> ArWorktreeSettingsPanel(state = state, onIntent = onIntent)
            }
        }

        state.pendingArchiveWorkspaceId?.let {
            ArWorktreeConfirmDialog(
                title = stringResource(Res.string.ar_worktree_confirm_archive_title),
                description = stringResource(Res.string.ar_worktree_confirm_archive_desc),
                confirmLabel = stringResource(Res.string.ar_worktree_confirm_archive_confirm),
                onConfirm = { onIntent(ArWorkspaceIntent.ConfirmArchiveWorkspace) },
                onDismiss = { onIntent(ArWorkspaceIntent.DismissWorktreeConfirm) },
            )
        }
        state.pendingRestoreWorkspaceId?.let {
            ArWorktreeConfirmDialog(
                title = stringResource(Res.string.ar_worktree_confirm_restore_title),
                description = stringResource(Res.string.ar_worktree_confirm_restore_desc),
                confirmLabel = stringResource(Res.string.ar_worktree_confirm_restore_confirm),
                onConfirm = { onIntent(ArWorkspaceIntent.ConfirmRestoreWorkspace) },
                onDismiss = { onIntent(ArWorkspaceIntent.DismissWorktreeConfirm) },
            )
        }
        state.branchDialogWorkspaceId?.let {
            ArWorktreeBranchDialog(
                name = state.branchDialogName,
                onNameChange = { onIntent(ArWorkspaceIntent.UpdateBranchName(it)) },
                onConfirm = { onIntent(ArWorkspaceIntent.ConfirmCreateBranch) },
                onDismiss = { onIntent(ArWorkspaceIntent.DismissCreateBranch) },
            )
        }
    }
}

@Composable
private fun ArWorktreeDrawerHeader(
    projectName: String,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalArColors.current
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.ar_worktree_drawer_title),
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (projectName.isNotBlank()) {
                Text(
                    text = projectName,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ArIconButton(
            icon = FeatherIcons.RefreshCw,
            onClick = onRefresh,
            modifier = Modifier.testTag("ar-wt-refresh"),
            contentDescription = stringResource(Res.string.ar_worktree_refresh),
            tint = colors.textSecondary,
        )
        ArIconButton(
            icon = FeatherIcons.X,
            onClick = onClose,
            modifier = Modifier.testTag("ar-wt-close"),
            contentDescription = stringResource(Res.string.ar_worktree_close),
            tint = colors.textSecondary,
        )
    }
}

@Composable
private fun ArWorktreeDrawerTabs(
    tab: ArWorktreeTab,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusSm))
            .padding(ArDimens.SpacingXs),
    ) {
        ArWorktreeTab.values().forEach { item ->
            val selected = item == tab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(ArDimens.RadiusXs))
                    .background(if (selected) colors.accentTint else Color.Transparent)
                    .clickable { onIntent(ArWorkspaceIntent.SelectWorktreeTab(item)) }
                    .testTag("ar-wt-tab-${item.name.lowercase()}")
                    .padding(vertical = ArDimens.SpacingSm, horizontal = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = arWorktreeTabLabel(item),
                    color = if (selected) colors.accent else colors.textSecondary,
                    fontSize = 10.5.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun arWorktreeTabLabel(tab: ArWorktreeTab): String = when (tab) {
    ArWorktreeTab.WORKSPACES -> stringResource(Res.string.ar_worktree_tab_workspaces)
    ArWorktreeTab.HANDOFF -> stringResource(Res.string.ar_worktree_tab_handoff)
    ArWorktreeTab.RECOVERY -> stringResource(Res.string.ar_worktree_tab_recovery)
    ArWorktreeTab.ENVIRONMENT -> stringResource(Res.string.ar_worktree_tab_environment)
    ArWorktreeTab.SETTINGS -> stringResource(Res.string.ar_worktree_tab_settings)
}

@Composable
private fun ArWorktreeWorkspacesPane(
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
    ) {
        ArWorktreeSection(title = stringResource(Res.string.ar_worktree_repository_title)) {
            if (state.repositoryError != null) {
                ArWorktreeErrorLine(state.repositoryError, onIntent)
            }
            state.repository?.let { repo ->
                ArWorktreeMetaLine(
                    label = stringResource(Res.string.ar_worktree_repo_branch),
                    value = repo.branch ?: "-",
                )
                ArWorktreeMetaLine(
                    label = stringResource(Res.string.ar_worktree_repo_path),
                    value = repo.checkoutRoot.orEmpty(),
                )
                if (!repo.isGit) {
                    Text(
                        text = stringResource(Res.string.ar_worktree_repo_not_git),
                        color = colors.amber,
                        fontSize = 11.sp,
                    )
                    if (repo.unsupportedReasons.isNotEmpty()) {
                        Text(
                            text = repo.unsupportedReasons.joinToString(" · "),
                            color = colors.textSecondary,
                            fontSize = 10.5.sp,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingMd))

        Text(
            text = stringResource(Res.string.ar_worktree_workspaces_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        if (state.workspacesError != null) {
            ArWorktreeErrorLine(state.workspacesError, onIntent)
        }
        if (state.workspaces.isEmpty() && state.workspacesError == null) {
            ArWorktreeEmptyLine(stringResource(Res.string.ar_worktree_workspaces_empty))
        }
        state.workspaces.forEach { info ->
            ArWorktreeWorkspaceRow(info = info, onIntent = onIntent)
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingMd))

        Text(
            text = stringResource(Res.string.ar_worktree_operations_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        if (state.operationsError != null) {
            ArWorktreeErrorLine(state.operationsError, onIntent)
        }
        if (state.operations.isEmpty() && state.operationsError == null) {
            ArWorktreeEmptyLine(stringResource(Res.string.ar_worktree_operations_empty))
        }
        state.operations.forEach { op ->
            ArWorktreeOperationRow(op = op, state = state, onIntent = onIntent)
            Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        }

        if (state.logOperationId != null) {
            Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
            ArWorktreeLogPanel(state = state)
        }
    }
}

@Composable
private fun ArWorktreeSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .padding(ArDimens.SpacingSm),
    ) {
        Text(text = title, color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        content()
    }
}

@Composable
internal fun ColumnScope.ArWorktreeMetaLine(label: String, value: String) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = colors.textMuted, fontSize = 10.5.sp)
        Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
        Text(
            text = value,
            color = colors.textPrimary,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ArWorktreeWorkspaceRow(
    info: xyz.mederi.core.contract.models.WorkspaceInfo,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    val id = info.workspace.id
    val view = arWorktreeStateView(info.workspace.state)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .testTag("ar-wt-ws-row-$id")
            .padding(ArDimens.SpacingSm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(7.dp).clip(CircleShape).background(view.kind.dotColor(colors)),
            )
            Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
            Text(
                text = info.branch ?: "-",
                color = colors.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
            Text(
                text = arWorktreeStatusLabel(view.tag),
                color = colors.textSecondary,
                fontSize = 10.5.sp,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = info.workspace.checkoutRoot,
            color = colors.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val bytes = info.bytesOnDisk
        if (bytes != null && bytes > 0) {
            Text(text = "$bytes B", color = colors.textMuted, fontSize = 10.sp)
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        Row(horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
            if (info.workspace.state == WorkspaceState.READY &&
                info.capabilities.contains(WorkspaceCapability.ARCHIVE)
            ) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.RequestArchiveWorkspace(id)) },
                    modifier = Modifier.testTag("ar-wt-ws-archive-$id"),
                    variant = ArButtonVariant.OUTLINE,
                    text = stringResource(Res.string.ar_worktree_action_archive),
                    size = ArControlSize.S,
                )
            }
            if (info.workspace.state == WorkspaceState.ARCHIVED &&
                info.capabilities.contains(WorkspaceCapability.RESTORE)
            ) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.RequestRestoreWorkspace(id)) },
                    modifier = Modifier.testTag("ar-wt-ws-restore-$id"),
                    variant = ArButtonVariant.OUTLINE,
                    text = stringResource(Res.string.ar_worktree_action_restore),
                    size = ArControlSize.S,
                )
            }
            if (info.workspace.state == WorkspaceState.READY &&
                info.capabilities.contains(WorkspaceCapability.CREATE_BRANCH) &&
                !info.headOid.isNullOrBlank()
            ) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.RequestCreateBranch(id)) },
                    modifier = Modifier.testTag("ar-wt-ws-branch-$id"),
                    variant = ArButtonVariant.OUTLINE,
                    text = stringResource(Res.string.ar_worktree_action_branch),
                    size = ArControlSize.S,
                )
            }
        }
    }
}

@Composable
private fun ArWorktreeOperationRow(
    op: WorkspaceOperation,
    state: ArWorktreeUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .testTag("ar-wt-op-row-${op.id}")
            .padding(ArDimens.SpacingSm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = arWorktreeOpKindLabel(op.kind),
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.width(ArDimens.SpacingXs))
            Text(
                text = arWorktreeOpStateLabel(op.state),
                color = colors.textSecondary,
                fontSize = 10.5.sp,
            )
        }
        val message = op.error?.message
        if (!message.isNullOrBlank()) {
            Text(text = message, color = colors.red, fontSize = 10.5.sp)
        }
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        Row(horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
            if (!op.state.isTerminal()) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.CancelWorktreeOperation(op.id)) },
                    modifier = Modifier.testTag("ar-wt-op-cancel-${op.id}"),
                    variant = ArButtonVariant.GHOST,
                    text = stringResource(Res.string.ar_worktree_op_cancel),
                    size = ArControlSize.S,
                )
            }
            ArButton(
                onClick = { onIntent(ArWorkspaceIntent.ToggleOperationLog(op.id)) },
                modifier = Modifier.testTag("ar-wt-op-log-${op.id}"),
                variant = ArButtonVariant.GHOST,
                text = stringResource(Res.string.ar_worktree_op_log),
                size = ArControlSize.S,
            )
            val hasEnvironmentHash = state.workspaces
                .firstOrNull { it.workspace.id == op.workspaceId }
                ?.workspace?.pendingSelection?.environmentHash != null
            val canRetry = op.state == WorkspaceOperationState.FAILED &&
                ((op.kind == WorkspaceOperationKind.CREATE && op.sessionId != null) ||
                    (op.kind == WorkspaceOperationKind.SETUP && hasEnvironmentHash))
            if (canRetry) {
                ArButton(
                    onClick = { onIntent(ArWorkspaceIntent.RetryWorkspaceOperation(op.id)) },
                    modifier = Modifier.testTag("ar-wt-op-retry-${op.id}"),
                    variant = ArButtonVariant.GHOST,
                    text = stringResource(Res.string.ar_worktree_op_retry),
                    size = ArControlSize.S,
                )
            }
        }
    }
}

@Composable
private fun ArWorktreeLogPanel(state: ArWorktreeUiState) {
    val colors = LocalArColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.bgSubtle, RoundedCornerShape(ArDimens.RadiusMd))
            .testTag("ar-wt-log")
            .padding(ArDimens.SpacingSm),
    ) {
        Text(
            text = stringResource(Res.string.ar_worktree_log_title),
            color = colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingXs))
        if (state.logText.isEmpty()) {
            Text(
                text = stringResource(Res.string.ar_worktree_log_empty),
                color = colors.textMuted,
                fontSize = 10.5.sp,
            )
        } else {
            Text(text = state.logText, color = colors.textPrimary, fontSize = 10.5.sp)
        }
        if (state.logEof) {
            Text(
                text = stringResource(Res.string.ar_worktree_log_eof),
                color = colors.textMuted,
                fontSize = 10.sp,
            )
        }
        state.logError?.let { error ->
            Text(text = error, color = colors.red, fontSize = 10.5.sp)
        }
    }
}

@Composable
private fun ArWorktreeErrorLine(error: String?, onIntent: (ArWorkspaceIntent) -> Unit) {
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
private fun ArWorktreeEmptyLine(text: String) {
    Text(
        text = text,
        color = LocalArColors.current.textMuted,
        fontSize = 11.sp,
        modifier = Modifier.padding(vertical = ArDimens.SpacingXs),
    )
}

@Composable
private fun ArWorktreeConfirmDialog(
    title: String,
    description: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ArModalShell(
        eyebrow = stringResource(Res.string.ar_worktree_manage),
        onClose = onDismiss,
        modifier = Modifier.testTag("ar-wt-confirm"),
    ) {
        val colors = LocalArColors.current
        Text(text = title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(ArDimens.SpacingSm))
        Text(text = description, color = colors.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(modifier = Modifier.height(ArDimens.SpacingLg))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ArButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("ar-wt-confirm-cancel"),
                variant = ArButtonVariant.GHOST,
                text = stringResource(Res.string.ar_common_cancel),
            )
            Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
            ArButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("ar-wt-confirm-ok"),
                variant = ArButtonVariant.PRIMARY,
                text = confirmLabel,
            )
        }
    }
}

@Composable
private fun ArWorktreeBranchDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ArModalShell(
        eyebrow = stringResource(Res.string.ar_worktree_manage),
        onClose = onDismiss,
        modifier = Modifier.testTag("ar-wt-branch-dialog"),
    ) {
        val colors = LocalArColors.current
        Text(
            text = stringResource(Res.string.ar_worktree_branch_dialog_title),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingMd))
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth().testTag("ar-wt-branch-input"),
            placeholder = { Text(text = stringResource(Res.string.ar_worktree_branch_placeholder)) },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.textPrimary,
                unfocusedTextColor = colors.textPrimary,
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.borderStrong,
            ),
        )
        Spacer(modifier = Modifier.height(ArDimens.SpacingLg))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ArButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("ar-wt-branch-cancel"),
                variant = ArButtonVariant.GHOST,
                text = stringResource(Res.string.ar_common_cancel),
            )
            Spacer(modifier = Modifier.width(ArDimens.SpacingSm))
            ArButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("ar-wt-branch-ok"),
                variant = ArButtonVariant.PRIMARY,
                enabled = name.trim().isNotEmpty(),
                text = stringResource(Res.string.ar_worktree_branch_confirm),
            )
        }
    }
}

@Composable
internal fun arWorktreeOpKindLabel(kind: WorkspaceOperationKind): String = when (kind) {
    WorkspaceOperationKind.CREATE -> stringResource(Res.string.ar_worktree_op_kind_create)
    WorkspaceOperationKind.HANDOFF -> stringResource(Res.string.ar_worktree_op_kind_handoff)
    WorkspaceOperationKind.ARCHIVE -> stringResource(Res.string.ar_worktree_op_kind_archive)
    WorkspaceOperationKind.RESTORE -> stringResource(Res.string.ar_worktree_op_kind_restore)
    WorkspaceOperationKind.SETUP -> stringResource(Res.string.ar_worktree_op_kind_setup)
    WorkspaceOperationKind.ACTION -> stringResource(Res.string.ar_worktree_op_kind_action)
}

@Composable
internal fun arWorktreeOpStateLabel(state: WorkspaceOperationState): String = when (state) {
    WorkspaceOperationState.PENDING -> stringResource(Res.string.ar_worktree_op_state_pending)
    WorkspaceOperationState.RUNNING -> stringResource(Res.string.ar_worktree_op_state_running)
    WorkspaceOperationState.WAITING_APPROVAL -> stringResource(Res.string.ar_worktree_op_state_waiting_approval)
    WorkspaceOperationState.CANCELLING -> stringResource(Res.string.ar_worktree_op_state_cancelling)
    WorkspaceOperationState.SUCCEEDED -> stringResource(Res.string.ar_worktree_op_state_succeeded)
    WorkspaceOperationState.FAILED -> stringResource(Res.string.ar_worktree_op_state_failed)
    WorkspaceOperationState.CANCELLED -> stringResource(Res.string.ar_worktree_op_state_cancelled)
    WorkspaceOperationState.RECOVERY_REQUIRED -> stringResource(Res.string.ar_worktree_op_state_recovery_required)
}
