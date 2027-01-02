package xyz.mederi.ui.aeroui.interaction

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanVoidRequest
import xyz.mederi.core.contract.models.QuestionRequest

data class ArInteractionKey(val conversationId: String, val requestId: String)

/** 作废请求卡的最终展示态：在投影处按快照一次算定，UI 只读。 */
enum class ArPlanVoidOutcome { PENDING, VOIDED, RETAINED, EXPIRED }

sealed interface ArConversationInteraction {
    val key: ArInteractionKey

    @Immutable
    data class Question(
        val request: QuestionRequest,
        val answers: List<List<String>>? = null,
        val declined: Boolean = false,
        val declineReason: String? = null,
    ) : ArConversationInteraction {
        override val key get() = ArInteractionKey(request.conversationId, request.id)
    }

    @Immutable
    data class Plan(val request: PlanApprovalRequest) : ArConversationInteraction {
        override val key get() = ArInteractionKey(request.conversationId, request.id)
    }

    @Immutable
    data class Execution(
        val request: ExecutionApprovalRequest,
        val decision: Boolean? = null,
    ) : ArConversationInteraction {
        override val key get() = ArInteractionKey(request.conversationId, request.id)
    }

    /** 计划作废请求（与 [Plan] 语义相反：这里是「进存档」，不是「开始执行」）。 */
    @Immutable
    data class PlanVoid(
        val request: PlanVoidRequest,
        val outcome: ArPlanVoidOutcome,
    ) : ArConversationInteraction {
        override val key get() = ArInteractionKey(request.conversationId, request.planId)
    }
}

@Immutable
data class ArInteractionUiState(
    val submitting: Set<ArInteractionKey> = emptySet(),
    val failed: Set<ArInteractionKey> = emptySet(),
    /** 已失效（core 无挂起提问）：卡片不可再提交，不再渲染操作按钮。 */
    val expired: Set<ArInteractionKey> = emptySet(),
    /** 失败原因（core 原文），仅 failed 集合内的 key 有意义。 */
    val failureReasons: Map<ArInteractionKey, String> = emptyMap(),
)
