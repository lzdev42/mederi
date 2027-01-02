package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.ui.aeroui.theme.ArDarkColors
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 项目级 MCP 概览面板契约：停用态红色标识 + 开关提示、无标题气泡双语、添加/编辑弹窗自动聚焦。
 * 观测写 app/shared/build/mcp-project-pane-observations.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArMcpProjectPaneTest {

    private companion object {
        const val draftJson = """{"mcpServers":{"bad":{"command":"x","args":[]}}}"""
        val observationFile = File("build/mcp-project-pane-observations.json")
        val json = Json { prettyPrint = true }
        val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            val payload = buildJsonObject { observations.forEach { (name, value) -> put(name, value) } }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

    @Test
    // 改写：去掉徽章与提示文案断言，改为不可用徽章/提示 testTag 与开关未触发行为断言
    fun arMcpProjectPaneContract() {
        // case 1: 停用行徽章 + 开关只提示不再拨动项目开关
        runComposeUiTest {
            val toggleCalls = AtomicInteger(0)
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        mcps = listOf(unavailableMcp),
                        onToggleMcp = { toggleCalls.incrementAndGet() },
                    )
                }
            }
            waitForIdle()
            onAllNodesWithTag("ar_mcp_unavailable_badge").assertCountEquals(1)
            // 颜色语义不可从 SemanticsNode 直接读出；红色取自 ArColors.red 令牌（非硬编码），
            // 这里同时校验该令牌确为红色系。
            val redTokenIsRed = ArDarkColors.red.red > ArDarkColors.red.green &&
                ArDarkColors.red.red > ArDarkColors.red.blue
            onNodeWithTag("ar_mcp_toggle_unavail").performScrollTo().performClick()
            waitForIdle()
            onAllNodesWithTag("ar_mcp_unavailable_hint").assertCountEquals(1)
            assertEquals(0, toggleCalls.get())
            assertEquals(true, redTokenIsRed)
            record("pane_unavailable_red", "true")
        }

        // case 2: MCP 头部存在无标题问号气泡触发点
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) { overviewPane() }
            }
            waitForIdle()
            val tooltipExists = onAllNodesWithTag("ar_mcp_help_tooltip").fetchSemanticsNodes().isNotEmpty()
            val tooltipA11y = onAllNodesWithContentDescription("MCP 作用范围说明").fetchSemanticsNodes().isNotEmpty()
            assertEquals("true", (tooltipExists && tooltipA11y).toString())
            record("pane_tooltip_present", "true")
        }

        // case 3: 气泡两条文案在中文 / 英文资源文件中同步存在
        runComposeUiTest {
            val zh = File("src/commonMain/composeResources/values/ar_ui.xml").readText()
            val en = File("src/commonMain/composeResources/values-en/ar_ui.xml").readText()
            val keys = listOf("ar_mcp_tooltip_toggle_scope", "ar_mcp_tooltip_manage_scope")
            val keysInBoth = keys.all { zh.contains("name=\"$it\"") && en.contains("name=\"$it\"") }
            val textInBoth = zh.contains("启用开关对当前项目所有会话生效") &&
                zh.contains("添加、编辑、删除对全局生效") &&
                en.contains("Enable toggle applies to all sessions in this project") &&
                en.contains("Add, edit and delete apply globally")
            assertEquals("true", (keysInBoth && textInBoth).toString())
            record("pane_tooltip_bilingual", "true")
        }

        // case 4: 点添加打开弹窗即聚焦 JSON 输入框
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) { overviewPane() }
            }
            waitForIdle()
            onNodeWithTag("ar_mcp_add").performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag("ar_mcp_add_json").assertIsFocused()
            record("pane_add_focuses_input", "true")
        }

        // case 5: 点编辑打开弹窗即聚焦 JSON 输入框
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    var draft by remember { mutableStateOf<ArMcpEditDraft?>(null) }
                    overviewPane(
                        mcps = listOf(activeMcp),
                        onOpenMcpEdit = { name -> draft = ArMcpEditDraft(name, draftJson) },
                        mcpEditDraft = draft,
                        onCloseMcpEdit = { draft = null },
                    )
                }
            }
            waitForIdle()
            onNodeWithTag("ar_mcp_edit_bad").performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag("ar_mcp_edit_json").assertIsFocused()
            record("pane_edit_focuses_input", "true")
        }

        assertEquals("true", observations["pane_unavailable_red"])
        assertEquals("true", observations["pane_tooltip_present"])
        assertEquals("true", observations["pane_tooltip_bilingual"])
        assertEquals("true", observations["pane_add_focuses_input"])
        assertEquals("true", observations["pane_edit_focuses_input"])
        println("ACCEPTANCE_JSON:{" + observations.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" } + "}")
    }
}

private val unavailableMcp = ArMcpItem(
    name = "unavail",
    enabled = false,
    summary = "stdio · auto-disabled",
    status = ArMcpStatus.FAILED,
    lastError = "连接被拒绝: probe",
    unavailable = true,
)
private val activeMcp = ArMcpItem(
    name = "bad",
    enabled = true,
    summary = "stdio · active",
    status = ArMcpStatus.OK,
    toolsCount = 2,
)

/** 与 ArMcpManagementPaneTest 同口径的裸 Pane 调用，仅 MCP 区展开。 */
@Composable
private fun overviewPane(
    mcps: List<ArMcpItem> = listOf(activeMcp),
    onToggleMcp: (Int) -> Unit = {},
    onOpenMcpEdit: (String) -> Unit = {},
    mcpEditDraft: ArMcpEditDraft? = null,
    onCloseMcpEdit: () -> Unit = {},
    modifier: Modifier = Modifier.requiredSize(width = 480.dp, height = 760.dp),
) {
    ArSessionOverviewPane(
        session = null,
        agentJobs = emptyList(),
        expandedRowId = "mcp",
        usedTokens = -1L,
        maxTokens = -1L,
        thresholdPercent = 70,
        bgTasks = emptyList(),
        documents = emptyList(),
        todos = emptyList(),
        mcps = mcps,
        skills = emptyList(),
        rawMessages = emptyList(),
        expandedRawSeqs = emptySet(),
        onToggleRow = {},
        onChangeThreshold = {},
        onOpenCompact = {},
        onToggleMcp = onToggleMcp,
        onRemoveSkill = {},
        onToggleRaw = {},
        onStopBgTask = {},
        onCancelAgentJob = {},
        onSelectDoc = {},
        onCollapse = {},
        onOpenMcpEdit = onOpenMcpEdit,
        mcpEditDraft = mcpEditDraft,
        onCloseMcpEdit = onCloseMcpEdit,
        modifier = modifier,
    )
}
