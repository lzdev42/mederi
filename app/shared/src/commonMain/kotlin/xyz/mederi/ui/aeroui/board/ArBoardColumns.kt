package xyz.mederi.ui.aeroui.board

import xyz.mederi.ui.aeroui.ArRequirementStatus

/**
 * 看板三列泳道。状态只作为卡片右上角徽章展示，不再与列结构一一对应。
 */
enum class ArBoardColumn(val label: String) {
    TODO("待处理"),
    DOING("处理中"),
    DONE("已完成"),
}

/**
 * 状态 → 看板列的唯一映射（UI 与契约测试共用这一处真理源）。
 *
 * NONE/BACKLOG/BLOCKED/FAILED 都归待处理；IN_REVIEW 归处理中（人工验收驳回会把卡投影回
 * BACKLOG，没有单独的 REJECTED 状态）；已完成列放 DONE 与 VOIDED——两者同为生命周期终态、
 * 结局不同（完成 vs 作废），都停在已完成列。
 */
fun columnOf(status: ArRequirementStatus): ArBoardColumn = when (status) {
    ArRequirementStatus.NONE,
    ArRequirementStatus.BACKLOG,
    ArRequirementStatus.BLOCKED,
    ArRequirementStatus.FAILED,
        -> ArBoardColumn.TODO
    ArRequirementStatus.IN_PROGRESS,
    ArRequirementStatus.IN_REVIEW,
        -> ArBoardColumn.DOING
    ArRequirementStatus.DONE,
    ArRequirementStatus.VOIDED,
        -> ArBoardColumn.DONE
}
