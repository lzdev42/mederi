package xyz.mederi.ui.aeroui.workspace

import androidx.compose.runtime.Composable
import xyz.mederi.ui.aeroui.components.ArConversationFeedbackBar
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent

@Composable
internal fun ArConversationRunFeedback(
    sessionId: String?,
    run: ArConversationRun,
    onInteraction: (ArWorkspaceIntent) -> Unit,
) {
    val feedback = run.feedback ?: return
    val key = ArInteractionKey(sessionId ?: return, feedback.id)
    ArConversationFeedbackBar(
        feedback = feedback,
        onDetails = { onInteraction(ArWorkspaceIntent.ShowConversationDiagnostic(key)) },
        onDismiss = { onInteraction(ArWorkspaceIntent.DismissConversationFeedback(key)) },
        onContinue = { onInteraction(ArWorkspaceIntent.ContinueConversation(key)) },
    )
}
