package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.core.contract.models.QuestionRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArPlanApprovalCard
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArConversationInteractionsTest {
    @Test
    fun interactionCardsUseTheConversationColumnWidth() = runComposeUiTest {
        val question = assistantQuestion("chat").interaction as ArConversationInteraction.Question
        val plan = workspacePlan("chat").interaction as ArConversationInteraction.Plan
        val width = mutableStateOf(720.dp)
        val declined = mutableStateOf(false)
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column(Modifier.width(width.value)) {
                    ArQuestionCard(
                        request = question.request,
                        answers = null,
                        declined = declined.value,
                        submitting = false,
                        failed = false,
                        onSubmit = {},
                        onDecline = {},
                        modifier = Modifier.testTag("question"),
                    )
                    ArPlanApprovalCard(
                        request = plan.request,
                        submitting = false,
                        failed = false,
                        onView = {},
                        onDecision = {},
                        modifier = Modifier.testTag("plan"),
                    )
                }
            }
        }

        onNodeWithTag("question").assertWidthIsEqualTo(720.dp)
        onNodeWithTag("plan").assertWidthIsEqualTo(720.dp)
        runOnIdle { declined.value = true }
        onNodeWithTag("question").assertWidthIsEqualTo(720.dp)

        runOnIdle { width.value = 340.dp }
        onNodeWithTag("question").assertWidthIsEqualTo(340.dp)
        onNodeWithTag("plan").assertWidthIsEqualTo(340.dp)
    }

    @Test
    // 改写：去掉选项与按钮文案定位，改为选项 testTag 与卡片动作区结构定位，保留答案顺序行为断言
    fun questionPagesSubmitOneOrderedAnswerListFromTheMessageStream() = runComposeUiTest {
        val assistant = "conversation-question"
        val messages = listOf(assistantQuestion(assistant))
        val actions = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(projectArConversationTimeline(messages), rememberLazyListState(),
                    interactions = ArInteractionUiState(), onInteraction = { actions.add(it) })
            }
        }
        primaryQuestionAction().assertIsNotEnabled()
        onNodeWithTag("ar-question-option-0").performClick()
        primaryQuestionAction().performClick()
        onNodeWithTag("ar-question-option-0").performClick()
        onNodeWithTag("ar-question-option-1").performClick()
        primaryQuestionAction().performClick()
        onNode(hasSetTextAction()).performTextInput("保留导航")
        primaryQuestionAction().performClick()
        runOnIdle {
            val response = actions.single() as ArWorkspaceIntent.AnswerQuestion
            assertEquals(assistant, response.key.conversationId)
            assertEquals(listOf(listOf("顶栏"), listOf("物理内存", "JVM 堆内存"), listOf("保留导航")), response.answers)
        }
    }

    @Test
    // 改写：去掉查看/批准按钮文案定位，改为卡片动作区内的按钮序号结构定位与意图断言
    fun viewingPlanAndDecidingDispatchDifferentActions() = runComposeUiTest {
        val session = "conversation-plan"
        val plan = workspacePlan(session)
        val actions = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(projectArConversationTimeline(listOf(plan)), rememberLazyListState(),
                    interactions = ArInteractionUiState(), onInteraction = { actions.add(it) })
            }
        }
        planCardActions().assertCountEquals(3)[0].performClick()
        runOnIdle { assertTrue(actions.single() is ArWorkspaceIntent.OpenPlanDocument) }
        planCardActions().assertCountEquals(3)[2].performClick()
        runOnIdle { assertTrue((actions.last() as ArWorkspaceIntent.DecidePlan).approved) }
    }

    private fun ComposeUiTest.primaryQuestionAction(): SemanticsNodeInteraction {
        val candidates = onAllNodes(
            hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
        )
        return candidates[candidates.fetchSemanticsNodes().lastIndex]
    }

    private fun ComposeUiTest.planCardActions() = onAllNodes(
        hasClickAction() and hasAnyAncestor(hasTestTag("ar-event-card-actions")),
    )

    /** 交互卡输入按契约模型直接构造，测的是流/卡片响应，而非演示数据内容。 */
    private fun assistantQuestion(conversationId: String) = ArMessageItem(
        id = "assistant-overview-question",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Question(
            QuestionRequest(
                id = "overview-question",
                conversationId = conversationId,
                questions = listOf(
                    QuestionRequest.Question("placement", "资源用量入口放在哪里？", listOf("顶栏", "系统设置", "会话概览")),
                    QuestionRequest.Question("metrics", "系统页需要显示哪些资源指标？", listOf("物理内存", "JVM 堆内存"), multiSelect = true),
                    QuestionRequest.Question("constraints", "还有哪些需要保留的交互约束？"),
                ),
            ),
        ),
    )

    private fun workspacePlan(conversationId: String) = ArMessageItem(
        id = "workspace-resource-plan",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Plan(
            PlanApprovalRequest(
                id = "overview-resources-plan",
                conversationId = conversationId,
                planPath = "plans/overview-resource-display.md",
                title = "统一会话概览的资源用量展示",
                summary = "复用现有资源数据，在概览、顶栏与系统设置中统一物理内存和 JVM 堆的展示口径。",
                subtaskCount = 2,
                subtasks = listOf(
                    PlanSubtaskItem(0, "核对当前资源用量的数据来源"),
                    PlanSubtaskItem(1, "调整展示并验证窄屏布局"),
                ),
            ),
        ),
    )
}
