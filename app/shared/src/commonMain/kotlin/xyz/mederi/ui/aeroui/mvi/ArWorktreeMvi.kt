package xyz.mederi.ui.aeroui.mvi

import xyz.mederi.core.contract.models.ProjectEnvironment
import xyz.mederi.core.contract.models.HandoffPreview
import xyz.mederi.core.contract.models.RecoveryPreview
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.RepositoryInfo
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorktreeSettings
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.workspace.ArWorktreeStateKind
import xyz.mederi.ui.aeroui.workspace.ArWorktreeStateTag

enum class ArWorktreeTab { WORKSPACES, HANDOFF, RECOVERY, ENVIRONMENT, SETTINGS }

/** 状态条数据：branch/checkoutRoot 空串时显示层用 "-"（此处就存 "-"），kind/tag 来自 arWorktreeStateView */
data class ArWorktreeStatusView(
    val workspaceId: String?,        // active.workspace.id（环境读取要用）
    val branch: String,              // active.branch 为空时 "-"
    val checkoutRoot: String,        // active.workspace.checkoutRoot 为空时 "-"
    val kind: ArWorktreeStateKind,
    val tag: ArWorktreeStateTag,
)

data class ArWorktreeHandoffState(
    val targetKind: WorkspaceKind = WorkspaceKind.LOCAL,
    val taskBranchName: String = "",
    val preview: HandoffPreview? = null,
    val previewError: String? = null,
    /** 预览已过期（expiresAt ≤ 现在）；为真时执行按钮禁用、VM 拒绝执行 */
    val expired: Boolean = false,
    /** 预览里有运行中受影响会话 → 等用户确认停止后再执行 */
    val pendingStopConfirm: Boolean = false,
)

data class ArWorktreeRecoveryState(
    val operationId: String? = null,
    val strategy: RecoveryStrategy = RecoveryStrategy.KEEP_VERIFIED_CURRENT,
    val preview: RecoveryPreview? = null,
    val previewError: String? = null,
    val selectedSnapshotId: String? = null,
    val expired: Boolean = false,
)

data class ArWorktreeUiState(
    val drawerOpen: Boolean = false,
    val tab: ArWorktreeTab = ArWorktreeTab.WORKSPACES,
    val status: ArWorktreeStatusView? = null,
    val statusError: String? = null,
    val repository: RepositoryInfo? = null,
    val repositoryError: String? = null,
    val workspaces: List<WorkspaceInfo> = emptyList(),
    val workspacesError: String? = null,
    val operations: List<WorkspaceOperation> = emptyList(),
    val operationsError: String? = null,
    val activeOperationId: String? = null,
    val logOperationId: String? = null,
    val logText: String = "",
    val logEof: Boolean = false,
    val logError: String? = null,
    val pendingArchiveWorkspaceId: String? = null,
    val pendingRestoreWorkspaceId: String? = null,
    val branchDialogWorkspaceId: String? = null,
    val branchDialogName: String = "",
    val environments: List<ProjectEnvironment> = emptyList(),
    val environmentsError: String? = null,
    val environmentDraft: String = "",
    val environmentDraftDirty: Boolean = false,
    val environmentConflict: Boolean = false,
    val environmentLogText: String = "",
    val settings: WorktreeSettings? = null,
    val settingsError: String? = null,
    val settingsMaxDraft: String = "",
    val settingsAutoCleanupDraft: Boolean = true,
    val archivedSessions: List<ArSessionItem> = emptyList(),
    val handoff: ArWorktreeHandoffState = ArWorktreeHandoffState(),
    val recovery: ArWorktreeRecoveryState = ArWorktreeRecoveryState(),
)
