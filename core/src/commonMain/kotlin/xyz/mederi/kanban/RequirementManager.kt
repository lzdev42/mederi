package xyz.mederi.kanban

import kotlinx.coroutines.flow.MutableSharedFlow
import xyz.mederi.api.exception.MederiNotFoundException
import xyz.mederi.api.exception.MederiStateException
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementReportEntry
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementReview
import xyz.mederi.domain.model.RequirementSessionRecord
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementSummary
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.domain.model.SessionRole
import xyz.mederi.requirement.PrdSectionValidator
import xyz.mederi.store.RequirementStore
import xyz.mederi.store.SessionStore
import java.time.Instant
import java.util.UUID

/**
 * 需求看板 Manager（项目级）。
 *
 * 负责 [Requirement] 的业务门禁与编排，[RequirementStore] 只做持久化：
 * - **修订记录强制门禁（用户硬性要求）**：一切 update（含 [updateStatus]）必须带 [update 的
 *   revisionNote]——把什么改成什么、为什么改的简短叙述。空白/缺失抛 [MederiStateException] 拒绝，
 *   代码层强制，AI / UI 同门禁。修订行由本类自动 append（AI 只提供 note 内容，不手写修订结构）。
 * - **changedFields 自动派生**：比对旧/新对象的 title/summary/detail/status/type
 *   五字段 + review/reports/sessionRecords，防谎报；空（无实际变更）拒绝，防无意义修订刷屏。
 * - **会话痕迹自动积累（append-only）**：create/update 记 MAINTAINED_INFO，
 *   updateStatus/addReport 记 PROCESSED_TASK；按 sessionId 合并角色并刷新标题快照。
 * - **概要/详情分层**：列表查询给 [RequirementSummary]（标题/状态/创建/修改日期），详情按 id 取全量，
 *   修订记录经 [listRevisions] 独立查。
 *
     * 每次写操作（create/update/updateStatus/addReport/delete）后发
 * [EventType.REQUIREMENTS_CHANGED]（sessionId = 当前会话或空串，payload = projectId）。
 *
 * delete 仅提供公开方法供 UI 契约使用；AI 的 kanban_tool 操作枚举不含 delete。
 */
