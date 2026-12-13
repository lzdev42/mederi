package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 发送即清草稿的回归契约（宿主为真实 MederiAiCore）：
 *
 * - sd-nr1-send-switch-roundtrip：发送后立即切走再切回，绝不回填已发送原文（输入框/MVI/core 三方一致为空）；
 * - sd-nr2-stale-core-guard：core 仍持已发送原文（发送窗口 / 任何延迟写）时，切回也不得回填，标记保留；
 * - sd-nr3-new-draft-release：用户写出新非空草稿即释放标记，新草稿照常落库与回填；
 * - sd-nr4-release-on-empty：core 投影回报草稿为空后释放标记，标记不泄漏。
 */
class ArSendDraftNoResurrectTest {

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    private suspend fun ArRealHost.draftOf(conversationId: String): String =
        core.getSnapshot(conversationId).getOrThrow().conversation.draftText.orEmpty()

    private suspend fun ArWorkspaceViewModel.selectSession(sessionId: String) {
        processIntent(ArWorkspaceIntent.SelectSession(sessionId))
        until { uiState.value.currentSession?.id == sessionId }
    }

    private suspend fun ArWorkspaceViewModel.projectDraftOf(sessionId: String): String =
        uiState.value.allWorkSessions.firstOrNull { it.id == sessionId }?.draftText.orEmpty()

    /** sd-nr1：发送 → 立刻切走 → 立刻切回，已发送原文不得回到输入框。 */
    @Test
    fun sendThenSwitchAwayAndBackDoesNotResurrectDraft() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionA = host.createConversation(projectId)
            val sessionB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                until { vm.uiState.value.sessions.size >= 2 }
                vm.selectSession(sessionA)
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionA, "sent-text"))
                until { vm.uiState.value.sessionDrafts[sessionA] == "sent-text" && host.draftOf(sessionA) == "sent-text" }

                // 发送后立刻切走再切回：不等清空写落地
                vm.processIntent(ArWorkspaceIntent.SendMessage("sent-text"))
                vm.selectSession(sessionB)
                vm.selectSession(sessionA)

                assertNull(vm.uiState.value.sessionDrafts[sessionA], "切回会话不得回填已发送原文")
                assertEquals("", vm.uiState.value.composerDraft, "输入框不得显示已发送原文")
                until { host.draftOf(sessionA) == "" }
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** sd-nr2：core 仍持已发送原文（故障注入等价于发送窗口内的旧值）时，切回也不回填，标记保留。 */
    @Test
    fun hydrationIgnoresStaleCoreDraftWhileCleared() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionA = host.createConversation(projectId)
            val sessionB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                until { vm.uiState.value.sessions.size >= 2 }
                vm.selectSession(sessionA)
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionA, "sent-text"))
                until { host.draftOf(sessionA) == "sent-text" }

                vm.processIntent(ArWorkspaceIntent.SendMessage("sent-text"))
                until { host.draftOf(sessionA) == "" }

                // 故障注入：core 投影重新持有已发送原文（等价于「清空写尚未落地」的旧值）
                host.core.updateConversationSettings(
                    sessionA,
                    UpdateConversationSettingsInput(
                        model = null,
                        agent = null,
                        apiKeyId = null,
                        thinkingLevel = null,
                        draftText = "sent-text",
                    ),
                ).getOrThrow()
                until { vm.projectDraftOf(sessionA) == "sent-text" }

                vm.selectSession(sessionB)
                vm.selectSession(sessionA)

                assertNull(vm.uiState.value.sessionDrafts[sessionA], "core 仍持旧草稿时也不得回填")
                assertTrue(sessionA in vm.uiState.value.clearedDrafts, "core 未回报空值前清空标记必须保留")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** sd-nr3：发送后用户写出新非空草稿 → 释放标记，新草稿正常落库并在切回时回填。 */
    @Test
    fun typingNewDraftReleasesClearedMarker() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionA = host.createConversation(projectId)
            val sessionB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                until { vm.uiState.value.sessions.size >= 2 }
                vm.selectSession(sessionA)
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionA, "sent-text"))
                until { host.draftOf(sessionA) == "sent-text" }
                vm.processIntent(ArWorkspaceIntent.SendMessage("sent-text"))
                until { host.draftOf(sessionA) == "" }

                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionA, "new-draft"))
                until { host.draftOf(sessionA) == "new-draft" }
                assertFalse(sessionA in vm.uiState.value.clearedDrafts, "非空草稿写入应释放清空标记")

                vm.selectSession(sessionB)
                vm.selectSession(sessionA)
                assertEquals("new-draft", vm.uiState.value.sessionDrafts[sessionA], "新草稿应正常回填")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** sd-nr4：core 投影回报草稿为空后释放标记（标记不泄漏）。 */
    @Test
    fun clearedMarkerReleasedOnceCoreReportsEmpty() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionA = host.createConversation(projectId)
            val sessionB = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                until { vm.uiState.value.sessions.size >= 2 }
                vm.selectSession(sessionA)
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionA, "sent-text"))
                until { host.draftOf(sessionA) == "sent-text" }
                vm.processIntent(ArWorkspaceIntent.SendMessage("sent-text"))
                until { host.draftOf(sessionA) == "" }
                until { vm.projectDraftOf(sessionA).isEmpty() }

                vm.selectSession(sessionB)
                vm.selectSession(sessionA)

                assertFalse(sessionA in vm.uiState.value.clearedDrafts, "core 回报空草稿后标记应释放")
                assertNull(vm.uiState.value.sessionDrafts[sessionA], "空草稿不应生成 MVI 草稿条目")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
