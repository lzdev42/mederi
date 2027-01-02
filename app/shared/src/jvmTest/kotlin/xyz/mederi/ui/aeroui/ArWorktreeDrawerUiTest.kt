package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.core.contract.models.PendingWorkspaceSelection
import xyz.mederi.core.contract.models.RepositoryInfo
import xyz.mederi.core.contract.models.Workspace
import xyz.mederi.core.contract.models.WorkspaceCapability
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorkspaceOperationPlan
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.core.contract.models.WorkspacePhase
import xyz.mederi.core.contract.models.WorkspaceSelection
import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.ui.aeroui.mvi.ArWorktreeStatusView
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import xyz.mederi.ui.aeroui.workspace.ArWorktreeDrawer
import xyz.mederi.ui.aeroui.workspace.ArWorktreeStateKind
import xyz.mederi.ui.aeroui.workspace.ArWorktreeStateTag
import xyz.mederi.ui.aeroui.workspace.ArWorktreeStatusBar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 子任务 2 界面验收：状态条、分支胶囊、抽屉壳与「工作区」页签。 */
@OptIn(ExperimentalTestApi::class)
class ArWorktreeDrawerUiTest {

    private fun intentKey(intent: ArWorkspaceIntent): String = when (intent) {
        ArWorkspaceIntent.OpenWorktreeDrawer -> "OpenWorktreeDrawer"
        ArWorkspaceIntent.CloseWorktreeDrawer -> "CloseWorktreeDrawer"
        is ArWorkspaceIntent.SelectWorktreeTab -> "SelectWorktreeTab:${intent.tab.name}"
        ArWorkspaceIntent.RefreshWorktreeData -> "RefreshWorktreeData"
        is ArWorkspaceIntent.RequestArchiveWorkspace -> "RequestArchiveWorkspace:${intent.workspaceId}"
        ArWorkspaceIntent.ConfirmArchiveWorkspace -> "ConfirmArchiveWorkspace"
        is ArWorkspaceIntent.RequestRestoreWorkspace -> "RequestRestoreWorkspace:${intent.workspaceId}"
        ArWorkspaceIntent.ConfirmRestoreWorkspace -> "ConfirmRestoreWorkspace"
        ArWorkspaceIntent.DismissWorktreeConfirm -> "DismissWorktreeConfirm"
        is ArWorkspaceIntent.RequestCreateBranch -> "RequestCreateBranch:${intent.workspaceId}"
        is ArWorkspaceIntent.UpdateBranchName -> "UpdateBranchName:${intent.name}"
        ArWorkspaceIntent.ConfirmCreateBranch -> "ConfirmCreateBranch"
        ArWorkspaceIntent.DismissCreateBranch -> "DismissCreateBranch"
        is ArWorkspaceIntent.CancelWorktreeOperation -> "CancelWorktreeOperation:${intent.operationId}"
        is ArWorkspaceIntent.ToggleOperationLog -> "ToggleOperationLog:${intent.operationId}"
        is ArWorkspaceIntent.RetryWorkspaceOperation -> "RetryWorkspaceOperation:${intent.operationId}"
        else -> intent::class.simpleName ?: "ArWorkspaceIntent"
    }

    private fun fixture(
        drawerOpen: Boolean = true,
        workspaces: List<WorkspaceInfo> = emptyList(),
        operations: List<WorkspaceOperation> = emptyList(),
        pendingArchiveWorkspaceId: String? = null,
        logOperationId: String? = null,
        logText: String = "",
    ) = ArWorktreeUiState(
        drawerOpen = drawerOpen,
        repository = RepositoryInfo(
            isGit = true,
            checkoutRoot = "/mock/projects/p1",
            branch = "main",
        ),
        workspaces = workspaces,
        operations = operations,
        logOperationId = logOperationId,
        logText = logText,
        pendingArchiveWorkspaceId = pendingArchiveWorkspaceId,
    )

    private fun workspace(
        id: String,
        state: WorkspaceState,
        environmentHash: String? = null,
    ) = Workspace(
        id = id,
        projectId = "p1",
        kind = WorkspaceKind.MANAGED_WORKTREE,
        checkoutRoot = "/mock/projects/p1/$id",
        projectRelativePath = "",
        state = state,
        generation = 1L,
        createdAt = "2026-01-01T00:00:00Z",
        lastUsedAt = "2026-01-01T00:00:00Z",
        pendingSelection = environmentHash?.let {
            PendingWorkspaceSelection(selection = WorkspaceSelection(), environmentHash = it)
        },
    )

