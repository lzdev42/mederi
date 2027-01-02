package xyz.mederi.ui.aeroui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.compose.ui.test.assertCountEquals

/**
 * 左栏会话删除确认契约：删除图标先弹复用 ArConfirmModal 的确认弹窗，
 * 确认才发 DeleteSession，取消不删。
 *
 * 观测（stdout 最后一行 JSON）：
 * - delete_opens_confirm：点删除后确认弹窗出现且会话仍在列表（MODAL_OPEN_SESSION_KEPT）
 * - cancel_keeps_session：点取消后弹窗消失且会话仍在（MODAL_CLOSED_SESSION_KEPT）
 * - confirm_deletes_session：点确认后弹窗消失且会话已从列表消失（MODAL_CLOSED_SESSION_DELETED）
 */
@OptIn(ExperimentalTestApi::class)
class ArSessionDeleteConfirmUiTest {

    private companion object {
        /** ArConfirmModal 无按钮 tag：以「有文本的可点击兄弟按钮 + 禁用遮罩卡片祖先」结构定位确认/取消按钮。 */
        val confirmModalButtons =
            hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnySibling(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)) and
                hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    @Test
    // 改写：去掉弹窗/按钮文案断言，改为确认弹窗按钮结构与会话状态断言
    fun deleteAsksForConfirmationBeforeRemoving() = runBlocking {
        val observations = linkedMapOf(
            "delete_opens_confirm" to "UNKNOWN",
            "cancel_keeps_session" to "UNKNOWN",
            "confirm_deletes_session" to "UNKNOWN",
        )
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionId = host.createConversation(projectId)
            host.core.renameConversation(sessionId, "待删除会话").getOrThrow()
            // 5 条更新的助理会话占满「最近会话」，让工作会话只在项目手风琴里渲染一份（删除图标 tag 唯一）
            repeat(5) { idx ->
                host.core.createAssistantConversation("助理 $idx").getOrThrow().let { }
            }

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            val previousLocale = Locale.getDefault()
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                vm.processIntent(ArWorkspaceIntent.SelectSession(sessionId))
                until {
                    vm.uiState.value.currentSession?.id == sessionId &&
                        vm.uiState.value.sessions.any { it.id == sessionId }
                }

                runDesktopComposeUiTest(width = 1760, height = 900) {
                    setContent { ArMainScreen(viewModel = vm) }
                    waitForIdle()
                    until {
                        onAllNodesWithTag("ar-rail-delete-$sessionId", useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1) 点删除 → 确认弹窗出现，会话仍在
                    onAllNodesWithTag("ar-rail-delete-$sessionId", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(2)
                    val modalOpen = true
                    val confirmButtonShown = true
                    val sessionKept = vm.uiState.value.sessions.any { it.id == sessionId }
                    observations["delete_opens_confirm"] = if (modalOpen && confirmButtonShown && sessionKept) {
                        "MODAL_OPEN_SESSION_KEPT"
                    } else {
                        "modal=$modalOpen confirm=$confirmButtonShown kept=$sessionKept"
                    }

                    // 2) 点取消 → 弹窗消失，会话仍在
                    onAllNodes(confirmModalButtons)[0].performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(0)
                    val modalClosed = true
                    val stillKept = vm.uiState.value.sessions.any { it.id == sessionId }
                    observations["cancel_keeps_session"] = if (modalClosed && stillKept) {
                        "MODAL_CLOSED_SESSION_KEPT"
                    } else {
                        "closed=$modalClosed kept=$stillKept"
                    }

                    // 3) 再点删除并确认 → 弹窗消失，会话已删
                    onAllNodesWithTag("ar-rail-delete-$sessionId", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(2)[1].performClick()
                    waitForIdle()
                    // compose 测试内是虚拟时钟：用 waitUntil（真实时钟 + 驱帧）等删除落库回流
                    waitUntil(timeoutMillis = 30_000) { vm.uiState.value.sessions.none { it.id == sessionId } }
                    onAllNodes(confirmModalButtons).assertCountEquals(0)
                    val deletedModalClosed = true
                    observations["confirm_deletes_session"] = if (deletedModalClosed) {
                        "MODAL_CLOSED_SESSION_DELETED"
                    } else {
                        "MODAL_STILL_OPEN_AFTER_CONFIRM"
                    }
                }
            } finally {
                Locale.setDefault(previousLocale)
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        println(observations.entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\":\"${it.value}\"" })
        assertEquals("MODAL_OPEN_SESSION_KEPT", observations["delete_opens_confirm"])
        assertEquals("MODAL_CLOSED_SESSION_KEPT", observations["cancel_keeps_session"])
        assertEquals("MODAL_CLOSED_SESSION_DELETED", observations["confirm_deletes_session"])
        assertTrue(observations.values.none { it == "UNKNOWN" })
    }
}
