package xyz.mederi.ui.aeroui.interaction

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.QuestionRequest

data class ArInteractionKey(val conversationId: String, val requestId: String)

sealed interface ArConversationInteraction {
    val key: ArInteractionKey

    @Immutable
    data class Question(
        val request: QuestionRequest,
        val answers: List<List<String>>? = null,
        val declined: Boolean = false,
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
}

@Immutable
data class ArInteractionUiState(
    val submitting: Set<ArInteractionKey> = emptySet(),
    val failed: Set<ArInteractionKey> = emptySet(),
    val planDocument: ArPlanDocumentView? = null,
)

@Immutable
data class ArPlanDocumentView(
    val request: PlanApprovalRequest,
    val markdown: String? = null,
    val failed: Boolean = false,
    val subtaskIndex: Int? = null,
    val isAcceptanceReport: Boolean = false,
    val displayTitle: String = request.title,
) {
    val key get() = ArInteractionKey(request.conversationId, request.id)
}