class RequirementManager(
    private val store: RequirementStore,
    private val eventBus: MutableSharedFlow<MederiEvent>,
    /** 会话标题快照来源；纯内存/测试可省略，此时标题退化为 sessionId。 */
    private val sessionStore: SessionStore? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * 新建条目。title trim 后空白抛 [MederiStateException]。
     * 自动 append 一条创建基线修订（note「创建条目：<title>」，changedFields = ["title"]）。
     */
    suspend fun create(
        projectId: String,
        type: RequirementType,
        title: String,
        summary: String,
        detail: String,
        status: RequirementStatus,
        sessionId: String,
    ): Requirement {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            throw MederiStateException("需求标题不能为空")
        }
        validatePrdSections(type, detail)
        val now = clock()
        val id = "req-" + UUID.randomUUID().toString().take(8)
        val requirement = Requirement(
            id = id,
            projectId = projectId,
            type = type,
            title = trimmedTitle,
            summary = summary,
            detail = detail,
            status = status,
            createdAt = now,
            updatedAt = now,
        )
        val withSession = mergeSessionRecord(requirement, sessionId, SessionRole.MAINTAINED_INFO)
        store.insert(withSession)
        store.insertRevision(
            id,
            RequirementRevision(
                requirementId = id,
                revisionNote = "创建条目：$trimmedTitle",
                createdAt = now,
                changedFields = listOf("title"),
            ),
        )
        emitChanged(sessionId, projectId)
        return withSession
    }

    /**
     * 更新条目（全量字段）。强制修订门禁：
     * - revisionNote trim 后空白抛 [MederiStateException]。
     * - 条目不存在抛 [NoSuchElementException]。
     * - 比对旧/新无实际变更（changedFields 为空）抛 [MederiStateException] 拒绝。
     *
     * updatedAt 刷新、createdAt 不变。
     */
    suspend fun update(
        requirement: Requirement,
        revisionNote: String,
        sessionId: String,
    ): Requirement {
        val trimmedNote = revisionNote.trim()
        if (trimmedNote.isEmpty()) {
            throw MederiStateException("修订说明必填：把什么改为什么、为什么改")
        }
        val existing = store.get(requirement.id)
            ?: throw NoSuchElementException("Requirement not found: ${requirement.id}")
        // 只改 status/title（或 detail 未变）不触发 PRD 校验；BUG 卡在校验函数内豁免。
        if (existing.detail != requirement.detail) {
            validatePrdSections(requirement.type, requirement.detail)
        }
        // 进入 DONE 的两条写路径（AI update / UI updateStatus）统一在此清空旧裁决：
        // 验收=用户裁决，改动后的 DONE 卡必须重新人工验收。
        val normalized = if (requirement.status == RequirementStatus.DONE) {
            requirement.copy(review = null)
        } else requirement
        val now = clock()
        val toUpdate = mergeSessionRecord(normalized, sessionId, SessionRole.MAINTAINED_INFO).copy(
            createdAt = existing.createdAt,
            updatedAt = now,
        )
        val changedFields = deriveChangedFields(existing, toUpdate)
        if (changedFields.isEmpty()) {
            throw MederiStateException("无实际变更：拒绝无意义修订")
        }
        store.update(toUpdate)
        store.insertRevision(
            requirement.id,
            RequirementRevision(
                requirementId = requirement.id,
                revisionNote = trimmedNote,
                createdAt = now,
                changedFields = changedFields,
            ),
        )
        emitChanged(sessionId, toUpdate.projectId)
        return toUpdate
    }

    /**
     * 仅更新状态。同 [update] 的修订门禁；无实际变更（状态未变）抛 [MederiStateException]。
     * changedFields 含 "status"。
     */
    suspend fun updateStatus(
        requirementId: String,
        newStatus: RequirementStatus,
        revisionNote: String,
        sessionId: String,
    ): Requirement {
        val trimmedNote = revisionNote.trim()
        if (trimmedNote.isEmpty()) {
            throw MederiStateException("修订说明必填：把什么改为什么、为什么改")
        }
        val existing = store.get(requirementId)
            ?: throw NoSuchElementException("Requirement not found: $requirementId")
        if (existing.status == newStatus) {
            throw MederiStateException("无实际变更：拒绝无意义修订")
        }
        if (existing.status == RequirementStatus.VOIDED) {
            throw MederiStateException("作废是终态，不可流转；需要重开请新建卡")
        }
        val now = clock()
        val clearedReview = if (newStatus == RequirementStatus.DONE) null else existing.review
        val toUpdate = mergeSessionRecord(
            existing.copy(status = newStatus, review = clearedReview, updatedAt = now),
            sessionId,
            SessionRole.PROCESSED_TASK,
        )
        store.update(toUpdate)
        val changedFields = buildList {
            add("status")
            if (existing.review != clearedReview) add("review")
            if (existing.sessionRecords != toUpdate.sessionRecords) add("sessionRecords")
        }
        store.insertRevision(
            requirementId,
            RequirementRevision(
                requirementId = requirementId,
                revisionNote = trimmedNote,
                createdAt = now,
                changedFields = changedFields,
            ),
        )
        emitChanged(sessionId, existing.projectId)
        return toUpdate
    }

    /**
     * 追加卡片汇报（无计划的直接改动完成后留痕）。title/content trim 后空白抛
     * [MederiValidationException]，不产生任何写入；卡片不存在抛 [MederiNotFoundException]。
     * 自动追加一条修订行（note「report added: <title>」，changedFields=["reports"]）并发变更事件。
     */
    suspend fun addReport(
        cardId: String,
        title: String,
        content: String,
        sessionId: String? = null,
    ): Requirement {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) throw MederiValidationException("汇报标题不能为空")
        val trimmedContent = content.trim()
        if (trimmedContent.isEmpty()) throw MederiValidationException("汇报内容不能为空")
        val existing = store.get(cardId) ?: throw MederiNotFoundException("Requirement not found: $cardId")
        val now = clock()
        val entry = RequirementReportEntry(
            title = trimmedTitle,
            content = trimmedContent,
            createdAt = Instant.ofEpochMilli(now).toString(),
            sessionId = sessionId?.takeIf { it.isNotBlank() },
        )
        val updated = mergeSessionRecord(
            existing.copy(reports = existing.reports + entry, updatedAt = now),
            sessionId.orEmpty(),
            SessionRole.PROCESSED_TASK,
        )
        store.update(updated)
        store.insertRevision(
            cardId,
            RequirementRevision(
                requirementId = cardId,
                revisionNote = "report added: $trimmedTitle",
                createdAt = now,
                changedFields = buildList {
                    add("reports")
                    if (existing.sessionRecords != updated.sessionRecords) add("sessionRecords")
                },
            ),
        )
        emitChanged(sessionId.orEmpty(), existing.projectId)
        return updated
    }

    // ==================== 人工验收（用户裁决，不进 AI 工具面） ====================
    // 仅供 UI 契约（approve/reject）与桌面桥转调；KanbanTools 对 review 只读，不提供 approve/reject 操作。

    /**
     * DONE 卡人工验收通过：仅 DONE 可裁决，其他状态抛 [MederiStateException]。
     * 落 review=APPROVED（验收人 + 时间戳），追加一条修订行（changedFields=["review"]），发变更事件。
     */
    suspend fun approveRequirement(id: String, reviewer: String): Requirement {
        val trimmedReviewer = reviewer.trim()
        if (trimmedReviewer.isEmpty()) {
            throw MederiValidationException("验收人不能为空")
        }
        val existing = store.get(id) ?: throw MederiNotFoundException("Requirement not found: $id")
        if (existing.status != RequirementStatus.DONE) {
            throw MederiStateException("仅 DONE 条目可人工验收")
        }
        val now = clock()
        val approved = existing.copy(
            review = RequirementReview(
                status = "APPROVED",
                reviewer = trimmedReviewer,
                reviewedAt = Instant.ofEpochMilli(now).toString(),
            ),
            updatedAt = now,
        )
        store.update(approved)
        store.insertRevision(
            id,
            RequirementRevision(
                requirementId = id,
                revisionNote = "human review approved",
                createdAt = now,
                changedFields = listOf("review"),
            ),
        )
        emitChanged("", approved.projectId)
        return approved
    }

    /**
     * DONE 卡人工验收驳回：原因空白抛 [MederiValidationException]（不产生任何写入）；
     * 仅 DONE 可裁决；状态回 BACKLOG，review=REJECTED（原因原文入 review 与修订史，可追溯），
     * 追加修订行（note 含 "human review rejected: <reason>"），发变更事件。
     */
    suspend fun rejectRequirement(id: String, reviewer: String, reason: String): Requirement {
        if (reason.isBlank()) {
            throw MederiValidationException("驳回原因必填")
        }
        val trimmedReviewer = reviewer.trim()
        if (trimmedReviewer.isEmpty()) {
            throw MederiValidationException("验收人不能为空")
        }
        val existing = store.get(id) ?: throw MederiNotFoundException("Requirement not found: $id")
        if (existing.status != RequirementStatus.DONE) {
            throw MederiStateException("仅 DONE 条目可人工验收")
        }
        val now = clock()
        val rejected = existing.copy(
            status = RequirementStatus.BACKLOG,
            review = RequirementReview(
                status = "REJECTED",
                reviewer = trimmedReviewer,
                reviewedAt = Instant.ofEpochMilli(now).toString(),
                rejectionReason = reason,
            ),
            updatedAt = now,
        )
        store.update(rejected)
        store.insertRevision(
            id,
            RequirementRevision(
                requirementId = id,
                revisionNote = "human review rejected: $reason",
                createdAt = now,
                changedFields = listOf("status", "review"),
            ),
        )
        emitChanged("", rejected.projectId)
        return rejected
    }

    /** 删除条目并连带删其修订行（原子，见 [RequirementStore.delete]）。条目不存在抛 [NoSuchElementException]。 */
    suspend fun delete(requirementId: String, sessionId: String) {
        val existing = store.get(requirementId)
            ?: throw NoSuchElementException("Requirement not found: $requirementId")
        store.delete(requirementId)
        emitChanged(sessionId, existing.projectId)
    }

    /** 项目下条目概要，updated_at 降序。 */
    suspend fun listSummaries(projectId: String): List<RequirementSummary> =
        store.listByProject(projectId).map { it.toSummary() }

    /** 项目下 DONE 条目概要，updated_at 降序，分页。 */
    suspend fun listDoneSummaries(projectId: String, page: Int, pageSize: Int): List<RequirementSummary> =
        store.listDone(projectId, page, pageSize).map { it.toSummary() }

    /** 按 id 取全量条目（含 summary/detail）；修订记录经 [listRevisions] 独立查。不存在返回 null。 */
    suspend fun getDetail(id: String): Requirement? = store.get(id)

    /** 条目的修订记录，createdAt 升序。 */
    suspend fun listRevisions(requirementId: String): List<RequirementRevision> = store.listRevisions(requirementId)

    /**
     * 生成看板提示词后缀：非 DONE 条目一行摘要 + DONE 计数 footer。
     * 格式与 ArUI Fake 一致（detail 永不进入提示词）。无 open 且无 DONE 时返回空串。
     */
    suspend fun formatOpenKanbanPrompt(projectId: String): String {
        val items = store.listByProject(projectId)
        val open = items.filter { it.status !in setOf(RequirementStatus.DONE, RequirementStatus.VOIDED) }
            .sortedByDescending { it.updatedAt }
        val doneCount = items.count { it.status == RequirementStatus.DONE }
        if (open.isEmpty() && doneCount == 0) {
            return ""
        }
        return buildString {
            open.forEach { item ->
                val summarySuffix = if (item.summary.isNotBlank()) " | ${item.summary}" else ""
                // NONE 的 label 即「无状态」，无需单独分支；痕迹只投影最近一次会话名。
                val latestSession = item.sessionRecords.maxByOrNull { it.updatedAt }
                val sessionSuffix = latestSession?.let { " [最近处理: ${it.title}]" }.orEmpty()
                // 名字在前、ID 括号随附（用户可读性：裸 ID 不知道说的是哪张卡）。
                appendLine("- [${item.type.label}] ${item.title}(${item.id}) | ${item.status.label}$summarySuffix$sessionSuffix")
            }
            if (doneCount > 0) {
                appendLine("另有 $doneCount 个已完成条目（历史详情经 kanban_tool 查询）。")
            }
        }
    }

    private fun emitChanged(sessionId: String, projectId: String) {
        eventBus.tryEmit(
            MederiEvent(
                type = EventType.REQUIREMENTS_CHANGED,
                sessionId = sessionId,
                payload = mapOf("projectId" to projectId),
                timestamp = Instant.now().toString(),
            ),
        )
    }

    /**
     * PRD 五章门禁：REQUIREMENT 卡在 detail 变化时五章必须齐备（BUG 卡豁免）。
     * 缺章一次报全并指路 prd-writing；抛异常前无任何写入（create/update 入口均在落库前调用）。
     */
    private fun validatePrdSections(type: RequirementType, detail: String) {
        if (type != RequirementType.REQUIREMENT) return
        val missing = PrdSectionValidator.missingSections(detail)
        if (missing.isNotEmpty()) {
            throw MederiValidationException(
                "PRD 章节不完整，缺少：${missing.joinToString("、")}。加载 prd-writing 技能后按规范补写。"
            )
        }
    }

    /**
     * 按会话合并处理痕迹：空白 sessionId 原样返回；已有记录取角色并集、标题快照取不到时保留旧值，
     * updatedAt 一律刷新为新记录时间；新会话追加一条。仅此处写 sessionRecords，AI 不手写。
     */
    private suspend fun mergeSessionRecord(
        requirement: Requirement,
        sessionId: String,
        role: SessionRole,
    ): Requirement {
        if (sessionId.isBlank()) return requirement
        val now = clock()
        val freshTitle = sessionStore?.get(sessionId)?.title
        val records = requirement.sessionRecords.toMutableList()
        val index = records.indexOfFirst { it.sessionId == sessionId }
        if (index >= 0) {
            val old = records[index]
            records[index] = old.copy(
                title = freshTitle ?: old.title,
                roles = old.roles + role,
                updatedAt = now,
            )
        } else {
            records.add(
                RequirementSessionRecord(
                    sessionId = sessionId,
                    title = freshTitle ?: sessionId,
                    roles = setOf(role),
                    updatedAt = now,
                ),
            )
        }
        return requirement.copy(sessionRecords = records)
    }

    /** 比对旧/新五个可修订字段 + review/reports/sessionRecords，派生变更字段名列表（顺序固定，便于测试与展示）。 */
    private fun deriveChangedFields(old: Requirement, new: Requirement): List<String> = buildList {
        if (old.title != new.title) add("title")
        if (old.summary != new.summary) add("summary")
        if (old.detail != new.detail) add("detail")
        if (old.status != new.status) add("status")
        if (old.type != new.type) add("type")
        if (old.review != new.review) add("review")
        if (old.reports != new.reports) add("reports")
        if (old.sessionRecords != new.sessionRecords) add("sessionRecords")
    }

    private fun Requirement.toSummary() = RequirementSummary(
        id = id,
        projectId = projectId,
        type = type,
        title = title,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
        review = review,
    )
}
