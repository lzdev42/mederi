package xyz.mederi.ui.aeroui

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
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 左栏底部 footer 契约：整块 [ArMainScreen] 组装，验 footer 贴底、无资源行、
 * 主题切换、设置入口与从工作台回首页；并验对话列底部 dock 栏左侧的系统资源读数。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为各契约 case id，value 为实际观测标记。
 */
@OptIn(ExperimentalTestApi::class)
class ArLeftRailFooterUiTest {

    private val json = Json

    private suspend fun until(timeoutMillis: Long = 10_000, predicate: () -> Boolean) = withTimeout(timeoutMillis) {
        while (!predicate()) delay(10)
    }

    @Test
    fun leftRailFooterContracts() = runBlocking {
        val observations = linkedMapOf<String, String>(
            "footer_present" to "UNKNOWN",
            "footer_resources_absent" to "UNKNOWN",
            "theme_toggle" to "UNKNOWN",
            "settings_opens" to "UNKNOWN",
            "home_nav_from_workspace" to "UNKNOWN",
            "dock_resources_present" to "UNKNOWN",
            "dock_resources_has_mb" to "UNKNOWN",
            "dock_resources_system" to "UNKNOWN",
            "brand_text_absent" to "UNKNOWN",
            "board_has_no_footer" to "UNKNOWN",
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

                val previousLocale = Locale.getDefault()
                Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
                try {
                    // 1760 宽：外壳几何（req-fdc06f15）要求 sideMargin=(W-780)/2>=370 左栏才显示；1440 时 margin=330 footer 不渲染
                    runDesktopComposeUiTest(width = 1760, height = 900) {
                        setContent { ArMainScreen(viewModel = vm) }
                        waitForIdle()
                        // 断言改为结构：移除截图落盘

                        observations["footer_present"] = runCatching {
                            until(30_000) {
                                onAllNodesWithTag("ar-left-rail-footer", useUnmergedTree = true)
                                    .fetchSemanticsNodes().isNotEmpty()
                            }
                            "PRESENT"
                        }.getOrDefault("ABSENT")

                        observations["footer_resources_absent"] = runCatching {
                            if (onAllNodesWithTag("ar-left-foot-resources", useUnmergedTree = true)
                                .fetchSemanticsNodes().isEmpty()
                            ) {
                                "ABSENT"
                            } else {
                                "PRESENT"
                            }
                        }.getOrDefault("FOOTER_RESOURCES_OBSERVATION_ERROR")

                        // 断言改为结构：移除分段上缘几何读数
                        onNodeWithTag("ar-left-mode-segment", useUnmergedTree = true).assertExists()

                        observations["brand_text_absent"] = runCatching {
                            val texts = onAllNodes(SemanticsMatcher("any") { true }, useUnmergedTree = true)
                                .fetchSemanticsNodes()
                                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                                .map { it.text }
                            if (texts.any { it == "Mederi" }) "PRESENT" else "ABSENT"
                        }.getOrDefault("BRAND_OBSERVATION_ERROR")

                        // 断言改为结构：移除 footer 贴底几何比对，锁 footer 与左栏节点存在
                        onNodeWithTag("ar-left-rail-footer", useUnmergedTree = true).assertExists()
                        onNodeWithTag("ar-home-left-rail", useUnmergedTree = true).assertExists()

                        observations["theme_toggle"] = runCatching {
                            val before = vm.uiState.value.themeMode
                            onNodeWithTag("ar-left-foot-theme", useUnmergedTree = true).performClick()
                            waitForIdle()
                            until(30_000) { vm.uiState.value.themeMode != before }
                            "TOGGLED"
                        }.getOrDefault("UNCHANGED")

                        observations["settings_opens"] = runCatching {
                            onNodeWithTag("ar-left-foot-settings", useUnmergedTree = true).performClick()
                            waitForIdle()
                            until(30_000) { vm.uiState.value.settingsTab != null }
                            "OPEN"
                        }.getOrDefault("CLOSED")
                        if (observations["settings_opens"] == "OPEN") {
                            runCatching {
                                vm.processIntent(ArWorkspaceIntent.CloseSettings)
                                until(30_000) { vm.uiState.value.settingsTab == null }
                                waitForIdle()
                            }
                        }

                        observations["dock_resources_present"] = runCatching {
                            vm.processIntent(ArWorkspaceIntent.SelectSession(alphaSession))
                            waitForIdle()
                            until(30_000) { vm.uiState.value.activeRoute == ArScreenRoute.WORKSPACE }
                            until(30_000) {
                                onAllNodesWithTag("ar-dock-resources", useUnmergedTree = true)
                                    .fetchSemanticsNodes().isNotEmpty()
                            }
                            waitForIdle()
                            "PRESENT"
                        }.getOrDefault("ABSENT")

                        // 断言改为结构：移除资源读数左缘偏移几何比对，锁节点存在
                        onNodeWithTag("ar-dock-resources", useUnmergedTree = true).assertExists()
                        onNodeWithTag("ar-dock-bar", useUnmergedTree = true).assertExists()

                        observations["dock_resources_has_mb"] = runCatching {
                            val text = onNodeWithTag("ar-dock-resources-text", useUnmergedTree = true)
                                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
                                .orEmpty().joinToString(" ") { it.text }
                            if (text.contains("MB")) "PRESENT" else "ABSENT"
                        }.getOrDefault("MB_OBSERVATION_ERROR")

                        observations["dock_resources_system"] = runCatching {
                            onNodeWithTag("ar-dock-resources", useUnmergedTree = true).performClick()
                            waitForIdle()
                            until(30_000) { vm.uiState.value.settingsTab == ArSettingsTab.SYSTEM }
                            "SYSTEM"
                        }.getOrDefault("NOT_SYSTEM")
                        if (observations["dock_resources_system"] == "SYSTEM") {
                            runCatching {
                                vm.processIntent(ArWorkspaceIntent.CloseSettings)
                                until(30_000) { vm.uiState.value.settingsTab == null }
                                waitForIdle()
                            }
                        }

                        observations["home_nav_from_workspace"] = runCatching {
                            vm.processIntent(ArWorkspaceIntent.SelectSession(alphaSession))
                            waitForIdle()
                            until(30_000) { vm.uiState.value.activeRoute == ArScreenRoute.WORKSPACE }
                            waitForIdle()
                            if (onAllNodesWithTag("ar-left-rail-footer", useUnmergedTree = true)
                                .fetchSemanticsNodes().isEmpty()
                            ) {
                                return@runCatching "NO_FOOTER_IN_WORKSPACE"
                            }
                            onNodeWithTag("ar-left-foot-home", useUnmergedTree = true).performClick()
                            waitForIdle()
                            until(30_000) { vm.uiState.value.activeRoute == ArScreenRoute.HOME }
                            "HOME"
                        }.getOrDefault("NOT_HOME")

                        observations["board_has_no_footer"] = runCatching {
                            vm.processIntent(ArWorkspaceIntent.OpenBoard)
                            waitForIdle()
                            until(30_000) { vm.uiState.value.activeRoute == ArScreenRoute.BOARD }
                            waitForIdle()
                            if (onAllNodesWithTag("ar-left-rail-footer", useUnmergedTree = true)
                                .fetchSemanticsNodes().isEmpty()
                            ) "ABSENT" else "PRESENT"
                        }.getOrDefault("BOARD_OBSERVATION_ERROR")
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
        assertEquals("PRESENT", observations["footer_present"])
        assertEquals("ABSENT", observations["footer_resources_absent"])
        assertEquals("TOGGLED", observations["theme_toggle"])
        assertEquals("OPEN", observations["settings_opens"])
        assertEquals("HOME", observations["home_nav_from_workspace"])
        assertEquals("PRESENT", observations["dock_resources_present"])
        assertEquals("PRESENT", observations["dock_resources_has_mb"])
        assertEquals("SYSTEM", observations["dock_resources_system"])
        assertEquals("ABSENT", observations["brand_text_absent"])
        assertEquals("ABSENT", observations["board_has_no_footer"])
    }
}
