package xyz.mederi.ui.aeroui.data

import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

internal object ArInteractionFixtures {
    private const val overviewPlanId = "overview-resources-plan"

    fun assistantQuestion(conversationId: String) = ArMessageItem(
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

    fun workspacePlan(conversationId: String) = ArMessageItem(
        id = "workspace-resource-plan",
        isUser = false,
        authorName = "Mederi",
        content = "",
        interaction = ArConversationInteraction.Plan(
            PlanApprovalRequest(
                id = overviewPlanId,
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

    fun planDocument(planId: String): String {
        require(planId == overviewPlanId)
        return """
            # 统一会话概览的资源用量展示

            ## 目标

            让顶栏、系统设置与会话概览对同一资源指标使用一致的名称和单位。

            ## 实施步骤

            1. 盘点现有资源用量的数据来源。明确进程驻留内存和 JVM 堆内存的含义。
            2. 复用共享数据调整页面，在宽屏和窄屏验证内容可见且操作可达。

            ## 验收

            - 进程驻留内存和 JVM 堆应各自显示。
            - 缩小窗口后仍能打开完整的系统资源详情。
        """.trimIndent()
    }
}
