package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_project_plan_status_approved
import mederi.app.shared.generated.resources.ar_project_plan_status_completed
import mederi.app.shared.generated.resources.ar_project_plan_status_in_progress
import mederi.app.shared.generated.resources.ar_project_plan_status_pending
import mederi.app.shared.generated.resources.ar_project_plan_status_unknown
import mederi.app.shared.generated.resources.ar_project_plan_status_voided
import mederi.app.shared.generated.resources.ar_requirement_detail_back
import mederi.app.shared.generated.resources.ar_task_drawer_approve
import mederi.app.shared.generated.resources.ar_task_drawer_linked_plans
import mederi.app.shared.generated.resources.ar_task_drawer_plan_report_empty
import mederi.app.shared.generated.resources.ar_task_drawer_plan_version
import mederi.app.shared.generated.resources.ar_task_drawer_plans_empty
import mederi.app.shared.generated.resources.ar_task_drawer_plan_button
import mederi.app.shared.generated.resources.ar_task_drawer_change_status
import mederi.app.shared.generated.resources.ar_task_drawer_delete
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_bug
import mederi.app.shared.generated.resources.ar_task_drawer_detail_hint_requirement
import mederi.app.shared.generated.resources.ar_task_drawer_eyebrow
import mederi.app.shared.generated.resources.ar_task_drawer_revision_empty
import mederi.app.shared.generated.resources.ar_task_drawer_revision_history
import mederi.app.shared.generated.resources.ar_task_drawer_revision_note
import mederi.app.shared.generated.resources.ar_task_drawer_revision_note_optional_hint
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
import mederi.app.shared.generated.resources.ar_task_drawer_reports
import mederi.app.shared.generated.resources.ar_task_drawer_save
import mederi.app.shared.generated.resources.ar_task_drawer_summary
import mederi.app.shared.generated.resources.ar_task_drawer_summary_hint
import mederi.app.shared.generated.resources.ar_task_drawer_timestamps
import mederi.app.shared.generated.resources.ar_task_drawer_view_report
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_board_review_approved
import mederi.app.shared.generated.resources.ar_board_review_pending
import mederi.app.shared.generated.resources.ar_board_review_rejected
import mederi.app.shared.generated.resources.ar_task_drawer_review_pending_approve
import mederi.app.shared.generated.resources.ar_task_drawer_review_pending_reject
import mederi.app.shared.generated.resources.ar_task_drawer_review_will_reset
import mederi.app.shared.generated.resources.ar_task_drawer_save_state_loading
import mederi.app.shared.generated.resources.ar_task_drawer_save_state_need_note
import mederi.app.shared.generated.resources.ar_task_drawer_save_state_no_change
import mederi.app.shared.generated.resources.ar_task_drawer_save_state_ready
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
import xyz.mederi.ui.aeroui.mvi.ArReviewDecision
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.Trash2

/**
 * Aero UI 需求详情整窗推入页（对齐 mederi.html 原型 requirementDetail）。
 * 页面覆盖整个窗口，顶部以返回箭头退出；正文 / 修订 / 关联会话 / 关联计划 / 汇报 /
 * 人工验收区块保持原样。关联计划整行 / 行内「查看汇报」/ 卡片汇报三条阅读入口
 * 只上报精确目标回调，由宿主以右侧抽屉阅读壳承接；本页不再自建汇报弹窗。
 *
 * 单一写入路径：标题 / 摘要 / 详情 / 类型 / 状态与人工验收「通过 / 驳回」都只改本地草稿，不发起写请求；
 * 唯一提交动作 = 底部常驻「保存修改」→ [onSaveChanges]（字段草稿 + 修订说明 + 验收决定）。
 * 有字段改动才需要修订说明；只做验收不需说明，验收裁决由 core 自带修订行。
 *
 * 保存按钮**永不置灰**（禁用的按钮不会解释自己为什么不能点）：按钮上方常驻一行「当前可否保存」状态，
 * 点击时若条件不满足则当场说明缺什么——无改动 → 提示还没有任何修改；缺修订说明 → 定位并聚焦说明框；
 * 完整内容尚未读到 → 重新拉取完整详情（此时禁止保存，避免拿空草稿覆盖摘要与详情正文）。
 *
 * 本地编辑态仅以 [ArRequirementItem.id] 为 key（remember）：切换需求重置；同一需求在途输入不被
 * 上游状态推进打断。已提交数据经 [LaunchedEffect] 以 `(id, updatedAt)` 为 key 回灌本地草稿：
 * 保存成功 / 上游变更（updatedAt 推进）后草稿与修订说明清空、保存提示复位。
 *
 * 长文与修订记录：[requirement] 是观察流**概要**（不含 summary/detail/修订记录），全量数据经
 * [detail]（[ArWorkspaceIntent.LoadRequirementDetail] 按需拉取，见 [onLoadDetail]）补全——摘要 / 详情
 * 草稿种子取自 [detail]，修订记录区渲染 [detail.revisions]（倒序，最新在上）。
 *
 */
