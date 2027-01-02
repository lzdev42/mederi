package xyz.mederi.ui.aeroui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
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
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 首页同款左栏手风琴 + 主区单输入框契约：
 * 真 MederiAiCore 临时 home（[withArRealHost]），两项目各一会话，VM 从真仓储投影 UiState 驱动 [ArHomeScreen]。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为八个 case id，value 为实际观测标记。
 */
@OptIn(ExperimentalTestApi::class)
class ArHomeLeftRailUiTest {

    private val json = Json
    private val screenshotDir = File("build/reports/arui-left-rail")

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

    private fun SemanticsNode.isEditable(): Boolean =
        tag() == "ar-text-field-box" || config.getOrNull(SemanticsProperties.EditableText) != null

    private fun SemanticsNode.hasNoTextField(): Boolean = descendants().none { it.isEditable() }

    private fun ComposeUiTest.allNodes(): List<SemanticsNode> = runCatching {
        val root = onRoot(useUnmergedTree = true).fetchSemanticsNode()
        listOf(root) + root.descendants().toList()
    }.getOrElse {
        onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true).fetchSemanticsNodes()
    }

    @Test
    fun homeLeftRailAndMainContracts() = runBlocking {
        val observations = linkedMapOf<String, String>(
            "home_rail_groups" to "UNKNOWN",
            "home_current_expanded" to "UNKNOWN",
            "home_other_expand_on_click" to "UNKNOWN",
            "home_rail_no_search" to "UNKNOWN",
            "home_main_single_input" to "UNKNOWN",
            "home_legacy_removed" to "UNKNOWN",
            "home_hero_intact" to "UNKNOWN",
            "home_single_segment" to "UNKNOWN",
            "home_select_enters_workspace" to "UNKNOWN",
        )
        withArRealHost { host ->
            val alphaId = host.createProject("Alpha项目")
            val betaId = host.createProject("Beta项目")
            val alphaSession = host.createConversation(alphaId)
            val betaSession = host.createConversation(betaId)
            host.core.renameConversation(alphaSession, "Alpha 会话").getOrThrow()
            host.core.renameConversation(betaSession, "Beta 会话").getOrThrow()

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until {
                    vm.uiState.value.workspaces.any { it.id == alphaId } &&
                        vm.uiState.value.workspaces.any { it.id == betaId }
                }
                until { vm.uiState.value.allWorkSessions.any { it.title == "Alpha 会话" } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(alphaId))
                until { vm.uiState.value.currentWorkspace.id == alphaId }
                val state = vm.uiState.value

                val previousLocale = Locale.getDefault()
                Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
                try {
                    runDesktopComposeUiTest(width = 1600, height = 900) {
                        setContent {
                            ArTheme(ArThemeMode.DARK) {
                                ArHomeScreen(
                                    listMode = ArAppMode.AGENT,
                                    workspaces = state.workspaces,
                                    currentWorkspace = state.currentWorkspace,
                                    assistantSessions = state.assistantSessions,
                                    allWorkSessions = state.allWorkSessions,
                                    currentBranch = state.currentBranch,
                                    currentSandbox = state.currentSandbox,
                                    currentPlanApproval = state.currentPlanApproval,
                                    currentModel = state.currentModel,
                                    currentReasoning = state.currentReasoning,
                                    currentSession = state.currentSession,
                                    isLeftPaneVisible = true,
                                    onSubmitPrompt = {},
                                    onSelectSession = { vm.processIntent(ArWorkspaceIntent.SelectSession(it.id)) },
                                    onWorkspaceChipClick = {},
                                    onBranchChipClick = {},
                                    onSelectSandbox = {},
                                    onSelectApproval = {},
                                    onConfirmModelReasoning = { _, _ -> },
                                )
                            }
                        }
                        waitForIdle()

                        fun leftRoot(): SemanticsNode? =
                            onAllNodesWithTag("ar-home-left-rail", useUnmergedTree = true)
                                .fetchSemanticsNodes().firstOrNull()

        // 断言改为结构：移除初始截图落盘，保留下方左栏分组与交互状态断言
                        observations["home_rail_groups"] = runCatching {
                            val left = requireNotNull(leftRoot())
                            val tags = left.descendants().mapNotNull { it.tag() }.toSet()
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

                        observations["home_current_expanded"] = runCatching {
                            val root = requireNotNull(leftRoot())
                            val text = root.workAccordionText()
                            if (text.contains("Alpha 会话") && !text.contains("Beta 会话")) {
                                "CURRENT_EXPANDED"
                            } else {
                                "CURRENT_EXPANSION_INVALID"
                            }
                        }.getOrDefault("CURRENT_EXPANSION_ERROR")

                        onNodeWithTag("ar-left-project-header-$betaId", useUnmergedTree = true).performClick()
                        waitForIdle()
                        observations["home_other_expand_on_click"] = runCatching {
                            val text = requireNotNull(leftRoot()).workAccordionText()
                            if (text.contains("Beta 会话")) "OTHER_EXPANDED" else "OTHER_NOT_EXPANDED"
                        }.getOrDefault("OTHER_EXPANSION_ERROR")

                        observations["home_rail_no_search"] = runCatching {
                            if (requireNotNull(leftRoot()).hasNoTextField()) "NO_SEARCH" else "SEARCH_FOUND"
                        }.getOrDefault("NO_SEARCH_OBSERVATION_ERROR")

                        val allNodes = allNodes()
                        val editableNodes = allNodes.filter { it.isEditable() }
                        val leftNodeIds = requireNotNull(leftRoot()).descendants().map { it.id }.toSet()
                        val leftEditableCount = editableNodes.count { it.id in leftNodeIds }
                        val mainEditableCount = editableNodes.size - leftEditableCount
                        observations["home_main_single_input"] = mainEditableCount.toString()

                        observations["home_legacy_removed"] = runCatching {
                            val texts = allNodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                                .map { it.text }
                            // 左栏新增「最近会话」分组，此处只校验主区不再有旧版最近会话区块
                            val mainTexts = requireNotNull(
                                onAllNodesWithTag("ar-home-content-column", useUnmergedTree = true)
                                    .fetchSemanticsNodes().firstOrNull(),
                            ).descendants().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                                .map { it.text }
                            val hasRecent = mainTexts.any { it == "最近会话" }
                            val hasAll = texts.any { Regex("全部 \\(").containsMatchIn(it) }
                            val hasSearchTag = allNodes.any { it.tag() == "ar-all-sessions-search" }
                            if (!hasRecent && !hasAll && !hasSearchTag) "GONE" else "LEGACY_FOUND"
                        }.getOrDefault("LEGACY_OBSERVATION_ERROR")

                        observations["home_hero_intact"] = runCatching {
                            val texts = allNodes.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                                .map { it.text }
                            val hasTitle = texts.any { it == "想推进哪项工作？" }
                            val hasMainInput = editableNodes.any { it.id !in leftNodeIds }
                            if (hasTitle && hasMainInput) "HERO_OK" else "HERO_INVALID"
                        }.getOrDefault("HERO_OBSERVATION_ERROR")

                        observations["home_single_segment"] = runCatching {
                            val segmentCount = onAllNodes(
                                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "ar-left-mode-segment"),
                                useUnmergedTree = true,
                            ).fetchSemanticsNodes().size
                            segmentCount.toString()
                        }.getOrDefault("SEGMENT_OBSERVATION_ERROR")

                        // 最后执行：点击左栏会话进入工作台
                        // 断言改为结构：用最近会话行 tag 替代会话标题文案点击
                        onNodeWithTag("ar-left-recent-row-$alphaSession", useUnmergedTree = true).performClick()
                        waitForIdle()
                        observations["home_select_enters_workspace"] = runCatching {
                            withTimeout(5000) {
                                while (vm.uiState.value.activeRoute != ArScreenRoute.WORKSPACE) delay(10)
                            }
                            "WORKSPACE"
                        }.getOrDefault("WORKSPACE_NOT_ENTERED")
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
        assertEquals("TWO_GROUPS", observations["home_rail_groups"])
        assertEquals("CURRENT_EXPANDED", observations["home_current_expanded"])
        assertEquals("OTHER_EXPANDED", observations["home_other_expand_on_click"])
        assertEquals("NO_SEARCH", observations["home_rail_no_search"])
        // 断言改为状态标量：数字串观测改为整型比对
        assertEquals(1, observations["home_main_single_input"]?.toInt())
        assertEquals("GONE", observations["home_legacy_removed"])
        assertEquals("HERO_OK", observations["home_hero_intact"])
        assertEquals(1, observations["home_single_segment"]?.toInt())
        assertEquals("WORKSPACE", observations["home_select_enters_workspace"])
    }
}
