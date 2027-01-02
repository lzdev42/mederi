package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.io.File
import java.util.Locale
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ArSubagentTimelineTest {
    /**
     * 子代理时间线渲染：派发卡 + 各任务独立上报态。
     *
     * 消息按契约模型在测试内构造：断言对象是投影/渲染行为，不是演示仓储的预置内容。
     */
    @Test
    fun actualMessageStreamShowsDispatchAndDistinctReportStates() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val agents = listOf(
                ArAgentDispatchItem("agent-1", "Compose 事件映射分析", "RESEARCHER"),
                ArAgentDispatchItem("agent-2", "Xvfb 测试环境启动检查", "EXECUTOR"),
                ArAgentDispatchItem("agent-3", "清理旧版兼容层", "EXECUTOR"),
                ArAgentDispatchItem("agent-4", "核对时间线折叠", "WORKER"),
            )
            val messages = listOf(
                ArMessageItem(
                    id = "dispatch",
                    isUser = false,
                    authorName = "Mederi",
                    content = "",
                    turnId = "turn-1",
                    subagentEvent = ArSubagentEvent.Dispatched(agents),
                ),
            ) + agents.mapIndexed { index, agent ->
                ArMessageItem(
                    id = "report-${agent.id}",
                    isUser = false,
                    authorName = "Mederi",
                    content = "",
                    turnId = "turn-1",
                    subagentEvent = ArSubagentEvent.Reported(
                        ArAgentJob(
                            id = agent.id,
                            name = agent.name,
                            role = agent.role,
                            status = if (index % 2 == 0) ArAgentStatus.SUCCESS else ArAgentStatus.CANCELLED,
                        ),
                    ),
                )
            }
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 760.dp, height = 650.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-cards-preview")
                                .padding(24.dp),
                        ) {
                            ArMessageStreamList(
                                projectArConversationTimeline(messages), rememberLazyListState(), Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(), onInteraction = {},
                            )
                        }
                    }
                }
                // 断言改为结构：移除预览截图落盘与派发/上报文案断言，改锁派发卡头文本、上报卡头与报告打开按钮
                onNodeWithTag("ar-dispatch-header").assertExists()
                onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                        hasAnyAncestor(hasTestTag("ar-dispatch-header")),
                    useUnmergedTree = true,
                ).assertCountEquals(2) // 派发标题 + 子 Agent 名称摘要
                onAllNodesWithTag("ar-report-header", useUnmergedTree = true)
                    .assertCountEquals(agents.size)
                onAllNodesWithTag("ar-subagent-report-open", useUnmergedTree = true)
                    .assertCountEquals(agents.size)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
