package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_project_plan_status_approved
import mederi.app.shared.generated.resources.ar_project_plan_status_completed
import mederi.app.shared.generated.resources.ar_project_plan_status_in_progress
import mederi.app.shared.generated.resources.ar_project_plan_status_pending
import mederi.app.shared.generated.resources.ar_project_plan_status_unknown
import mederi.app.shared.generated.resources.ar_project_plan_status_voided
import mederi.app.shared.generated.resources.ar_task_drawer_approve
import mederi.app.shared.generated.resources.ar_task_drawer_linked_plans
import mederi.app.shared.generated.resources.ar_task_drawer_plan_report_empty
import mederi.app.shared.generated.resources.ar_task_drawer_plan_report_loading
import mederi.app.shared.generated.resources.ar_task_drawer_plan_report_title
import mederi.app.shared.generated.resources.ar_task_drawer_plan_version
import mederi.app.shared.generated.resources.ar_task_drawer_plans_empty
import mederi.app.shared.generated.resources.ar_task_drawer_change_status
import mederi.app.shared.generated.resources.ar_task_drawer_delete
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_bug
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_requirement
import mederi.app.shared.generated.resources.ar_task_drawer_eyebrow
import mederi.app.shared.generated.resources.ar_task_drawer_revision_empty
import mederi.app.shared.generated.resources.ar_task_drawer_revision_history
import mederi.app.shared.generated.resources.ar_task_drawer_revision_note
import mederi.app.shared.generated.resources.ar_task_drawer_session_record_active
import mederi.app.shared.generated.resources.ar_task_drawer_session_record_deleted_suffix
import mederi.app.shared.generated.resources.ar_task_drawer_session_record_maintained
import mederi.app.shared.generated.resources.ar_task_drawer_session_record_processed
import mederi.app.shared.generated.resources.ar_task_drawer_session_records
import mederi.app.shared.generated.resources.ar_task_drawer_session_records_empty
import mederi.app.shared.generated.resources.ar_task_drawer_reject
import mederi.app.shared.generated.resources.ar_task_drawer_reject_confirm
import mederi.app.shared.generated.resources.ar_task_drawer_reject_reason_hint
import mederi.app.shared.generated.resources.ar_task_drawer_reject_title
import mederi.app.shared.generated.resources.ar_task_drawer_review_rejected_reason
import mederi.app.shared.generated.resources.ar_task_drawer_review_title
import mederi.app.shared.generated.resources.ar_task_drawer_report_title
import mederi.app.shared.generated.resources.ar_task_drawer_reports
import mederi.app.shared.generated.resources.ar_task_drawer_save
import mederi.app.shared.generated.resources.ar_task_drawer_summary
import mederi.app.shared.generated.resources.ar_task_drawer_summary_hint
import mederi.app.shared.generated.resources.ar_task_drawer_timestamps
import mederi.app.shared.generated.resources.ar_task_drawer_view_report
import mederi.app.shared.generated.resources.ar_common_cancel
import xyz.mederi.core.contract.models.ProjectPlanItem
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArRequirementReport
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementRevision
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArModalShell
import xyz.mederi.ui.aeroui.mvi.ArRequirementPlanReportUi
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer
import compose.icons.FeatherIcons
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X

/**
 * Aero UI 需求详情滑出抽屉（对齐 mederi.html 原型 requirementDetail）。
 *
 * 单一写入路径：标题 / 摘要 / 详情 / 类型 / 状态在本组件内以**本地草稿**编辑（不再逐键落库），
 * 点「保存修改」时连同**必填修订说明**经 [onUpdateRequirement] 一次性提交（[ArRequirementItem] + 修订说明），
 * 由 ViewModel 走 `UpdateRequirement` 意图 → 数据层 `updateRequirement(requirement, revisionNote)`。
 *
 * 本地编辑态仅以 [ArRequirementItem.id] 为 key（remember）：切换需求重置；同一需求在途输入不被
 * 上游状态推进打断。已提交数据经 [LaunchedEffect] 以 `(id, updatedAt)` 为 key 回灌本地草稿：
 * 保存成功 / 上游变更（updatedAt 推进）后草稿与修订说明清空、dirty 复位。
 *
 * 长文与修订记录：[requirement] 是观察流**概要**（不含 summary/detail/修订记录），全量数据经
 * [detail]（[ArWorkspaceIntent.LoadRequirementDetail] 按需拉取，见 [onLoadDetail]）补全——摘要 / 详情
 * 草稿种子取自 [detail]，修订记录区渲染 [detail.revisions]（倒序，最新在上）。
 *
 */
