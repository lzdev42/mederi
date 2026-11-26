package xyz.mederi.ui.aeroui.interaction

import androidx.compose.runtime.Immutable
import xyz.mederi.ui.aeroui.components.ArConversationFeedback

@Immutable
data class ArConversationRun(
    val isRunning: Boolean = false,
    val feedback: ArConversationFeedback? = null,
)