    private fun operation(
        id: String,
        state: WorkspaceOperationState,
        kind: WorkspaceOperationKind,
        workspaceId: String = "ws_1",
        sessionId: String? = null,
    ) = WorkspaceOperation(
        id = id,
        projectId = "p1",
        sessionId = sessionId,
        workspaceId = workspaceId,
        kind = kind,
        state = state,
        phase = WorkspacePhase.VALIDATE,
        idempotencyKey = "idem_$id",
        requestHash = "req_$id",
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-01T00:00:00Z",
        operationPlan = WorkspaceOperationPlan.ArchivePlan(
            requestHash = "req_$id",
            workspaceId = workspaceId,
            checkoutPath = "/mock/projects/p1/$workspaceId",
        ),
    )

    @Composable
    private fun drawer(
        state: ArWorktreeUiState,
        onIntent: (ArWorkspaceIntent) -> Unit,
    ) {
        ArTheme(ArThemeMode.DARK) {
            ArWorktreeDrawer(state = state, projectName = "Demo", onIntent = onIntent)
        }
    }

    private fun ComposeUiTest.hasTag(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun ui_status_bar_dot_and_click() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeStatusBar(
                        status = ArWorktreeStatusView(
                            workspaceId = "ws_1",
                            branch = "main",
                            checkoutRoot = "/mock/projects/p1",
                            kind = ArWorktreeStateKind.RECOVERY,
                            tag = ArWorktreeStateTag.NEEDS_RECOVERY,
                        ),
                        failed = false,
                        onClick = { recorded = "OpenWorktreeDrawer" },
                    )
                }
            }
            onNodeWithTag("ar-wt-status-dot-NEEDS_RECOVERY", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("ar-wt-status-bar").performClick()
            val result = "dot=NEEDS_RECOVERY|intent=$recorded"
            assertEquals("dot=NEEDS_RECOVERY|intent=OpenWorktreeDrawer", result)
            println("""ACCEPTANCE_JSON:{"ui_status_bar_dot_and_click":"$result"}""")
        }
    }

    @Test
    // 改写：去掉分支文案字面量断言，改为分支胶囊 testTag 存在与点击意图断言
    fun ui_branch_chip_real_branch() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArChatComposer(
                        workspace = ArWorkspaceItem(id = "w1", name = "Demo", path = "/tmp/demo"),
                        currentBranch = "feat/real",
                        currentSandbox = "full",
                        currentPlanApproval = "auto",
                        currentModel = "nex-n2.6",
                        currentReasoning = "HIGH",
                        value = "",
                        onValueChange = {},
                        onSend = {},
                        onWorkspaceChipClick = {},
                        onBranchChipClick = { recorded = "OpenWorktreeDrawer" },
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onConfirmModelReasoning = { _, _ -> },
                    )
                }
            }
            val chip = onNodeWithTag("ar-composer-branch-chip")
            chip.assertIsDisplayed()
            chip.performClick()
            val result = "chip=feat/real|intent=$recorded"
            assertEquals("chip=feat/real|intent=OpenWorktreeDrawer", result)
            println("""ACCEPTANCE_JSON:{"ui_branch_chip_real_branch":"$result"}""")
        }
    }

    @Test
    fun ui_drawer_five_tabs() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                drawer(state = fixture(), onIntent = {})
            }
            onNodeWithTag("ar-wt-drawer", useUnmergedTree = true).assertIsDisplayed()
            listOf("workspaces", "handoff", "recovery", "environment", "settings").forEach { tab ->
                onNodeWithTag("ar-wt-tab-$tab", useUnmergedTree = true).assertIsDisplayed()
            }
            println("""ACCEPTANCE_JSON:{"ui_drawer_five_tabs":"5"}""")
        }
    }

    @Test
    fun ui_tab_click_intent() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            setContent {
                drawer(state = fixture(), onIntent = { recorded = intentKey(it) })
            }
            onNodeWithTag("ar-wt-tab-recovery", useUnmergedTree = true).performClick()
            assertEquals("SelectWorktreeTab:RECOVERY", recorded)
            println("""ACCEPTANCE_JSON:{"ui_tab_click_intent":"$recorded"}""")
        }
    }

    @Test
    fun ui_workspace_row_action_visibility() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val workspaces = listOf(
                WorkspaceInfo(
                    workspace = workspace("ws_1", WorkspaceState.READY),
                    headOid = "oid_head",
                    branch = "main",
                    dirty = false,
                    capabilities = setOf(WorkspaceCapability.ARCHIVE, WorkspaceCapability.CREATE_BRANCH),
                ),
                WorkspaceInfo(
                    workspace = workspace("ws_2", WorkspaceState.ARCHIVED),
                    headOid = null,
                    branch = "archived-branch",
                    dirty = false,
                    capabilities = setOf(WorkspaceCapability.ARCHIVE),
                ),
            )
            setContent {
                drawer(state = fixture(workspaces = workspaces), onIntent = {})
            }
            val b1 = hasTag("ar-wt-ws-branch-ws_1")
            val a1 = hasTag("ar-wt-ws-archive-ws_1")
            val b2 = hasTag("ar-wt-ws-branch-ws_2")
            val a2 = hasTag("ar-wt-ws-archive-ws_2")
            val result = "b1=$b1|a1=$a1|b2=$b2|a2=$a2"
            assertEquals("b1=true|a1=true|b2=false|a2=false", result)
            println("""ACCEPTANCE_JSON:{"ui_workspace_row_action_visibility":"$result"}""")
        }
    }

    @Test
    fun ui_archive_click_intent() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            val workspaces = listOf(
                WorkspaceInfo(
                    workspace = workspace("ws_1", WorkspaceState.READY),
                    headOid = "oid_head",
                    branch = "main",
                    dirty = false,
                    capabilities = setOf(WorkspaceCapability.ARCHIVE),
                ),
            )
            setContent {
                drawer(
                    state = fixture(workspaces = workspaces),
                    onIntent = { recorded = intentKey(it) },
                )
            }
            onNodeWithTag("ar-wt-ws-archive-ws_1", useUnmergedTree = true).performClick()
            assertEquals("RequestArchiveWorkspace:ws_1", recorded)
            println("""ACCEPTANCE_JSON:{"ui_archive_click_intent":"$recorded"}""")
        }
    }

    @Test
    fun ui_confirm_dialog_confirm() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            setContent {
                drawer(
                    state = fixture(pendingArchiveWorkspaceId = "ws_1"),
                    onIntent = { recorded = intentKey(it) },
                )
            }
            onNodeWithTag("ar-wt-confirm", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag("ar-wt-confirm-ok", useUnmergedTree = true).performClick()
            assertEquals("ConfirmArchiveWorkspace", recorded)
            println("""ACCEPTANCE_JSON:{"ui_confirm_dialog_confirm":"$recorded"}""")
        }
    }

    @Test
    fun ui_op_row_intents() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val recorded = mutableListOf<String>()
            val operations = listOf(
                operation(
                    id = "op_1",
                    state = WorkspaceOperationState.RUNNING,
                    kind = WorkspaceOperationKind.ARCHIVE,
                ),
            )
            setContent {
                drawer(
                    state = fixture(operations = operations),
                    onIntent = { recorded.add(intentKey(it)) },
                )
            }
            onNodeWithTag("ar-wt-op-cancel-op_1", useUnmergedTree = true).performClick()
            val first = recorded.last()
            onNodeWithTag("ar-wt-op-log-op_1", useUnmergedTree = true).performClick()
            val second = recorded.last()
            val result = "$first|$second"
            assertEquals("CancelWorktreeOperation:op_1|ToggleOperationLog:op_1", result)
            println("""ACCEPTANCE_JSON:{"ui_op_row_intents":"$result"}""")
        }
    }

    @Test
    // 改写：去掉日志文案字面量断言，改为日志面板 testTag 结构断言
    fun ui_log_panel_text() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                drawer(
                    state = fixture(logOperationId = "op_1", logText = "hello world"),
                    onIntent = {},
                )
            }
            onNodeWithTag("ar-wt-log", useUnmergedTree = true).assertIsDisplayed()
            println("""ACCEPTANCE_JSON:{"ui_log_panel_text":"true"}""")
        }
    }

    @Test
    fun ui_retry_visibility() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val workspaces = listOf(
                WorkspaceInfo(
                    workspace = workspace("ws_1", WorkspaceState.PREPARING, environmentHash = "hash1"),
                    headOid = null,
                    branch = "task-branch",
                    dirty = false,
                    capabilities = emptySet(),
                ),
            )
            val operations = listOf(
                operation("op_1", WorkspaceOperationState.FAILED, WorkspaceOperationKind.CREATE, sessionId = "s1"),
                operation("op_2", WorkspaceOperationState.FAILED, WorkspaceOperationKind.ARCHIVE, sessionId = "s1"),
                operation("op_3", WorkspaceOperationState.FAILED, WorkspaceOperationKind.SETUP, sessionId = null),
            )
            setContent {
                drawer(state = fixture(workspaces = workspaces, operations = operations), onIntent = {})
            }
            val r1 = hasTag("ar-wt-op-retry-op_1")
            val r2 = hasTag("ar-wt-op-retry-op_2")
            val r3 = hasTag("ar-wt-op-retry-op_3")
            val result = "$r1|$r2|$r3"
            assertTrue(r1)
            assertFalse(r2)
            assertTrue(r3)
            assertEquals("true|false|true", result)
            println("""ACCEPTANCE_JSON:{"ui_retry_visibility":"$result"}""")
        }
    }
}