@Composable
fun ArTaskDrawer(
    requirement: ArRequirementItem?,
    detail: ArRequirementItem? = null,
    onClose: () -> Unit,
    onUpdateRequirement: ((ArRequirementItem, String) -> Unit)? = null,
    onDeleteRequirement: ((String) -> Unit)? = null,
    onLoadDetail: ((String) -> Unit)? = null,
    reviewSubmitting: Boolean = false,
    requirementPlans: List<ProjectPlanItem> = emptyList(),
    planReport: ArRequirementPlanReportUi? = null,
    /** 当前项目的工作会话流（id → RUNNING/非 RUNNING + 存在性）；「正在处理」由此实时派生，不落库。 */
    sessions: List<ArSessionItem> = emptyList(),
    onApproveRequirement: ((String) -> Unit)? = null,
    onRejectRequirement: ((String, String) -> Unit)? = null,
    onLoadRequirementPlans: ((String) -> Unit)? = null,
    onOpenPlanDetail: ((projectId: String, planId: String) -> Unit)? = null,
    onOpenPlanReport: ((ProjectPlanItem) -> Unit)? = null,
    onClosePlanReport: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current

    if (requirement == null) return
    val req = requirement
    val detailItem = detail?.takeIf { it.id == req.id }

    // ── 本地草稿（编辑态），remember 键 = 需求 ID：切换需求重置 ──
    var editTitle by remember(req.id) { mutableStateOf(req.title) }
    var editSummary by remember(req.id) { mutableStateOf("") }
    var editDetailText by remember(req.id) { mutableStateOf("") }
    var editType by remember(req.id) { mutableStateOf(req.type) }
    var editStatus by remember(req.id) { mutableStateOf(req.status) }
    var editNote by remember(req.id) { mutableStateOf("") }
    var dirty by remember(req.id) { mutableStateOf(false) }
    // 验收与弹窗本地态：切换需求即重置，不被上游数据流覆盖。
    var rejectDialogOpen by remember(req.id) { mutableStateOf(false) }
    var rejectReason by remember(req.id) { mutableStateOf("") }
    var openedReport by remember(req.id) { mutableStateOf<ArRequirementReport?>(null) }

    // 卡内关联计划按需拉取：仅以需求 ID 为 key，避免列表回流重复请求。
    LaunchedEffect(req.id) { onLoadRequirementPlans?.invoke(req.id) }

    // ── 已提交数据回灌：id 或 updatedAt 变化（首次打开 / 保存成功 / 上游变更）时同步草稿并复位 ──
    // （summary/detail 草稿由下方 detail 专用 effect 管理，避免回流时与全量详情回灌竞态清空）
    LaunchedEffect(req.id, req.updatedAt) {
        editTitle = req.title
        editType = req.type
        editStatus = req.status
        editNote = ""
        dirty = false
    }

    // ── 打开抽屉 / 数据变更时按需拉取全量详情（含修订记录 / 长文）──
    LaunchedEffect(req.id, req.updatedAt) {
        onLoadDetail?.invoke(req.id)
    }

    // ── 摘要 / 详情草稿种子取自全量详情（观察流概要不含长文）；detail 变化（保存后重拉）时回灌 ──
    LaunchedEffect(detailItem?.id, detailItem?.updatedAt) {
        editSummary = detailItem?.summary.orEmpty()
        editDetailText = detailItem?.detail.orEmpty()
    }

    ArResizableDrawer(
        visible = true,
        onClose = onClose,
        side = ArDrawerSide.END,
        initialWidth = ArDimens.TaskDrawerWidth,
        widthKey = "ar-task-drawer",
        scrim = true,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
                // 抽屉顶栏（固定，关闭按钮始终可达）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        size = 26.dp
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 可滚动主体（顶栏之外单列滚动）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    // 标签与元数据
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ArBadge(text = editType.label)
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(color = editStatus.color, shape = RoundedCornerShape(50))
                        )
                        Text(
                            text = editStatus.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = editStatus.color
                        )
                        Text(
                            text = stringResource(
                                Res.string.ar_task_drawer_timestamps,
                                req.createdAtLabel,
                                req.updatedAtLabel
                            ),
                            fontSize = 11.sp,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        onDeleteRequirement?.let { onDelete ->
                            ArIconButton(
                                icon = FeatherIcons.Trash2,
                                onClick = { onDelete(req.id) },
                                contentDescription = stringResource(Res.string.ar_task_drawer_delete),
                                tint = colors.textMuted,
                                size = 22.dp
                            )
                        }
                    }

                    // 驳回原因原文：验收裁决的唯一真相在 review，不在修订说明或本地草稿。
                    val review = req.review ?: detailItem?.review
                    if (review?.status == "REJECTED") {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                .background(colors.amberTint)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    Res.string.ar_task_drawer_review_rejected_reason,
                                    review.rejectionReason.orEmpty(),
                                ),
                                fontSize = 11.5.sp,
                                color = colors.amber,
                                lineHeight = 17.sp,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 需求标题
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = {
                            editTitle = it
                            dirty = true
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // 一句话摘要
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_summary),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_summary_hint),
                        fontSize = 9.5.sp,
                        color = colors.textMuted.copy(alpha = 0.7f)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = editSummary,
                        onValueChange = {
                            editSummary = it
                            dirty = true
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 12.sp, color = colors.textSecondary),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // 详情（占位提示随类型切换）
                    Text(
                        text = if (editType == ArRequirementType.BUG)
                            stringResource(Res.string.ar_task_drawer_detail_hint_bug)
                        else
                            stringResource(Res.string.ar_task_drawer_detail_hint_requirement),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = editDetailText,
                        onValueChange = {
                            editDetailText = it
                            dirty = true
                        },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(fontSize = 12.sp, color = colors.textSecondary, lineHeight = 18.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // 需求类型
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_change_status),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ArRequirementType.values().forEach { type ->
                            val selected = editType == type
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                    .background(
                                        if (selected) colors.accent.copy(alpha = 0.12f) else colors.bgSurface
                                    )
                                    .border(
                                        width = ArDimens.BorderThin,
                                        color = if (selected) colors.accent else colors.borderStrong,
                                        shape = RoundedCornerShape(ArDimens.RadiusSm)
                                    )
                                    .clickable {
                                        editType = type
                                        dirty = true
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    text = type.label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) colors.accent else colors.textSecondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // 看板状态
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_change_status),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    ArRequirementStatus.values().forEach { status ->
                        val selected = editStatus == status
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                .background(
                                    if (selected) status.color.copy(alpha = 0.10f) else Color.Transparent
                                )
                                .border(
                                    width = ArDimens.BorderThin,
                                    color = if (selected) status.color.copy(alpha = 0.5f) else colors.borderSubtle,
                                    shape = RoundedCornerShape(ArDimens.RadiusSm)
                                )
                                .clickable {
                                    editStatus = status
                                    dirty = true
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(color = status.color, shape = RoundedCornerShape(50))
                            )
                            Text(
                                text = status.label,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) status.color else colors.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    // 人工验收（仅 DONE 卡；驳回原因必填弹窗，空原因禁止提交）
                    if (req.status == ArRequirementStatus.DONE) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_review_title),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ArButton(
                                text = stringResource(Res.string.ar_task_drawer_approve),
                                modifier = Modifier.testTag("ar-task-approve-button"),
                                variant = ArButtonVariant.PRIMARY,
                                enabled = !reviewSubmitting && review?.status != "APPROVED",
                                onClick = { onApproveRequirement?.invoke(req.id) },
                            )
                            ArButton(
                                text = stringResource(Res.string.ar_task_drawer_reject),
                                modifier = Modifier.testTag("ar-task-reject-button"),
                                variant = ArButtonVariant.OUTLINE,
                                enabled = !reviewSubmitting,
                                onClick = {
                                    rejectDialogOpen = true
                                },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 修订记录区（倒序，最新在上；detail 未加载或 revisions 为空则渲染空态）
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_revision_history),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val revisions = detailItem?.revisions.orEmpty()
                    if (revisions.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_revision_empty),
                            fontSize = 10.5.sp,
                            color = colors.textMuted
                        )
                    } else {
                        revisions.asReversed().forEachIndexed { index, revision ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = revision.createdAtLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary
                                )
                                if (revision.revisionNote.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = revision.revisionNote,
                                        fontSize = 10.5.sp,
                                        color = colors.textSecondary,
                                        lineHeight = 15.sp
                                    )
                                }
                                if (revision.changedFields.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        revision.changedFields.forEach { field ->
                                            ArBadge(
                                                text = field,
                                                color = colors.bgSurface,
                                                textColor = colors.textMuted,
                                            )
                                        }
                                    }
                                }
                                if (index != revisions.lastIndex) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 关联会话：系统自动积累的处理痕迹（只读、只增不减），无删除/编辑入口。
                    // 明细经 getRequirementDetail 拉取；概要流不带 sessionRecords，未加载时保持诚实空态。
                    val sessionRecords = detailItem?.sessionRecords ?: req.sessionRecords
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_session_records),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        // 图例与条目共用 ArSessionRecordRole.palette(colors)，避免标注色与实际着色漂移
                        ArSessionRecordRole.values().forEach { role ->
                            Row(
                                modifier = Modifier.padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(role.palette(colors).marker, RoundedCornerShape(50))
                                )
                                Text(
                                    text = role.label(),
                                    fontSize = 9.sp,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (sessionRecords.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_session_records_empty),
                            fontSize = 10.5.sp,
                            color = colors.textMuted,
                        )
                    } else {
                        val runningIds = runningSessionIds(sessions)
                        val existingIds = existingSessionIds(sessions)
                        val deletedSuffix = stringResource(Res.string.ar_task_drawer_session_record_deleted_suffix)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            sortedSessionRecords(sessionRecords).forEach { record ->
                                val role = deriveSessionRecordRole(
                                    record = record,
                                    running = runningIds.contains(record.sessionId),
                                )
                                val palette = role.palette(colors)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                        .background(palette.background)
                                        .border(
                                            ArDimens.BorderThin,
                                            palette.marker.copy(alpha = 0.35f),
                                            RoundedCornerShape(ArDimens.RadiusSm),
                                        )
                                        .padding(horizontal = 9.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .background(palette.marker, RoundedCornerShape(50))
                                    )
                                    Text(
                                        // 会话查无则标题快照后缀「(已删除)」；持久化角色仍按原痕迹显示
                                        text = sessionRecordTitle(
                                            record = record,
                                            sessionExists = existingIds.contains(record.sessionId),
                                            deletedSuffix = deletedSuffix,
                                        ),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.textPrimary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("ar-task-session-record-${record.sessionId}"),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 关联计划：真值由卡 ↔ 计划桥按 kanbanCardId 过滤（含归档/作废，不隐藏）
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_linked_plans),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (requirementPlans.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_plans_empty),
                            fontSize = 10.5.sp,
                            color = colors.textMuted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            requirementPlans.forEach { plan ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                            .background(colors.bgSurface)
                                            .border(
                                                ArDimens.BorderThin,
                                                colors.borderSubtle,
                                                RoundedCornerShape(ArDimens.RadiusSm),
                                            )
                                            .clickable {
                                                onOpenPlanDetail?.invoke(req.projectId, plan.id)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 7.dp),
                                    ) {
                                        Text(
                                            text = plan.title,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.textPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ArBadge(text = planStatusLabel(plan.status))
                                            Text(
                                                text = stringResource(Res.string.ar_task_drawer_plan_version, plan.version),
                                                fontSize = 10.sp,
                                                color = colors.textMuted,
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    ArButton(
                                        text = stringResource(Res.string.ar_task_drawer_view_report),
                                        variant = ArButtonVariant.OUTLINE,
                                        onClick = { onOpenPlanReport?.invoke(plan) },
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 卡片汇报：详情 DTO 携带的 append-only 条目（概要流不带，避免卡片列表虚胖）
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_reports),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val reports = detailItem?.reports.orEmpty()
                    if (reports.isEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_plan_report_empty),
                            fontSize = 10.5.sp,
                            color = colors.textMuted,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            reports.forEach { report ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                        .clickable { openedReport = report }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = report.title,
                                        fontSize = 11.5.sp,
                                        color = colors.textSecondary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = report.createdAt,
                                        fontSize = 9.5.sp,
                                        color = colors.textMuted,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 修订说明（必填；空白或无实际修改时禁保存）
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_revision_note),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = editNote,
                        onValueChange = { editNote = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = {
                            Text(
                                text = stringResource(Res.string.ar_task_drawer_revision_note),
                                fontSize = 11.sp
                            )
                        },
                        textStyle = TextStyle(fontSize = 12.sp, color = colors.textSecondary),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // 保存修改（携带全量草稿 + 必填修订说明）
                    ArButton(
                        text = stringResource(Res.string.ar_task_drawer_save),
                        variant = ArButtonVariant.PRIMARY,
                        enabled = dirty && editNote.isNotBlank(),
                        onClick = {
                            val staged = req.copy(
                                title = editTitle,
                                summary = editSummary,
                                detail = editDetailText,
                                type = editType,
                                status = editStatus,
                            )
                            onUpdateRequirement?.invoke(staged, editNote.trim())
                        }
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            // ── 验收相关弹窗（置于滚动主体之外，固定覆盖抽屉）──
            if (rejectDialogOpen) {
                ArModalShell(
                    eyebrow = stringResource(Res.string.ar_task_drawer_reject_title),
                    onClose = {
                        rejectDialogOpen = false
                        rejectReason = ""
                    },
                ) {
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_reject_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_reject_reason_hint),
                        fontSize = 11.sp,
                        color = colors.textMuted,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = rejectReason,
                        onValueChange = { rejectReason = it },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("ar-task-reject-reason"),
                        textStyle = TextStyle(fontSize = 12.sp, color = colors.textPrimary, lineHeight = 18.sp),
                        placeholder = {
                            Text(
                                text = stringResource(Res.string.ar_task_drawer_reject_reason_hint),
                                fontSize = 11.sp,
                                color = colors.textMuted,
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle,
                        ),
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ArButton(
                            onClick = {
                                rejectDialogOpen = false
                                rejectReason = ""
                            },
                            text = stringResource(Res.string.ar_common_cancel),
                            variant = ArButtonVariant.GHOST,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        ArButton(
                            onClick = {
                                if (rejectReason.isNotBlank()) {
                                    onRejectRequirement?.invoke(req.id, rejectReason.trim())
                                    rejectDialogOpen = false
                                    rejectReason = ""
                                }
                            },
                            text = stringResource(Res.string.ar_task_drawer_reject_confirm),
                            variant = ArButtonVariant.PRIMARY,
                            enabled = rejectReason.isNotBlank() && !reviewSubmitting,
                        )
                    }
                }
            }

            openedReport?.let { report ->
                ArModalShell(
                    eyebrow = stringResource(Res.string.ar_task_drawer_report_title),
                    onClose = { openedReport = null },
                ) {
                    Text(
                        text = report.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = report.createdAt, fontSize = 10.sp, color = colors.textMuted)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = report.content, fontSize = 11.5.sp, color = colors.textSecondary, lineHeight = 18.sp)
                    Spacer(modifier = Modifier.height(18.dp))
                    ArButton(onClick = { openedReport = null }, text = stringResource(Res.string.ar_common_cancel))
                }
            }

            planReport?.let { state ->
                ArModalShell(
                    eyebrow = stringResource(Res.string.ar_task_drawer_plan_report_title),
                    onClose = { onClosePlanReport?.invoke() },
                ) {
                    Text(
                        text = state.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    when {
                        state.loading -> Text(
                            text = stringResource(Res.string.ar_task_drawer_plan_report_loading),
                            fontSize = 11.5.sp,
                            color = colors.textMuted,
                        )
                        state.content.isNullOrBlank() -> Text(
                            text = stringResource(Res.string.ar_task_drawer_plan_report_empty),
                            fontSize = 11.5.sp,
                            color = colors.textMuted,
                        )
                        else -> Text(
                            text = state.content.orEmpty(),
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                            lineHeight = 18.sp,
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    ArButton(
                        onClick = { onClosePlanReport?.invoke() },
                        text = stringResource(Res.string.ar_common_cancel),
                    )
                }
            }
    }
}

/** 关联会话图例用项目既有双语资源，不在 UI 里硬编码角色文案。 */
@Composable
private fun ArSessionRecordRole.label(): String = when (this) {
    ArSessionRecordRole.ACTIVE -> stringResource(Res.string.ar_task_drawer_session_record_active)
    ArSessionRecordRole.PROCESSED_TASK -> stringResource(Res.string.ar_task_drawer_session_record_processed)
    ArSessionRecordRole.MAINTAINED_INFO -> stringResource(Res.string.ar_task_drawer_session_record_maintained)
}

/** 计划状态用项目既有双语资源，不在 UI 里硬编码 core 枚举文案。 */
@Composable
private fun planStatusLabel(status: String): String = when (status.uppercase()) {
    "PENDING_APPROVAL" -> stringResource(Res.string.ar_project_plan_status_pending)
    "APPROVED" -> stringResource(Res.string.ar_project_plan_status_approved)
    "IN_PROGRESS" -> stringResource(Res.string.ar_project_plan_status_in_progress)
    "COMPLETED" -> stringResource(Res.string.ar_project_plan_status_completed)
    "VOIDED" -> stringResource(Res.string.ar_project_plan_status_voided)
    else -> stringResource(Res.string.ar_project_plan_status_unknown)
}

/** 状态色（本地色板，对齐 ArRequirementStatus 语义色） */
private val ArRequirementStatus.color: Color
    get() = when (this) {
        ArRequirementStatus.BACKLOG -> Color(0xFF8B95A8)
        ArRequirementStatus.IN_PROGRESS -> Color(0xFF4A9EFF)
        ArRequirementStatus.IN_REVIEW -> Color(0xFFFFB74D)
        ArRequirementStatus.BLOCKED -> Color(0xFFEF5350)
        ArRequirementStatus.FAILED -> Color(0xFFAB47BC)
        ArRequirementStatus.DONE -> Color(0xFF66BB6A)
        ArRequirementStatus.NONE -> Color(0xFF8B95A8)
    }
