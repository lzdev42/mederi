package xyz.mederi.ui.aeroui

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
import xyz.mederi.core.contract.models.LogChunk
import xyz.mederi.core.contract.models.WorkspaceErrorCode
import xyz.mederi.core.contract.models.WorkspaceError
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorkspaceOperationPlan
import xyz.mederi.core.contract.models.WorkspaceOperationState
import xyz.mederi.core.contract.models.WorkspacePhase
import xyz.mederi.core.contract.models.WorkspaceSelection
import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

/** 工作区核心状态机 10 个契约用例（复用 MockAiCore + 真 ArCoreRepository）。 */
class ArWorktreeViewModelTest {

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

    /** 接口委托包装：记录日志请求的 afterOffset，同时保留 MockAiCore 全部真实行为。 */
    private class RecordingAiCore(private val inner: MockAiCore) : AiCore by inner {
        val logOffsets = java.util.Collections.synchronizedList(mutableListOf<Long>())

        override suspend fun getWorkspaceOperationLog(id: String, afterOffset: Long, maxBytes: Int): Result<LogChunk> {
            logOffsets.add(afterOffset)
            return when (afterOffset) {
                0L -> Result.success(LogChunk(bytesUtf8 = "hello", nextOffset = 5L, eof = false))
                5L -> Result.success(LogChunk(bytesUtf8 = "world", nextOffset = 10L, eof = true))
                else -> Result.success(LogChunk(bytesUtf8 = "", nextOffset = afterOffset, eof = true))
            }
        }
    }

    private class Harness(
        val mock: MockAiCore,
        val vm: ArWorkspaceViewModel,
        val projectId: String,
        val sessionId: String,
        val workspaceId: String,
        val recordingCore: RecordingAiCore? = null,
    )

    private suspend fun newHarness(withRecording: Boolean = false): Harness {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val session = mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow()
        val core = if (withRecording) RecordingAiCore(mock) else null
        val vm = ArWorkspaceViewModel(ArCoreRepository(core ?: mock, FakePreferences()))
        return Harness(mock, vm, project.id, session.id, "ws_${session.id}", core)
    }

