package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.util.Locale

/**
 * 已答的 ask_user 在真实对话流里可见：投影 → 时间线 → 消息流，
 * 已回答卡复用待答卡结构并在过程块外默认展开，显示选中项，点头部可收起。
 */
@OptIn(ExperimentalTestApi::class)
class ArAnsweredCardStreamUiTest {

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val QUESTIONS_JSON =
            """[{"id":"q1","prompt":"用哪种方式修？","options":["方案 A","方案 B"],"multiSelect":false}]"""
        const val RESULT_JSON = """{"answers":[{"questionId":"q1","answers":["方案 B"]}]}"""
    }

    @Test
    fun answeredQuestionCardVisibleInConversationStream() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val message = ChatMessage(
                id = "m-ask",
                conversationId = "conv-1",
                role = ChatRole.Assistant,
                blocks = listOf(
                    ChatBlock.ToolCall(
                        "b1",
                        "ask_user",
                        ToolCallState.Completed(mapOf("questions" to QUESTIONS_JSON), RESULT_JSON),
                    ),
                ),
                createdAt = NOW,
                completedAt = NOW,
                parentMessageId = null,
                model = null,
                agent = null,
            )
            val timeline = projectArConversationTimeline(
                projectArMessages(
                    ConversationSnapshot(
                        conversation = Conversation(
                            id = "conv-1",
                            projectId = "p1",
                            title = "任务",
                            status = ConversationStatus.Idle,
                            createdAt = NOW - 86_400_000L,
                            updatedAt = NOW,
                        ),
                        messages = listOf(message),
                        tokenUsage = TokenUsage(),
                        cost = CostSummary(),
                    )
                )
            )

            runDesktopComposeUiTest(width = 640, height = 480) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.fillMaxSize().testTag("ar-answered-stream")) {
                            ArMessageStreamList(
                                timeline = timeline,
                                listState = rememberLazyListState(),
                                modifier = Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                            )
                        }
                    }
                }
                waitForIdle()

                // 断言改为结构：过程块标题与已答卡头部均无专属文案 matcher，改锁消息流内可点击头部与已答卡 tag
                onAllNodesWithTag("ar-message-stream", useUnmergedTree = true).assertCountEquals(1)
                onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-message-stream")),
                    useUnmergedTree = true,
                ).assertCountEquals(2) // 过程块头 + 已答卡头
                onAllNodesWithTag("ar-question-header", useUnmergedTree = true).assertCountEquals(1)
                assertEquals(
                    1,
                    onAllNodesWithTag("ar-question-body", useUnmergedTree = true).fetchSemanticsNodes().size,
                    "已答卡默认展开",
                )
                // 断言改为结构：选中/未选中选项各一行，由选项 tag 计数与 Selected 语义覆盖
                onAllNodesWithTag("ar-question-option-0", useUnmergedTree = true).assertCountEquals(1)
                onAllNodesWithTag("ar-question-option-1", useUnmergedTree = true).assertCountEquals(1)
                fun optionSelected(index: Int): Boolean =
                    onAllNodesWithTag("ar-question-option-$index", useUnmergedTree = true)
                        .fetchSemanticsNodes().firstOrNull()
                        ?.config?.getOrNull(SemanticsProperties.Selected) == true
                assertEquals(true, optionSelected(1), "方案 B 是选中态")
                assertEquals(false, optionSelected(0), "方案 A 是未选中态")

                onNodeWithTag("ar-question-header").performClick()
                waitForIdle()
                assertEquals(
                    0,
                    onAllNodesWithTag("ar-question-body", useUnmergedTree = true).fetchSemanticsNodes().size,
                    "点头部后收起",
                )
                // 断言改为结构：移除展开/收起两帧截图，保留头部点击后的节点消失断言
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
