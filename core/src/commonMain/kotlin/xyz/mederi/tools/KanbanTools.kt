package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementSummary
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.kanban.RequirementManager

/**
 * 需求看板工具（kanban_tool，单工具多操作，照 browser 工具模式）。
 *
 * 操作枚举：list / get / list_done / add / update / report——**无 delete**（删除仅 UI 人工操作，用户硬性要求；
 * AI 请求 delete 时返回错误说明，列出全部合法操作）。report = 直接改动（无计划）完成后的必有留痕。
 *
 * projectId 由装配层（ToolFactory）从当前 session.projectId 隐式注入，不向 AI 暴露 projectId 参数。
 * 概要/详情分层：list 只出概要（不含 summary/detail），get 出全量（含 summary/detail/修订记录）。
 *
 * 错误处理惯例：非法参数 / 门禁拒绝一律返回说明性文本（AI 自纠），不抛异常炸 turn。
 * 修订门禁的工具层硬校验：update 的 revisionNote 缺失/空白时直接返回错误说明，不落库（Store 无修订行）；
 * Manager 层的门禁（无实际变更拒绝等）抛出的异常同样被捕获转成错误说明。
 *
 * 人工验收（review）= 用户裁决，不进 AI 工具面：本工具仅只读暴露 review 状态/驳回原因，
 * 操作枚举无 approve/reject；通过/驳回只走 UI 契约与桌面桥。
 */
