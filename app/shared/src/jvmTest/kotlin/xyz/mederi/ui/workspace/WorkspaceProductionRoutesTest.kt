package xyz.mederi.ui.workspace

import androidx.lifecycle.ViewModelStore
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.channels.Channel
import xyz.mederi.Mederi
import xyz.mederi.api.CreateProjectRequest
import xyz.mederi.core.bridge.MederiEventAggregator
import xyz.mederi.core.bridge.toContract
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.core.bridge.MederiAiCore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.getString
import xyz.mederi.theme.AppTheme
import xyz.mederi.ui.appstate.LocalAppState
import xyz.mederi.ui.components.WorkspaceSelector
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.SandboxSettings
import kotlin.test.assertFalse
import xyz.mederi.ui.WorkspaceViewModel
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.workspace.WorkspaceKind
import xyz.mederi.workspace.WorkspaceOperation
import xyz.mederi.workspace.WorkspaceOperationKind
import xyz.mederi.workspace.WorkspaceOperationPlan
import xyz.mederi.workspace.WorkspaceOperationState
import xyz.mederi.workspace.WorkspacePhase
import xyz.mederi.workspace.WorkspaceSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T09 真实状态投影与事件发射——生产链路（真实 Mederi + 真实桥接聚合器）回归测试。
 *
 * 覆盖 S11 的两个缺陷：
 * 1. getSnapshot / observe 初始快照水合 workspaceInfo + activeWorkspaceOperation（此前恒为 null）。
 * 2. getConversationWorkspace 的活跃操作词表补入 RECOVERY_REQUIRED（崩溃恢复后仍须可操作）。
 *
 * 走真实 Mederi（SQLite 存储 + 真实 WorkspaceManager）+ 真实 [MederiEventAggregator.observe]，
 * 并复用 getSnapshot 内部同一条水合表达式（`getConversationWorkspace(id).toContract()`），
 * 验证"快照/事件"与"存储真理源"一致，而非各自为政。
 */
@OptIn(ExperimentalCoroutinesApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
class WorkspaceProductionRoutesTest {

    private fun git(dir: File, vararg args: String) {
        val process = ProcessBuilder(
            listOf("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid") + args
        ).directory(dir).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "git $args failed: $output" }
    }

    /**
     * 真实 Mederi fixture：建一个带初始 commit 的 git 项目，返回 (mederi, projectId, projectDir)。
     */
    private fun mederiFixture(block: suspend (Mederi, String, File) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("ws-prod-routes").toFile().canonicalFile
        try {
            // data.db 落在各自临时工作目录，避免固定 sessionId 写入共享默认 <user.home>/Mederi 而跨用例/跨运行撞主键
            val mederi = Mederi.create {
                configDir = File(root, "runtime").path
                workingDirectory = File(root, "work").path
            }
            try {
                val projectDir = File(root, "repo").apply { mkdirs() }
                git(projectDir, "init")
                File(projectDir, "base.txt").writeText("base content")
                git(projectDir, "add", ".")
                git(projectDir, "commit", "-m", "base")
                val project = mederi.projects.create(CreateProjectRequest("Prod routes fixture", projectDir.path))
                block(mederi, project.id, projectDir)
            } finally {
                mederi.sandboxManager.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun now() = Instant.now().toString()

    private suspend fun insertBoundSession(mederi: Mederi, sessionId: String, projectId: String, workspaceId: String) {
        mederi.workspaceManager.sessionStore.insert(
            Session(
                id = sessionId,
                projectId = projectId,
                title = "Bound session",
                status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS,
                aiModel = null,
                reasoningLevel = null,
                env = emptyMap(),
                createdAt = now(),
                updatedAt = now(),
                workspaceId = workspaceId
            )
        )
    }

    /** observe 首帧装配：与生产 [MederiAiCore.buildInitialSnapshot] 共用同一共享构建；注入 workspaceInfo 水合。 */
    private fun observeInitialSnapshot(
        mederi: Mederi,
        conversationId: String,
    ): suspend () -> xyz.mederi.core.contract.dto.ConversationState = {
        MederiEventAggregator.buildInitialSnapshot(
            conversationId = conversationId,
            sessions = mederi.sessions,
            modelToProvider = { null },
            planHydration = { MederiEventAggregator.PlanApprovalHydration(null, emptyList()) },
            executionApprovals = { emptyList() },
            subagents = { emptyList() },
            lastError = { null },
            workspaceInfo = {
                runCatching { mederi.workspaceManager.getConversationWorkspace(conversationId).toContract() }.getOrNull()
            },
        )
    }

    @Test
    fun realBridgeHydratesWorkspaceAndOperationForSnapshotAndEvents() = mederiFixture { mederi, projectId, projectDir ->
        // 真实创建 + 准备 MANAGED_WORKTREE 工作区到 READY（active 工作区存在且 git 有效）
        val ws = mederi.workspaceManager.createWorkspace(
            projectId, projectDir.path,
            selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE, baseRef = "HEAD")
        )
        val createOp = mederi.workspaceManager.prepareWorkspace(ws.id, projectDir.path, "req_hydrate")
        assertEquals(WorkspaceOperationState.SUCCEEDED, createOp.state)

        // 绑定会话到该工作区
        val convId = "conv_hydrate"
        insertBoundSession(mederi, convId, projectId, ws.id)

        // 注入一条 PENDING 操作（workspaceId = 绑定工作区），作为"活跃操作"的可操作事实
        mederi.workspaceManager.workspaceStore.saveOperation(
            WorkspaceOperation(
                id = "op_pending_action",
                projectId = projectId,
                sessionId = convId,
                workspaceId = ws.id,
                kind = WorkspaceOperationKind.ACTION,
                state = WorkspaceOperationState.PENDING,
                phase = WorkspacePhase.VALIDATE,
                idempotencyKey = "ACTION:req_p",
                requestHash = "hash_p",
                operationPlan = WorkspaceOperationPlan.ActionPlan(
                    requestHash = "hash_p",
                    workspaceId = ws.id,
                    environmentId = "env_gate",
                    actionId = "act_mark",
                    environmentVersion = 0L
                ),
                createdAt = now(),
                updatedAt = now()
            )
        )

        // 缺陷 1a：getSnapshot 水合（step 5 内部同一表达式）——workspaceInfo 非空且含 active 工作区
        val snapshotWsInfo = runCatching {
            mederi.workspaceManager.getConversationWorkspace(convId).toContract()
        }.getOrNull()
        assertNotNull(snapshotWsInfo, "getSnapshot 水合必须产出 workspaceInfo")
        assertNotNull(snapshotWsInfo.active)
        assertEquals(ws.id, snapshotWsInfo.active.workspace.id, "active 工作区必须是对话绑定的工作区")
        assertEquals(xyz.mederi.core.contract.models.WorkspaceState.READY, snapshotWsInfo.active.workspace.state)
        // activeWorkspaceOperation 反映操作状态：与 workspaceInfo.operation 同源（同为该 PENDING 操作）
        assertNotNull(snapshotWsInfo.operation, "活跃操作必须被投影到 workspaceInfo.operation")
        assertEquals(xyz.mederi.core.contract.models.WorkspaceOperationState.PENDING, snapshotWsInfo.operation?.state)

        // 缺陷 1b：observe 首快照也水合 workspaceInfo + activeWorkspaceOperation（step 7 真实方法）
        val first = MederiEventAggregator.observe(
            conversationId = convId,
            sessions = mederi.sessions,
            initialSnapshot = observeInitialSnapshot(mederi, convId),
            modelToProvider = { null },
        ).first()

        assertNotNull(first.workspaceInfo, "observe 首快照必须水合 workspaceInfo")
        assertEquals(ws.id, first.workspaceInfo?.active?.workspace?.id, "observe 首快照 active 工作区必须正确")
        // 一致性：activeWorkspaceOperation 与 workspaceInfo.operation 同源（反映同一 PENDING 操作）
        assertEquals(first.workspaceInfo?.operation?.id, first.activeWorkspaceOperation?.id)
        assertEquals(xyz.mederi.core.contract.models.WorkspaceOperationState.PENDING, first.activeWorkspaceOperation?.state)
    }

    @Test
    fun recoveryRequiredRemainsActionableAfterRemoteReconnect() = mederiFixture { mederi, projectId, projectDir ->
        // 真实创建 + 准备一个 MANAGED_WORKTREE 工作区到 READY（崩溃恢复后仍存在的绑定工作区）
        val ws = mederi.workspaceManager.createWorkspace(
            projectId, projectDir.path,
            selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE, baseRef = "HEAD")
        )
        val createOp = mederi.workspaceManager.prepareWorkspace(ws.id, projectDir.path, "req_recovery")
        assertEquals(WorkspaceOperationState.SUCCEEDED, createOp.state)

        val convId = "conv_recovery"
        insertBoundSession(mederi, convId, projectId, ws.id)

        // 注入崩溃恢复：一条已持久化的 RUNNING HANDOFF 操作，目标工作区缺失（模拟崩溃在落盘后、目标物化前）。
        // 真实 core 的 scanAndRecoverPendingOperations → recoverSingleOperation 会把它安全置为 RECOVERY_REQUIRED。
        val crashedOp = WorkspaceOperation(
            id = "op_crashed_handoff",
            projectId = projectId,
            sessionId = convId,
            workspaceId = ws.id,
            kind = WorkspaceOperationKind.HANDOFF,
            state = WorkspaceOperationState.RUNNING,
            phase = WorkspacePhase.MATERIALIZE_TARGET,
            idempotencyKey = "HANDOFF:req_crash",
            requestHash = "hash_crash",
            sourceWorkspaceId = ws.id,
            targetWorkspaceId = "ws_tgt_missing",
            operationPlan = WorkspaceOperationPlan.HandoffPlan(
                requestHash = "hash_crash",
                sourceWorkspaceId = ws.id,
                targetWorkspaceId = "ws_tgt_missing",
                targetKind = WorkspaceKind.MANAGED_WORKTREE,
                taskBranchName = "task-crash",
                expectedSourceHeadOid = "",
                expectedTargetHeadOid = null,
                stopAffectedSessions = false,
                previewToken = null
            ),
            createdAt = now(),
            updatedAt = now()
        )
        mederi.workspaceManager.workspaceStore.saveOperation(crashedOp)

        // 真实核心恢复扫描：把未决操作归位为 RECOVERY_REQUIRED（而非静默丢弃/借用）
        val recovered = mederi.workspaceManager.scanAndRecoverPendingOperations(projectId)
        val recOp = recovered.firstOrNull { it.id == crashedOp.id }
        assertNotNull(recOp, "崩溃操作必须被恢复扫描认领")
        assertEquals(WorkspaceOperationState.RECOVERY_REQUIRED, recOp.state, "无法安全回滚的操作必须置为 RECOVERY_REQUIRED")

        // 缺陷 2：getConversationWorkspace 的活跃操作词表含 RECOVERY_REQUIRED —— 远程重连后仍须可操作
        val convWs = mederi.workspaceManager.getConversationWorkspace(convId)
        assertEquals(ws.id, convWs.active.workspace.id)
        assertNotNull(convWs.operation, "RECOVERY_REQUIRED 操作必须经 getConversationWorkspace 暴露（可操作）")
        assertEquals(WorkspaceOperationState.RECOVERY_REQUIRED, convWs.operation?.state)

        // getSnapshot 水合（step 5 表达式）：activeWorkspaceOperation 含该 RECOVERY_REQUIRED 操作
        val snapshotWsInfo = runCatching { mederi.workspaceManager.getConversationWorkspace(convId).toContract() }.getOrNull()
        assertNotNull(snapshotWsInfo)
        assertEquals(xyz.mederi.core.contract.models.WorkspaceOperationState.RECOVERY_REQUIRED, snapshotWsInfo.operation?.state)
        assertEquals("op_crashed_handoff", snapshotWsInfo.operation?.id)

        // observe 首快照（step 7 真实方法）：重连后 activeWorkspaceOperation 仍含 RECOVERY_REQUIRED
        val first = MederiEventAggregator.observe(
            conversationId = convId,
            sessions = mederi.sessions,
            initialSnapshot = observeInitialSnapshot(mederi, convId),
            modelToProvider = { null },
        ).first()
        assertEquals(xyz.mederi.core.contract.models.WorkspaceOperationState.RECOVERY_REQUIRED, first.activeWorkspaceOperation?.state)
        assertEquals("op_crashed_handoff", first.activeWorkspaceOperation?.id)
        assertTrue(first.workspaceInfo != null, "重连快照 workspaceInfo 必须水合")
    }

    // ==================== T12 请求代次归属与面板失效 ====================
    // 可注入延迟/乱序响应的 AiCore fixture：面板请求挂起在 Channel 上，由测试显式投递结果，
    // 精确复现「A 的响应晚于 B 的面板打开才到达」的串写时序。

    private class GenerationMockAiCore(val delegate: MockAiCore = MockAiCore()) : AiCore by delegate {
        val recoveryPreview = Channel<Result<xyz.mederi.core.contract.models.RecoveryPreview>>(Channel.UNLIMITED)
        val handoffPreview = Channel<Result<xyz.mederi.core.contract.models.HandoffPreview>>(Channel.UNLIMITED)
        val handoffExecute = Channel<Result<xyz.mederi.core.contract.models.WorkspaceOperation>>(Channel.UNLIMITED)

        override suspend fun previewWorkspaceRecovery(
            operationId: String,
            strategy: xyz.mederi.core.contract.models.RecoveryStrategy,
            snapshotId: String?,
            keepWorkspaceId: String?
        ): Result<xyz.mederi.core.contract.models.RecoveryPreview> = recoveryPreview.receive()

        override suspend fun previewWorkspaceHandoff(
            sessionId: String,
            input: xyz.mederi.core.contract.models.HandoffPreviewInput
        ): Result<xyz.mederi.core.contract.models.HandoffPreview> = handoffPreview.receive()

        override suspend fun handoffWorkspace(
            sessionId: String,
            input: xyz.mederi.core.contract.models.HandoffInput
        ): Result<xyz.mederi.core.contract.models.WorkspaceOperation> = handoffExecute.receive()
    }

    private fun mockWsInfo(id: String, projectId: String, kind: xyz.mederi.core.contract.models.WorkspaceKind) =
        xyz.mederi.core.contract.models.WorkspaceInfo(
            workspace = xyz.mederi.core.contract.models.Workspace(
                id = id,
                projectId = projectId,
                kind = kind,
                checkoutRoot = "/mock/$projectId",
                projectRelativePath = "",
                state = xyz.mederi.core.contract.models.WorkspaceState.READY,
                generation = 1L,
                createdAt = "2026-11-04T00:00:00Z",
                lastUsedAt = "2026-11-04T00:00:00Z"
            ),
            headOid = "oid_$id",
            branch = "main",
            dirty = false,
            capabilities = setOf(xyz.mederi.core.contract.models.WorkspaceCapability.OPEN_FILES)
        )

    private fun mockHandoffPreview(tag: String, sourceWs: xyz.mederi.core.contract.models.WorkspaceInfo) =
        xyz.mederi.core.contract.models.HandoffPreview(
            token = "token_handoff_$tag",
            expiresAt = "2026-11-04T01:00:00Z",
            source = sourceWs,
            target = sourceWs.copy(workspace = sourceWs.workspace.copy(id = "${sourceWs.workspace.id}_tgt")),
            fingerprints = emptyMap(),
            affectedSessions = emptyList(),
            taskBranch = "task_$tag",
            conflicts = emptyList()
        )

    private fun mockRecoveryPreview(tag: String) =
        xyz.mederi.core.contract.models.RecoveryPreview(
            token = "token_recovery_$tag",
            operationVersion = 1L,
            sourceWorkspace = null,
            targetWorkspace = null,
            eligibleSnapshots = listOf(
                xyz.mederi.core.contract.models.RecoverySnapshotInfo("snap_$tag", "2026-11-04T00:00:00Z", "test", 10L)
            ),
            conflicts = emptyList(),
            expiresAt = "2026-11-04T01:00:00Z"
        )

    private fun mockSucceededHandoffOp(opId: String, sourceWorkspaceId: String) =
        xyz.mederi.core.contract.models.WorkspaceOperation(
            id = opId,
            projectId = "p1",
            sessionId = null,
            workspaceId = sourceWorkspaceId,
            kind = xyz.mederi.core.contract.models.WorkspaceOperationKind.HANDOFF,
            state = xyz.mederi.core.contract.models.WorkspaceOperationState.SUCCEEDED,
            phase = xyz.mederi.core.contract.models.WorkspacePhase.COMPLETE,
            idempotencyKey = "HANDOFF:$opId",
            requestHash = "hash_$opId",
            sourceWorkspaceId = sourceWorkspaceId,
            targetWorkspaceId = "${sourceWorkspaceId}_tgt",
            createdAt = now(),
            updatedAt = now(),
            operationPlan = xyz.mederi.core.contract.models.WorkspaceOperationPlan.HandoffPlan(
                requestHash = "hash_$opId",
                sourceWorkspaceId = sourceWorkspaceId,
                targetWorkspaceId = "${sourceWorkspaceId}_tgt",
                targetKind = xyz.mederi.core.contract.models.WorkspaceKind.MANAGED_WORKTREE,
                taskBranchName = "task_done",
                expectedSourceHeadOid = "oid_src"
            )
        )

    /**
     * T12：面板请求代次（dialogRequestGeneration）与归属票据（activeDialogRequest）必须同时防御
     * ① 跨会话串写（A→B：A 的响应晚到，不得覆盖 B 已打开的面板）与
     * ② 同会话跨面板串写（dismiss 后重开另一面板 / 刷新预览：旧响应/旧错误晚到，不得覆盖新面板）。
     *
     * 覆盖场景 a（A→B）、b（A→B→A 旧响应不自动恢复）、c（dismiss 后重开）、d（刷新预览）、e（旧执行失败晚到）。
     */
    // ══════════ S13：真实 UI 装配（RecordingAiCore 透传真实 MederiAiCore）══════════

    /** 透传记录型 AiCore：委托真实 MederiAiCore（同 configDir 真实持久化），记录工作区 API 调用参数与结果。 */
    private class RecordingRealAiCore(val core: MederiAiCore) : AiCore by core {
        val previewHandoffCalls = mutableListOf<Pair<String, HandoffPreviewInput>>()
        val handoffCalls = mutableListOf<Pair<String, HandoffInput>>()
        val saveEnvCalls = mutableListOf<Triple<String, ProjectEnvironment, Long>>()
        val runActionCalls = mutableListOf<Pair<String, WorkspaceActionInput>>()
        val runActionResults = mutableListOf<Result<xyz.mederi.core.contract.models.WorkspaceOperation>>()
        val worktreeSettingsCalls = mutableListOf<WorktreeSettings>()
        val createBranchCalls = mutableListOf<Pair<String, CreateWorkspaceBranchInput>>()
        val listEnvCalls = mutableListOf<Pair<String, String?>>()
        val recoveryPreviewCalls = mutableListOf<String>()

        override suspend fun previewWorkspaceHandoff(sessionId: String, input: HandoffPreviewInput): Result<HandoffPreview> {
            previewHandoffCalls.add(sessionId to input)
            return core.previewWorkspaceHandoff(sessionId, input)
        }

        override suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> {
            handoffCalls.add(sessionId to input)
            return core.handoffWorkspace(sessionId, input)
        }

        override suspend fun saveProjectEnvironment(projectId: String, environment: ProjectEnvironment, expectedVersion: Long, workspaceId: String?): Result<ProjectEnvironment> {
            saveEnvCalls.add(Triple(projectId, environment, expectedVersion))
            return core.saveProjectEnvironment(projectId, environment, expectedVersion, workspaceId)
        }

        override suspend fun runWorkspaceAction(workspaceId: String, input: WorkspaceActionInput): Result<xyz.mederi.core.contract.models.WorkspaceOperation> {
            runActionCalls.add(workspaceId to input)
            return core.runWorkspaceAction(workspaceId, input).also { runActionResults.add(it) }
        }

        override suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> {
            worktreeSettingsCalls.add(settings)
            return core.updateWorktreeSettings(settings)
        }

        override suspend fun createWorkspaceBranch(workspaceId: String, input: CreateWorkspaceBranchInput): Result<WorkspaceInfo> {
            createBranchCalls.add(workspaceId to input)
            return core.createWorkspaceBranch(workspaceId, input)
        }

        override suspend fun listProjectEnvironments(projectId: String, workspaceId: String?): Result<List<ProjectEnvironment>> {
            listEnvCalls.add(projectId to workspaceId)
            return core.listProjectEnvironments(projectId, workspaceId)
        }

        override suspend fun previewWorkspaceRecovery(operationId: String, strategy: RecoveryStrategy, snapshotId: String?, keepWorkspaceId: String?): Result<RecoveryPreview> {
            recoveryPreviewCalls.add(operationId)
            return core.previewWorkspaceRecovery(operationId, strategy, snapshotId, keepWorkspaceId)
        }
    }

    private class RealUiAssembly(
        val root: File,
        val realCore: MederiAiCore,
        val recording: RecordingRealAiCore,
        val appState: AppState,
        val vm: WorkspaceViewModel,
        val scope: CoroutineScope,
        val convId: String,
        val projectId: String,
        val workspaceId: String,
    ) {
        fun close() {
            scope.cancel()
            runCatching { root.deleteRecursively() }
        }
    }

    /**
     * 真实 UI 装配：真实 git 仓库 → 真实 Mederi 预置（项目/工作区/环境/会话/RECOVERY_REQUIRED 操作）→
     * 关闭预置实例 → 同 configDir 的真实 MederiAiCore（initialize 后共享同一 SQLite 真实持久化）→
     * 透传记录 → AppState + 真实 WorkspaceViewModel。
     */
    private fun realUiAssembly(
        kind: WorkspaceKind,
        seedEnv: Boolean = false,
        seedRecoveryRequired: Boolean = false,
    ): RealUiAssembly = runBlocking {
        val repoRoot = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val root = File(repoRoot, "temp/ws-ui-real-${System.nanoTime()}").apply { mkdirs() }
        val projectDir = File(root, "repo").apply { mkdirs() }
        git(projectDir, "init")
        File(projectDir, "base.txt").writeText("base content")
        git(projectDir, "add", ".")
        git(projectDir, "commit", "-m", "base")
        val runtime = File(root, "runtime")
        val convId = "conv_ui_real"
        // 与 mederiFixture 同理：config.db 持久化该工作目录，后续同 configDir 的 MederiAiCore 复用这份隔离 data.db
        val setup = Mederi.create {
            configDir = runtime.path
            workingDirectory = File(root, "work").path
        }
        val projectId: String
        val workspaceId: String
        try {
            val project = setup.projects.create(CreateProjectRequest("UI real fixture", projectDir.path))
            projectId = project.id
            setup.sandbox.updateSettings(projectId, SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
            setup.workspaceManager.sessionStore.insert(
                Session(
                    id = convId, projectId = projectId, title = "UI real", status = SessionStatus.IDLE,
                    agentMode = AgentMode.AUTONOMOUS, aiModel = null, reasoningLevel = null,
                    env = emptyMap(), createdAt = now(), updatedAt = now()
                )
            )
            val ws = setup.workspaceManager.createWorkspace(
                projectId, projectDir.path,
                selection = WorkspaceSelection(kind = kind, baseRef = "HEAD"),
                sessionId = convId
            )
            if (kind == WorkspaceKind.MANAGED_WORKTREE) {
                val op = setup.workspaceManager.prepareWorkspace(ws.id, projectDir.path, "req_ui_real")
                check(op.state == WorkspaceOperationState.SUCCEEDED) { "fixture prepare failed: ${op.state}" }
            }
            workspaceId = ws.id
            if (seedEnv) {
                setup.workspaces.saveProjectEnvironment(
                    projectId,
                    xyz.mederi.workspace.ProjectEnvironment(
                        "env_ui", "UiEnv", 0L,
                        setup = xyz.mederi.workspace.PlatformScript(default = "echo setup_ok"),
                        actions = listOf(
                            xyz.mederi.workspace.EnvironmentAction(
                                "act_ui", "UiAction",
                                script = xyz.mederi.workspace.PlatformScript(default = "echo action_ok")
                            )
                        )
                    ),
                    0L, ws.id
                )
            }
            if (seedRecoveryRequired) {
                setup.workspaceManager.workspaceStore.saveOperation(
                    xyz.mederi.workspace.WorkspaceOperation(
                        id = "op_recovery_ui",
                        projectId = projectId,
                        sessionId = convId,
                        workspaceId = ws.id,
                        kind = xyz.mederi.workspace.WorkspaceOperationKind.ARCHIVE,
                        state = xyz.mederi.workspace.WorkspaceOperationState.RECOVERY_REQUIRED,
                        phase = xyz.mederi.workspace.WorkspacePhase.VALIDATE,
                        idempotencyKey = "ARCHIVE:req_recovery_ui",
                        requestHash = "hash_recovery_ui",
                        operationPlan = xyz.mederi.workspace.WorkspaceOperationPlan.ActionPlan(
                            requestHash = "hash_recovery_ui",
                            workspaceId = ws.id,
                            environmentId = "env_ui",
                            actionId = "act_ui",
                            environmentVersion = 0L
                        ),
                        createdAt = now(),
                        updatedAt = now()
                    )
                )
            }
        } finally {
            setup.sandboxManager.close()
        }
        val realCore = MederiAiCore(configDir = runtime.path)
        realCore.initialize().getOrThrow()
        val recording = RecordingRealAiCore(realCore)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val appState = AppState(aiCore = recording, preferences = InMemoryPreferencesStore(), scope = scope)
        val vm = WorkspaceViewModel(appState)
        vm.selectProject(projectId)
        vm.attach(convId)
        RealUiAssembly(root, realCore, recording, appState, vm, scope, convId, projectId, workspaceId)
    }

    /** 从真实桥计算 selector 标签（与 WorkspaceSelector.shortLabel 保持一致，使用 composeResources 本地化文本）。 */
    private suspend fun realSelectorLabel(asm: RealUiAssembly): String {
        val info = asm.realCore.getConversationWorkspace(asm.convId).getOrThrow()
        val active = info.active
        return active.branch ?: active.headOid?.takeIf { it.isNotBlank() }?.take(7)
        ?: if (active.workspace.kind == xyz.mederi.core.contract.models.WorkspaceKind.LOCAL) {
            getString(Res.string.workspace_selector_local)
        } else {
            getString(Res.string.workspace_selector_unavailable)
        }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.assertTouchHeightAtLeast44(buttonText: String) {
        val height = onNodeWithText(buttonText).fetchSemanticsNode().size.height
        assertTrue(height >= 44, "$buttonText 按钮触达高度 ${height}px < 44px")
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.assertNoHorizontalOverflow(nodeText: String, containerWidthPx: Float) {
        val node = onNodeWithText(nodeText).fetchSemanticsNode()
        println("DEBUG_OVERFLOW: $nodeText pos=${node.positionInRoot} size=${node.size} boundsInRoot=${node.boundsInRoot}")
        assertTrue(node.size.width <= containerWidthPx, "$nodeText 宽 ${node.size.width}px 超出容器宽 ${containerWidthPx}px")
    }

    // ── 测试 2：Local↔Managed Handoff 从真实工作区状态驱动（真实菜单→preview→确认点击） ──
    // ── 测试 5：手机（320/280dp、fontScale 1.6）环境编辑/动作/限额/建分支/恢复（真实点击 + 44dp 触达 + 无溢出） ──
}
