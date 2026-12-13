package xyz.mederi.domain.model

import kotlinx.serialization.Serializable

/**
 * 需求看板条目类型：需求（feature / 业务逻辑）vs 缺陷（bug：症状与复现步骤）。
 *
 * 与 ArUI 展示层 `ArRequirementType` 同构；[label] 为中文展示标签。
 * 序列化按枚举名（REQUIREMENT / BUG）落库。
 */
@Serializable
enum class RequirementType(val label: String) {
    REQUIREMENT("需求"),
    BUG("缺陷"),
}

/**
 * 需求看板状态枚举（展示顺序即泳道顺序）。
 *
 * 与 ArUI 展示层 `ArRequirementStatus` 同构；[label] 为中文展示标签。
 * 序列化按枚举名落库（如 DONE / IN_PROGRESS）。
 */
@Serializable
enum class RequirementStatus(val label: String) {
    BACKLOG("待处理"),
    IN_PROGRESS("进行中"),
    IN_REVIEW("待验证"),
    BLOCKED("受阻"),
    FAILED("失败"),
    DONE("已完成"),
}

/**
 * DONE 卡的人工验收裁决（用户裁决，不进 AI 工具面）。
 *
 * [status] 为字符串枚举名 NONE/APPROVED/REJECTED（不新增 RequirementStatus 值：
 * 驳回 = 状态回 BACKLOG + review 标记 REJECTED）。[reviewedAt] 为 ISO-8601 时间串，
 * 便于旧 JSON payload 无本键时 null 解码，不破坏存量数据。
 */
@Serializable
data class RequirementReview(
    val status: String,
    val reviewer: String,
    val reviewedAt: String,
    val rejectionReason: String? = null,
)

/** 卡片汇报条目：直接改动（无计划）完成后留在卡片上的结果记录，严格 append-only。 */
@Serializable
data class RequirementReportEntry(
    val title: String,
    val content: String,
    /** ISO-8601 时间串（由 Manager 从 epoch 毫秒时钟转换），旧 payload 无本类。 */
    val createdAt: String,
    /** 留下汇报的会话 id；工具/UI 装配无会话时为 null。 */
    val sessionId: String? = null,
)

/**
 * 需求看板条目（需求 / 缺陷）。
 *
 * 项目级（键控 [projectId]），非会话级。存储即真相：data.db `requirements` 表
 * `payload` 列存本对象的全量 JSON；常用查询列（type/title/status/created_at/updated_at）独立提升。
 *
 * 时间戳为 epoch 毫秒 [Long]（与 ArUI Fake 一致）。
 *
 * 修订记录（[RequirementRevision]）独立存储，不内嵌本对象；由 [xyz.mederi.kanban.RequirementManager]
 * 在一切 update 时强制门禁追加。
 */
@Serializable
data class Requirement(
    val id: String,
    val projectId: String,
    val type: RequirementType,
    val title: String,
    val summary: String,
    val detail: String,
    val status: RequirementStatus,
    val createdAt: Long,
    val updatedAt: Long,
    /** 人工验收结果；null = 未审批（旧 payload 无键亦解码为 null）。 */
    val review: RequirementReview? = null,
    /** 卡片汇报（append-only）；旧 payload 无 reports 键时解码为空列表。 */
    val reports: List<RequirementReportEntry> = emptyList(),
)

/**
 * 需求条目的一次修订记录（审计追踪）。
 *
 * 由 Manager 在 update / updateStatus 时自动 append（AI 只提供 [revisionNote] 内容，
 * 不手写修订结构）；[changedFields] 由 Manager 比对旧/新对象自动派生，防谎报。
 * 创建条目时同样 append 一条（note 标记「创建条目」）。
 */
@Serializable
data class RequirementRevision(
    val requirementId: String,
    val revisionNote: String,
    val createdAt: Long,
    val changedFields: List<String>,
)

/**
 * 需求条目概要（列表查询用）——不含 summary/detail/revisions。
 *
 * 即「标题、状态、创建日期、修改日期」+ 类型与 ID；详情（含 summary/detail/修订记录）
 * 经 `getDetail`（按 id）与 `listRevisions` 独立获取。
 */
@Serializable
data class RequirementSummary(
    val id: String,
    val projectId: String,
    val type: RequirementType,
    val title: String,
    val status: RequirementStatus,
    val createdAt: Long,
    val updatedAt: Long,
    /** 概要带审批状态投影，列表无需再逐条读全量；null = 未审批。 */
    val review: RequirementReview? = null,
)
