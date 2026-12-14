package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

/**
 * 需求看板契约 DTO（D06 看板域）。
 *
 * 与 core `xyz.mederi.kanban` / `xyz.mederi.domain.model.Requirement*` 同构；展示枚举
 * （[RequirementType] / [RequirementStatus]）跨边界一律 **String（枚举名）** 传递——
 * 避免两侧枚举镜像锁死（同 [ReasoningLevel] 惯例），未知值由接收侧解析时降级。
 *
 * 时间戳为 epoch 毫秒 [Long]。概要（[RequirementSummaryDto]）只带「标题/状态/类型/创建/修改」，
 * 详情（[RequirementItemDto]）全量含 summary/detail/修订记录/汇报/会话痕迹。
 */

/** 看板条目概要（列表查询用）——不含 summary/detail/修订记录。 */
@Serializable
data class RequirementSummaryDto(
    val id: String,
    val projectId: String,
    /** 枚举名：REQUIREMENT / BUG */
    val type: String,
    val title: String,
    /** 枚举名：NONE / BACKLOG / IN_PROGRESS / IN_REVIEW / BLOCKED / FAILED / DONE */
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** 人工验收投影（用户裁决）：NONE/APPROVED/REJECTED 或 null（未审批/旧宿主）。 */
    val reviewStatus: String? = null,
    val reviewReviewer: String? = null,
    val reviewReviewedAt: String? = null,
    /** 驳回原因原文（仅 REJECTED 有值；概要可视需要截断首行）。 */
    val reviewRejectionReason: String? = null,
)

/** 看板条目的一次修订记录（审计追踪，创建条目时含一条「创建条目」基线）。 */
@Serializable
data class RequirementRevisionDto(
    val requirementId: String,
    val revisionNote: String,
    val createdAt: Long,
    /** Manager 比对旧/新自动派生的变更字段名（title/summary/detail/status/type 子集） */
    val changedFields: List<String>,
)

/** 卡片上的一次直接汇报（无计划改动也留下结果；[createdAt] 为 ISO-8601 时间串）。 */
@Serializable
data class RequirementReportDto(
    val title: String,
    val content: String,
    val createdAt: String,
    val sessionId: String? = null,
)

/**
 * 会话对卡片的处理痕迹：按 sessionId 唯一，[roles] 为 `SessionRole` 枚举名列表
 * （MAINTAINED_INFO=维护信息 / PROCESSED_TASK=处理任务），跨边界不用两侧枚举镜像锁死。
 * [updatedAt] 为该会话最近一次操作的 epoch 毫秒；旧卡无 sessionRecords 键时为空列表。
 */
@Serializable
data class RequirementSessionRecordDto(
    val sessionId: String,
    val title: String,
    val roles: List<String>,
    val updatedAt: Long,
)

/** 看板条目全量详情（[RequirementSummaryDto] 全字段 + summary/detail/修订记录）。 */
@Serializable
data class RequirementItemDto(
    val id: String,
    val projectId: String,
    val type: String,
    val title: String,
    val summary: String,
    val detail: String,
    /** 枚举名：NONE / BACKLOG / IN_PROGRESS / IN_REVIEW / BLOCKED / FAILED / DONE */
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val revisions: List<RequirementRevisionDto>,
    /** 卡片汇报（append-only）；旧卡无 reports 键时为空列表。 */
    val reports: List<RequirementReportDto> = emptyList(),
    /** 会话处理痕迹（按 sessionId 合并）；旧卡无 sessionRecords 键时为空列表。 */
    val sessionRecords: List<RequirementSessionRecordDto> = emptyList(),
    /** 人工验收完整投影；四项均为 null = 未审批。 */
    val reviewStatus: String? = null,
    val reviewReviewer: String? = null,
    val reviewReviewedAt: String? = null,
    val reviewRejectionReason: String? = null,
)

/** 新建看板条目入参；[type]/[status] 为枚举名（status 七值含 NONE，必填）。 */
@Serializable
data class AddRequirementInput(
    val type: String,
    val title: String,
    val summary: String,
    val detail: String,
    val status: String,
)

/**
 * 全量更新看板条目入参；[type]/[status] 为枚举名（status 七值含 NONE）。
 *
 * [revisionNote] 为修订说明（**必填**）：把什么改成什么、为什么改的简短叙述。
 * 空白由 core 侧 [RequirementManager] 门禁拒绝（契约层不二次校验）。
 */
@Serializable
data class UpdateRequirementInput(
    val title: String,
    val summary: String,
    val detail: String,
    val type: String,
    val status: String,
    val revisionNote: String,
)

/** 仅更新看板条目状态的入参（[newStatus] 为枚举名，七值含 NONE）；[revisionNote] 必填。 */
@Serializable
data class UpdateRequirementStatusInput(
    val newStatus: String,
    val revisionNote: String,
)

/** 人工验收（通过/驳回）入参；[reason] 仅驳回必填，空白由 core 门禁拒绝。 */
@Serializable
data class ReviewRequirementInput(
    val reviewer: String,
    val reason: String? = null,
)
