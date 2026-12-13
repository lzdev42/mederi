package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import xyz.mederi.ui.aeroui.components.ArConversationFeedbackBar
import xyz.mederi.ui.aeroui.components.ArRetryStatusBanner
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens

/**
 * 输入框上方状态区（ST4）：
 * - 重试横幅（core statusHint 驱动，turn 在途且限流/供应商重试时展示）；
 * - 错误/断流反馈条（core 快照 errorMessage 或本地发送失败条）。
 * 两者可并存（重试中 + 此前未关的断流条）；均为空时不占位。
 */
@Composable
internal fun ArConversationRunFeedback(
    sessionId: String?,
    run: ArConversationRun,
    onInteraction: (ArWorkspaceIntent) -> Unit,
) {
    val showRetry = run.isRunning && !run.statusHint.isNullOrBlank()
    val feedback = run.feedback
    if (!showRetry && feedback == null) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
    ) {
        if (showRetry) {
            ArRetryStatusBanner(statusHint = run.statusHint!!)
        }
        if (feedback != null && sessionId != null) {
            val key = ArInteractionKey(sessionId, feedback.id)
            ArConversationFeedbackBar(
                feedback = feedback,
                onDetails = { onInteraction(ArWorkspaceIntent.ShowConversationDiagnostic(key)) },
                onDismiss = { onInteraction(ArWorkspaceIntent.DismissConversationFeedback(key)) },
                onContinue = { onInteraction(ArWorkspaceIntent.ContinueConversation(key)) },
            )
        }
    }
}
