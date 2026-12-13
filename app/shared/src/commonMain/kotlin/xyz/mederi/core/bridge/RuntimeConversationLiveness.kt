package xyz.mederi.core.bridge

import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus

/**
 * 项目列表整表重读（DB / 远端真值）后的运行时活跃叠加。
 *
 * 两个桥（[MederiAiCore] 桌面进程内 / [ServerAiCore] 遥控端）的 `refreshProjects()` 都会在
 * SESSION_UPDATED / MESSAGE_COMPLETED / MESSAGE_ERROR 时整表重读会话数据。主 turn 阶段交付
 * （例如「已派发子代理、等待结果」）正常结束后 turn 即结束、DB 会话状态为 Idle，但子代理可能
 * 仍在后台跑——若不叠加子代理存续态，`startSessionStatusSync` 内存 patch 的 Working 会被重读
 * 冲回 Idle，侧栏 / 活跃会话列表在子代理运行期间误报闲置。
 *
 * 规则：等待用户交互优先（WaitingUser）；子代理运行中且真值为 Idle → Working；
 * Error 及其余状态以真值为准（错误态不被子代理掩盖）。
 */
internal fun Conversation.withRuntimeLiveness(
    isWaitingUser: Boolean,
    hasRunningSubagents: Boolean,
): Conversation = when {
    isWaitingUser -> copy(status = ConversationStatus.WaitingUser)
    hasRunningSubagents && status == ConversationStatus.Idle -> copy(status = ConversationStatus.Working)
    else -> this
}
