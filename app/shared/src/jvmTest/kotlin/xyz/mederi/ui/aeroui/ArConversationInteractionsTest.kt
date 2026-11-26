package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArPlanApprovalCard
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.data.ArInteractionFixtures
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
        val question = ArInteractionFixtures.assistantQuestion("chat").interaction as ArConversationInteraction.Question
        val plan = ArInteractionFixtures.workspacePlan("chat").interaction as ArConversationInteraction.Plan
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
    fun fakeRepliesUpdateOnlyTheRequestedCard() = runBlocking {
        val repository = ArFakeRepository()
        val assistant = ArDemoFixtures.sampleAssistantSessions.first().id
        val workspaceSession = ArDemoFixtures.sampleSessions.first().id
        val question = repository.observeMessages(assistant).first().single().interaction as ArConversationInteraction.Question
        val plan = repository.observeMessages(workspaceSession).first().last().interaction as ArConversationInteraction.Plan

        assertTrue(repository.resolveQuestion(workspaceSession, question.request.id, emptyList()).isFailure)
        assertTrue(repository.resolveQuestion(assistant, question.request.id, listOf(listOf("顶栏"))).isFailure)
        val answers = listOf(listOf("顶栏"), listOf("物理内存", "JVM 堆内存"), listOf("窄屏可操作"))
        repository.resolveQuestion(assistant, question.request.id, answers).getOrThrow()
        val resolved = repository.observeMessages(assistant).first().single().interaction as ArConversationInteraction.Question
        assertEquals(answers, resolved.answers)
        assertFalse(resolved.declined)
        assertTrue(repository.resolveQuestion(assistant, question.request.id, emptyList()).isFailure)

        assertTrue(repository.getPlanDocument(workspaceSession, plan.request.id).getOrThrow().startsWith("# "))
        assertTrue(repository.getPlanDocument(assistant, plan.request.id).isFailure)
        assertEquals(plan, repository.observeMessages(workspaceSession).first().last().interaction)
        repository.resolvePlanApproval(workspaceSession, plan.request.id, false).getOrThrow()
        val rejected = repository.observeMessages(workspaceSession).first().last().interaction as ArConversationInteraction.Plan
        assertEquals("REJECTED", rejected.request.status)
        assertTrue(repository.resolvePlanApproval(workspaceSession, plan.request.id, true).isFailure)

        val declineRepository = ArFakeRepository()
        declineRepository.resolveQuestion(assistant, question.request.id, emptyList()).getOrThrow()
        val declined = declineRepository.observeMessages(assistant).first().single().interaction as ArConversationInteraction.Question
        assertNull(declined.answers)
        assertTrue(declined.declined)
    }

    @Test
    fun questionPagesSubmitOneOrderedAnswerListFromTheMessageStream() = runComposeUiTest {
        val assistant = ArDemoFixtures.sampleAssistantSessions.first().id
        val messages = runBlocking { ArFakeRepository().observeMessages(assistant).first() }
        val actions = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(projectArConversationTimeline(messages), rememberLazyListState(),
                    interactions = ArInteractionUiState(), onInteraction = { actions.add(it) })
            }
        }
        val next = hasText("下一步") or hasText("Next")
        onNode(next).assertIsNotEnabled()
        onNodeWithText("顶栏").performClick()
        onNode(next).performClick()
        onNodeWithText("物理内存").performClick()
        onNodeWithText("JVM 堆内存").performClick()
        onNode(next).performClick()
        onNode(hasSetTextAction()).performTextInput("保留导航")
        onNode(hasText("提交全部答案") or hasText("Submit answers")).performClick()
        runOnIdle {
            val response = actions.single() as ArWorkspaceIntent.AnswerQuestion
            assertEquals(assistant, response.key.conversationId)
            assertEquals(listOf(listOf("顶栏"), listOf("物理内存", "JVM 堆内存"), listOf("保留导航")), response.answers)
        }
    }

    @Test
    fun viewingPlanAndDecidingDispatchDifferentActions() = runComposeUiTest {
        val session = ArDemoFixtures.sampleSessions.first().id
        val plan = runBlocking { ArFakeRepository().observeMessages(session).first().last() }
        val actions = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(projectArConversationTimeline(listOf(plan)), rememberLazyListState(),
                    interactions = ArInteractionUiState(), onInteraction = { actions.add(it) })
            }
        }
        onNode(hasText("阅读 plan.md 全文") or hasText("Read plan.md")).performClick()
        runOnIdle { assertTrue(actions.single() is ArWorkspaceIntent.OpenPlanDocument) }
        onNode(hasText("批准并执行") or hasText("Approve & run")).performClick()
        runOnIdle { assertTrue((actions.last() as ArWorkspaceIntent.DecidePlan).approved) }
    }
}
