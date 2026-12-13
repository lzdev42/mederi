package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

/**
 * 计划详情（只读投影，commonMain 全端可见）：供「说人话」的工作汇报与存量 MANUAL 用例只读展示。
 *
 * 数据层只做原文投影，不做人话加工：[PlanDetailManualCase.input] / [PlanDetailManualCase.observationSource]
 * 保持 Core 契约原文，[PlanDetailManualCase.expectedCriteria] 取 `Expected.Criteria.description`
 * （其它预期形状给 `Expected.asText()` 等价文本）。
 * [sessionId] 来自计划自身，不能用 UI 当前会话猜测；2026-12-12 用户终裁：计划层签认退役，人工验收归看板。
 */
@Serializable
data class PlanDetail(
    val id: String,
    val title: String,
    val projectId: String,
    val sessionId: String,
    val version: Int,
    val status: String,
    val summary: String,
    val updatedAt: Long,
    val subtasks: List<PlanDetailSubtask>,
)

@Serializable
data class PlanDetailSubtask(
    val index: Int,
    val name: String,
    /** core `SubtaskStatus.name` 原值；展示层再映射人话文案。 */
    val status: String,
    val manualCases: List<PlanDetailManualCase>,
)

@Serializable
data class PlanDetailManualCase(
    val id: String,
    val input: String,
    val expectedCriteria: String,
    val observationSource: String,
)
