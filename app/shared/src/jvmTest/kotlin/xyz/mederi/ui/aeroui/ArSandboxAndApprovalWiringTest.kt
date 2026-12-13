package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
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
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.AgentMode
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.components.ArSandboxDropdownPopup
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.toArSessionItem
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.util.Collections
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 沙盒「网络」档删除 + 会话级计划审批读写回环 的端到端接线验证（core 数据层）。
 *
 * - ac-s1-no-network：[ArSandboxDropdownPopup] 展开态不再出现「网络」选项，仅留「完全访问 / 权限受控」；
 * - ac-s2-sandbox-hydrate：core 模式下切工作区触发 [AiCore.getSandboxSettings] 读侧回填，
 *   [xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState.currentSandbox] 收敛到 core 真值；
 * - ac-s3-plan-approval-roundtrip：ChangePlanApproval / SendMessage / PersistComposerDraft 均把审批档位
 *   映射为 core [AgentMode]（manual→APPROVAL）下发，读回经 [Conversation.agent] → planApprovalMode 投影为 "manual"。
 */
@OptIn(ExperimentalTestApi::class)
class ArSandboxAndApprovalWiringTest {

    /** 轮询等待（真实调度器）：谓词为真或 5s 超时（超时抛 TimeoutCancellationException → 测试失败）。 */
    private suspend fun until(predicate: () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    // ─────────────────────── ac-s1：沙盒下拉无「网络」档 ───────────────────────

    @Test
    fun sandboxPopupExcludesNetworkOption() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 400, height = 300) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArSandboxDropdownPopup(
                            isOpen = true,
                            currentSandbox = "full",
                            onSelectSandbox = {},
                            onClose = {},
                        )
                    }
                }
                // 等下拉菜单项渲染进语义树（弹窗首帧后才可见）
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodes(hasText("完全访问") or hasText("Full access")).fetchSemanticsNodes().isNotEmpty()
                }
                val networkCount = onAllNodes(
                    hasText("仅放行网络") or hasText("Network only") or hasText("仅网络") or hasText("Network"),
                ).fetchSemanticsNodes().size
                val fullCount = onAllNodes(hasText("完全访问") or hasText("Full access")).fetchSemanticsNodes().size
                val controlledCount = onAllNodes(hasText("权限受控") or hasText("Controlled")).fetchSemanticsNodes().size

                assertTrue(fullCount >= 1, "「完全访问 / Full access」选项必须存在")
                assertTrue(controlledCount >= 1, "「权限受控 / Controlled」选项必须存在")
                assertEquals(0, networkCount, "「网络 / Network」选项必须已删除")
                println("""ACCEPTANCE_JSON:{"ac-s1-no-network":"$networkCount"}""")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // ─────────────────────── ac-s2：切工作区读侧回填 currentSandbox ───────────────────────

    @Test
    fun sandboxHydratesFromCoreOnWorkspaceSelect() = runBlocking {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "Alpha", directory = "/tmp/alpha")).getOrThrow()
        val pid = project.id
        // core 侧预置该项目的沙盒设置（读侧唯一来源；core 模式 sandboxes 投影初始恒空）
        val storage = mutableMapOf<String, SandboxSettings>(
            pid to SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS),
        )
        val core = object : AiCore by mock {
            override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
                Result.success(storage[projectId] ?: SandboxSettings())
        }
        val repository = ArCoreRepository(core, FakePreferences())
        val vm = ArWorkspaceViewModel(repository)
        try {
            // 等 core 工作区投影进 uiState
            until { vm.uiState.value.workspaces.any { it.id == pid } }
            vm.processIntent(ArWorkspaceIntent.SelectWorkspace(pid))
            // 收敛条件用 sandboxes 投影非空（而非 currentSandbox——local 兜底恒为占位工作区的 "full"，
            // 会造成假阳性）：core 模式下只有 getSandboxSettings 读侧回填成功后投影才非空
            until { vm.uiState.value.settingsData.sandboxes[pid] != null }

            val hydrated = vm.uiState.value.settingsData.sandboxes[pid]
            assertEquals(ExecutionPermissionMode.FULL_ACCESS, hydrated?.mode)
            // currentSandbox 随之收敛到 core 真值
            assertEquals("full", vm.uiState.value.currentSandbox)
            println("""ACCEPTANCE_JSON:{"ac-s2-sandbox-hydrate":"${vm.uiState.value.currentSandbox}"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── ac-s3：计划审批 manual→APPROVAL 读写回环 ───────────────────────

    @Test
    fun planApprovalMapsToCoreAgentModeEndToEnd() = runBlocking {
        // 包装 AiCore 的 sendMessage / updateConversationSettings 在 viewModelScope（EDT）写入，
        // 测试线程轮询读取——用同步列表避免跨线程 ArrayList 竞态
        val sendAgents = Collections.synchronizedList(mutableListOf<AgentMode?>())
        val persistAgents = Collections.synchronizedList(mutableListOf<AgentMode?>())
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()
        mock.createConversation(project.id, null).getOrThrow()
        // 包装 AiCore：记录 sendMessage / updateConversationSettings 的 agent 入参（仅记录，不产生副作用）
        val core = object : AiCore by mock {
            override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> {
                sendAgents += input.agent?.mode
                return Result.success(Unit)
            }

            override suspend fun updateConversationSettings(
                conversationId: String,
                input: UpdateConversationSettingsInput,
            ): Result<Unit> {
                persistAgents += input.agent?.mode
                return Result.success(Unit)
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())
        val vm = ArWorkspaceViewModel(repository)
        try {
            // core 工作区 + 会话投影进 uiState（本地 currentWorkspace 初始为占位工作区，须显式选中）
            until { vm.uiState.value.workspaces.any { it.id == project.id } }
            vm.processIntent(ArWorkspaceIntent.SelectWorkspace(project.id))
            until { vm.uiState.value.sessions.isNotEmpty() }
            val s1 = vm.uiState.value.sessions.first()
            vm.processIntent(ArWorkspaceIntent.SelectSession(s1.id))
            until { vm.uiState.value.currentSession?.id == s1.id }

            // 切换到人工审批（manual）——ChangePlanApproval 现在也走 persistConversationSettings 落库，
            // 会额外触发一次 updateConversationSettings；为让 persistMode 明确来自 PersistComposerDraft，
            // 在切档后先清空 persistAgents 再单独触发持久化
            vm.processIntent(ArWorkspaceIntent.ChangePlanApproval("manual"))
            until { vm.uiState.value.currentPlanApproval == "manual" }
            until { persistAgents.isNotEmpty() }
            persistAgents.clear()

            // 发送一条消息 → buildPromptInput 下发 agent=APPROVAL
            vm.processIntent(ArWorkspaceIntent.SendMessage("hello"))
            until { sendAgents.isNotEmpty() }

            // 持久化草稿（sessionId 显式携带）→ persistConversationSettings 下发 agent=APPROVAL
            vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(s1.id, "draft"))
            until { persistAgents.isNotEmpty() }

            val sendMode = sendAgents.first()
            val persistMode = persistAgents.first()
            // 读回：core 会话 agent 存 AgentMode 名称，投影回 ArUI 审批档位
            val projectedMode = Conversation(
                id = "c1", projectId = "p1", title = "t",
                status = ConversationStatus.Idle, createdAt = 0L, updatedAt = 0L,
                agent = "APPROVAL",
            ).toArSessionItem().planApprovalMode

            assertEquals(AgentMode.APPROVAL, sendMode, "sendMessage 应下发 manual→APPROVAL")
            assertEquals(AgentMode.APPROVAL, persistMode, "persistComposer 应下发 manual→APPROVAL")
            assertEquals("manual", projectedMode, "读回应投影为 manual")
            println("""ACCEPTANCE_JSON:{"ac-s3-plan-approval-roundtrip":"${sendMode?.name}|${persistMode?.name}|$projectedMode"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── 测试夹具 ───────────────────────

    /** 内存版设备级偏好源（ArCoreRepository 构造需要；lastProjectId 读写落内存 StateFlow）。 */
    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        override val reducedMotion: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setReducedMotion(enabled: Boolean) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }
}
