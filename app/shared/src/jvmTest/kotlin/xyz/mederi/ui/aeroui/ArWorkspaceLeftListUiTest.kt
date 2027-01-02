package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 两模式共用左栏手风琴 + 右侧概览升级契约：
 * 真 MederiAiCore 临时 home（[withArRealHost]），经真 PlanStore 落盘两份分属不同会话的计划，
 * VM 从真仓储投影 UiState 驱动 [ArWorkspaceScreen]。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为八个 case id，value 为实际观测标记。
 */
@OptIn(ExperimentalTestApi::class)
class ArWorkspaceLeftListUiTest {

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

    private fun SemanticsNode.allText(): String = buildString {
        config.getOrNull(SemanticsProperties.Text)?.forEach { append(it.text) }
        children.forEach { append(it.allText()) }
    }

    /** 只取项目手风琴区域的文案，排除顶部「最近会话」分组。 */
    private fun SemanticsNode.workAccordionText(): String {
        val list = descendants().firstOrNull { it.tag() == "ar-left-session-list" } ?: this
        return buildString {
        list.children.dropWhile { it.tag()?.startsWith("ar-left-recent-") == true }
            .forEach { append(it.allText()) }
        }
    }

    private fun SemanticsNode.hasNoTextField(): Boolean =
        descendants().none {
            it.tag() == "ar-text-field-box" ||
                it.config.getOrNull(SemanticsProperties.EditableText) != null
        }