@Composable
fun ArRequirementDetailPage(
    requirement: ArRequirementItem?,
    detail: ArRequirementItem? = null,
    onClose: () -> Unit,
    onDeleteRequirement: ((String) -> Unit)? = null,
    onLoadDetail: ((String) -> Unit)? = null,
    reviewSubmitting: Boolean = false,
    requirementPlans: List<ProjectPlanItem> = emptyList(),
    /** 当前项目的工作会话流（id → RUNNING/非 RUNNING + 存在性）；「正在处理」由此实时派生，不落库。 */
    sessions: List<ArSessionItem> = emptyList(),
    onLoadRequirementPlans: ((String) -> Unit)? = null,
    /** 关联计划整行点击：打开计划全文（详情页 → 抽屉阅读壳）。 */
    onOpenPlanDocument: ((ProjectPlanItem) -> Unit)? = null,
    /** 行内「查看汇报」点击：打开该计划的验收汇报（详情页 → 抽屉阅读壳）。 */
    onOpenPlanReport: ((ProjectPlanItem) -> Unit)? = null,
    /** 卡片汇报条目点击：以行内 Markdown 打开阅读壳。 */
    onOpenInlineReport: ((ArRequirementReport) -> Unit)? = null,
    /** 详情页「制定开发计划」：上抛卡片 ID 与当前标题，由宿主新建工作会话并发首条消息。 */
    onPlanDevelopment: ((id: String, title: String) -> Unit)? = null,
    /** 单出口保存：staged=null 表示无字段改动；revisionNote 仅字段改动时需要；reviewDecision=null 表示无验收操作。 */
    onSaveChanges: ((staged: ArRequirementItem?, revisionNote: String, reviewDecision: ArReviewDecision?) -> Unit)? = null,
    topInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current

    if (requirement == null) return
    val req = requirement
    val detailItem = detail?.takeIf { it.id == req.id }

    // 验收结果唯一真相：卡片自身投影（概要流与详情都带），不按状态猜测是否已验收。
    val review = req.review ?: detailItem?.review

    // ── 本地草稿（编辑态），remember 键 = 需求 ID：切换需求重置 ──
    var editTitle by remember(req.id) { mutableStateOf(req.title) }
    var editSummary by remember(req.id) { mutableStateOf("") }
    var editDetailText by remember(req.id) { mutableStateOf("") }
    var editType by remember(req.id) { mutableStateOf(req.type) }
    var editStatus by remember(req.id) { mutableStateOf(req.status) }
    var editNote by remember(req.id) { mutableStateOf("") }
    var reviewDecision by remember(req.id) { mutableStateOf<ArReviewDecision?>(null) }
    // 用户是否已点过「保存修改」（仅用于把禁用原因从灰字提升为告警色，不参与任何数据判断）。
    var saveAttempted by remember(req.id) { mutableStateOf(false) }
    // 验收与弹窗本地态：切换需求即重置，不被上游数据流覆盖。
    var rejectDialogOpen by remember(req.id) { mutableStateOf(false) }
    var rejectReason by remember(req.id) { mutableStateOf("") }

    // 说明框已常驻底部：缺修订说明时直接聚焦，无需滚动。
    val noteFocus = remember { FocusRequester() }

    // 卡内关联计划按需拉取：仅以需求 ID 为 key，避免列表回流重复请求。
    LaunchedEffect(req.id) { onLoadRequirementPlans?.invoke(req.id) }

    // ── 已提交数据回灌：id 或 updatedAt 变化（首次打开 / 保存成功 / 上游变更）时同步草稿并复位 ──
    // （summary/detail 草稿由下方 detail 专用 effect 管理，避免回流时与全量详情回灌竞态清空）
    LaunchedEffect(req.id, req.updatedAt) {
        editTitle = req.title
        editType = req.type
        editStatus = req.status
        editNote = ""
        saveAttempted = false
        reviewDecision = null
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

    // ── 保存门禁（派生，不维护第二份 dirty 状态）：与 core 的「无实际变更即拒绝」口径一致 ──
    // 摘要 / 详情草稿来自完整详情（观察流概要不携带长文）：还没读到时草稿是空串，比对会误判成
    // 「被改成了空串」并把卡片正文覆盖掉，所以未到位时整体阻塞保存（仅在确有加载入口时成立）。
    val detailPending = onLoadDetail != null && detailItem == null
    val fieldsChanged = editTitle.trim() != req.title ||
        editType != req.type ||
        editStatus != req.status ||
        (!detailPending && (editSummary != detailItem?.summary.orEmpty() || editDetailText != detailItem?.detail.orEmpty()))
    val hasDecision = reviewDecision != null
    // 只验收不改字段时不要求修订说明：core 的 approve/reject 自带修订行。
    val noteRequired = fieldsChanged
    // 状态选择器里选了「已完成」就立即露出人工验收区；裁决点击只写本地草稿。
    val reviewableNow = editStatus == ArRequirementStatus.DONE
    val savedAsDone = req.status == ArRequirementStatus.DONE
    val reviewPendingText = when (reviewDecision) {
        is ArReviewDecision.Approved -> stringResource(Res.string.ar_task_drawer_review_pending_approve)
        is ArReviewDecision.Rejected -> stringResource(Res.string.ar_task_drawer_review_pending_reject)
        null -> null
    }
    val baseSaveStateText = when {
        detailPending -> stringResource(Res.string.ar_task_drawer_save_state_loading)
        !fieldsChanged && !hasDecision -> stringResource(Res.string.ar_task_drawer_save_state_no_change)
        noteRequired && editNote.isBlank() -> stringResource(Res.string.ar_task_drawer_save_state_need_note)
        else -> stringResource(Res.string.ar_task_drawer_save_state_ready)
    }
    val saveStateText = buildList {
        add(baseSaveStateText)
        reviewPendingText?.let(::add)
        if (fieldsChanged && savedAsDone && review?.status == "APPROVED") {
            add(stringResource(Res.string.ar_task_drawer_review_will_reset))
        }
    }.joinToString(" · ")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bgBase)
            // 覆盖层必须吞掉指针事件：background 只绘制不参与命中测试，
            // 不加屏障时空白区点击会穿透到底层看板（Compose 无 iOS 式整子树 hitTest 默认遮挡）
            .pointerInput(Unit) {}
            .testTag("ar-requirement-detail-page")
            .then(modifier),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(top = topInset)) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 900.dp)
                        .fillMaxWidth()
                        .padding(horizontal = ArDimens.SpacingXl, vertical = ArDimens.SpacingLg)
                        .fillMaxHeight(),
                ) {
                // 顶栏（固定，返回箭头始终可达）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ArIconButton(
                        icon = FeatherIcons.ArrowLeft,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_requirement_detail_back),
                        size = 26.dp,
                        modifier = Modifier.testTag("ar-requirement-detail-back"),
                    )
                    Text(
                        text = stringResource(Res.string.ar_task_drawer_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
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
                        // 验收结果在顶部即见（与看板卡片同口径），不必翻到状态区才知道是否已人工验收
                        if (savedAsDone || review?.status == "REJECTED") {
                            reviewBadge(savedAsDone = savedAsDone, reviewStatus = review?.status)
                        }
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

                    // 制定开发计划：所有状态卡片均显示，点击只上抛 (id, 当前标题)，不在此写数据。
                    if (onPlanDevelopment != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        ArButton(
                            text = stringResource(Res.string.ar_task_drawer_plan_button),
                            modifier = Modifier.testTag("ar-task-plan-button"),
                            variant = ArButtonVariant.OUTLINE,
                            onClick = { onPlanDevelopment.invoke(req.id, editTitle.trim().ifBlank { req.title }) },
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 需求标题
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("ar-task-title-field"),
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
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("ar-task-summary-field"),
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
                        },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("ar-task-detail-field"),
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

                    // 人工验收：状态选择器里选中「已完成」即刻露出本区。
                    // 通过 / 驳回都只在本地草稿登记裁决，真正提交统一由底部「保存修改」完成。
                    if (reviewableNow) {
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
                                enabled = !reviewSubmitting && reviewDecision !is ArReviewDecision.Approved,
                                onClick = { reviewDecision = ArReviewDecision.Approved },
                            )
                            ArButton(
                                text = stringResource(Res.string.ar_task_drawer_reject),
                                modifier = Modifier.testTag("ar-task-reject-button"),
                                variant = ArButtonVariant.OUTLINE,
                                enabled = !reviewSubmitting && reviewDecision !is ArReviewDecision.Rejected,
                                onClick = { rejectDialogOpen = true },
                            )
                        }
                        reviewPendingText?.let { pendingText ->
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = pendingText,
                                fontSize = 10.5.sp,
                                color = colors.amber,
                                lineHeight = 15.sp,
                                modifier = Modifier.testTag("ar-task-review-pending"),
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
                                                onOpenPlanDocument?.invoke(plan)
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
                                        .clickable { onOpenInlineReport?.invoke(report) }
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
                }

                // ── 底部常驻保存栏：在滚动主体之外，任何滚动位置都可见 ──
                HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                Spacer(modifier = Modifier.height(8.dp))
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(noteFocus)
                        .testTag("ar-task-revision-note"),
                    placeholder = {
                        Text(
                            text = stringResource(Res.string.ar_task_drawer_revision_note_optional_hint),
                            fontSize = 11.sp
                        )
                    },
                    textStyle = TextStyle(fontSize = 12.sp, color = colors.textSecondary),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor =
                            if (noteRequired && editNote.isBlank() && saveAttempted) colors.amber else colors.borderSubtle
                    )
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 保存状态常驻一行：禁用的按钮不会解释自己为什么不能点，原因必须写在按钮旁边。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val stateColor = when {
                        detailPending -> colors.textMuted
                        noteRequired && editNote.isBlank() ->
                            if (saveAttempted) colors.amber else colors.textMuted
                        !fieldsChanged && !hasDecision ->
                            if (saveAttempted) colors.amber else colors.textMuted
                        else -> colors.textSecondary
                    }
                    Text(
                        text = saveStateText,
                        fontSize = 10.5.sp,
                        color = stateColor,
                        lineHeight = 15.sp,
                        modifier = Modifier.testTag("ar-task-save-state"),
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 保存修改（唯一写入口）。按钮始终可点：条件不满足时点它即给出可见说明。
                ArButton(
                    text = stringResource(Res.string.ar_task_drawer_save),
                    modifier = Modifier.testTag("ar-task-save-button"),
                    variant = ArButtonVariant.PRIMARY,
                    enabled = true,
                    onClick = {
                        saveAttempted = true
                        when {
                            // 完整内容还没读到：重新拉一次，绝不拿空草稿覆盖摘要与详情
                            detailPending -> onLoadDetail?.invoke(req.id)
                            // 无改动 / 无验收决定：状态行已说明缺什么
                            !fieldsChanged && !hasDecision -> Unit
                            // 有字段改动才需要说明：说明框已常驻底部，聚焦即可
                            noteRequired && editNote.isBlank() -> noteFocus.requestFocus()
                            else -> {
                                val staged = if (fieldsChanged) {
                                    req.copy(
                                        title = editTitle.trim(),
                                        summary = editSummary,
                                        detail = editDetailText,
                                        type = editType,
                                        status = editStatus,
                                    )
                                } else null
                                onSaveChanges?.invoke(staged, editNote.trim(), reviewDecision)
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }

        // ── 验收相关弹窗（置于滚动主体之外，固定覆盖整窗）──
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
                                    reviewDecision = ArReviewDecision.Rejected(rejectReason.trim())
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

    }
}

/** 关联会话图例用项目既有双语资源，不在 UI 里硬编码角色文案。 */
@Composable
private fun ArSessionRecordRole.label(): String = when (this) {
    ArSessionRecordRole.ACTIVE -> stringResource(Res.string.ar_task_drawer_session_record_active)
    ArSessionRecordRole.PROCESSED_TASK -> stringResource(Res.string.ar_task_drawer_session_record_processed)
    ArSessionRecordRole.MAINTAINED_INFO -> stringResource(Res.string.ar_task_drawer_session_record_maintained)
}

/**
 * 人工验收结果徽标：与看板卡片同口径——[savedAsDone] 为真时按 review 真值显示
 * 「未人工审批 / 已人工审批」；目标状态还没落库（[savedAsDone] 为假）时不冒充验收结果，
 * 驳回（状态被退回待处理）仍如实标出「被驳回」。
 */
@Composable
private fun reviewBadge(savedAsDone: Boolean, reviewStatus: String?) {
    val colors = LocalArColors.current
    when {
        savedAsDone && reviewStatus == "APPROVED" -> ArBadge(
            text = stringResource(Res.string.ar_board_review_approved),
            color = colors.accentTint,
            textColor = colors.dotDone,
        )
        savedAsDone && reviewStatus == null -> ArBadge(
            text = stringResource(Res.string.ar_board_review_pending),
            color = colors.bgSurface,
            textColor = colors.textMuted,
        )
        reviewStatus == "REJECTED" -> ArBadge(
            text = stringResource(Res.string.ar_board_review_rejected),
            color = colors.amberTint,
            textColor = colors.amber,
        )
    }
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
        ArRequirementStatus.VOIDED -> Color(0xFF8B95A8)
        ArRequirementStatus.NONE -> Color(0xFF8B95A8)
    }
