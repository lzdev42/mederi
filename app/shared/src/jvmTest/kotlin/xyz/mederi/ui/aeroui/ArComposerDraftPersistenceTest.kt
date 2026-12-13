package xyz.mederi.ui.aeroui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArConversationArea
import xyz.mederi.ui.appstate.AppState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 输入框草稿持久化行为（ST1）端到端验证，宿主为真实 MederiAiCore：
 *
 * - ac-d1-switch-roundtrip：会话 A 输入草稿 → 切 B → 切回 A，草稿保留（MVI sessionDrafts + core draftText 双源）；
 * - ac-d2-dispose-flush-no-leak：Compose UI 渲染 ArConversationArea，350ms 防抖内快速切会话立即冲刷 A 且不串写到 B；
 * - ac-d3-send-clear-and-close-flush：发送清空 core 草稿 + 关窗 flushAll 冲刷未落盘草稿。
 */
@OptIn(ExperimentalTestApi::class)
class ArComposerDraftPersistenceTest {

    /** 轮询等待（真实调度器）：谓词为真或 5s 超时（超时抛 TimeoutCancellationException → 测试失败）。 */
    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    private suspend fun ArRealHost.draftOf(conversationId: String): String? =
        core.getSnapshot(conversationId).getOrThrow().conversation.draftText

    // ─────────────────────── ac-d1：切会话往返草稿保留 ───────────────────────

    @Test
    fun draftSurvivesSessionSwitchRoundtrip() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sA = host.createConversation(projectId)
            val sB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.sessions.size >= 2 }
                assertTrue(sA != sB, "两个会话 id 必须不同")

                vm.processIntent(ArWorkspaceIntent.SelectSession(sA))
                until { vm.uiState.value.currentSession?.id == sA }
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sA, "draft-for-A"))
                until { vm.uiState.value.sessionDrafts[sA] == "draft-for-A" }
                until { host.draftOf(sA) == "draft-for-A" }

                vm.processIntent(ArWorkspaceIntent.SelectSession(sB))
                until { vm.uiState.value.currentSession?.id == sB }
                assertEquals(null, vm.uiState.value.sessionDrafts[sB], "B 的输入框不得拿到 A 的草稿")
                assertEquals("draft-for-A", host.draftOf(sA), "A 的 core 草稿仍保留")

                vm.processIntent(ArWorkspaceIntent.SelectSession(sA))
                until { vm.uiState.value.currentSession?.id == sA }
                val restored = vm.uiState.value.composerDraft
                assertEquals("draft-for-A", restored)
                assertEquals("draft-for-A", vm.uiState.value.sessionDrafts[sA])
                assertEquals("draft-for-A", vm.uiState.value.currentSession?.draftText)
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    // ─────────────────────── ac-d2：350ms 防抖内快速切会话即时冲刷且不串写 ───────────────────────

    @Test
    fun immediateSwitchFlushesOldSessionWithoutLeakingToNew() = runDesktopComposeUiTest {
        val ws = ArWorkspaceItem(id = "session-A-workspace", name = "Demo", path = "/tmp/demo")
        val sessionA = ArSessionItem(id = "session-A", projectId = ws.id, title = "Session A", updatedAt = "刚刚")
        val sessionB = ArSessionItem(id = "session-B", projectId = ws.id, title = "Session B", updatedAt = "刚刚")
        var activeSession by mutableStateOf(sessionA)
        val persistedBySession = mutableMapOf<String, String>()

        setContent {
            ArTheme(mode = ArThemeMode.DARK) {
                ArConversationArea(
                    workspace = ws,
                    session = activeSession,
                    timeline = emptyList(),
                    interactions = ArInteractionUiState(),
                    run = ArConversationRun(),
                    rollbackDraft = null,
                    onInteraction = { intent ->
                        if (intent is ArWorkspaceIntent.PersistComposerDraft) {
                            persistedBySession[intent.sessionId] = intent.text
                        }
                    },
                    currentBranch = "main",
                    currentSandbox = "controlled",
                    currentPlanApproval = "auto",
                    currentModel = "test-model",
                    currentReasoning = "MEDIUM",
                    onSendMessage = {},
                    onWorkspaceChipClick = {},
                    onSelectBranch = {},
                    onSelectSandbox = {},
                    onSelectApproval = {},
                    onSelectModel = {},
                    onSelectReasoning = {},
                    draftText = persistedBySession[activeSession.id].orEmpty(),
                )
            }
        }

        // 冻结虚拟时钟：确保 350ms 防抖不会触发，仅验证 DisposableEffect 即时冲刷
        mainClock.autoAdvance = false
        onNode(hasSetTextAction()).performTextInput("fast-A")
        mainClock.advanceTimeBy(50L)
        waitForIdle()
        assertEquals(null, persistedBySession[sessionA.id], "350ms 未到，防抖不应已落盘")

        // 立即切换到会话 B（< 350ms）
        runOnIdle { activeSession = sessionB }
        mainClock.advanceTimeBy(50L)
        waitForIdle()
        mainClock.autoAdvance = true

        assertEquals("fast-A", persistedBySession[sessionA.id].orEmpty(), "快速切会话时须立即冲刷旧会话 A 的草稿")
        assertEquals("", persistedBySession[sessionB.id].orEmpty(), "新会话 B 不得收到会话 A 的草稿")
    }

    // ─────────────────────── ac-d3：发送清空草稿 + AppState.flushAll 关窗冲刷 ───────────────────────

    @Test
    fun sendClearsPersistedDraftAndFlushAllPersistsPending() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val convA = host.createConversation(projectId)
            val convB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val appState = AppState(host.core, InMemoryPreferencesStore(), appScope)
            appState.registerFlushCallback(vm::flushPendingDraft)
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.sessions.size >= 2 }
                vm.processIntent(ArWorkspaceIntent.SelectSession(convA))
                until { vm.uiState.value.currentSession?.id == convA }

                // 1) 会话 A 存草稿后发送：MVI sessionDrafts 移除 + core draftText 清空
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(convA, "draft-to-send"))
                until {
                    vm.uiState.value.sessionDrafts[convA] == "draft-to-send" &&
                        host.draftOf(convA) == "draft-to-send"
                }
                vm.processIntent(ArWorkspaceIntent.SendMessage("draft-to-send"))
                until {
                    vm.uiState.value.sessionDrafts[convA] == null && host.draftOf(convA) == ""
                }

                // 2) 会话 B 注册未落盘草稿后经真实 AppState.flushAll() 关窗冲刷
                vm.processIntent(ArWorkspaceIntent.SelectSession(convB))
                until { vm.uiState.value.currentSession?.id == convB }
                vm.setActiveDraftProvider { convB to "closing-draft" }
                appState.flushAll()
                until {
                    host.draftOf(convB) == "closing-draft" &&
                        vm.uiState.value.sessionDrafts[convB] == "closing-draft"
                }
                assertEquals("closing-draft", vm.uiState.value.sessionDrafts[convB])

                // 3) 注销 + scope 取消后 flush 安全 no-op
                appState.deregisterFlushCallback(vm::flushPendingDraft)
                vm.viewModelScope.cancel()
                vm.setActiveDraftProvider { convB to "must-not-write" }
                vm.flushPendingDraft()
                delay(150)
                assertEquals("closing-draft", host.draftOf(convB), "scope 取消后 flush 不得产生新写入")
            } finally {
                appScope.cancel()
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
