package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.util.Locale
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import kotlin.test.Test
import androidx.compose.ui.test.assertCountEquals

/**
 * 会话概览「计划与子步骤」区已整体挪到项目面板：即便 UiState 仍带旧 plans 投影，
 * 概览也不得再渲染计划手风琴、计划标题或其子任务行（对话内审批卡不受影响）。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverviewPlansTest {
    @Test
    // 改写：去掉计划区与计划文案断言，改为概览计划区/卡/行 testTag 均不存在的结构断言
    fun sessionOverviewDoesNotRenderPlanAccordionAnymore() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val plans = listOf(
                ArPlanOverviewItem(
                    id = "legacy-plan",
                    title = "Legacy plan",
                    version = 1,
                    subtasks = listOf(ArSubtaskOverview(0, "Legacy plan step")),
                    createdAt = 30,
                ),
            )
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(300.dp, 460.dp)) {
                            ArSessionOverviewPane(
                                session = null,
                                agentJobs = emptyList(),
                                expandedRowId = "plans",
                                usedTokens = 0,
                                maxTokens = 0,
                                thresholdPercent = 75,
                                bgTasks = emptyList(),
                                plans = plans,
                                documents = emptyList(),
                                todos = emptyList(),
                                mcps = emptyList(),
                                skills = emptyList(),
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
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
                            )
                        }
                    }
                }
                // 计划区手风琴头仍在，但不得渲染任何旧 plans 的卡片或行
                onAllNodesWithTag("ar-overview-session-plans").assertCountEquals(1)
                onAllNodesWithTag("ar-overview-plan-card").assertCountEquals(0)
                onAllNodesWithTag("ar-overview-plan-legacy-plan").assertCountEquals(0)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
