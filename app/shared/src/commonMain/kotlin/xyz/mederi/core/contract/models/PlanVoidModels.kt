package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

/**
 * 作废请求投影：与草案审批卡分离，承载会话内作废计划的待批 + 已批准 + 已拒绝请求。
 *
 * [status] 与 core `VoidRequestStatus.name` 同字（PENDING / APPROVED / REJECTED）；
 * 所有字段带默认值，保证旧 wire 解码不失败。
 */
@Serializable
data class PlanVoidRequest(
    val planId: String = "",
    val conversationId: String = "",
    val title: String = "",
    val reason: String = "",
    val status: String = "",
    val version: Int = 0,
)
