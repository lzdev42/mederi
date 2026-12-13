package xyz.mederi.ui.aeroui.interaction

import xyz.mederi.core.contract.models.QuestionRequest

/** 提问提交失败后的分诊结果。 */
sealed interface ArQuestionFailureOutcome {
    /** core 已无挂起提问：卡片失效，重试无意义。 */
    data object Expired : ArQuestionFailureOutcome
    /** core 仍有挂起提问：可重试，reason 为失败原因（可能为空串）。 */
    data class Retained(val reason: String) : ArQuestionFailureOutcome
}

object ArQuestionFailureTriage {
    /**
     * @param pendingQuestion 提交失败后从 core 重新读到的挂起提问；null = 已无挂起
     * @param error 提交失败原因
     */
    fun decide(pendingQuestion: QuestionRequest?, error: Throwable?): ArQuestionFailureOutcome =
        if (pendingQuestion == null) {
            ArQuestionFailureOutcome.Expired
        } else {
            val reason = error?.message?.takeIf { it.isNotBlank() }
                ?: error?.let { it::class.simpleName }
                ?: ""
            ArQuestionFailureOutcome.Retained(reason)
        }
}
