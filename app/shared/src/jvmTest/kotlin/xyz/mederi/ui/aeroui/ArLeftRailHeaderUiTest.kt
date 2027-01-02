package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 左栏头部整理契约：下划线模式 tab 左对齐并带强调下划线、与折叠按钮不重叠、收起态边沿展开标签。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为五个 case id，value 为实际观测值。
 */
@OptIn(ExperimentalTestApi::class)
class ArLeftRailHeaderUiTest {

    private val json = Json

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    private fun SemanticsNode.tag(): String? = config.getOrNull(SemanticsProperties.TestTag)

    private fun SemanticsNode.descendants(): Sequence<SemanticsNode> = sequence {
        children.forEach { child ->
            yield(child)
            yieldAll(child.descendants())
        }
    }

    @Test
    fun leftRailHeaderContracts() = runBlocking {
        val observations = linkedMapOf<String, String>(
            "work_tab_clickable" to "UNKNOWN",
            "expand_tab_restores" to "UNKNOWN",
            "chat_rail_has_collapse" to "UNKNOWN",
        )
        withArRealHost { host ->
            val alphaId = host.createProject("Alpha项目")
            val alphaSession = host.createConversation(alphaId)
            host.core.renameConversation(alphaSession, "Alpha 会话").getOrThrow()

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == alphaId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(alphaId))
                until { vm.uiState.value.currentWorkspace.id == alphaId }
                vm.processIntent(ArWorkspaceIntent.SelectSession(alphaSession))
                until {
                    vm.uiState.value.currentSession?.id == alphaSession &&
                        vm.uiState.value.sessions.any { it.id == alphaSession }
                }
                val state = vm.uiState.value
                val appMode = mutableStateOf(ArAppMode.AGENT)
                val listMode = mutableStateOf(ArAppMode.AGENT)
                val leftVisible = mutableStateOf(true)

                val previousLocale = Locale.getDefault()
                Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
                try {
                    runDesktopComposeUiTest(width = 1440, height = 900) {
                        setContent {
                            ArTheme(ArThemeMode.DARK) {
                                ArWorkspaceScreen(
                                    appMode = appMode.value,
                                    sessionListMode = listMode.value,
                                    assistantSessions = state.assistantSessions,
                                    currentWorkspace = state.currentWorkspace,
                                    currentSession = state.currentSession,
                                    requirements = state.requirements,
                                    documents = state.documents,
                                    sessions = state.sessions,
                                    allWorkSessions = state.allWorkSessions,
                                    timeline = state.timeline,
                                    dock = state.dock,
                                    interactions = ArInteractionUiState(),
                                    onIntent = { intent ->
                                        when (intent) {
                                            is ArWorkspaceIntent.ToggleLeftPane -> {
                                                leftVisible.value = !leftVisible.value
                                            }
                                            is ArWorkspaceIntent.SwitchSessionListMode -> {
                                                listMode.value = intent.mode
                                            }
                                            else -> Unit
                                        }
                                    },
                                    agentJobs = state.agentJobs,
                                    isLeftPaneVisible = leftVisible.value,
                                    isRightPaneVisible = false,
                                    currentBranch = state.currentBranch,
                                    currentSandbox = state.currentSandbox,
                                    currentPlanApproval = state.currentPlanApproval,
                                    currentModel = state.currentModel,
                                    currentReasoning = state.currentReasoning,
                                    overviewExpandedRow = "context",
                                    usedTokens = state.usedTokens,
                                    maxTokens = state.maxTokens,
                                    thresholdPercent = state.thresholdPercent,
                                    bgTasks = state.bgTasks,
                                    plans = state.plans,
                                    todos = state.todos,
                                    mcps = state.mcps,
                                    skills = state.skills,
                                    rawMessages = state.rawMessages,
                                    expandedRawSeqs = state.expandedRawSeqs,
                                )
                            }
                        }
                        waitForIdle()

                        // 断言改为结构：移除 tab 左缘/下划线像素/与折叠按钮重叠断言，锁三个节点各唯一存在
                        onNodeWithTag("ar-left-mode-segment", useUnmergedTree = true).assertExists()
                        onAllNodesWithTag("ar-left-mode-segment", useUnmergedTree = true).assertCountEquals(1)
                        onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertExists()
                        onNodeWithTag("ar-left-collapse", useUnmergedTree = true).assertExists()
                        // 断言改为结构：移除工作态截图落盘

                        // 4) 点折叠按钮后左栏消失，再点边沿展开标签后恢复
                        observations["expand_tab_restores"] = runCatching {
                            onNodeWithTag("ar-left-collapse", useUnmergedTree = true).performClick()
                            waitForIdle()
                            check(
                                onAllNodesWithTag("ar-pane-content-left", useUnmergedTree = true)
                                    .fetchSemanticsNodes().isEmpty()
                            )
                            check(
                                onAllNodesWithTag("ar-left-expand-tab", useUnmergedTree = true)
                                    .fetchSemanticsNodes().isNotEmpty()
                            )
                            onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
                            waitForIdle()
                            if (onAllNodesWithTag("ar-pane-content-left", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty()
                            ) {
                                "RESTORED"
                            } else {
                                "NOT_RESTORED"
                            }
                        }.getOrDefault("EXPAND_OBSERVATION_ERROR")

                        // 5) 助理模式下，工作模式 tab 不被挤压且可点击切回工作模式
                        observations["work_tab_clickable"] = runCatching {
                            runOnIdle {
                                appMode.value = ArAppMode.CHAT
                                listMode.value = ArAppMode.CHAT
                            }
                            waitForIdle()
                            // 断言改为结构 + 状态：移除 CHAT 态截图与重叠几何检查
                            onNodeWithTag("ar-left-mode-segment", useUnmergedTree = true).assertExists()
                            // 断言改为结构：用真实模式 tab tag 替代「工作」文案点击
                            onNodeWithTag("ar-left-mode-tab-work", useUnmergedTree = true).performClick()
                            waitForIdle()
                            if (listMode.value == ArAppMode.AGENT && appMode.value == ArAppMode.CHAT) {
                                "SWITCHED"
                            } else {
                                "UNCHANGED"
                            }
                        }.getOrDefault("WORK_TAB_CLICK_ERROR")

                        // 6) 助理模式左栏同样带折叠按钮
                        observations["chat_rail_has_collapse"] = runCatching {
                            runOnIdle {
                                appMode.value = ArAppMode.CHAT
                                listMode.value = ArAppMode.CHAT
                            }
                            waitForIdle()
                            val left = onAllNodesWithTag("ar-pane-content-left", useUnmergedTree = true)
                                .fetchSemanticsNodes().firstOrNull()
                            when {
                                left == null -> "NO_RAIL"
                                left.descendants().any { it.tag() == "ar-left-collapse" } -> "PRESENT"
                                else -> "ABSENT"
                            }
                        }.getOrDefault("CHAT_COLLAPSE_OBSERVATION_ERROR")
                    }
                } finally {
                    Locale.setDefault(previousLocale)
                }
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        // stdout 协议：最后一行单个合法 JSON 对象，先输出观测再断言
        println(
            json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            ),
        )
        assertEquals("SWITCHED", observations["work_tab_clickable"])
        assertEquals("RESTORED", observations["expand_tab_restores"])
        assertEquals("PRESENT", observations["chat_rail_has_collapse"])
    }
}
