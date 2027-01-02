package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArUiStateDefaultsContractTest {
    private fun SemanticsNode.allTexts(): List<String> = buildList {
        config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
        children.forEach { addAll(it.allTexts()) }
    }

    @Test
    fun bareDefaultsAreHonestAndOverviewSurvivesRendering() {
        // currentWorkspace 是唯一必填业务字段（无默认值）；其余字段全部取默认值，即裸构造的缺省语义。
        val state = ArWorkspaceUiState(currentWorkspace = ArWorkspaceItem(id = "-", name = "-", path = "-"))
        assertEquals("-", state.workingDirectory)
        assertEquals(-1L, state.usedTokens)
        assertEquals(-1L, state.maxTokens)
        assertNull(state.requestCount)
        assertNull(state.cacheHitPercent)

        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArSessionOverviewPane(
                        session = null,
                        agentJobs = emptyList(),
                        expandedRowId = "context",
                        usedTokens = state.usedTokens,
                        maxTokens = state.maxTokens,
                        thresholdPercent = state.thresholdPercent,
                        requestCount = state.requestCount,
                        cacheHitPercent = state.cacheHitPercent,
                        inputTokensSummary = state.inputTokensSummary,
                        cacheHitSummary = state.cacheHitSummary,
                        outputTokensSummary = state.outputTokensSummary,
                        bgTasks = state.bgTasks,
                        plans = state.plans,
                        documents = state.documents,
                        todos = state.todos,
                        mcps = state.mcps,
                        skills = state.skills,
                        rawMessages = state.rawMessages,
                        expandedRawSeqs = state.expandedRawSeqs,
                        onToggleRow = {},
                        onChangeThreshold = {},
                        onOpenCompact = {},
                        onToggleMcp = {},
                        onRemoveSkill = {},
                        onToggleRaw = {},
                        onStopBgTask = {},
                        onCancelAgentJob = {},
                        onSelectDoc = {},
                        onCollapse = {},
                        modifier = Modifier.size(width = 360.dp, height = 700.dp).testTag("arui-defaults-overview"),
                    )
                }
            }
            waitForIdle()
            // 断言改为结构：移除截图落盘与文案匹配器，从概览语义子树直接校验缺数据占位与未伪造数值
            onNodeWithTag("arui-defaults-overview", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-overview-status", useUnmergedTree = true).assertExists()
            onAllNodesWithTag("ar-overview-status", useUnmergedTree = true).assertCountEquals(1)
            val texts = onNodeWithTag("arui-defaults-overview", useUnmergedTree = true)
                .fetchSemanticsNode().allTexts()
            assertEquals(2, texts.count { it == "-" }, "概览摘要与展开明细各须有一个缺数据占位")
            assertTrue(texts.none { it.contains("-1k") }, "缺数据时不得渲染负的 token 统计")
            assertTrue(texts.none { it == "0%" }, "缓存命中率缺数据时不得渲染成 0%")
        }

        val observation = File("build/arui-defaults-observations.json").apply { parentFile.mkdirs() }
        observation.writeText(
            """{"DEFAULT_STRING_FIELD": "-", "DEFAULT_NUMERIC_FIELD": "-1", "BARE_CONSTRUCT_OK": "1"}""",
            Charsets.UTF_8,
        )
        assertTrue(observation.exists(), "契约观测文件应落盘：${observation.absolutePath}")
    }
}
