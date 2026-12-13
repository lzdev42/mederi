package xyz.mederi.ui.aeroui.interaction

import androidx.compose.runtime.Immutable
import xyz.mederi.ui.aeroui.components.ArConversationFeedback

@Immutable
data class ArConversationRun(
    val isRunning: Boolean = false,
    /** 主模型请求在途、首个输出块尚未到达：扫光「工作中」的唯一信号（ConversationState.awaitingModelResponse）。 */
    val isAwaitingResponse: Boolean = false,
    /** 消息已提交、turn 尚未开始（发送在途）；与 isRunning 共同驱动会话流尾「工作中」指示（ST4） */
    val isSending: Boolean = false,
    /** 上下文压缩进行中：扫光「正在压缩上下文」，概览压缩按钮禁用（ConversationState.compactionRunning）。 */
    val isCompacting: Boolean = false,
    /** 环境态过程提示原始串（"attempt/max|serverMsg|retryAt"）；仅 isRunning 时由投影带上，重试横幅数据源（ST4） */
    val statusHint: String? = null,
    val feedback: ArConversationFeedback? = null,
)
