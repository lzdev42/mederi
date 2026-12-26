package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_req_status_backlog
import mederi.app.shared.generated.resources.ar_req_status_blocked
import mederi.app.shared.generated.resources.ar_req_status_done
import mederi.app.shared.generated.resources.ar_req_status_failed
import mederi.app.shared.generated.resources.ar_req_status_in_progress
import mederi.app.shared.generated.resources.ar_req_status_in_review
import mederi.app.shared.generated.resources.ar_req_status_none
import mederi.app.shared.generated.resources.ar_req_status_voided
import mederi.app.shared.generated.resources.ar_req_type_bug
import mederi.app.shared.generated.resources.ar_req_type_requirement
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType

/**
 * 看板条目类型的本地化展示文案（看板卡片 / 详情抽屉 / 新建弹窗统一走 [stringResource]）。
 * 与枚举上的硬编码 [ArRequirementType.label] 解耦，后者仅用于提示词等非 UI 场景。
 */
@Composable
fun ArRequirementType.localizedLabel(): String = when (this) {
    ArRequirementType.REQUIREMENT -> stringResource(Res.string.ar_req_type_requirement)
    ArRequirementType.BUG -> stringResource(Res.string.ar_req_type_bug)
}

/**
 * 看板 8 状态（含 NONE、VOIDED）的本地化展示文案。与枚举上的硬编码 [ArRequirementStatus.label] 解耦，
 * 后者仅用于提示词等非 UI 场景。
 */
@Composable
fun ArRequirementStatus.localizedLabel(): String = when (this) {
    ArRequirementStatus.BACKLOG -> stringResource(Res.string.ar_req_status_backlog)
    ArRequirementStatus.IN_PROGRESS -> stringResource(Res.string.ar_req_status_in_progress)
    ArRequirementStatus.IN_REVIEW -> stringResource(Res.string.ar_req_status_in_review)
    ArRequirementStatus.BLOCKED -> stringResource(Res.string.ar_req_status_blocked)
    ArRequirementStatus.FAILED -> stringResource(Res.string.ar_req_status_failed)
    ArRequirementStatus.DONE -> stringResource(Res.string.ar_req_status_done)
    ArRequirementStatus.VOIDED -> stringResource(Res.string.ar_req_status_voided)
    ArRequirementStatus.NONE -> stringResource(Res.string.ar_req_status_none)
}