class KanbanTools(
    private val projectId: String,
    private val manager: RequirementManager,
) {

    companion object {
        private val OPS = listOf("list", "get", "list_done", "add", "update", "report")
    }

    @Serializable
    data class KanbanToolArgs(
        @LLMDescription("Operation to perform: list | get | list_done | add | update | report. There is no delete — deletion is a user-only UI action.")
        val operation: String,
        @LLMDescription("Requirement ID (from list output). Required for get and update.")
        val requirementId: String? = null,
        @LLMDescription("Card ID for report (from list output). Required for report.")
        val cardId: String? = null,
        @LLMDescription("Title. Required for add.")
        val title: String? = null,
        @LLMDescription("Report content. Required for report; states what was actually changed and the outcome.")
        val content: String? = null,
        @LLMDescription("One-line summary shown in lists and the tail prompt. Never the full content. Optional for add/update.")
        val summary: String? = null,
        @LLMDescription("Full detail content (spec / repro steps). Never shown in lists. Optional for add/update.")
        val detail: String? = null,
        @LLMDescription("Status: NONE | BACKLOG | IN_PROGRESS | IN_REVIEW | BLOCKED | FAILED | DONE (uppercase). REQUIRED for add; optional for update (null = unchanged).")
        val status: String? = null,
        @LLMDescription("Type: REQUIREMENT | BUG (uppercase). Defaults to REQUIREMENT for add.")
        val type: String? = null,
        @LLMDescription("Required for update. Briefly state WHAT you changed to WHAT and WHY.")
        val revisionNote: String? = null,
        @LLMDescription("Page for list_done (1-based). Default 1.")
        val page: Int? = null,
        @LLMDescription("Page size for list_done. Default 20.")
        val pageSize: Int? = null,
        @LLMDescription("Optional session id recorded with a report. Default empty.")
        val sessionId: String? = null,
    )

    // ==================== 输出 DTO（kotlinx.serialization 编码，禁止手拼 JSON） ====================

    @Serializable
    private data class ListOutput(
        val items: List<ReviewSummaryOutput>,
        val doneCount: Int,
    )

    @Serializable
    private data class PageOutput(
        val items: List<ReviewSummaryOutput>,
        val page: Int,
        val pageSize: Int,
    )

    /** 概要 + 人工验收只读投影：审批状态（NONE/APPROVED/REJECTED）+ 中文标签 + 驳回原因首行。 */
    @Serializable
    private data class ReviewSummaryOutput(
        val id: String,
        val projectId: String,
        val type: RequirementType,
        val title: String,
        val status: RequirementStatus,
        val createdAt: Long,
        val updatedAt: Long,
        val reviewStatus: String = "NONE",
        val reviewLabel: String = "未审批",
        val reviewRejectionReasonFirstLine: String? = null,
    )

    @Serializable
    private data class DetailOutput(
        val requirement: Requirement,
        val revisions: List<RequirementRevision>,
    )

    // ==================== kanban_tool ====================

    inner class KanbanTool : SimpleTool<KanbanToolArgs>(
        argsType = typeToken<KanbanToolArgs>(),
        name = ToolName.KANBAN_TOOL.value,
        description = "Project-level requirement/bug kanban (project memory of requirements and bugs; " +
            "the card, not chat, is the source of truth). Before discussing a new requirement, call list " +
            "to check for an existing card and get its detail; add or update only after the requirement " +
            "has been discussed. Operations: list (summaries only), get (full detail + revision " +
            "history by id), list_done (paged finished items), add (new item), update (modify an item; " +
            "revisionNote is REQUIRED — state what you changed, to what, and why), report (append an " +
            "audit note to a card — a decision, an outcome, or a change made without a plan; cardId/title/" +
            "content). After a direct change with no plan, always leave a report. " +
            "There is no delete — deletion is a user-only UI action; never attempt it. " +
            "Write cards at the business level — who does what under which conditions, the rules and " +
            "the outcome — never file/function/field/call-chain details. " +
            "A REQUIREMENT card's detail has four blocks: One-line requirement, Background and pain, " +
            "Business logic, Acceptance criteria (concrete input -> expected-output scenarios; each " +
            "becomes a plan contract case). A BUG card's detail has four blocks: Reproduction path, " +
            "Expected vs actual, Root cause, Fix acceptance. Write the blocks that apply. " +
            "Advance status honestly: when starting implementation set the card to IN_PROGRESS with a " +
            "revisionNote naming the subtask and scope; on a verify verdict write it to the card, and " +
            "on the final state write back the delivered result (DONE / BLOCKED / FAILED) with the " +
            "evidence location. If a plan is created for a card, keep it aligned with the card detail."
    ) {
        override suspend fun execute(args: KanbanToolArgs): String = when (args.operation.trim()) {
            "list" -> doList()
            "get" -> doGet(args)
            "list_done" -> doListDone(args)
            "add" -> doAdd(args)
            "update" -> doUpdate(args)
            "report" -> doReport(args)
            else -> "Error: unknown kanban operation '${args.operation}'. Valid operations: ${OPS.joinToString(", ")}. " +
                "Deletion is a user-only UI action and is not exposed here."
        }
    }

    /** list：概要数组 + DONE 计数。概要不含 summary/detail；review 只读投影（未审批/已审批/已驳回 + 原因首行）。 */
    private suspend fun doList(): String = runCatching {
        val items = manager.listSummaries(projectId).map { it.toReviewSummaryOutput() }
        Json.encodeToString(ListOutput(items, items.count { it.status == RequirementStatus.DONE }))
    }.getOrElse { "Error: failed to list kanban: ${it.message}" }

    /** get：全量详情（summary/detail）+ 修订记录（note/createdAt/changedFields）。 */
    private suspend fun doGet(args: KanbanToolArgs): String {
        val id = args.requirementId?.trim().orEmpty()
        if (id.isEmpty()) {
            return "Error: get requires requirementId."
        }
        val requirement = runCatching { manager.getDetail(id) }.getOrElse {
            return "Error: failed to get kanban item: ${it.message}"
        } ?: return "Error: kanban item not found: $id. Use operation=list to see valid ids."
        val revisions = manager.listRevisions(id)
        return Json.encodeToString(DetailOutput(requirement, revisions))
    }

    /** list_done：DONE 条目概要，分页。 */
    private suspend fun doListDone(args: KanbanToolArgs): String {
        val page = args.page ?: 1
        val pageSize = args.pageSize ?: 20
        if (page < 1) return "Error: page must be >= 1."
        if (pageSize < 1) return "Error: pageSize must be >= 1."
        return runCatching {
            Json.encodeToString(
                PageOutput(manager.listDoneSummaries(projectId, page, pageSize).map { it.toReviewSummaryOutput() }, page, pageSize)
            )
        }.getOrElse { "Error: failed to list done kanban items: ${it.message}" }
    }

    /** add：title 与 status 必填（status 不再静默缺省 BACKLOG）；type 缺省 REQUIREMENT；返回新建概要（含 id）。 */
    private suspend fun doAdd(args: KanbanToolArgs): String {
        val title = args.title?.trim().orEmpty()
        if (title.isEmpty()) {
            return "Error: add requires a non-blank title."
        }
        // 状态必填：AI 忘填时报错自纠，不静默落 BACKLOG（卡是真理源，初始状态必须由调用方决定）。
        if (args.status.isNullOrBlank()) {
            return "Error: add requires a non-blank status. Valid values: ${RequirementStatus.entries.joinToString(", ") { it.name }}."
        }
        val typeError = validateType(args.type) ?: validateStatus(args.status)
        if (typeError != null) return typeError
        val created = runCatching {
            manager.create(
                projectId = projectId,
                type = parseType(args.type) ?: RequirementType.REQUIREMENT,
                title = title,
                summary = args.summary.orEmpty(),
                detail = args.detail.orEmpty(),
                status = parseStatus(args.status)!!,
                sessionId = "",
            )
        }.getOrElse { return "Error: failed to create kanban item: ${it.message}" }
        return Json.encodeToString(toSummary(created))
    }

    /**
     * update：requirementId + revisionNote 必填（缺失/空白返回错误说明，不落库）；
     * 其余可选字段 null = 不改（copy 时只覆盖非 null 字段）。
     * Manager 门禁（无实际变更等）抛出的异常捕获为错误说明。返回更新后概要。
     */
    private suspend fun doUpdate(args: KanbanToolArgs): String {
        val id = args.requirementId?.trim().orEmpty()
        if (id.isEmpty()) {
            return "Error: update requires requirementId."
        }
        val note = args.revisionNote
        if (note.isNullOrBlank()) {
            return "Error: update requires a non-blank revisionNote — briefly state WHAT you changed to WHAT and WHY."
        }
        val typeError = validateType(args.type) ?: validateStatus(args.status)
        if (typeError != null) return typeError
        val existing = runCatching { manager.getDetail(id) }.getOrElse {
            return "Error: failed to read kanban item: ${it.message}"
        } ?: return "Error: kanban item not found: $id. Use operation=list to see valid ids."
        val merged = existing.copy(
            title = args.title?.trim()?.takeIf { it.isNotEmpty() } ?: existing.title,
            summary = args.summary ?: existing.summary,
            detail = args.detail ?: existing.detail,
            status = parseStatus(args.status) ?: existing.status,
            type = parseType(args.type) ?: existing.type,
        )
        val updated = runCatching { manager.update(merged, note, sessionId = "") }
            .getOrElse { return "Error: kanban update rejected: ${it.message}" }
        return Json.encodeToString(toSummary(updated))
    }

    /**
     * report：cardId/title/content 必填（空白返回错误说明，不落库）；追加汇报 + 修订行，
     * 返回确认及修订史提示（详情经 operation=get 查）。
     */
    private suspend fun doReport(args: KanbanToolArgs): String {
        val cardId = args.cardId?.trim().orEmpty()
        if (cardId.isEmpty()) return "Error: report requires cardId."
        val title = args.title?.trim().orEmpty()
        if (title.isEmpty()) return "Error: report requires a non-blank title."
        val content = args.content?.trim().orEmpty()
        if (content.isEmpty()) return "Error: report requires non-blank content."
        val updated = runCatching {
            manager.addReport(cardId, title, content, args.sessionId.orEmpty())
        }.getOrElse { return "Error: kanban report rejected for card $cardId: ${it.message}" }
        return "Report '$title' added to card ${updated.id}. Revision history updated — use kanban_tool get to inspect it."
    }

    private fun parseType(raw: String?): RequirementType? =
        raw?.trim()?.uppercase()?.let { v -> RequirementType.entries.firstOrNull { it.name == v } }

    /** 解析状态枚举名（含 NONE）；非法/未提供返回 null，由 validateStatus / 调用点决定错误策略。 */
    private fun parseStatus(raw: String?): RequirementStatus? =
        raw?.trim()?.uppercase()?.let { v -> RequirementStatus.entries.firstOrNull { it.name == v } }

    /** 非 null 且非法时返回错误说明；null（未提供）或合法返回 null。 */
    private fun validateType(raw: String?): String? =
        raw?.takeIf { parseType(it) == null }
            ?.let { "Error: invalid type '$it'. Valid values: ${RequirementType.entries.joinToString(", ") { it.name }}." }

    /** 非 null 且不在七枚举（含 NONE）内时返回错误说明；null（未提供）或合法返回 null。 */
    private fun validateStatus(raw: String?): String? =
        raw?.takeIf { parseStatus(it) == null }
            ?.let { "Error: invalid status '$it'. Valid values: ${RequirementStatus.entries.joinToString(", ") { it.name }}." }

    private fun toSummary(r: Requirement) = RequirementSummary(
        id = r.id,
        projectId = r.projectId,
        type = r.type,
        title = r.title,
        status = r.status,
        createdAt = r.createdAt,
        updatedAt = r.updatedAt,
        review = r.review,
    )

    /** 概要 → 列表只读投影；驳回原因只取首行，完整原文仍在 get 详情的 review.rejectionReason。 */
    private fun RequirementSummary.toReviewSummaryOutput() = ReviewSummaryOutput(
        id = id,
        projectId = projectId,
        type = type,
        title = title,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
        reviewStatus = review?.status ?: "NONE",
        reviewLabel = when (review?.status) {
            "APPROVED" -> "已审批"
            "REJECTED" -> "已驳回"
            else -> "未审批"
        },
        reviewRejectionReasonFirstLine = review?.rejectionReason
            ?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() },
    )
}
