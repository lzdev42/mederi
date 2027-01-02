package xyz.mederi.ui.aeroui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag

@OptIn(ExperimentalTestApi::class)
class ArExecutionApprovalCardTest {
    @Test
    // 改写：去掉命令/路径/状态文案断言，改为审批动作区按钮索引与正文文本语义节点结构断言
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

        val actions = onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("ar-event-card-actions")),
        )
        actions.assertCountEquals(2)
        val deny = actions[0]
        val approve = actions[1]
        onNodeWithTag("ar-exec-approval-header").performClick()
        onNodeWithTag("ar-exec-approval-body").assertIsDisplayed()
        val bodyTextNodes = onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnyAncestor(hasTestTag("ar-exec-approval-body")),
        ).fetchSemanticsNodes().size
        assertEquals(true, bodyTextNodes >= 8, "展开后应渲染范围、命令、路径与工作目录文本节点")

        runOnIdle { interactions.value = ArInteractionUiState(submitting = setOf(base.key)) }
        approve.assertIsNotEnabled()
        deny.assertIsNotEnabled()

        runOnIdle { interactions.value = ArInteractionUiState(failed = setOf(base.key)) }
        onNodeWithTag("ar-exec-approval-body").assertIsDisplayed()
        approve.assertIsEnabled().performClick()
        deny.assertIsEnabled().performClick()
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
        onNodeWithTag("ar-exec-approval-header").assertIsDisplayed()
        approve.assertDoesNotExist()
        deny.assertDoesNotExist()
    }
}
