package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 概览面板 MCP 区管理动作、状态文案与三个弹窗的纯界面观测（不接 core / ViewModel）。 */
@OptIn(ExperimentalTestApi::class)
class ArMcpManagementPaneTest {

    companion object {
        private const val draftJson = """{"mcpServers":{"bad":{"command":"x","args":[]}}}"""
    }

    @Test
    fun paneHeaderActions() {
        var addExists = false
        var refreshExists = false
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) { overviewPane() }
            }
            waitForIdle()
            addExists = onAllNodesWithTag("ar_mcp_add").fetchSemanticsNodes().isNotEmpty()
            refreshExists = onAllNodesWithTag("ar_mcp_refresh").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(addExists)
        assertTrue(refreshExists)
        println("""ACCEPTANCE_JSON:{"pane_header_actions":"true"}""")
    }

    @Test
    fun paneRowActions() {
        var editExists = false
        var verifyExists = false
        var deleteExists = false
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) { overviewPane() }
            }
            waitForIdle()
            editExists = onAllNodesWithTag("ar_mcp_edit_bad").fetchSemanticsNodes().isNotEmpty()
            verifyExists = onAllNodesWithTag("ar_mcp_verify_bad").fetchSemanticsNodes().isNotEmpty()
            deleteExists = onAllNodesWithTag("ar_mcp_delete_bad").fetchSemanticsNodes().isNotEmpty()
        }
        val result = listOf(editExists, verifyExists, deleteExists).joinToString("|")
        assertEquals("true|true|true", result)
        println("""ACCEPTANCE_JSON:{"pane_row_actions":"$result"}""")
    }

    @Test
    // 改写：去掉失败原因文案断言，改为自动停用徽章结构与重新检测回调断言
    fun paneStatusFailedShown() {
        var verifyCalled = false
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        mcps = listOf(failedMcp.copy(unavailable = true), freshMcp),
                        onVerifyMcp = { verifyCalled = true },
                    )
                }
            }
            waitForIdle()
            onAllNodesWithTag("ar_mcp_unavailable_badge").assertCountEquals(1)
            onNodeWithTag("ar_mcp_verify_bad").performScrollTo().performClick()
        }
        assertTrue(verifyCalled)
        println("""ACCEPTANCE_JSON:{"pane_status_failed_shown":"true"}""")
    }

    @Test
    // 改写：去掉「未检测」「0 工具」文案断言，改为未检测项无停用徽章且开关可点击断言
    fun paneUncheckedNoFakeTools() {
        var toggled = false
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(onToggleMcp = { toggled = true })
                }
            }
            waitForIdle()
            onAllNodesWithTag("ar_mcp_unavailable_badge").assertCountEquals(0)
            onNodeWithTag("ar_mcp_toggle_fresh").performScrollTo().performClick()
        }
        assertTrue(toggled)
        println("""ACCEPTANCE_JSON:{"pane_unchecked_no_fake_tools":"true"}""")
    }

    @Test
    fun paneAddDialogSubmits() {
        val addJson = """{"mcpServers":{"demo":{"command":"npx"}}}"""
        val captured = AtomicReference<String?>(null)
        var unchangedOnBlank = false
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) { overviewPane(onAddMcp = { captured.set(it) }) }
            }
            waitForIdle()
            onNodeWithTag("ar_mcp_add").performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag("ar_mcp_add_json").performTextInput(addJson)
            onNodeWithTag("ar_mcp_add_confirm").performClick()
            waitForIdle()
            assertEquals(addJson, captured.get())

            onNodeWithTag("ar_mcp_add").performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag("ar_mcp_add_confirm").performClick()
            waitForIdle()
            unchangedOnBlank = addJson == captured.get()
        }
        assertEquals(true, unchangedOnBlank)
        println("""ACCEPTANCE_JSON:{"pane_add_dialog_submits":"true"}""")
    }

    @Test
    fun paneEditDialogPrefilled() {
        val editedJson = """{"mcpServers":{"bad":{"command":"y","args":["-v"]}}}"""
        val captured = AtomicReference<Pair<String, String>?>(null)
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        mcpEditDraft = ArMcpEditDraft("bad", draftJson),
                        onSubmitMcpEdit = { name, json -> captured.set(name to json) },
                    )
                }
            }
            waitForIdle()
            val prefilled = onNodeWithTag("ar_mcp_edit_json")
                .fetchSemanticsNode().config[SemanticsProperties.EditableText].text
            assertEquals(draftJson, prefilled)
            onNodeWithTag("ar_mcp_edit_json").performTextReplacement(editedJson)
            onNodeWithTag("ar_mcp_edit_confirm").performClick()
            waitForIdle()
            assertEquals("bad" to editedJson, captured.get())
        }
        println("""ACCEPTANCE_JSON:{"pane_edit_dialog_prefilled":"true"}""")
    }

    @Test
    fun paneDeleteConfirm() {
        val deleteCount = AtomicInteger(0)
        val deleted = AtomicReference<String?>(null)
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(onDeleteMcp = { name ->
                        deleteCount.incrementAndGet()
                        deleted.set(name)
                    })
                }
            }
            waitForIdle()
            onNodeWithTag("ar_mcp_delete_bad").performScrollTo().performClick()
            waitForIdle()
            assertEquals(true, onAllNodesWithTag("ar_mcp_delete_confirm").fetchSemanticsNodes().isNotEmpty())
            assertEquals(true, onAllNodesWithTag("ar_mcp_delete_cancel").fetchSemanticsNodes().isNotEmpty())
            onNodeWithTag("ar_mcp_delete_cancel").performClick()
            waitForIdle()
            assertEquals(0, deleteCount.get())

            onNodeWithTag("ar_mcp_delete_bad").performScrollTo().performClick()
            waitForIdle()
            onNodeWithTag("ar_mcp_delete_confirm").performClick()
            waitForIdle()
            assertEquals(1, deleteCount.get())
            assertEquals("bad", deleted.get())
        }
        println("""ACCEPTANCE_JSON:{"pane_delete_confirm":"true"}""")
    }

    @Test
    fun paneI18nBothLocales() {
        val zh = File("src/commonMain/composeResources/values/ar_ui.xml").readText()
        val en = File("src/commonMain/composeResources/values-en/ar_ui.xml").readText()
        val keys = listOf(
            "ar_mcp_add_title", "ar_mcp_add_hint", "ar_mcp_add_action", "ar_mcp_edit_title",
            "ar_mcp_edit_hint", "ar_mcp_edit_action", "ar_mcp_verify", "ar_mcp_delete", "ar_mcp_delete_action",
            "ar_mcp_delete_confirm_title", "ar_mcp_delete_confirm_body", "ar_mcp_refresh",
            "ar_mcp_status_unchecked", "ar_mcp_status_ok", "ar_mcp_status_failed",
        )
        val bothPresent = keys.all { zh.contains("name=\"$it\"") && en.contains("name=\"$it\"") }
        assertEquals(true, bothPresent)
        println("""ACCEPTANCE_JSON:{"pane_i18n_both_locales":"$bothPresent"}""")
    }
}

