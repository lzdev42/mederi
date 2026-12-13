package xyz.mederi.ui.aeroui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ArExecutionApprovalCardTest {
    @Test
    fun messageCardShowsExactScopeAndDispatchesOnlyTheRequestedDecision() = runComposeUiTest {
        // 审批请求按契约模型直接构造：测的是卡片渲染/派发，而非演示数据内容。
        val message = ArMessageItem(
            id = "conversation-execution-approval",
            isUser = false,
            authorName = "Mederi",
            content = "",
            interaction = ArConversationInteraction.Execution(
                ExecutionApprovalRequest(
                    id = "demo-network-approval",
                    conversationId = "conversation",
                    executionSessionId = "conversation",
                    toolName = "bash",
                    command = "curl -I https://example.com",
                    cwd = "/workspace/mederi",
                    access = "network",
                    reason = "检查文档示例站点能否访问。",
                ),
            ),
        )
        val base = message.interaction as ArConversationInteraction.Execution
        val withPaths = base.copy(request = base.request.copy(paths = listOf("/tmp/First File", "/tmp/Second File")))
        val approval = mutableStateOf(withPaths)
        val interactions = mutableStateOf(ArInteractionUiState())
        val emitted = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(message.copy(interaction = approval.value))),
                    listState = rememberLazyListState(),
                    interactions = interactions.value,
                    onInteraction = { emitted.add(it) },
                )
            }
        }

        val approve = hasText("批准这一次") or hasText("Approve once")
        val deny = hasText("拒绝") or hasText("Deny")
        onNodeWithText(checkNotNull(base.request.command)).assertIsDisplayed()
        onNodeWithText(checkNotNull(base.request.cwd), substring = true).assertIsDisplayed()
        onNodeWithText(checkNotNull(base.request.reason), substring = true).assertIsDisplayed()
        onNodeWithText(base.request.toolName, substring = true).assertIsDisplayed()
        onNodeWithText("/tmp/First File").assertIsDisplayed()
        onNodeWithText("/tmp/Second File").assertIsDisplayed()
        onNode(hasText("命令需要网络访问", substring = true) or hasText("needs network access", substring = true))
            .assertIsDisplayed()

        runOnIdle { interactions.value = ArInteractionUiState(submitting = setOf(base.key)) }
        onNode(approve).assertIsNotEnabled()
        onNode(deny).assertIsNotEnabled()

        runOnIdle { interactions.value = ArInteractionUiState(failed = setOf(base.key)) }
        onNode(hasText("执行审批未提交，请重试。") or hasText("Could not submit the execution approval. Try again."))
            .assertIsDisplayed()
        onNode(approve).assertIsEnabled().performClick()
        onNode(deny).assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(
                listOf<ArWorkspaceIntent>(
                    ArWorkspaceIntent.DecideExecution(base.key, true),
                    ArWorkspaceIntent.DecideExecution(base.key, false),
                ),
                emitted,
            )
            approval.value = approval.value.copy(decision = false)
        }
        onNode(hasText("已拒绝") or hasText("Rejected")).assertIsDisplayed()
        onNode(approve).assertDoesNotExist()
        onNode(deny).assertDoesNotExist()
    }
}