    /** 进入「选中项目 + 选中会话 + 状态条就绪 + 抽屉已打开且工作区列表到达」的共同起点。 */
    private suspend fun openDrawer(h: Harness) {
        until { h.vm.uiState.value.workspaces.any { it.id == h.projectId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectId))
        until { h.vm.uiState.value.currentWorkspace.id == h.projectId }
        until { h.vm.uiState.value.sessions.any { it.id == h.sessionId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectSession(h.sessionId))
        until { h.vm.uiState.value.worktree.status != null }
        h.vm.processIntent(ArWorkspaceIntent.OpenWorktreeDrawer)
        until { h.vm.uiState.value.worktree.workspaces.any { it.workspace.id == h.workspaceId } }
    }

    private fun fakeOperation(
        id: String,
        projectId: String,
        workspaceId: String,
        kind: WorkspaceOperationKind,
        state: WorkspaceOperationState,
        sessionId: String? = null,
    ): WorkspaceOperation = WorkspaceOperation(
        id = id,
        projectId = projectId,
        sessionId = sessionId,
        workspaceId = workspaceId,
        kind = kind,
        state = state,
        phase = WorkspacePhase.VALIDATE,
        idempotencyKey = "test:$id",
        requestHash = "hash_$id",
        error = if (state == WorkspaceOperationState.FAILED) {
            WorkspaceError(code = WorkspaceErrorCode.IO_ERROR, message = "injected failure")
        } else null,
        createdAt = "2026-11-02T00:00:00Z",
        updatedAt = "2026-11-02T00:00:00Z",
        operationPlan = when (kind) {
            WorkspaceOperationKind.CREATE -> WorkspaceOperationPlan.CreatePlan(
                requestHash = "hash_$id",
                selection = WorkspaceSelection(),
                targetPath = "/mock",
            )
            WorkspaceOperationKind.SETUP -> WorkspaceOperationPlan.SetupPlan(
                requestHash = "hash_$id",
                workspaceId = workspaceId,
                environmentId = "env1",
                environmentVersion = 1L,
                environmentHash = "hash1",
            )
            else -> WorkspaceOperationPlan.ArchivePlan(
                requestHash = "hash_$id",
                workspaceId = workspaceId,
                checkoutPath = "/mock",
            )
        },
    )

    // 1. vm_status_ready
    @Test
    fun vm_status_ready() = runBlocking {
        val h = newHarness()
        try {
            until { h.vm.uiState.value.workspaces.any { it.id == h.projectId } }
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectId))
            until { h.vm.uiState.value.sessions.any { it.id == h.sessionId } }
            h.vm.processIntent(ArWorkspaceIntent.SelectSession(h.sessionId))
            until { h.vm.uiState.value.worktree.status != null }
            val status = h.vm.uiState.value.worktree.status!!
            val result = "${status.branch}|${status.kind.name}/${status.tag.name}"
            assertEquals("main|READY/READY", result)
            println("""ACCEPTANCE_JSON:{"vm_status_ready":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 2. vm_drawer_open_loads
    @Test
    fun vm_drawer_open_loads() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.drawerOpen && wt.repository != null && wt.settings != null &&
                    wt.workspaces.isNotEmpty() && wt.operationsError == null && wt.environmentsError == null
            }
            delay(200)
            val wt = h.vm.uiState.value.worktree
            val result = "open=${wt.drawerOpen}|ws=${wt.workspaces.size}|repo=${wt.repository?.branch}|" +
                "ops=${wt.operations.size}|settings=${wt.settings?.version}"
            assertEquals("open=true|ws=1|repo=main|ops=0|settings=1", result)
            println("""ACCEPTANCE_JSON:{"vm_drawer_open_loads":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 3. vm_archive_confirm_flow
    @Test
    fun vm_archive_confirm_flow() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.vm.processIntent(ArWorkspaceIntent.RequestArchiveWorkspace(h.workspaceId))
            val before = h.vm.uiState.value.worktree
            assertEquals(h.workspaceId, before.pendingArchiveWorkspaceId)
            val confirm = before.workspaces.first { it.workspace.id == h.workspaceId }.workspace.state.name
            assertEquals("READY", confirm)

            h.vm.processIntent(ArWorkspaceIntent.ConfirmArchiveWorkspace)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.activeOperationId == null &&
                    wt.workspaces.firstOrNull { it.workspace.id == h.workspaceId }?.workspace?.state == WorkspaceState.ARCHIVED &&
                    wt.operations.any { it.kind == WorkspaceOperationKind.ARCHIVE && it.state == WorkspaceOperationState.SUCCEEDED }
            }
            val wt = h.vm.uiState.value.worktree
            val after = wt.workspaces.first { it.workspace.id == h.workspaceId }.workspace.state.name
            val op = wt.operations.first {
                it.kind == WorkspaceOperationKind.ARCHIVE && it.state == WorkspaceOperationState.SUCCEEDED
            }
            val result = "confirm=$confirm|after=$after|op=${op.kind}:${op.state}|active=${wt.activeOperationId ?: "null"}"
            assertEquals("confirm=READY|after=ARCHIVED|op=ARCHIVE:SUCCEEDED|active=null", result)
            println("""ACCEPTANCE_JSON:{"vm_archive_confirm_flow":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 4. vm_restore_after_archive
    @Test
    fun vm_restore_after_archive() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.vm.processIntent(ArWorkspaceIntent.RequestArchiveWorkspace(h.workspaceId))
            h.vm.processIntent(ArWorkspaceIntent.ConfirmArchiveWorkspace)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.activeOperationId == null &&
                    wt.workspaces.firstOrNull { it.workspace.id == h.workspaceId }?.workspace?.state == WorkspaceState.ARCHIVED
            }
            h.vm.processIntent(ArWorkspaceIntent.RequestRestoreWorkspace(h.workspaceId))
            h.vm.processIntent(ArWorkspaceIntent.ConfirmRestoreWorkspace)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.activeOperationId == null &&
                    wt.workspaces.firstOrNull { it.workspace.id == h.workspaceId }?.workspace?.state == WorkspaceState.READY
            }
            val result = h.vm.uiState.value.worktree.workspaces.first { it.workspace.id == h.workspaceId }.workspace.state.name
            assertEquals("READY", result)
            println("""ACCEPTANCE_JSON:{"vm_restore_after_archive":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 5. vm_create_branch
    @Test
    fun vm_create_branch() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.vm.processIntent(ArWorkspaceIntent.RequestCreateBranch(h.workspaceId))
            h.vm.processIntent(ArWorkspaceIntent.UpdateBranchName("feat/x"))
            h.vm.processIntent(ArWorkspaceIntent.ConfirmCreateBranch)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.workspaces.firstOrNull { it.workspace.id == h.workspaceId }?.branch == "feat/x" &&
                    wt.branchDialogWorkspaceId == null
            }
            val result = h.vm.uiState.value.worktree.workspaces.first { it.workspace.id == h.workspaceId }.branch.orEmpty()
            assertEquals("feat/x", result)
            println("""ACCEPTANCE_JSON:{"vm_create_branch":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 6. vm_cancel_operation
    @Test
    fun vm_cancel_operation() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.mock.injectWorkspaceOperation(
                fakeOperation(
                    "op_run_1", h.projectId, h.workspaceId,
                    WorkspaceOperationKind.ARCHIVE, WorkspaceOperationState.RUNNING,
                ),
            )
            h.vm.processIntent(ArWorkspaceIntent.RefreshWorktreeData)
            until { h.vm.uiState.value.worktree.operations.any { it.id == "op_run_1" } }
            h.vm.processIntent(ArWorkspaceIntent.CancelWorktreeOperation("op_run_1"))
            until {
                h.vm.uiState.value.worktree.operations.firstOrNull { it.id == "op_run_1" }
                    ?.state == WorkspaceOperationState.CANCELLED
            }
            val result = h.vm.uiState.value.worktree.operations.first { it.id == "op_run_1" }.state.name
            assertEquals("CANCELLED", result)
            println("""ACCEPTANCE_JSON:{"vm_cancel_operation":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 7. vm_log_incremental
    @Test
    fun vm_log_incremental() = runBlocking {
        val h = newHarness(withRecording = true)
        try {
            openDrawer(h)
            h.mock.injectWorkspaceOperation(
                fakeOperation(
                    "op_log_1", h.projectId, h.workspaceId,
                    WorkspaceOperationKind.ARCHIVE, WorkspaceOperationState.SUCCEEDED,
                ),
            )
            h.vm.processIntent(ArWorkspaceIntent.RefreshWorktreeData)
            until { h.vm.uiState.value.worktree.operations.any { it.id == "op_log_1" } }
            h.vm.processIntent(ArWorkspaceIntent.ToggleOperationLog("op_log_1"))
            until { h.vm.uiState.value.worktree.logEof }
            val wt = h.vm.uiState.value.worktree
            val result = "${wt.logText}|eof=${wt.logEof}|offsets=${h.recordingCore!!.logOffsets.joinToString(",")}"
            assertEquals("helloworld|eof=true|offsets=0,5", result)
            println("""ACCEPTANCE_JSON:{"vm_log_incremental":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 8. vm_retry_conditions
    @Test
    fun vm_retry_conditions() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.mock.injectWorkspaceOperation(
                fakeOperation(
                    "op_fail_create", h.projectId, h.workspaceId,
                    WorkspaceOperationKind.CREATE, WorkspaceOperationState.FAILED, sessionId = h.sessionId,
                ),
            )
            h.mock.injectWorkspaceOperation(
                fakeOperation(
                    "op_fail_setup", h.projectId, h.workspaceId,
                    WorkspaceOperationKind.SETUP, WorkspaceOperationState.FAILED,
                ),
            )
            h.mock.injectWorkspaceOperation(
                fakeOperation(
                    "op_fail_archive", h.projectId, h.workspaceId,
                    WorkspaceOperationKind.ARCHIVE, WorkspaceOperationState.FAILED, sessionId = h.sessionId,
                ),
            )
            h.vm.processIntent(ArWorkspaceIntent.RefreshWorktreeData)
            until {
                val ids = h.vm.uiState.value.worktree.operations.map { it.id }.toSet()
                setOf("op_fail_create", "op_fail_setup", "op_fail_archive").all { it in ids }
            }

            h.vm.processIntent(ArWorkspaceIntent.RetryWorkspaceOperation("op_fail_create"))
            until { h.vm.uiState.value.worktree.operations.any { it.id.startsWith("op_retry_prep_") } }
            val prep = true

            h.vm.processIntent(ArWorkspaceIntent.RetryWorkspaceOperation("op_fail_setup"))
            until { h.vm.uiState.value.worktree.operations.any { it.id.startsWith("op_retry_setup_") } }
            val setup = true

            h.vm.processIntent(ArWorkspaceIntent.RetryWorkspaceOperation("op_fail_archive"))
            delay(400)
            val none = h.vm.uiState.value.worktree.operations.none {
                it.id.startsWith("op_retry_") && it.parentOperationId == "op_fail_archive"
            }
            val result = "prep=$prep|setup=$setup|none=$none"
            assertEquals("prep=true|setup=true|none=true", result)
            println("""ACCEPTANCE_JSON:{"vm_retry_conditions":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 9. vm_pin_archive_conversations
    @Test
    fun vm_pin_archive_conversations() = runBlocking {
        val h = newHarness()
        try {
            until { h.vm.uiState.value.workspaces.any { it.id == h.projectId } }
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectId))
            until { h.vm.uiState.value.sessions.any { it.id == h.sessionId } }

            h.vm.processIntent(ArWorkspaceIntent.ToggleConversationPinned(h.sessionId))
            until { h.vm.uiState.value.sessions.firstOrNull { it.id == h.sessionId }?.pinned == true }
            val pinned = h.vm.uiState.value.sessions.first { it.id == h.sessionId }.pinned

            h.vm.processIntent(ArWorkspaceIntent.ArchiveConversation(h.sessionId))
            until {
                val s = h.vm.uiState.value
                s.worktree.archivedSessions.any { it.id == h.sessionId } && s.sessions.none { it.id == h.sessionId }
            }
            val s = h.vm.uiState.value
            val result = "pinned=$pinned|archived=${s.worktree.archivedSessions.size}|" +
                "insessions=${s.sessions.any { it.id == h.sessionId }}"
            assertEquals("pinned=true|archived=1|insessions=false", result)
            println("""ACCEPTANCE_JSON:{"vm_pin_archive_conversations":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 10. vm_duplicate_confirm_guard
    @Test
    fun vm_duplicate_confirm_guard() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            h.vm.processIntent(ArWorkspaceIntent.RequestArchiveWorkspace(h.workspaceId))
            // 同一同步块连调两次，中间不挂起
            h.vm.processIntent(ArWorkspaceIntent.ConfirmArchiveWorkspace)
            h.vm.processIntent(ArWorkspaceIntent.ConfirmArchiveWorkspace)
            until { h.vm.uiState.value.worktree.activeOperationId == null }
            delay(500)
            val count = h.vm.uiState.value.worktree.operations.count {
                it.kind == WorkspaceOperationKind.ARCHIVE && it.workspaceId == h.workspaceId
            }
            assertEquals(1, count)
            println("""ACCEPTANCE_JSON:{"vm_duplicate_confirm_guard":"$count"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }
}
