package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.AffectedSession
import xyz.mederi.core.contract.models.HandoffInput
import xyz.mederi.core.contract.models.HandoffPreview
import xyz.mederi.core.contract.models.HandoffPreviewInput
import xyz.mederi.core.contract.models.RecoveryPreview
import xyz.mederi.core.contract.models.RecoverySnapshotInfo
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.Workspace
import xyz.mederi.core.contract.models.WorkspaceConflict
import xyz.mederi.core.contract.models.WorkspaceErrorCode
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorkspaceOperationPlan
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.core.contract.models.WorkspacePhase
import xyz.mederi.core.contract.models.WorkspaceRecoveryInput
import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorktreeHandoffState
import xyz.mederi.ui.aeroui.mvi.ArWorktreeRecoveryState
import xyz.mederi.ui.aeroui.mvi.ArWorktreeTab
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArWorktreeHandoffPanel
import xyz.mederi.ui.aeroui.workspace.ArWorktreeRecoveryPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 子任务 3 交接与灾难恢复 10 个契约用例（VM + UI 混放）。 */
@OptIn(ExperimentalTestApi::class)
class ArWorktreeHandoffRecoveryTest {

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }

    /** 接口委托包装：延长预览有效期、可注入运行中受影响会话，并记录写操作输入。 */
    private class RecordingAiCore(
        private val inner: MockAiCore,
        private val affectedSessionsOverride: List<AffectedSession>? = null,
    ) : AiCore by inner {
        val handoffCalls = java.util.Collections.synchronizedList(mutableListOf<HandoffInput>())
        val recoveryCalls = java.util.Collections.synchronizedList(mutableListOf<WorkspaceRecoveryInput>())

        override suspend fun previewWorkspaceHandoff(
            sessionId: String,
            input: HandoffPreviewInput,
        ): Result<HandoffPreview> = inner.previewWorkspaceHandoff(sessionId, input).map {
            it.copy(
                expiresAt = "2099-01-01T00:00:00Z",
                affectedSessions = affectedSessionsOverride ?: it.affectedSessions,
            )
        }

        override suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<WorkspaceOperation> {
            handoffCalls.add(input)
            return inner.handoffWorkspace(sessionId, input)
        }

        override suspend fun previewWorkspaceRecovery(
            operationId: String,
            strategy: RecoveryStrategy,
            snapshotId: String?,
            keepWorkspaceId: String?,
        ): Result<RecoveryPreview> = inner.previewWorkspaceRecovery(operationId, strategy, snapshotId, keepWorkspaceId)
            .map { it.copy(expiresAt = "2099-01-01T00:00:00Z") }

        override suspend fun recoverWorkspaceOperation(
            operationId: String,
            input: WorkspaceRecoveryInput,
        ): Result<WorkspaceOperation> {
            recoveryCalls.add(input)
            return inner.recoverWorkspaceOperation(operationId, input)
        }
    }

    private class Harness(
        val mock: MockAiCore,
        val core: RecordingAiCore,
        val vm: ArWorkspaceViewModel,
        val projectId: String,
        val sessionId: String,
        val workspaceId: String,
    )

    private suspend fun newHarness(affectedSessions: List<AffectedSession>? = null): Harness {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val session = mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow()
        val core = RecordingAiCore(mock, affectedSessionsOverride = affectedSessions)
        val vm = ArWorkspaceViewModel(ArCoreRepository(core, FakePreferences()))
        return Harness(mock, core, vm, project.id, session.id, "ws_${session.id}")
    }

    private suspend fun selectProjectAndSession(h: Harness) {
        until { h.vm.uiState.value.workspaces.any { it.id == h.projectId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectId))
        until { h.vm.uiState.value.currentWorkspace.id == h.projectId }
        until { h.vm.uiState.value.sessions.any { it.id == h.sessionId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectSession(h.sessionId))
        until { h.vm.uiState.value.worktree.status != null }
    }

    private fun intentKey(intent: ArWorkspaceIntent): String = when (intent) {
        ArWorkspaceIntent.ExecuteHandoff -> "ExecuteHandoff"
        ArWorkspaceIntent.ConfirmStopAffectedSessions -> "ConfirmStopAffectedSessions"
        is ArWorkspaceIntent.SelectRecoveryStrategy -> "SelectRecoveryStrategy:${intent.strategy.name}"
        is ArWorkspaceIntent.SelectRecoverySnapshot -> "SelectRecoverySnapshot:${intent.snapshotId}"
        else -> intent::class.simpleName ?: "ArWorkspaceIntent"
    }

    private fun workspaceInfo(id: String = "ws_1") = WorkspaceInfo(
        workspace = Workspace(
            id = id,
            projectId = "p1",
            kind = WorkspaceKind.MANAGED_WORKTREE,
            checkoutRoot = "/mock/projects/p1/$id",
            projectRelativePath = "",
            state = WorkspaceState.READY,
            generation = 1L,
            createdAt = "2026-01-01T00:00:00Z",
            lastUsedAt = "2026-01-01T00:00:00Z",
        ),
        headOid = "oid_1",
        branch = "main",
        dirty = false,
        capabilities = emptySet(),
    )

    private fun handoffPreview(
        affectedSessions: List<AffectedSession> = emptyList(),
        conflicts: List<WorkspaceConflict> = emptyList(),
    ) = HandoffPreview(
        token = "token_preview_test",
        expiresAt = "2099-01-01T00:00:00Z",
        source = workspaceInfo("ws_src"),
        target = workspaceInfo("ws_tgt"),
        fingerprints = mapOf("source" to "f1"),
        affectedSessions = affectedSessions,
        taskBranch = "mederi/task_1",
        conflicts = conflicts,
    )

    private fun recoveryPreview() = RecoveryPreview(
        token = "recov_token_op_rec_1",
        operationVersion = 3L,
        sourceWorkspace = workspaceInfo("ws_src"),
        targetWorkspace = null,
        eligibleSnapshots = listOf(
            RecoverySnapshotInfo(
                snapshotId = "snap_1",
                createdAt = "2026-11-02T00:00:00Z",
                reason = "recovery test",
                sizeBytes = 100L,
            ),
        ),
        conflicts = emptyList(),
        expiresAt = "2099-01-01T00:00:00Z",
    )

    private fun recoveryOperation(id: String = "op_rec_1", version: Long = 3L, projectId: String = "p1") =
        WorkspaceOperation(
            id = id,
            projectId = projectId,
            sessionId = "s1",
            workspaceId = "ws_1",
            kind = WorkspaceOperationKind.ARCHIVE,
            state = WorkspaceOperationState.RECOVERY_REQUIRED,
            phase = WorkspacePhase.SNAPSHOT,
            idempotencyKey = "idem_$id",
            requestHash = "hash_$id",
            version = version,
            createdAt = "2026-11-02T00:00:00Z",
            updatedAt = "2026-11-02T00:00:00Z",
            operationPlan = WorkspaceOperationPlan.ArchivePlan(
                requestHash = "hash_$id",
                workspaceId = "ws_1",
                checkoutPath = "/mock/projects/p1/ws_1",
            ),
        )

    // 1. vm_handoff_preview_then_execute
    @Test
    fun vm_handoff_preview_then_execute() = runBlocking {
        val h = newHarness()
        try {
            selectProjectAndSession(h)
            h.vm.processIntent(ArWorkspaceIntent.SelectWorktreeTab(ArWorktreeTab.HANDOFF))
            h.vm.processIntent(ArWorkspaceIntent.UpdateHandoffTarget(WorkspaceKind.LOCAL))
            h.vm.processIntent(ArWorkspaceIntent.PreviewHandoff)
            until { h.vm.uiState.value.worktree.handoff.preview != null }
            val preview = h.vm.uiState.value.worktree.handoff.preview!!
            val tokenPrefix = preview.token.startsWith("token_preview")

            h.vm.processIntent(ArWorkspaceIntent.ExecuteHandoff)
            withTimeout(5_000) {
                while (h.core.handoffCalls.isEmpty() || h.vm.uiState.value.worktree.activeOperationId != null) {
                    delay(10)
                }
            }
            val executed = h.core.handoffCalls.size == 1
            val result = "tokenPrefix=$tokenPrefix|executed=$executed"
            assertEquals("tokenPrefix=true|executed=true", result)
            println("""ACCEPTANCE_JSON:{"vm_handoff_preview_then_execute":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 2. vm_handoff_running_requires_confirm
    @Test
    fun vm_handoff_running_requires_confirm() = runBlocking {
        val h = newHarness(affectedSessions = listOf(AffectedSession(id = "s_run", title = "running", running = true)))
        try {
            selectProjectAndSession(h)
            h.vm.processIntent(ArWorkspaceIntent.SelectWorktreeTab(ArWorktreeTab.HANDOFF))
            h.vm.processIntent(ArWorkspaceIntent.UpdateHandoffTarget(WorkspaceKind.LOCAL))
            h.vm.processIntent(ArWorkspaceIntent.PreviewHandoff)
            until { h.vm.uiState.value.worktree.handoff.preview != null }

            h.vm.processIntent(ArWorkspaceIntent.ExecuteHandoff)
            until { h.vm.uiState.value.worktree.handoff.pendingStopConfirm }
            val pending = h.vm.uiState.value.worktree.handoff.pendingStopConfirm
            assertTrue(h.core.handoffCalls.isEmpty())

            h.vm.processIntent(ArWorkspaceIntent.ConfirmStopAffectedSessions)
            until { h.core.handoffCalls.isNotEmpty() }
            val stop = h.core.handoffCalls.first().stopAffectedSessions
            val result = "pending=$pending|stop=$stop"
            assertEquals("pending=true|stop=true", result)
            println("""ACCEPTANCE_JSON:{"vm_handoff_running_requires_confirm":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 3. vm_recovery_requires_snapshot
    @Test
    fun vm_recovery_requires_snapshot() = runBlocking {
        val h = newHarness()
        try {
            selectProjectAndSession(h)
            h.mock.injectWorkspaceOperation(recoveryOperation(projectId = h.projectId))
            h.vm.processIntent(ArWorkspaceIntent.SelectWorktreeTab(ArWorktreeTab.RECOVERY))
            h.vm.processIntent(ArWorkspaceIntent.RefreshWorktreeData)
            until { h.vm.uiState.value.worktree.operations.any { it.id == "op_rec_1" } }

            h.vm.processIntent(ArWorkspaceIntent.SelectRecoveryOperation("op_rec_1"))
            h.vm.processIntent(ArWorkspaceIntent.SelectRecoveryStrategy(RecoveryStrategy.RESTORE_TO_NEW_MANAGED))
            h.vm.processIntent(ArWorkspaceIntent.PreviewRecovery)
            until { h.vm.uiState.value.worktree.recovery.preview != null }

            h.vm.processIntent(ArWorkspaceIntent.ExecuteRecovery)
            delay(400)
            val refused = h.core.recoveryCalls.isEmpty()

            h.vm.processIntent(ArWorkspaceIntent.SelectRecoverySnapshot("snap_1"))
            h.vm.processIntent(ArWorkspaceIntent.ExecuteRecovery)
            until { h.core.recoveryCalls.isNotEmpty() }
            val input = h.core.recoveryCalls.first()
            val result = "refused=$refused|executed=${input.expectedOperationVersion}/${input.snapshotId}"
            assertEquals("refused=true|executed=3/snap_1", result)
            println("""ACCEPTANCE_JSON:{"vm_recovery_requires_snapshot":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 4. ui_handoff_managed_blank_branch_disables_preview
    @Test
    fun ui_handoff_managed_blank_branch_disables_preview() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                handoff = ArWorktreeHandoffState(
                    targetKind = WorkspaceKind.MANAGED_WORKTREE,
                    taskBranchName = "",
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeHandoffPanel(state = state, onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-handoff-preview-btn").assertIsNotEnabled()
            println("""ACCEPTANCE_JSON:{"ui_handoff_managed_blank_branch_disables_preview":"true"}""")
        }
    }

    // 5. ui_handoff_preview_rows
    @Test
    fun ui_handoff_preview_rows() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                handoff = ArWorktreeHandoffState(
                    preview = handoffPreview(
                        affectedSessions = listOf(
                            AffectedSession(id = "s1", title = "session A", running = true),
                            AffectedSession(id = "s2", title = "session B", running = false),
                        ),
                        conflicts = listOf(WorkspaceConflict(path = "a.txt", reason = WorkspaceErrorCode.TARGET_DIRTY)),
                    ),
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeHandoffPanel(state = state, onIntent = {})
                }
            }
            val a = onAllNodesWithTag("ar-wt-handoff-affected-row").fetchSemanticsNodes().size
            val c = onAllNodesWithTag("ar-wt-handoff-conflict-row").fetchSemanticsNodes().size
            val result = "affected=$a|conflicts=$c"
            assertEquals("affected=2|conflicts=1", result)
            println("""ACCEPTANCE_JSON:{"ui_handoff_preview_rows":"$result"}""")
        }
    }

    // 6. ui_handoff_exec_and_stop_confirm
    @Test
    fun ui_handoff_exec_and_stop_confirm() {
        var first = ""
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                handoff = ArWorktreeHandoffState(
                    preview = handoffPreview(),
                    expired = false,
                    pendingStopConfirm = false,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeHandoffPanel(state = state, onIntent = { first = intentKey(it) })
                }
            }
            onNodeWithTag("ar-wt-handoff-exec-btn").performClick()
        }
        var second = ""
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                handoff = ArWorktreeHandoffState(
                    preview = handoffPreview(),
                    expired = false,
                    pendingStopConfirm = true,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeHandoffPanel(state = state, onIntent = { second = intentKey(it) })
                }
            }
            onNodeWithTag("ar-wt-handoff-stop-confirm").assertIsDisplayed()
            onNodeWithTag("ar-wt-handoff-stop-confirm-ok").performClick()
        }
        val result = "$first|$second"
        assertEquals("ExecuteHandoff|ConfirmStopAffectedSessions", result)
        println("""ACCEPTANCE_JSON:{"ui_handoff_exec_and_stop_confirm":"$result"}""")
    }

    // 7. ui_handoff_expired_disables_exec
    @Test
    fun ui_handoff_expired_disables_exec() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                handoff = ArWorktreeHandoffState(preview = handoffPreview(), expired = true),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeHandoffPanel(state = state, onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-handoff-exec-btn").assertIsNotEnabled()
            println("""ACCEPTANCE_JSON:{"ui_handoff_expired_disables_exec":"true"}""")
        }
    }

    // 8. ui_recovery_empty_state
    @Test
    fun ui_recovery_empty_state() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeRecoveryPanel(state = ArWorktreeUiState(operations = emptyList()), onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-rec-empty").assertIsDisplayed()
            println("""ACCEPTANCE_JSON:{"ui_recovery_empty_state":"true"}""")
        }
    }

    // 9. ui_recovery_new_managed_requires_snapshot
    @Test
    fun ui_recovery_new_managed_requires_snapshot() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                operations = listOf(recoveryOperation()),
                recovery = ArWorktreeRecoveryState(
                    operationId = "op_rec_1",
                    strategy = RecoveryStrategy.RESTORE_TO_NEW_MANAGED,
                    preview = recoveryPreview(),
                    selectedSnapshotId = null,
                    expired = false,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeRecoveryPanel(state = state, onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-rec-exec-btn").assertIsNotEnabled()
            println("""ACCEPTANCE_JSON:{"ui_recovery_new_managed_requires_snapshot":"true"}""")
        }
    }

    // 10. ui_recovery_intents
    @Test
    fun ui_recovery_intents() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var first = ""
            var second = ""
            val state = ArWorktreeUiState(
                operations = listOf(recoveryOperation()),
                recovery = ArWorktreeRecoveryState(
                    operationId = "op_rec_1",
                    strategy = RecoveryStrategy.KEEP_VERIFIED_CURRENT,
                    preview = recoveryPreview(),
                    selectedSnapshotId = null,
                    expired = false,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeRecoveryPanel(
                        state = state,
                        onIntent = { intent ->
                            val key = intentKey(intent)
                            if (first.isEmpty()) first = key else second = key
                        },
                    )
                }
            }
            onNodeWithTag("ar-wt-rec-strategy-RESTORE_TO_NEW_MANAGED").performClick()
            onNodeWithTag("ar-wt-rec-snapshot-snap_1").performClick()
            val result = "$first|$second"
            assertEquals("SelectRecoveryStrategy:RESTORE_TO_NEW_MANAGED|SelectRecoverySnapshot:snap_1", result)
            println("""ACCEPTANCE_JSON:{"ui_recovery_intents":"$result"}""")
        }
    }
}
