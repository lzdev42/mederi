package xyz.mederi.ui.aeroui.interaction

import androidx.compose.runtime.Immutable

@Immutable
data class ArRollbackDraft(
    val targetMessageId: String,
    val text: String,
    val submitting: Boolean = false,
    val failed: Boolean = false,
    val inputMessageId: String? = null,
)
