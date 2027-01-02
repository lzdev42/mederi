package xyz.mederi.ui.aeroui.workspace

import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.core.contract.models.WorkspaceOperationState

/** 工作区状态的界面类别（决定状态点颜色与动效）。 */
enum class ArWorktreeStateKind { READY, BUSY, RECOVERY, ARCHIVED }

/** 工作区状态的文案标签（决定显示文字，资源文案由 UI 层按它查）。 */
enum class ArWorktreeStateTag { PREPARING, READY, ARCHIVING, RESTORING, NEEDS_RECOVERY, MISSING, ARCHIVED }

data class ArWorktreeStateView(val kind: ArWorktreeStateKind, val tag: ArWorktreeStateTag)

/** 九态 → 界面视图；必须覆盖全部取值（when 穷举，不留 else）。 */
fun arWorktreeStateView(state: WorkspaceState): ArWorktreeStateView = when (state) {
    WorkspaceState.REQUESTED -> ArWorktreeStateView(ArWorktreeStateKind.BUSY, ArWorktreeStateTag.PREPARING)
    WorkspaceState.PREPARING -> ArWorktreeStateView(ArWorktreeStateKind.BUSY, ArWorktreeStateTag.PREPARING)
    WorkspaceState.READY -> ArWorktreeStateView(ArWorktreeStateKind.READY, ArWorktreeStateTag.READY)
    WorkspaceState.TRANSFERRING -> ArWorktreeStateView(ArWorktreeStateKind.BUSY, ArWorktreeStateTag.PREPARING)
    WorkspaceState.ARCHIVING -> ArWorktreeStateView(ArWorktreeStateKind.BUSY, ArWorktreeStateTag.ARCHIVING)
    WorkspaceState.ARCHIVED -> ArWorktreeStateView(ArWorktreeStateKind.ARCHIVED, ArWorktreeStateTag.ARCHIVED)
    WorkspaceState.RESTORING -> ArWorktreeStateView(ArWorktreeStateKind.BUSY, ArWorktreeStateTag.RESTORING)
    WorkspaceState.RECOVERY_REQUIRED -> ArWorktreeStateView(ArWorktreeStateKind.RECOVERY, ArWorktreeStateTag.NEEDS_RECOVERY)
    WorkspaceState.MISSING -> ArWorktreeStateView(ArWorktreeStateKind.RECOVERY, ArWorktreeStateTag.MISSING)
}

/** 工作区操作是否已到终态（到终态后停止轮询）。 */
fun WorkspaceOperationState.isTerminal(): Boolean =
    this == WorkspaceOperationState.SUCCEEDED || this == WorkspaceOperationState.FAILED ||
        this == WorkspaceOperationState.CANCELLED || this == WorkspaceOperationState.RECOVERY_REQUIRED
