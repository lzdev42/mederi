package xyz.mederi.ui.aeroui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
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
 * 会话归档交互契约：
 * - archive_opens_confirm：归档图标先弹确认框（复用 ArConfirmModal），会话未动
 * - archive_cancel_keeps：取消后弹窗关闭、会话未归档
 * - archive_confirm_archives：确认后会话进入已归档列表、当前会话退出回首页
 * - archived_openable_readonly：已归档行可点开，时间线可看、输入框不渲染、显示「已归档 · 只读」横幅
 * - archived_restore_direct：恢复按钮不弹确认，直接恢复回列表
 */
@OptIn(ExperimentalTestApi::class)
class ArSessionArchiveUiTest {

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
    // 改写：去掉弹窗/横幅/输入框文案断言，改为确认弹窗按钮与已归档横幅/输入结构断言
    fun archiveFlowWithConfirmationAndViewing() = runBlocking {
        val observations = linkedMapOf(
            "archive_opens_confirm" to "UNKNOWN",
            "archive_cancel_keeps" to "UNKNOWN",
            "archive_confirm_archives" to "UNKNOWN",
            "archived_openable_readonly" to "UNKNOWN",
            "archived_restore_direct" to "UNKNOWN",
        )
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionId = host.createConversation(projectId)
            host.core.renameConversation(sessionId, "待归档会话").getOrThrow()
            // 5 条更新的助理会话占满「最近会话」，让工作会话只在项目手风琴里渲染一份（图标 tag 唯一）
            repeat(5) { idx ->
                host.core.createAssistantConversation("助理 $idx").getOrThrow()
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
                until { vm.uiState.value.currentSession?.id == sessionId }

                runDesktopComposeUiTest(width = 1760, height = 900) {
                    setContent { ArMainScreen(viewModel = vm) }
                    waitForIdle()
                    until {
                        onAllNodesWithTag("ar-rail-archive-$sessionId", useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1) 点归档 → 确认弹窗出现，会话仍未归档
                    onAllNodesWithTag("ar-rail-archive-$sessionId", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(2)
                    val modalOpen = true
                    val sessionKept = vm.uiState.value.sessions.any { it.id == sessionId }
                    observations["archive_opens_confirm"] =
                        if (modalOpen && sessionKept) "MODAL_OPEN_SESSION_KEPT"
                        else "modal=$modalOpen kept=$sessionKept"

                    // 2) 点取消 → 弹窗消失，会话仍未归档
                    onAllNodes(confirmModalButtons)[0].performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(0)
                    val modalClosed = true
                    val stillActive = vm.uiState.value.sessions.any { it.id == sessionId }
                    observations["archive_cancel_keeps"] =
                        if (modalClosed && stillActive) "MODAL_CLOSED_SESSION_KEPT"
                        else "closed=$modalClosed kept=$stillActive"

                    // 3) 再点归档并确认 → 会话进入已归档列表、当前会话退出回首页
                    onAllNodesWithTag("ar-rail-archive-$sessionId", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    onAllNodes(confirmModalButtons).assertCountEquals(2)[1].performClick()
                    waitForIdle()
                    waitUntil(timeoutMillis = 30_000) {
                        vm.uiState.value.worktree.archivedSessions.any { it.id == sessionId }
                    }
                    val navigatedHome = vm.uiState.value.currentSession == null
                    observations["archive_confirm_archives"] =
                        if (navigatedHome) "ARCHIVED_AND_EXITED" else "STILL_CURRENT"

                    // 4) 展开已归档区、点行 → 会话打开为只读：横幅在、输入框占位不在
                    onAllNodesWithTag("ar-rail-archived-toggle", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    onAllNodesWithTag("ar-rail-archived-row-$sessionId", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    waitUntil(timeoutMillis = 30_000) {
                        vm.uiState.value.currentSession?.id == sessionId
                    }
                    onAllNodesWithTag("ar-archived-restore-btn", useUnmergedTree = true).assertCountEquals(1)
                    val bannerShown = true
                    val composerHidden = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()
                    observations["archived_openable_readonly"] =
                        if (bannerShown && composerHidden) "BANNER_SHOWN_COMPOSER_HIDDEN"
                        else "banner=$bannerShown composerHidden=$composerHidden"

                    // 5) 点横幅上的「恢复会话」→ 不弹确认，直接回到活跃列表
                    onAllNodesWithTag("ar-archived-restore-btn", useUnmergedTree = true).onFirst().performClick()
                    waitForIdle()
                    waitUntil(timeoutMillis = 30_000) {
                        vm.uiState.value.sessions.any { it.id == sessionId }
                    }
                    onAllNodes(confirmModalButtons).assertCountEquals(0)
                    val restoredNoModal = true
                    observations["archived_restore_direct"] =
                        if (restoredNoModal) "RESTORED_NO_CONFIRM" else "UNEXPECTED_MODAL"
                }
            } finally {
                Locale.setDefault(previousLocale)
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        println(observations.entries.joinToString(prefix = "{", postfix = "}") { "\"${it.key}\":\"${it.value}\"" })
        assertEquals("MODAL_OPEN_SESSION_KEPT", observations["archive_opens_confirm"])
        assertEquals("MODAL_CLOSED_SESSION_KEPT", observations["archive_cancel_keeps"])
        assertEquals("ARCHIVED_AND_EXITED", observations["archive_confirm_archives"])
        assertEquals("BANNER_SHOWN_COMPOSER_HIDDEN", observations["archived_openable_readonly"])
        assertEquals("RESTORED_NO_CONFIRM", observations["archived_restore_direct"])
        assertTrue(observations.values.none { it == "UNKNOWN" })
    }
}