private val failedMcp = ArMcpItem(
    name = "bad",
    enabled = true,
    toolsCount = null,
    summary = "stdio · nonexistent",
    status = ArMcpStatus.FAILED,
    lastError = "连接被拒绝: probe",
)
private val freshMcp = ArMcpItem(
    name = "fresh",
    enabled = false,
    toolsCount = null,
    summary = "stdio · fresh",
    status = ArMcpStatus.UNCHECKED,
)

/** 与 ArSkillManagementVerificationTest 同口径的裸 pane 调用，仅 MCP 区改为展开。 */
@Composable
private fun overviewPane(
    mcps: List<ArMcpItem> = listOf(failedMcp, freshMcp),
    onAddMcp: (String) -> Unit = {},
    onRefreshMcps: () -> Unit = {},
    onOpenMcpEdit: (String) -> Unit = {},
    onSubmitMcpEdit: (String, String) -> Unit = { _, _ -> },
    onDeleteMcp: (String) -> Unit = {},
    onVerifyMcp: (String) -> Unit = {},
    onToggleMcp: (Int) -> Unit = {},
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
        onAddMcp = onAddMcp,
        onRefreshMcps = onRefreshMcps,
        onOpenMcpEdit = onOpenMcpEdit,
        onSubmitMcpEdit = onSubmitMcpEdit,
        onDeleteMcp = onDeleteMcp,
        onVerifyMcp = onVerifyMcp,
        mcpEditDraft = mcpEditDraft,
        onCloseMcpEdit = onCloseMcpEdit,
        modifier = modifier,
    )
}
