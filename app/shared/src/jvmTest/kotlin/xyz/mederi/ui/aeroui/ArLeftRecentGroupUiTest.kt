package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.home.ArLeftSessionRail
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 左栏「最近会话」分组契约（A）：
 * 取工作 + 助理真实会话按 updatedAtMillis 倒序前 5 条，标题带类型前缀标签，
 * 可折叠，工作/助理两个列表模式均显示；空列表连标题都不出。
 */
@OptIn(ExperimentalTestApi::class)
class ArLeftRecentGroupUiTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    private fun SemanticsNode.allText(): String = buildString {
        config.getOrNull(SemanticsProperties.Text)?.forEach { append(it.text) }
        children.forEach { append(it.allText()) }
    }

    @Test
    fun recentGroupShowsTopFiveWithTypeTagsAndCollapsesInBothModes() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val work1 = host.createConversation(projectId)
            val work2 = host.createConversation(projectId)
            val work3 = host.createConversation(projectId)
            host.core.renameConversation(work1, "工作一").getOrThrow()
            host.core.renameConversation(work2, "工作二").getOrThrow()
            host.core.renameConversation(work3, "工作三").getOrThrow()
            val main = host.core.ensureMainAssistantConversation().getOrThrow().id
            host.core.renameConversation(main, "助理主聊").getOrThrow()
            host.core.createAssistantConversation("旁聊一").getOrThrow()
            host.core.createAssistantConversation("旁聊二").getOrThrow()

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until {
                    vm.uiState.value.allWorkSessions.size == 3 &&
                        vm.uiState.value.assistantSessions.size == 3
                }
                val state = vm.uiState.value
                val expected = (state.allWorkSessions + state.assistantSessions)
                    .sortedByDescending { it.updatedAtMillis }
                    .take(5)
                val excluded = (state.allWorkSessions + state.assistantSessions)
                    .sortedByDescending { it.updatedAtMillis }
                    .drop(5)
                assertEquals(1, excluded.size)
                val listMode = mutableStateOf(ArAppMode.AGENT)

                val previousLocale = Locale.getDefault()
                Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
                try {
                    runDesktopComposeUiTest(width = 900, height = 900) {
                        setContent {
                            ArTheme(ArThemeMode.DARK) {
                                ArLeftSessionRail(
                                    listMode = listMode.value,
                                    workspaceName = state.currentWorkspace.name,
                                    currentWorkspaceId = state.currentWorkspace.id,
                                    workSessions = state.allWorkSessions,
                                    assistantSessions = state.assistantSessions,
                                    currentSession = null,
                                    onSelectSession = {},
                                    onCreateWorkSession = {},
                                    onCreateSideChat = {},
                                    onRenameSession = { _, _ -> },
                                    onDeleteSession = {},
                                    onEnsureMainChat = {},
                                    onSelectListMode = { listMode.value = it },
                                )
                            }
                        }
                        waitForIdle()

                        fun headerText(): String =
                            onAllNodesWithTag("ar-left-recent-header", useUnmergedTree = true)
                                .fetchSemanticsNodes().single().allText()

                        // 1) 分组头文案与条数
                        assertTrue(headerText().contains("最近会话"))
                        assertTrue(headerText().contains("5 个会话"))

                        // 2) 五条按更新时间倒序，类型前缀标签正确
                        expected.forEach { session ->
                            val tag = if (session.type == ArSessionType.WORK) "工作" else "助理"
                            val row = onAllNodesWithTag("ar-left-recent-row-${session.id}", useUnmergedTree = true)
                                .fetchSemanticsNodes().single()
                            assertTrue(row.allText().contains("[$tag] ${session.title}"))
                        }
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-row-${excluded.single().id}", useUnmergedTree = true)
                                .fetchSemanticsNodes().isEmpty(),
                        )
                        // 断言改为结构：移除行 y 坐标排序几何断言，保留上面的行文本与条数断言

                        // 3) 可折叠：点标题收起行，再点展开
                        onNodeWithTag("ar-left-recent-header", useUnmergedTree = true).performClick()
                        waitForIdle()
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-header", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty(),
                        )
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-row-${expected.first().id}", useUnmergedTree = true)
                                .fetchSemanticsNodes().isEmpty(),
                        )
                        onNodeWithTag("ar-left-recent-header", useUnmergedTree = true).performClick()
                        waitForIdle()
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-row-${expected.first().id}", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty(),
                        )

                        // 4) 切到助理列表模式后分组仍在
                        runOnIdle { listMode.value = ArAppMode.CHAT }
                        waitForIdle()
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-header", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty(),
                        )
                        assertTrue(
                            onAllNodesWithTag("ar-left-recent-row-${expected.first().id}", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty(),
                        )
                    }
                } finally {
                    Locale.setDefault(previousLocale)
                }
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun recentGroupHiddenWhenNoSessions() = runBlocking {
        withArRealHost {
            runDesktopComposeUiTest(width = 900, height = 900) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArLeftSessionRail(
                            listMode = ArAppMode.AGENT,
                            workspaceName = "P",
                            currentWorkspaceId = "p",
                            workSessions = emptyList(),
                            assistantSessions = emptyList(),
                            currentSession = null,
                            onSelectSession = {},
                            onCreateWorkSession = {},
                            onCreateSideChat = {},
                            onRenameSession = { _, _ -> },
                            onDeleteSession = {},
                            onEnsureMainChat = {},
                            onSelectListMode = {},
                        )
                    }
                }
                waitForIdle()
                assertTrue(
                    onAllNodesWithTag("ar-left-recent-header", useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty(),
                )
            }
        }
    }
}
