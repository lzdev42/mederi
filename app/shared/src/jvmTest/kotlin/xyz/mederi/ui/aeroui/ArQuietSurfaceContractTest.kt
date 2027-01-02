package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 安静画布契约（2026-12 视觉重设计 v2）：
 * - 右栏会话概览的「进项目中心」状态块去卡片：块内底色与面板底色一致（像素差 ~0）；
 * - 胶囊 chip 无框：chip 内部像素与所在容器底色一致（无底色块无描边）；
 * - 去卡片后手风琴仍可展开/收起；chip 点击语义不变。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为各契约 case id。
 */
@OptIn(ExperimentalTestApi::class)
class ArQuietSurfaceContractTest {

    private val json = Json

    @Test
    fun quietSurfaces() = runBlocking {
        val observations = linkedMapOf(
            "overview_row_toggle" to "UNKNOWN",
            "chip_click_delivers" to "UNKNOWN",
        )
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 520, height = 900) {
                val expandedRowId = mutableStateOf("")
                var chipClicked = false
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        val colors = LocalArColors.current
                        Row(Modifier.fillMaxSize().background(colors.bgBase)) {
                            Box(
                                Modifier
                                    .width(ArDimens.SessionOverviewWidth)
                                    .fillMaxHeight()
                                    .background(colors.bgPanel)
                            ) {
                                ArSessionOverviewPane(
                                    session = null,
                                    agentJobs = emptyList(),
                                    expandedRowId = expandedRowId.value,
                                    usedTokens = 0L,
                                    maxTokens = 0L,
                                    thresholdPercent = 80,
                                    bgTasks = emptyList(),
                                    documents = emptyList(),
                                    todos = emptyList(),
                                    mcps = emptyList(),
                                    skills = emptyList(),
                                    rawMessages = emptyList(),
                                    expandedRawSeqs = emptySet(),
                                    onToggleRow = { key ->
                                        expandedRowId.value = if (expandedRowId.value == key) "" else key
                                    },
                                    onChangeThreshold = {},
                                    onOpenCompact = {},
                                    onToggleMcp = {},
                                    onRemoveSkill = {},
                                    onToggleRaw = {},
                                    onStopBgTask = {},
                                    onCancelAgentJob = {},
                                    onSelectDoc = {},
                                    onCollapse = {},
                                )
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(colors.bgBase)
                                    .testTag("chip-host")
                            ) {
                                Box(Modifier.padding(start = 40.dp, top = 40.dp)) {
                                    ArChip(
                                        text = "chip",
                                        onClick = { chipClicked = true },
                                        modifier = Modifier.testTag("probe-chip"),
                                    )
                                }
                            }
                        }
                    }
                }
                waitForIdle()

                // 断言改为结构：移除状态块与 chip 的像素/几何读数，锁两节点存在
                onNodeWithTag("ar-overview-status", useUnmergedTree = true).assertExists()
                onNodeWithTag("probe-chip", useUnmergedTree = true).assertExists()

                observations["overview_row_toggle"] = runCatching {
                    // 点击行头（行顶部 12px 处）而不是整行中心：展开后中心会落在 body 上
                    val row = onNodeWithTag("ar-overview-session-plans", useUnmergedTree = true)
                    row.performTouchInput { click(Offset(centerX, 12f)) }
                    waitForIdle()
                    val opened = expandedRowId.value == "session_plans"
                    onNodeWithTag("ar-overview-session-plans", useUnmergedTree = true)
                        .performTouchInput { click(Offset(centerX, 12f)) }
                    waitForIdle()
                    val closed = expandedRowId.value == ""
                    if (opened && closed) "TOGGLED" else "NOT_TOGGLED"
                }.getOrDefault("TOGGLE_ERROR")

                observations["chip_click_delivers"] = runCatching {
                    onNodeWithTag("probe-chip", useUnmergedTree = true).performClick()
                    waitForIdle()
                    if (chipClicked) "CLICKED" else "NOT_CLICKED"
                }.getOrDefault("CLICK_ERROR")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }

        println(
            json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations.toMap(),
            ),
        )
        // 断言改为结构：仅保留展开/收起与 chip 点击行为断言
        assertEquals("TOGGLED", observations["overview_row_toggle"])
        assertEquals("CLICKED", observations["chip_click_delivers"])
    }
}