    @Test
    fun leftListAndRightOverviewContracts() = runBlocking {
        val observations = linkedMapOf<String, String>(
            "work_groups" to "UNKNOWN",
            "work_current_expanded" to "UNKNOWN",
            "work_other_expand_on_click" to "UNKNOWN",
            "left_no_search" to "UNKNOWN",
            "chat_keeps_segment" to "UNKNOWN",
            "chat_lists" to "UNKNOWN",
            "right_overview_header" to "UNKNOWN",
            "right_session_plans" to "UNKNOWN",
        )
        withArRealHost { host ->
            val alphaId = host.createProject("Alpha项目")
            val betaId = host.createProject("Beta项目")
            val alphaSession = host.createConversation(alphaId)
            val otherAlphaSession = host.createConversation(alphaId)
            val betaSession = host.createConversation(betaId)
            host.core.renameConversation(alphaSession, "Alpha 会话").getOrThrow()
            host.core.renameConversation(otherAlphaSession, "Alpha 另一会话").getOrThrow()
            host.core.renameConversation(betaSession, "Beta 会话").getOrThrow()
            host.core.ensureMainAssistantConversation().getOrThrow()
            host.core.createAssistantConversation("旁聊一").getOrThrow()

            val store = PlanStore(alphaId, requireNotNull(host.core.runtimePaths).projectPlansRoot(alphaId))
            val currentPlanTitle = "本会话计划A"
            val otherPlanTitle = "他会话计划B"

            fun savePlan(id: String, title: String, sessionId: String) {
                store.save(
                    Plan(
                        id = id,
                        projectId = alphaId,
                        sessionId = sessionId,
                        title = title,
                        summary = "真 core 计划摘要",
                        subtasks = emptyList(),
                        status = PlanStatus.IN_PROGRESS,
                        createdAt = "2026-12-27T00:00:00Z",
                        agentMode = AgentMode.APPROVAL,
                        version = 1,
                    ),
                )
            }
            // 两份真计划：仅一份属于当前会话 alphaSession
            savePlan("plan-current", currentPlanTitle, alphaSession)
            savePlan("plan-other", otherPlanTitle, otherAlphaSession)
            val realPlans = host.core.getProjectPlans(alphaId).getOrThrow()

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until {
                    vm.uiState.value.workspaces.any { it.id == alphaId } &&
                        vm.uiState.value.workspaces.any { it.id == betaId }
                }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(alphaId))
                until { vm.uiState.value.currentWorkspace.id == alphaId }
                until {
                    vm.uiState.value.allWorkSessions.any { it.id == alphaSession } &&
                        vm.uiState.value.allWorkSessions.any { it.id == betaSession }
                }
                until {
                    vm.uiState.value.assistantSessions.any { it.type == ArSessionType.ASSISTANT_MAIN } &&
                        vm.uiState.value.assistantSessions.any { it.title == "旁聊一" }
                }
                vm.processIntent(ArWorkspaceIntent.SelectSession(alphaSession))
                until {
                    vm.uiState.value.currentSession?.id == alphaSession &&
                        vm.uiState.value.sessions.any { it.id == alphaSession } &&
                        vm.uiState.value.projectPlans.size == 2
                }
                val state = vm.uiState.value
                val projectName = state.currentWorkspace.name
                val appMode = mutableStateOf(ArAppMode.AGENT)
                val listMode = mutableStateOf(ArAppMode.AGENT)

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
                                    onIntent = {},
                                    agentJobs = state.agentJobs,
                                    isLeftPaneVisible = true,
                                    isRightPaneVisible = true,
                                    currentBranch = state.currentBranch,
                                    currentSandbox = state.currentSandbox,
                                    currentPlanApproval = state.currentPlanApproval,
                                    currentModel = state.currentModel,
                                    currentReasoning = state.currentReasoning,
                                    overviewExpandedRow = "session_plans",
                                    usedTokens = state.usedTokens,
                                    maxTokens = state.maxTokens,
                                    thresholdPercent = state.thresholdPercent,
                                    bgTasks = state.bgTasks,
                                    plans = state.plans,
                                    projectPlans = realPlans,
                                    onOpenPlanReport = {},
                                    todos = state.todos,
                                    mcps = state.mcps,
                                    skills = state.skills,
                                    rawMessages = state.rawMessages,
                                    expandedRawSeqs = state.expandedRawSeqs,
                                )
                            }
                        }
                        waitForIdle()

                        fun leftRoot(): SemanticsNode? =
                            onAllNodesWithTag("ar-pane-content-left", useUnmergedTree = true)
                                .fetchSemanticsNodes().firstOrNull()

                        fun rightRoot(): SemanticsNode? =
                            onAllNodesWithTag("ar-pane-content-right", useUnmergedTree = true)
                                .fetchSemanticsNodes().firstOrNull()

                        // ── AGENT 初始渲染 ──
                        // 删除截图落盘，保留语义树观测与断言
                        observations["work_groups"] = runCatching {
                            val left = requireNotNull(leftRoot())
                            val nodes = left.descendants().toList()
                            val tags = nodes.mapNotNull { it.tag() }.toSet()
                            val text = left.allText()
                            if (tags.contains("ar-left-project-header-$alphaId") &&
                                tags.contains("ar-left-project-header-$betaId") &&
                                text.contains("Alpha项目") && text.contains("Beta项目")
                            ) {
                                "TWO_GROUPS"
                            } else {
                                "GROUPS_INVALID"
                            }
                        }.getOrDefault("GROUPS_OBSERVATION_ERROR")

                        observations["work_current_expanded"] = runCatching {
                            val text = requireNotNull(leftRoot()).workAccordionText()
                            if (text.contains("Alpha 会话") && !text.contains("Beta 会话")) {
                                "CURRENT_EXPANDED"
                            } else {
                                "CURRENT_EXPANSION_INVALID"
                            }
                        }.getOrDefault("CURRENT_EXPANSION_ERROR")

                        observations["left_no_search"] = runCatching {
                            if (requireNotNull(leftRoot()).hasNoTextField()) "NO_SEARCH" else "SEARCH_FOUND"
                        }.getOrDefault("NO_SEARCH_OBSERVATION_ERROR")

                        observations["right_overview_header"] = runCatching {
                            val right = requireNotNull(rightRoot())
                            val nodes = right.descendants().toList()
                            val header = nodes.firstOrNull { it.tag() == "ar-overview-project-header" }
                            val status = nodes.any { it.tag() == "ar-overview-status" }
                            if (header != null && status && header.allText().contains(projectName)) {
                                "OVERVIEW_HEADER"
                            } else {
                                "HEADER_NOT_MIGRATED"
                            }
                        }.getOrDefault("HEADER_OBSERVATION_ERROR")

                        // 会话级口径：右侧只有本会话计划行（一份卡片）
                        observations["right_session_plans"] = runCatching {
                            val right = requireNotNull(rightRoot())
                            val row = right.descendants().firstOrNull { it.tag() == "ar-overview-session-plans" }
                            val cards = row?.descendants()?.filter { it.tag() == "ar-overview-plan-card" }.orEmpty().toList()
                            val text = row?.allText().orEmpty()
                            if (row != null && cards.size == 1 &&
                                text.contains(currentPlanTitle) && !text.contains(otherPlanTitle)
                            ) {
                                "SESSION_PLAN_ROW"
                            } else {
                                "SESSION_PLAN_ROW_INVALID"
                            }
                        }.getOrDefault("SESSION_PLAN_ROW_ERROR")

                        // 点击 Beta 项目组头展开
                        onNodeWithTag("ar-left-project-header-$betaId", useUnmergedTree = true).performClick()
                        waitForIdle()
                        observations["work_other_expand_on_click"] = runCatching {
                            val text = requireNotNull(leftRoot()).workAccordionText()
                            if (text.contains("Beta 会话")) "OTHER_EXPANDED" else "OTHER_NOT_EXPANDED"
                        }.getOrDefault("OTHER_EXPANSION_ERROR")
                        // 删除截图落盘，保留展开交互后的观测与断言

                        // ── 切换至 CHAT 模式 ──
                        runOnIdle {
                            appMode.value = ArAppMode.CHAT
                            listMode.value = ArAppMode.CHAT
                        }
                        waitForIdle()
                        observations["chat_keeps_segment"] = runCatching {
                            val left = requireNotNull(leftRoot())
                            val tags = left.descendants().mapNotNull { it.tag() }.toSet()
                            if (tags.contains("ar-left-mode-segment") && tags.contains("ar-left-new-session")) {
                                "CHAT_SEGMENT"
                            } else {
                                "CHAT_SEGMENT_MISSING"
                            }
                        }.getOrDefault("CHAT_SEGMENT_ERROR")

                        observations["chat_lists"] = runCatching {
                            val left = requireNotNull(leftRoot())
                            val tags = left.descendants().mapNotNull { it.tag() }.toSet()
                            val text = left.allText()
                            if (tags.contains("ar-left-main-chat") &&
                                text.contains("旁聊一") && left.hasNoTextField()
                            ) {
                                "CHAT_MAIN_AND_SIDE"
                            } else {
                                "CHAT_LISTS_INVALID"
                            }
                        }.getOrDefault("CHAT_LISTS_ERROR")
                        // 删除截图落盘，保留切换模式后的观测与断言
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
        assertEquals("TWO_GROUPS", observations["work_groups"])
        assertEquals("CURRENT_EXPANDED", observations["work_current_expanded"])
        assertEquals("OTHER_EXPANDED", observations["work_other_expand_on_click"])
        assertEquals("NO_SEARCH", observations["left_no_search"])
        assertEquals("CHAT_SEGMENT", observations["chat_keeps_segment"])
        assertEquals("CHAT_MAIN_AND_SIDE", observations["chat_lists"])
        assertEquals("OVERVIEW_HEADER", observations["right_overview_header"])
        assertEquals("SESSION_PLAN_ROW", observations["right_session_plans"])
    }
}
