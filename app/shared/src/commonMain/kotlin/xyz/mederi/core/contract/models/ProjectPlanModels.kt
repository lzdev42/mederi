package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

/**
 * 项目级计划列表条目（AiCore 契约 DTO，commonMain 全端可见）。
 *
 * [status] 保留 core `PlanStatus.name` 原值（PENDING_APPROVAL / APPROVED / IN_PROGRESS /
 * COMPLETED / VOIDED），不在数据层压成二态；展示层按需要映射文案。
 * [version] 是同 ID 内容修订的递增版本（修订后回到待批准，审批卡据此显示「修订后待重新批准」）。
 * [updatedAt] 为计划文件最后修改的 epoch 毫秒（活跃与归档计划同源）。
 * [subtasks] 是子任务进度轻投影（index/name/status），status 用 core `SubtaskStatus.name` 原值；
 * [sessionId] 取自计划自身，是会话强关联的真理源（会话被删的计划不再被枚举）。
 * [reportRead] 是完成汇报是否已被本机/本端读过的只读投影（读表投影，不写回 plan.json）；
 * 旧 wire 无此键时默认 false。
 * [voidRequestPending] 来自 core `Plan.hasPendingVoidRequest`，标记该计划存在待批作废请求。
 */
@Serializable
data class ProjectPlanItem(
    val id: String,
    val title: String,
    val version: Int,
    val status: String,
    val summary: String,
    val updatedAt: Long,
    val subtasks: List<ProjectPlanSubtaskItem>,
    val sessionId: String,
    val reportRead: Boolean = false,
    val voidRequestPending: Boolean = false,
)

/** 项目级计划列表里的子任务进度轻投影；不携带验收用例/Spec，避免与签认退役 wire 耦合。 */
@Serializable
data class ProjectPlanSubtaskItem(
    val index: Int,
    val name: String,
    val status: String,
)
