package xyz.mederi.ui.aeroui.data

import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

internal object ArExecutionApprovalFixtures {
    fun message(conversationId: String) = ArMessageItem(
        id = "$conversationId-execution-approval",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Execution(
            ExecutionApprovalRequest(
                id = "demo-network-approval",
                conversationId = conversationId,
                executionSessionId = conversationId,
                toolName = "bash",
                command = "curl -I https://example.com",
                cwd = "/workspace/mederi",
                access = "network",
                reason = "检查文档示例站点能否访问。",
            ),
        ),
    )
}
