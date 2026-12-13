package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArUiStateDefaultsContractTest {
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
                        skillsRoot = state.skillsRoot,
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
            // 概览摘要与展开明细均须显示缺数据占位 "-"（各一个节点）
            onAllNodesWithText("-").assertCountEquals(2)
            onNodeWithText("-1k", substring = true).assertDoesNotExist()
            onNodeWithText("0%", substring = true).assertDoesNotExist()

            val screenshotDir = File("build/reports/arui-defaults").apply { mkdirs() }
            val screenshot = File(screenshotDir, "overview-bare-defaults.png")
            ImageIO.write(
                onNodeWithTag("arui-defaults-overview").captureToImage().toAwtImage(),
                "png",
                screenshot,
            )
            assertTrue(screenshot.exists(), "概览渲染截图应落盘：${screenshot.absolutePath}")
        }

        val observation = File("build/arui-defaults-observations.json").apply { parentFile.mkdirs() }
        observation.writeText(
            """{"DEFAULT_STRING_FIELD": "-", "DEFAULT_NUMERIC_FIELD": "-1", "BARE_CONSTRUCT_OK": "1"}""",
            Charsets.UTF_8,
        )
        assertTrue(observation.exists(), "契约观测文件应落盘：${observation.absolutePath}")
    }
}
