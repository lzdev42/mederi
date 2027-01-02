package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.Serializable
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.BaselineRecord
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.CheckSpec
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.validationError
import xyz.mederi.plan.Decision
import xyz.mederi.plan.encodeSubtasksWire
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.PlannedChange
import xyz.mederi.plan.SpecChange
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VoidRequestStatus
import xyz.mederi.store.SessionStore
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import xyz.mederi.debug.DebugLog

/**
 * write_plan 参数完整 JSON 结构（全字段 + 空值/类型说明）。
 *
 * 挂在 write_plan 工具描述里防「模型不知道格式」（AGENTS.md §5 不兜底原则：解码层不做
 * 错形矫正，错形由 kotlinx 原生 SerializationException 报错回喂模型自纠；能在源头减少
 * 错形的唯一位置是工具描述）。字段较多、嵌套较深，给一份字段穷尽的结构让模型照抄形状；
 * cases / checkCommand / baselines 内嵌取值示例，说明期望形态互斥与引用方式。
 */
internal val WRITE_PLAN_ARGS_STRUCTURE: String = """
{
  "planId": "",
  "kanbanCardId": "req-12345678",
  "revisionSummary": "",
  "title": "",
  "summary": "",
  "projectContext": "",
  "languageStack": "",
  "businessLogic": "",
  "background": "",
  "problemAnalysis": "",
  "approach": "",
  "expectedOutcome": "",
  "testMethod": "",
  "inScope": [],
  "outScope": [],
  "openQuestions": [],
  "keyDecisions": [
    {"question": "", "choice": "", "rationale": "", "alternatives": []}
  ],
  "changes": [
    {"module": "", "action": "", "filePath": "", "description": "", "rationale": ""}
  ],
  "dataAndParams": [],
  "risks": [],
  "successCriteria": [],
  "architecture": null,
  "researchNotes": "",
  "appendix": null,
  "baselines": [
    {"id": "b1", "flow": "Run the collector on a clean checkout", "measured": "42", "capturedAt": "2026-01-01T00:00:00Z", "conditions": "local JDK 21"}
  ],
  "subtasks": [
    {
      "name": "",
      "planDetail": "",
      "targetFiles": [],
      "decisions": [
        {"question": "", "choice": "", "rationale": "", "alternatives": []}
      ],
      "cases": [
        {"id": "CASE_1", "kind": "DERIVED", "input": "submit id=m-001 twice", "observationSource": "collector stdout JSON", "detects": "duplicate insertion", "expectedExact": "1", "expectedMin": null, "expectedMax": null, "expectedCriteria": null, "baselineId": null, "manual": false},
        {"id": "CASE_2", "kind": "BASELINE", "input": "repeat the measured flow", "observationSource": "collector stdout JSON", "detects": "regression beyond baseline", "expectedExact": null, "expectedMin": "41", "expectedMax": "43", "expectedCriteria": null, "baselineId": "b1", "manual": false},
        {"id": "CASE_3", "kind": "CLARIFIED", "input": "open the rendered page", "observationSource": "collector stdout JSON", "detects": "visual regression", "expectedExact": "stable at 1280px", "expectedMin": null, "expectedMax": null, "expectedCriteria": null, "baselineId": null, "manual": false}
      ],
      "checkCommand": "python3 collector.py",
      "checkCwd": null,
      "checkTimeoutSeconds": null,
      "dependsOn": [],
      "parallelizable": false,
      "appendix": null
    }
  ]
}
""".trimIndent()

/**
 * SPEC_WRITING_GUIDE 已随工具描述 API 文档化（2026-12-18 用户拍板：工具描述只写契约，
 * 不教用法）整体退役——spec 撰写方法论归系统提示词层。生成/修正 spec 的行为契约见
 * GenerateSpecTool description。
 */

class PlanTools(
    private val sessionId: String,
    private val agentMode: AgentMode,
    private val planStore: PlanStore,
    /**
     * 计划审批请求器。AUTONOMOUS 自动批准路径下 [requestApproval] 不可达；
     * APPROVAL 模式下为 null 属装配缺陷，
     * 到达审批路径时报错而非静默批准。
     */
    private val planApprovalRequester: PlanApprovalRequester?,
    private val notebook: Notebook,
    private val eventBus: MutableSharedFlow<MederiEvent>,
    /**
     * 看板卡存在性校验（由 ToolFactory 注入 RequirementManager.getDetail）。默认恒 false：
     * 没有看板能力的装配不得静默接受绑定。
     */
    private val cardExists: suspend (String) -> Boolean = { false },
    /**
     * 会话已激活 skill 的读取入口（生产由 ToolFactory 注入真 SessionStore，读
     * [xyz.mederi.domain.model.Session.activeSkills]；load_skill 也写同一处，故激活后重试即时生效）。
     * null = 本装配没有会话级 skill 激活概念（纯内存/直调单测），无门禁对象可查。
     */
    private val sessionStore: SessionStore? = null,
) {

    @Serializable
    data class DecisionArg(
        @LLMDescription("The question or uncertainty being decided.")
        val question: String = "",
        @LLMDescription("The choice that was made.")
        val choice: String = "",
        @LLMDescription("Why this choice was made.")
        val rationale: String = "",
        @LLMDescription("Other options that were considered (list them as an array).")
        val alternatives: List<String> = emptyList()
    )

    @Serializable
    data class PlannedChangeArg(
        @LLMDescription("Module or component grouping label, e.g. 'core', 'cli', 'ui'. Required.")
        val module: String = "",
        @LLMDescription("Action type: MODIFY, NEW, or DELETE. Required.")
        val action: String = "",
        @LLMDescription("File path to be created or modified. Required.")
        val filePath: String = "",
        @LLMDescription("What specifically changes in this file — not just 'Add X' but 'Add X that does Y, called from Z'. For MODIFY: what exists now and what it becomes.")
        val description: String = "",
        @LLMDescription("Why this change is needed here, and why this approach. Required.")
        val rationale: String = ""
    )

    @Serializable
    data class ContractCaseArg(
        @LLMDescription("Case ID: starts with a letter, then letters/digits/_/- (max 64). Unique in the plan.")
        val id: String = "",
        @LLMDescription("Reference source: DERIVED (from requirements), BASELINE (measured before approval), or CLARIFIED (user-confirmed).")
        val kind: String = "",
        @LLMDescription("The concrete input applied to the program for this case (one observable I/O contract).")
        val input: String = "",
        @LLMDescription("Where the observation is read from (e.g. a named key in collector stdout JSON, an API response field).")
        val observationSource: String = "",
        @LLMDescription("What defect this case detects — the behavior that would be wrong if the expectation fails.")
        val detects: String = "",
        @LLMDescription("Expected shape 1/3: exact scalar value. Machine compares strict string equality. Mutually exclusive with expectedMin/expectedMax and expectedCriteria.")
        val expectedExact: String? = null,
        @LLMDescription("Expected shape 2/3: inclusive numeric lower bound (string, parseable as Double). Use with expectedMax or alone for one-sided Range. Mutually exclusive with expectedExact and expectedCriteria.")
        val expectedMin: String? = null,
        @LLMDescription("Expected shape 2/3: inclusive numeric upper bound (string, parseable as Double). Use with expectedMin or alone for one-sided Range. Mutually exclusive with expectedExact and expectedCriteria.")
        val expectedMax: String? = null,
        @LLMDescription("Legacy-only expected shape (human judgment criteria). New plans must use expectedExact or expectedMin/expectedMax; MANUAL cases are retired. Mutually exclusive with the numeric/exact shapes.")
        val expectedCriteria: String? = null,
        @LLMDescription("Required when kind=BASELINE: ID of a baseline in the plan-level baselines map. The baseline must be captured before approval.")
        val baselineId: String? = null,
        @LLMDescription("Legacy compatibility field for decoding existing plans. Always false for new plans — MANUAL cases are retired; human acceptance lives in kanban review.")
        val manual: Boolean = false
    )

    @Serializable
    data class BaselineRecordArg(
        @LLMDescription("Baseline ID referenced by BASELINE cases (unique in the plan).")
        val id: String = "",
        @LLMDescription("Reproducible measurement flow: how this value was measured on the real system.")
        val flow: String = "",
        @LLMDescription("The measured value, as a string.")
        val measured: String = "",
        @LLMDescription("When the baseline was captured (ISO-8601 timestamp).")
        val capturedAt: String = "",
        @LLMDescription("Optional environment/precondition notes for reproducing the measurement.")
        val conditions: String = ""
    )

    @Serializable
    data class SubtaskArg(
        @LLMDescription("Subtask name (concise action-noun). Required.")
        val name: String = "",
        @LLMDescription(
            "Brief: what this subtask achieves, the approach (how), and which files are touched. " +
                "The user reviews this to understand HOW the subtask will be done before approving. " +
                "Do NOT write the detailed implementation spec here — that is generated AFTER approval " +
                "via generate_spec."
        )
        val planDetail: String = "",
        @LLMDescription("Exact file paths that will be created or modified (list them as an array).")
        val targetFiles: List<String> = emptyList(),
        @LLMDescription("Design decisions resolved during planning this subtask.")
        val decisions: List<DecisionArg> = emptyList(),
        @LLMDescription("REQUIRED. I/O contract cases: at least one per subtask. Collector stdout is one JSON object with a scalar value under each case ID; each case compares its observed scalar with its expected shape (Exact / inclusive Range). Case kinds: DERIVED / BASELINE / CLARIFIED.")
        val cases: List<ContractCaseArg> = emptyList(),
        @LLMDescription("Required single executable ASCII collector command (no prose/CJK) that emits the case JSON.")
        val checkCommand: String = "",
        @LLMDescription("Optional working directory for the check command (relative to project root). Default = project root.")
        val checkCwd: String? = null,
        @LLMDescription("Optional timeout for the check command, in seconds. Default = 30.")
        val checkTimeoutSeconds: Int? = null,
        @LLMDescription("Indices of subtasks this depends on (0-based).")
        val dependsOn: List<Int> = emptyList(),
        @LLMDescription("Whether this can run in parallel with other subtasks.")
        val parallelizable: Boolean = false,
        @LLMDescription("Indices of FAILED subtasks this remediation subtask covers (0-based). Only fill this on remediation subtasks appended via converge_plan; ordinary subtasks leave it empty. Distinct from dependsOn, which is execution order.")
        val remediates: List<Int> = emptyList(),
        @LLMDescription("Optional. Subtask-level technical appendix for reviewers/controllers: current logic, code evidence, root cause, fix preview (pseudo-code or real code), business logic. High information density — no full source dumps, only key code lines + core contradiction + key pseudocode. Leave empty for simple subtasks (new files, mechanical changes). This is the argument version (why), distinct from spec (how).")
        val appendix: String? = null,
    )

    @Serializable
    data class WritePlanArgs(
        @LLMDescription("Optional. Empty = create a new plan (always a fresh plan id; never touches existing plans). Non-empty = update an existing plan in place — to revise the current plan you MUST pass its planId explicitly; only provide fields you want to change, blank/empty fields keep their existing values.")
        val planId: String = "",
        @LLMDescription("Bind this plan to a kanban card. The card MUST really exist (checked before writing). When creating a plan for a card this field is REQUIRED. Omit/empty = no binding; in revision mode empty keeps the current binding.")
        val kanbanCardId: String? = null,
        @LLMDescription("Plan title. Required for new plans.")
        val title: String = "",
        @LLMDescription(
            "ONE sentence for the approval card: what will change and to what end. " +
                "Must NOT duplicate the Goal/Approach content; this is the single-line takeaway for the approval card."
        )
        val summary: String = "",
        @LLMDescription(
            "Project context: GREENFIELD (brand-new project built from zero) or BROWNFIELD " +
                "(iterating an existing codebase). GREENFIELD plans must make the FIRST subtask " +
                "a project bootstrap: module init + dependency manifest (go.mod / package.json / ...)."
        )
        val projectContext: String = "BROWNFIELD",
        @LLMDescription("Language and toolchain with version, e.g. 'Go 1.22', 'Kotlin 2.1 + Gradle 8.10'.")
        val languageStack: String = "",
        @LLMDescription(
            "Optional. Business logic in user-readable terms, no code identifiers: for each key node — " +
                "trigger condition, processing rule (inputs, format, order), failure semantics (what " +
                "counts as failure, retry or not, where the error goes), and result destination."
        )
        val businessLogic: String = "",
        @LLMDescription("Optional. Background context; omit when the task has no distinct background. Empty fields are not rendered in plan.md.")
        val background: String = "",
        @LLMDescription("Optional. What is wrong or what is needed; omit when redundant with the Goal narrative.")
        val problemAnalysis: String = "",
        @LLMDescription("Required. How the change works, at the level a reviewer can validate: what happens, under which conditions, and in which order. Technical identifiers belong in subtasks, not here.")
        val approach: String = "",
        @LLMDescription("Optional. What will be different after; omit when folded into the Goal.")
        val expectedOutcome: String = "",
        @LLMDescription("Optional. Verification approach, rendered as the plan's verification section. Omit for tasks with no verification needs.")
        val testMethod: String = "",
        @LLMDescription("Optional. What this plan will do; omit when scope is obvious from the Goal.")
        val inScope: List<String> = emptyList(),
        @LLMDescription("Out of scope: what this plan will NOT do.")
        val outScope: List<String> = emptyList(),
        @LLMDescription("Legacy compatibility field. Leave empty: resolve all substantive decisions with the user via ask_user before writing a plan.")
        val openQuestions: List<String> = emptyList(),
        @LLMDescription("Key decisions: trade-offs, breaking changes, and rationale.")
        val keyDecisions: List<DecisionArg> = emptyList(),
        @LLMDescription("Proposed changes per module with [MODIFY]/[NEW]/[DELETE] markers. For each file, describe what specifically changes — not just the file name.")
        val changes: List<PlannedChangeArg> = emptyList(),
        @LLMDescription(
            "Optional: data sources read or written (tables, files, endpoints, formats) and new or changed " +
                "parameters with their defaults. Omit entirely if the task touches no data or parameters."
        )
        val dataAndParams: List<String> = emptyList(),
        @LLMDescription("Risks and rollback strategy.")
        val risks: List<String> = emptyList(),
        @LLMDescription("Optional. How to know the whole task is done; completion criteria is primarily carried by Approach + per-subtask verification contracts.")
        val successCriteria: List<String> = emptyList(),
        @LLMDescription("Optional: Mermaid diagram code (without fence) for architecture visualization. Mermaid is the only diagram format the UI renders; do not use PlantUML/DOT or other DSLs.")
        val architecture: String? = null,
        @LLMDescription(
            "Optional. Research conclusions from your investigation (or a researcher sub-agent's report) " +
                "— key findings, patterns, gotchas, architecture notes. Kept in plan.json as the parent's " +
                "memory aid. NOT injected into executor briefings — if executors need this info, put it " +
                "in the spec. Omit when no research was done."
        )
        val researchNotes: String = "",
        @LLMDescription("Optional. Plan-level technical context: cross-subtask shared background, plan-level key decisions/changes/data. Omit when there is no cross-subtask content.")
        val appendix: String? = null,
        @LLMDescription("Subtask list (the skeleton). Required for new plans; in update mode keep empty — subtasks cannot be edited in place, submit a new draft instead. Each subtask must include name, brief intent, targetFiles, at least one I/O contract case, and a checkCommand. Detailed implementation specs are generated after approval via generate_spec.")
        val subtasks: List<SubtaskArg> = emptyList(),
        @LLMDescription("Plan-level baselines captured before approval. Each BASELINE case must reference one existing baseline id; ids must be unique.")
        val baselines: List<BaselineRecordArg> = emptyList(),
        @LLMDescription("Required when revising an existing plan (planId supplied): ONE sentence describing what changed. The change list itself is extracted from the plan.md diff by code — do not write it here.")
        val revisionSummary: String = "",
    )

    /** 卡片关联计划概要：供契约层/UI 转调，不暴露整份 plan.json。 */
    @Serializable
    data class PlanCardSummary(
        val id: String,
        val title: String,
        val summary: String,
        val status: PlanStatus,
        val version: Int,
        val createdAt: String,
    )

    /**
     * 项目下绑定指定看板卡的计划（一卡多计划，含 plans-done / plans-voided 归档与作废）。
     * planStore 本身已按项目隔离，[projectId] 仅用于防错调用；不匹配直接抛异常，不返回空列表冒充"无计划"。
     */
    fun plansForCard(projectId: String, cardId: String): List<PlanCardSummary> =
        plansForCard(planStore, projectId, cardId)

    @Serializable
    data class GenerateSpecArgs(
        @LLMDescription("Plan ID from the approved plan.")
        val planId: String,
        @LLMDescription("Subtask index (0-based) to generate the spec for.")
        val subtaskIndex: Int,
        @LLMDescription(
            "The detailed implementation spec as an ORDERED CHECKLIST: numbered steps (1. 2. 3.), " +
                "each step concrete and independently verifiable, in execution order. The executor " +
                "has NO project context and does NOT guess — the spec is its sole source of " +
                "implementation requirements. Follow the Spec Writing Guide: state modification " +
                "scope (files, anchors), per-file steps (types, signatures, wiring), applicable build/check " +
                "command, execution boundary, and all behavior decisions (branches, edge cases, " +
                "error handling). Translate project rules into concrete actions. Do NOT leave " +
                "decisions as 'handle reasonably' or 'follow existing patterns'. Specs are " +
                "implementation only — do NOT include test-running steps. Supply an applicable compile/build " +
                "command, or state why compilation is inapplicable and give a non-test validation check."
        )
        val spec: String,
        @LLMDescription(
            "REQUIRED when the subtask ALREADY has a spec — i.e. you are correcting it (typically after " +
                "verification showed the spec contradicts reality), not generating it for the first time. " +
                "State why the old spec was wrong; it is kept in the append-only spec audit trail " +
                "(the full old spec text is preserved). Omit on first generation."
        )
        val reason: String = "",
        @LLMDescription("Legacy compatibility field — spec corrections are execution-state writes (no plan revision/archive), so this is neither required nor used. Leave empty.")
        val revisionSummary: String = ""
    )

    private fun buildSubtask(index: Int, st: SubtaskArg) = Subtask(
        index = index,
        name = st.name,
        planDetail = st.planDetail,
        targetFiles = st.targetFiles,
        decisions = st.decisions.map { Decision(it.question, it.choice, it.rationale, it.alternatives.joinToString("; ")) },
        cases = st.cases.map(::toContractCase),
        check = st.checkCommand.takeIf { it.isNotBlank() }?.let {
            CheckSpec(command = it, cwd = st.checkCwd, timeoutSeconds = st.checkTimeoutSeconds)
        },
        dependsOn = st.dependsOn,
        parallelizable = st.parallelizable,
        remediates = st.remediates,
        appendix = st.appendix
    )

    /**
     * 计划类工具 skill 门禁：写操作前检查本会话是否已激活对应 skill（不是本地是否安装）。
     * 未激活抛 [MederiValidationException]，调用栈在落库前终止——计划/spec 零副作用。
     */
    private suspend fun requirePlanSkill(skill: String) {
        val store = sessionStore ?: return
        val activeSkills = store.get(sessionId)?.activeSkills.orEmpty()
        if (skill !in activeSkills) {
            throw MederiValidationException(
                "计划类工具需先加载对应技能：$skill。请先 load_skill(\"$skill\") 加载后重新提交本次调用。"
            )
        }
    }

    inner class WritePlanTool : SimpleTool<WritePlanArgs>(
        argsType = typeToken<WritePlanArgs>(),
        name = ToolName.WRITE_PLAN.value,
        description = "Create a new plan, or revise an existing plan in place. " +
            "Without planId: creates a new plan (fresh id; existing plans are never touched). " +
            "With planId: updates that plan — only provided fields change; blank/empty/null fields keep " +
            "their existing values. Revision requires a one-line revisionSummary, increments the plan " +
            "version, and returns the plan to PENDING_APPROVAL.\n" +
            "Approval semantics: in APPROVAL mode the call suspends until the user approves or rejects; " +
            "in AUTONOMOUS mode it is approved immediately.\n" +
            "Validation on create (all errors returned at once): required fields title/approach/" +
            "languageStack/changes/keyDecisions; every subtask needs name, targetFiles, >=1 contract " +
            "case, and a checkCommand (single ASCII command, no CJK); case ids unique; dependsOn " +
            "indices in range; GREENFIELD plans must make the first subtask project bootstrap.\n" +
            "Contract case format: each case has id, kind (DERIVED|BASELINE|CLARIFIED), input, " +
            "observationSource, detects, and exactly one expected shape — expectedExact (string, " +
            "machine-compared by strict equality) or expectedMin/expectedMax (numbers, closed interval; " +
            "either bound alone = one-sided). Content-free literals (PASS, ALL PASS, BUILD SUCCESSFUL, " +
            "CHECK_PASS, BEHAVIOR_CHECK_PASS) are rejected as expected values. kind=BASELINE requires " +
            "baselineId referencing the plan-level baselines array. checkCommand must print exactly one " +
            "JSON object on stdout mapping case ids to observed scalars — it is executed unconditionally " +
            "by verify_subtask at verification time.\n" +
            "Errors: 'kanban card not found' (kanbanCardId does not exist), 'Cannot revise plan' " +
            "(plan is in terminal status), missing revisionSummary on update, validation failure " +
            "listing every violated item.\n" +
            "Returns: approval flow text (PENDING_APPROVAL) or the plan id with execution guidance " +
            "(auto-approved). Plan files live at projects/<projectId>/plans/<planId>/ — writable only " +
            "through this tool, never by direct file writes.\n" +
            "Full argument structure example: see the WRITE_PLAN_ARGS_STRUCTURE constant in the source."
    ) {
        override suspend fun execute(args: WritePlanArgs): String {
            requirePlanSkill("plan-writing")
            // 绑定卡片必须真实存在；缺看板能力时默认校验恒 false，绝不静默接受假绑定。
            val cardId = args.kanbanCardId?.trim()?.takeIf { it.isNotEmpty() }
            if (cardId != null && !cardExists(cardId)) {
                return "Error: kanban card not found: $cardId"
            }
            if (args.planId.isBlank()) validatePlan(args)?.let { return "Error: $it" }
            // ===== UPDATE MODE =====
            if (args.planId.isNotBlank()) {
                val existing = planStore.load(args.planId)
                    ?: return "Error: Plan not found: ${args.planId}"
                if (existing.sessionId != sessionId || existing.isTerminal)
                    return "Error: Cannot revise plan — status is ${existing.status}."
                if (args.revisionSummary.isBlank())
                    return "Error: revisionSummary is required — one sentence describing what changed."
                if (args.changes.isNotEmpty()) {
                    val changeErrors = validateChanges(args.changes)
                    if (changeErrors.isNotEmpty())
                        return "Error: Plan validation failed — fix ALL of the following items, then retry write_plan once with the complete arguments:\n" +
                            changeErrors.mapIndexed { i, e -> "${i + 1}. $e" }.joinToString("\n")
                }

                // 应用非空字段，blank/empty = 保持原值
                val updated = existing.copy(
                    agentMode = agentMode,
                    kanbanCardId = cardId ?: existing.kanbanCardId,
                    title = args.title.takeIf { it.isNotBlank() } ?: existing.title,
                    summary = args.summary.takeIf { it.isNotBlank() } ?: existing.summary,
                    projectContext = if (args.projectContext.isNotBlank() && args.projectContext.equals("GREENFIELD", ignoreCase = true))
                        xyz.mederi.plan.ProjectContextType.GREENFIELD else existing.projectContext,
                    languageStack = args.languageStack.takeIf { it.isNotBlank() } ?: existing.languageStack,
                    businessLogic = args.businessLogic.takeIf { it.isNotBlank() } ?: existing.businessLogic,
                    background = args.background.takeIf { it.isNotBlank() } ?: existing.background,
                    problemAnalysis = args.problemAnalysis.takeIf { it.isNotBlank() } ?: existing.problemAnalysis,
                    approach = args.approach.takeIf { it.isNotBlank() } ?: existing.approach,
                    expectedOutcome = args.expectedOutcome.takeIf { it.isNotBlank() } ?: existing.expectedOutcome,
                    testMethod = args.testMethod.takeIf { it.isNotBlank() } ?: existing.testMethod,
                    inScope = args.inScope.takeIf { it.isNotEmpty() } ?: existing.inScope,
                    outScope = args.outScope.takeIf { it.isNotEmpty() } ?: existing.outScope,
                    openQuestions = args.openQuestions.takeIf { it.isNotEmpty() } ?: existing.openQuestions,
                    keyDecisions = args.keyDecisions.takeIf { it.isNotEmpty() }?.map { Decision(it.question, it.choice, it.rationale, it.alternatives.joinToString("; ")) } ?: existing.keyDecisions,
                    changes = args.changes.takeIf { it.isNotEmpty() }?.map { PlannedChange(it.module.ifBlank { "core" }, it.action.uppercase(), it.filePath, it.description, it.rationale) } ?: existing.changes,
                    dataAndParams = args.dataAndParams.takeIf { it.isNotEmpty() } ?: existing.dataAndParams,
                    risks = args.risks.takeIf { it.isNotEmpty() } ?: existing.risks,
                    successCriteria = args.successCriteria.takeIf { it.isNotEmpty() } ?: existing.successCriteria,
                    architecture = args.architecture ?: existing.architecture,
                    researchNotes = args.researchNotes.takeIf { it.isNotBlank() } ?: existing.researchNotes,
                    appendix = args.appendix ?: existing.appendix,
                    subtasks = args.subtasks.takeIf { it.isNotEmpty() }?.mapIndexed(::buildSubtask)
                        ?: existing.subtasks,
                    baselines = args.baselines.takeIf { it.isNotEmpty() }
                        ?.let { records -> toBaselines(args.copy(baselines = records)) } ?: existing.baselines
                )

                val submitted = try {
                    planStore.submitDraft(updated, args.revisionSummary)
                } catch (failure: IllegalArgumentException) {
                    return "Error: ${failure.message}"
                } ?: return "Error: could not persist the revision. Load the current version before retrying."
                val saved = submitted.plan
                val planPath = planStore.getPlanAbsolutePath(saved.id)
                    ?: return "Error: plan was updated but plan.md could not be read."
                emitVoidedPlans(eventBus, sessionId, submitted.voidedPlanIds)

                // APPROVAL 模式：正文修订须用户重批（submitDraft 已回退 PENDING_APPROVAL）。
                // AUTONOMOUS 下 submitDraft 已直批为 APPROVED——此时若仍请求批准，会发出一个永远
                // 无法 resolve 的请求（approveDraft 只接受 PENDING_APPROVAL 草案），工具永久挂起、
                // turn 无法结束，会话卡死于「等待执行」（事故：会话 sess_c30c9591 显式修订）。
                if (saved.status == PlanStatus.PENDING_APPROVAL) {
                    return requestApproval(saved, planPath, updated = true)
                }
                notebook.append("## ${Instant.now()} — Plan revised (auto-approved): ${saved.title}")
                emitPlanProgress(saved, "approved")
                return executionGuidance(saved, "Plan updated and auto-approved.")
            }

            val now = Instant.now().atZone(ZoneOffset.UTC)
            val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").format(now)

            val draft = Plan(
                id = "plan_${UUID.randomUUID().toString().take(8)}",
                projectId = planStore.projectId,
                kanbanCardId = cardId,
                title = args.title,
                summary = args.summary,
                projectContext = if (args.projectContext.equals("GREENFIELD", ignoreCase = true))
                    xyz.mederi.plan.ProjectContextType.GREENFIELD
                else xyz.mederi.plan.ProjectContextType.BROWNFIELD,
                languageStack = args.languageStack,
                sessionId = sessionId,
                businessLogic = args.businessLogic,
                background = args.background,
                problemAnalysis = args.problemAnalysis,
                approach = args.approach,
                expectedOutcome = args.expectedOutcome,
                testMethod = args.testMethod,
                inScope = args.inScope,
                outScope = args.outScope,
                openQuestions = args.openQuestions,
                keyDecisions = args.keyDecisions.map { Decision(it.question, it.choice, it.rationale, it.alternatives.joinToString("; ")) },
                changes = args.changes.map { PlannedChange(it.module.ifBlank { "core" }, it.action.uppercase(), it.filePath, it.description, it.rationale) },
                dataAndParams = args.dataAndParams,
                risks = args.risks,
                successCriteria = args.successCriteria,
                architecture = args.architecture,
                researchNotes = args.researchNotes,
                appendix = args.appendix,
                baselines = toBaselines(args),
                subtasks = args.subtasks.mapIndexed(::buildSubtask),
                createdAt = timestamp,
                agentMode = agentMode,
            )

            val submitted = try {
                planStore.submitDraft(draft, args.revisionSummary)
            } catch (failure: IllegalArgumentException) {
                return "Error: ${failure.message}"
            }
            ?: return "Error: could not persist the plan. Check the plan directory before retrying."
            val plan = submitted.plan
            emitVoidedPlans(eventBus, sessionId, submitted.voidedPlanIds)
            DebugLog.data(
                "PlanTools",
                "write_plan executed",
                "planId=${plan.id}, title='${plan.title}', status=${plan.status}"
            )

            if (plan.status == PlanStatus.PENDING_APPROVAL) return requestApproval(plan, submitted.path)
            notebook.append("## ${Instant.now()} — Plan created (auto-approved): ${plan.title}")
            emitPlanProgress(plan, "created")
            return executionGuidance(plan, "Plan created and auto-approved.")
        }

    }

    /**
     * 计划审批请求（write_plan / converge_plan / generate_spec 修正共用）：
     * APPROVAL 模式走 requester 等用户；AUTONOMOUS 模式修订已在 submitDraft 直批为 APPROVED，不会走到这里。
     */
    private suspend fun requestApproval(plan: Plan, path: String, updated: Boolean = false): String {
        val requester = planApprovalRequester
            ?: return "Error: plan approval is not available in this session (autonomous context has no user approval step). " +
                "This state is unexpected — the plan stays PENDING_APPROVAL."
        var activation: PlanStore.PlanLifecycleChange? = null
        val result = requester.request(
            planId = plan.id,
            planPath = path,
            title = plan.title,
            summary = plan.summary,
            subtaskCount = plan.subtasks.size,
            subtasksJson = encodeSubtasksWire(plan.subtasks),
            version = plan.version,
        ) {
            val approved = planStore.approveDraft(plan)
            activation = approved
            approved != null
        }
        if (result.superseded) return "Plan superseded by a newer plan request."
        if (result.failed) {
            return "Error: approval could not be committed — the plan changed since the request (new version pending). " +
                "Load the current version before retrying."
        }
        if (!result.approved) {
            return "Plan remains PENDING_APPROVAL. Respond to the user's latest message. " +
                "Do not retry write_plan now or ask why the draft was not approved."
        }
        val approved = checkNotNull(activation)
        emitVoidedPlans(eventBus, sessionId, approved.voidedPlanIds)
        notebook.append("## ${Instant.now()} — Plan approved: ${plan.title}")
        emitPlanProgress(approved.plan, "approved")
        return executionGuidance(approved.plan, if (updated) "Plan updated and approved." else "Plan approved.")
    }

    private fun executionGuidance(plan: Plan, status: String) = buildString {
        append("$status Plan: ${plan.title} (planId=${plan.id}). ")
        append("Use subagent(SPAWN, planId=..., subtaskIndex=...) to execute subtasks.")
    }

    /**
     * PLAN_PROGRESS 事件：驱动 UI planApprovals 投影表。
     * 四类发射点（create/spawn/verify/converge）经由本函数统一发出，不发各自手拼 payload。
     */
    private suspend fun emitPlanProgress(plan: Plan, action: String, reason: String? = null) {
        val subtasksJson = encodeSubtasksWire(plan.subtasks)
        eventBus.emit(MederiEvent(
            type = EventType.PLAN_PROGRESS,
            sessionId = sessionId,
            payload = mapOf(
                "planId" to plan.id,
                "action" to action,
                "subtasks" to subtasksJson,
                "version" to plan.version.toString(),
            ) + (if (!reason.isNullOrBlank()) mapOf("reason" to reason) else emptyMap()) +
                if (action == "created") buildMap {
                put("title", plan.title)
                put("summary", plan.summary)
                put("planPath", planStore.getPlanAbsolutePath(plan.id).orEmpty())
            } else emptyMap(),
            timestamp = Instant.now().toString()
        ))
    }

    @Serializable
    data class ConvergePlanArgs(
        @LLMDescription("Plan ID to converge.")
        val planId: String,
        @LLMDescription("Remediation subtasks to append. Same structure as write_plan subtasks.")
        val remediationSubtasks: List<SubtaskArg>,
        @LLMDescription("REQUIRED: ONE sentence describing why these remediation subtasks are appended. The change list is extracted from the plan.md diff by code — do not write it here.")
        val revisionSummary: String = ""
    )

    inner class ConvergePlanTool : SimpleTool<ConvergePlanArgs>(
        argsType = typeToken<ConvergePlanArgs>(),
        name = ToolName.CONVERGE_PLAN.value,
        description = "Append remediation subtasks to an existing plan (this session's, non-terminal). " +
            "Append-only: existing subtasks keep their indices; new ones are added at the end. " +
            "Parameters: planId, remediationSubtasks (>=1, same shape as write_plan subtasks incl. " +
            "cases + checkCommand), revisionSummary (required, one line). " +
            "Remediation subtasks should declare the indices of the FAILED subtasks they cover via " +
            "remediates (distinct from dependsOn, which is execution order). " +
            "The revision increments the plan version; in APPROVAL mode the plan returns to " +
            "PENDING_APPROVAL for re-approval, in AUTONOMOUS mode it is approved immediately. " +
            "Returns the appended subtask index range. Errors: plan not found, wrong session, " +
            "terminal status, empty remediationSubtasks, blank revisionSummary."
    ) {
        override suspend fun execute(args: ConvergePlanArgs): String {
            requirePlanSkill("plan-writing")
            val plan = planStore.load(args.planId)
                ?: return "Error: Plan not found: ${args.planId}"
            // converge 对新旧格式计划均开放（2026-12-09 用户方向：计划可修改，补救回路是设计内路径；
            // Phase 2 将为所有计划编辑补正式修订记录）。仅会话归属不符才拒绝。
            if (plan.sessionId != sessionId)
                return "Error: this plan does not belong to the current session."
            if (args.remediationSubtasks.isEmpty())
                return "Error: Must provide at least one remediation subtask."
            if (args.revisionSummary.isBlank())
                return "Error: revisionSummary is required — one sentence describing this remediation."

            val nextIndex = plan.subtasks.size
            val newSubtasks = args.remediationSubtasks.mapIndexed { i, st ->
                buildSubtask(nextIndex + i, st)
            }

            // 与 write_plan 同一修订写入链：同 ID 原地、指纹变化则 version+1 + 修订档 + 重批。
            val submitted = try {
                planStore.submitDraft(plan.copy(subtasks = plan.subtasks + newSubtasks), args.revisionSummary)
            } catch (failure: IllegalArgumentException) {
                return "Error: ${failure.message}"
            } ?: return "Error: could not persist the revision. Load the current version before retrying."
            val updatedPlan = submitted.plan

            // APPROVAL 模式：补救追加=正文修订，须用户重批（与 write_plan 修订同一审批口径）。
            if (updatedPlan.status == PlanStatus.PENDING_APPROVAL) {
                return requestApproval(updatedPlan, submitted.path, updated = true)
            }

            val passed = updatedPlan.subtasks.count { it.status == SubtaskStatus.COMPLETED }
            val failed = updatedPlan.subtasks.count { it.status == SubtaskStatus.FAILED }
            val pending = updatedPlan.subtasks.count { it.status == SubtaskStatus.PENDING }
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_PROGRESS,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to args.planId,
                    "action" to "converged",
                    "appendedCount" to args.remediationSubtasks.size.toString(),
                    "totalSubtasks" to updatedPlan.subtasks.size.toString(),
                    "passed" to passed.toString(),
                    "failed" to failed.toString(),
                    "pending" to pending.toString()
                ),
                timestamp = Instant.now().toString()
            ))

            return "Converged: ${args.remediationSubtasks.size} remediation subtasks appended " +
                "(indices $nextIndex..${nextIndex + newSubtasks.size - 1}). " +
                "Use subagent(SPAWN, planId=..., subtaskIndex=...) to execute."
        }
    }

    @Serializable
    data class VoidPlanArgs(
        @LLMDescription("REQUIRED: ID of this session's non-terminal plan to void (from write_plan / query_plans).")
        val planId: String,
        @LLMDescription("REQUIRED: one sentence explaining why the plan is voided (superseded / obsolete / bound kanban card terminal / duplicate). Recorded on the voided plan.")
        val reason: String,
    )

    /**
     * 作废本会话非终态计划：AUTONOMOUS 立即生效留痕；APPROVAL 持久挂起待批
     * （voidReason 落盘 + PLAN_VOID_REQUESTED 事件，不复用 PENDING_APPROVAL 以免被 approveDraft 误消费）。
     */
    inner class VoidPlanTool : SimpleTool<VoidPlanArgs>(
        argsType = typeToken<VoidPlanArgs>(),
        name = ToolName.VOID_PLAN.value,
        description = "Void a non-terminal plan that is no longer valid (superseded by another plan, " +
            "obsolete, bound to a kanban card already in terminal status, or created as a duplicate). " +
            "Parameters: planId (required, this session's plan), reason (required, ONE sentence explaining why; " +
            "recorded on the voided plan). " +
            "In AUTONOMOUS mode the void takes effect immediately: status VOIDED, archived under plans-voided/, " +
            "reason and voidedAt recorded, plus a PLAN_PROGRESS(voided) event with the reason. " +
            "In APPROVAL mode the void does NOT take effect yet: the reason is persisted as pending and a " +
            "PLAN_VOID_REQUESTED event awaits user approval; the plan keeps its current status until resolved. " +
            "Errors: plan not found, plan does not belong to the current session, blank reason, terminal status " +
            "(COMPLETED / VOIDED)."
    ) {
        override suspend fun execute(args: VoidPlanArgs): String {
            val plan = planStore.load(args.planId)
                ?: return "Error: Plan not found: ${args.planId}"
            if (plan.sessionId != sessionId)
                return "Error: this plan does not belong to the current session."
            if (args.reason.isBlank())
                return "Error: reason is required — one sentence explaining why this plan is voided."
            if (plan.isTerminal)
                return "Error: Cannot void plan — status is ${plan.status}."
            val reason = args.reason.trim()

            if (agentMode == AgentMode.AUTONOMOUS) {
                val voided = planStore.voidPlanById(plan.id, reason)
                    ?: return "Error: Cannot void plan — status is ${plan.status}."
                emitPlanProgress(voided, "voided", reason)
                notebook.append("## ${Instant.now()} — Plan voided: ${voided.id} (${voided.title}) — $reason")
                return "Plan voided: ${voided.id} (${voided.title}). Reason: $reason"
            }

            // APPROVAL：不复用 PENDING_APPROVAL（会与草案审批混淆、被 approveDraft 误消费），
            // 仅把待批作废理由落盘，发 PLAN_VOID_REQUESTED；用户批准后由 TurnExecutor.resolveVoidRequest 生效。
            val updated = planStore.updatePlan(plan.id) { current ->
                if (current.sessionId != sessionId || current.isTerminal) null
                else current.copy(voidReason = reason, voidRequestStatus = VoidRequestStatus.PENDING)
            } ?: return "Error: Cannot void plan — status is ${plan.status}."
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_VOID_REQUESTED,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to updated.id,
                    "reason" to reason,
                    "awaitingApproval" to "true",
                ),
                timestamp = Instant.now().toString()
            ))
            return "Void requested for plan ${updated.id} (${updated.title}) — awaiting user approval. " +
                "Reason: $reason. The plan remains ${updated.status} until the user resolves the request."
        }
    }

    @Serializable
    data class WriteLogArgs(
        @LLMDescription("Log entry content.")
        val entry: String
    )

    inner class WriteLogTool : SimpleTool<WriteLogArgs>(
        argsType = typeToken<WriteLogArgs>(),
        name = ToolName.WRITE_LOG.value,
        description = "Append an entry to the work log (.mederi/notebook.md). Use this to record decisions, findings, and important events."
    ) {
        override suspend fun execute(args: WriteLogArgs): String {
            val timestamp = Instant.now().toString()
            val ok = notebook.append("## $timestamp — Log entry\n${args.entry}")
            return if (ok) "Logged." else "Error: no writable .mederi directory; log entry not persisted."
        }
    }

    /**
     * generate_spec：计划批准后，为单个子任务派生可执行 Spec。
     *
     * 语义定稿（2026-12-11）：spec 是批准计划之后才生成的执行依据（给子代理看的 HOW），
     * 不是给人审批的对象、不属于计划正文。修正 spec = 纯执行态写入，只追加审计留痕
     * （specChanges 完整保存新旧 spec + reason），永不翻版本、永不落修订档、永不触发计划重批。
     * 只有契约（cases/checkCommand）变更才必须 write_plan 重批。
     *
     * 分层语义（docs/sandbox-plan.md / AGENTS.md §5.5）：
     * - Plan（批准前）= WHAT：意图级骨架，用户审的是这个
     * - Spec（批准后）= HOW：对照真实代码写函数签名/数据结构/边界情况——
     *   此时计划已定、前序子任务已有产出，spec 天然贴地，不存在"写着写着过期"
     * - spawn_agent 只能按已存在的 Spec 执行（硬保证），发现 spec 与现实矛盾
     *   → 重新 generate_spec 修正（append-only：完整旧 spec 留存 reason 后写入 specChanges）→ 重执行
     */
    inner class GenerateSpecTool : SimpleTool<GenerateSpecArgs>(
        argsType = typeToken<GenerateSpecArgs>(),
        name = ToolName.GENERATE_SPEC.value,
        description = "Store the implementation spec for ONE subtask of an APPROVED (or IN_PROGRESS) plan. " +
            "Parameters: planId (required), subtaskIndex (0-based, must be in range and not COMPLETED), " +
            "spec (required, non-empty), reason (required only when overwriting an existing spec).\n" +
            "Alignment gate enforced on write: the spec must reference this subtask's contract case ids, " +
            "and every test class named in its checkCommand (--tests '<class>') must appear verbatim in " +
            "the spec. Misaligned specs are rejected with an error.\n" +
            "Overwriting an existing spec requires reason; the full old spec text is preserved in the " +
            "append-only audit trail (specChanges), and the previous revision log (each past reason) is " +
            "returned with the result.\n" +
            "Returns: 'Spec saved for Subtask <index> (<name>)' plus the revision log when correcting.\n" +
            "Errors: plan not found / wrong status, subtask index out of range, subtask COMPLETED " +
            "(use converge_plan), empty spec, missing reason on correction, alignment-gate rejection.\n" +
            "The stored spec is the sole input subagent(SPAWN, planId, subtaskIndex) executes."
    ) {
        override suspend fun execute(args: GenerateSpecArgs): String {
            requirePlanSkill("spec-writing")
            val plan = planStore.load(args.planId)
                ?: return "Error: Plan not found: ${args.planId}"
            if (plan.sessionId != sessionId || (plan.status != PlanStatus.APPROVED && plan.status != PlanStatus.IN_PROGRESS))
                return "Error: Plan ${plan.id} is ${plan.status}. Specs can only be generated for an approved plan."
            val st = plan.subtasks.getOrNull(args.subtaskIndex)
                ?: return "Error: Subtask index ${args.subtaskIndex} out of range (0..${plan.subtasks.size - 1})."
            if (st.status == SubtaskStatus.COMPLETED)
                return "Error: Subtask ${args.subtaskIndex} is COMPLETED. Use converge_plan to append new work instead."
            if (args.spec.isBlank())
                return "Error: spec must not be empty."
            // 修正（覆盖既有 spec）必须给 reason：严格 append-only 要求每次修正留痕，
            // 且完整旧 spec 文本会被保存（SpecChange.oldSpec），信息零销毁。
            val isCorrection = !st.spec.isNullOrBlank()
            if (isCorrection && args.reason.isBlank())
                return "Error: subtask ${args.subtaskIndex} already has a spec — you are CORRECTING it, " +
                    "not generating it. Pass reason=<why the old spec was wrong>. " +
                    "The old spec text is preserved in the append-only audit trail (specChanges)."

            // 对齐门禁（写入前）：spec 必须引用本子任务的契约 case ID（词边界，避免子串误命中），
            // 且 checkCommand 里 --tests '<类名>' 的类名必须在 spec 中原样出现。caseIds 为空的
            // legacy 子任务跳过 case 校验，只校验 --tests 类名。守住 spec 不被错配到别的子任务。
            val caseIds = st.cases.map { it.id }
            val expectedTestClass = st.check?.command?.let { command ->
                Regex("--tests\\s+['\"]?([A-Za-z0-9_.$]+)").find(command)?.groupValues?.get(1)
            }
            val caseAligned = caseIds.isEmpty() ||
                caseIds.any { id -> Regex("\\b${Regex.escape(id)}\\b").containsMatchIn(args.spec) }
            val testClassAligned = expectedTestClass == null || args.spec.contains(expectedTestClass)
            if (!caseAligned || !testClassAligned) {
                val details = buildList {
                    if (caseIds.isNotEmpty()) add("case IDs: ${caseIds.joinToString(", ")}")
                    if (expectedTestClass != null) add("check command expects $expectedTestClass")
                }.joinToString("; ")
                return "Error: spec content does not align with subtask ${args.subtaskIndex} \"${st.name}\" " +
                    "contract ($details). Did you assign the spec to the wrong subtaskIndex?"
            }

            // Spec 生效值写 Subtask.spec（spawn_agent 读取的真理源）；brief（planDetail）保留不动，
            // 用户批准时看到的内容永不失真。修正 = 追加一条 SpecChange（含完整旧 spec）+ 更新生效值，
            // 不是覆盖销毁（严格 append-only），也不是计划正文修订：不递增版本、不落修订档、不重批。
            // 用 updatePlan 原子写入：工具支持并行调度，同消息多次 generate_spec 时
            // 裸 load→copy→save 会互相覆盖（后写把前写的 spec 恢复成旧值）。
            fun revisedSpecs(p: Plan): Plan = p.copy(
                status = if (p.status == PlanStatus.APPROVED) PlanStatus.IN_PROGRESS else p.status,
                subtasks = p.subtasks.map { s ->
                    if (s.index == args.subtaskIndex) s.copy(
                        status = if (s.status == SubtaskStatus.PENDING) SubtaskStatus.IN_PROGRESS else s.status,
                        spec = args.spec,
                        specChanges = s.specChanges + SpecChange(
                            oldSpec = s.spec,
                            newSpec = args.spec,
                            reason = args.reason,
                            timestamp = Instant.now().toString()
                        )
                    ) else s
                }
            )
            val updated = planStore.updatePlan(args.planId) { p ->
                val current = p.subtasks.getOrNull(args.subtaskIndex) ?: return@updatePlan null
                if (p.sessionId != sessionId || p.isTerminal || p.status == PlanStatus.PENDING_APPROVAL ||
                    current.status == SubtaskStatus.COMPLETED)
                    return@updatePlan null
                if (isCorrection) {
                    // 修正：既有 spec 非空且 reason 已校验；首次生成：spec 必须为空。
                    if (current.spec.isNullOrBlank() || args.reason.isBlank()) return@updatePlan null
                } else if (!current.spec.isNullOrBlank()) return@updatePlan null
                revisedSpecs(p)
            } ?: return "Error: could not persist the spec — the plan may have changed concurrently or is no longer eligible."

            notebook.append(
                "## ${Instant.now()} — Spec generated: Subtask ${args.subtaskIndex} (${st.name})\n"
            )
            val subtasksJson = encodeSubtasksWire(updated.subtasks)
            eventBus.emit(xyz.mederi.domain.model.MederiEvent(
                type = EventType.PLAN_PROGRESS,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to args.planId,
                    "action" to "spec-generated",
                    "subtaskIndex" to args.subtaskIndex.toString(),
                    "subtasks" to subtasksJson
                ),
                timestamp = Instant.now().toString()
            ))
            // 修正时把既有修订日志回给发起修正的 AI：spec 修订日志的真正受众是 AI 自己——
            // 防止上下文压缩后遗忘「为什么改过」而形成 A→B→A 的循环修订。日志与 plan/看板
            // 修订同构：AI 写 reason（为什么改）+ 机制自动留存完整新旧 spec（append-only）。
            val revisionLog = if (isCorrection && st.specChanges.isNotEmpty()) {
                buildString {
                    appendLine()
                    appendLine(
                        "Spec revision log for subtask ${args.subtaskIndex} " +
                            "(older revisions stay in the append-only audit trail; do not re-introduce a reverted approach without stating why):"
                    )
                    st.specChanges.forEachIndexed { index, change ->
                        val reason = change.reason.replace('\r', ' ').replace('\n', ' ').trim()
                            .ifBlank { if (change.oldSpec == null) "(initial generation)" else "(no reason recorded)" }
                        appendLine("- #${index + 1} ${change.timestamp}: $reason")
                    }
                }
            } else ""
            return "Spec saved for Subtask ${args.subtaskIndex} (${st.name}). " +
                "Execute it directly or optionally delegate with planId=${args.planId}, " +
                "subtaskIndex=${args.subtaskIndex}; choose based on total cost and context value. Then verify_subtask." +
                revisionLog
        }
    }

    /**
     * changes 逐项校验（create 与 update 两个路径共用）。
     *
     * 与 DTO 全字段默认值化配套：字段缺漏不再在解码期逐个炸（kotlinx
     * "Field 'rationale' is required ... $.3" 只报第一个，模型需要逐轮猜补——2026-11-09
     * 实测一个 plan 里 7/18 个 change 缺 rationale），而是到这里一次性全部点名
     * （validatePlan 的「fix ALL + retry once」设计）。
     * 校验与原解码期必填语义严格对齐：缺失与空白同等报错（DTO 默认值化后两者不可区分），不留静默通道。
     */
    private fun validateChanges(changes: List<PlannedChangeArg>): List<String> {
        val errors = mutableListOf<String>()
        changes.forEachIndexed { i, c ->
            val label = "Change $i (${c.filePath.ifBlank { "<filePath missing>" }})"
            if (!c.action.uppercase().matches(Regex("MODIFY|NEW|DELETE")))
                errors.add(
                    "$label: action must be MODIFY, NEW, or DELETE (got \"${c.action}\"). " +
                        "Example: {module: \"core\", action: \"NEW\", filePath: \"main.go\", description: \"...\", rationale: \"...\"}."
                )
            if (c.filePath.isBlank())
                errors.add("$label: filePath is required — which file does this change touch?")
            if (c.description.isBlank())
                errors.add("$label: description is required — what specifically changes in this file, not just the file name.")
            if (c.rationale.isBlank())
                errors.add(
                    "$label: rationale is required — why this change is needed here and why this approach." +
                        if (c.action.equals("NEW", ignoreCase = true)) " A [NEW] file must justify why an existing file cannot be modified instead." else ""
                )
        }
        return errors
    }

    /**
     * 计划校验（聚合报错）：一次列出全部问题，模型一轮补齐所有缺失项。
     * 旧的双体系校验（validateAcceptance）已合并进本函数，规则 1/3/4 已删除。
     */
    private fun validatePlan(args: WritePlanArgs): String? {
        val errors = mutableListOf<String>()
        if (args.subtasks.isEmpty())
            errors.add("Plan must contain at least one subtask.")
        if (args.approach.isBlank())
            errors.add("Approach is required: how you will fix/implement it, including business logic.")
        val isGreenfield = args.projectContext.equals("GREENFIELD", ignoreCase = true)
        // 二值不变量校验：只检查"有没有"，不限制"写多少"（篇幅交给提示词约束）
        if (args.keyDecisions.isEmpty())
            errors.add(
                "Key Decisions is required: surface your assumptions and choices explicitly " +
                    "(storage location, formats, algorithms, libraries) instead of burying them in prose."
            )
        if (args.changes.isEmpty())
            errors.add(
                "Changes is required: list every file with [MODIFY]/[NEW]/[DELETE] markers. " +
                    "Every [NEW] file must justify why an existing file cannot be modified instead."
            )
        if (args.languageStack.isBlank())
            errors.add("Language stack is required, e.g. 'Go 1.22', 'Kotlin 2.1 + Gradle 8.10'.")
        errors.addAll(validateChanges(args.changes))
        if (args.title.isBlank())
            errors.add("Title is required — name what will change and to what end.")
        errors.addAll(validateBaselines(args.baselines))
        val baselineIds = args.baselines.map { it.id }.toSet()
        val allCaseIds = args.subtasks.flatMap { it.cases.map { case -> case.id } }
        allCaseIds.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.forEach { id ->
            errors.add("Contract case ID '$id' must be unique in the plan.")
        }
        args.subtasks.forEachIndexed { i, st ->
            if (st.name.isBlank())
                errors.add("Subtask $i: name is required (concise action-noun).")
            errors.addAll(validateSubtaskCases(i, st, baselineIds))
            if (st.targetFiles.isEmpty())
                errors.add("Subtask $i (${st.name}): targetFiles required (which files will be changed?).")
            for (dep in st.dependsOn) {
                if (dep >= args.subtasks.size || dep < 0)
                    errors.add("Subtask $i (${st.name}): dependsOn $dep out of range (0..${args.subtasks.size - 1}).")
            }
        }
        if (isGreenfield) {
            // Greenfield 第一个子任务必须做项目骨架：否则后续子任务产出的代码根本无法编译
            args.subtasks.firstOrNull()?.let { first ->
                val bootstrapHint = first.name + " " + first.planDetail
                val isBootstrap = listOf("bootstrap", "init", "scaffold", "go.mod", "package.json",
                    "build.gradle", "cargo.toml", "pyproject", "module", "skeleton", "骨架", "初始化", "脚手架")
                    .any { bootstrapHint.contains(it, ignoreCase = true) }
                if (!isBootstrap)
                    errors.add(
                        "This plan is GREENFIELD: the FIRST subtask must be project bootstrap — " +
                            "module init + dependency manifest (go.mod / package.json / build.gradle.kts / ...), " +
                            "so later subtasks can build. Name it accordingly (e.g. 'Project bootstrap: go mod init + deps')."
                    )
            }
        }
        if (errors.isEmpty()) return null
        return "Plan validation failed — fix ALL of the following items, then retry write_plan once with the complete arguments:\n" +
            errors.mapIndexed { i, e -> "${i + 1}. $e" }.joinToString("\n")
    }
    companion object {
        /** 项目级只读查询入口：契约层无需构造完整 PlanTools 即可转调。 */
        fun plansForCard(
            planStore: PlanStore,
            projectId: String,
            cardId: String,
        ): List<PlanCardSummary> {
            require(projectId == planStore.projectId) {
                "PlanStore belongs to project ${planStore.projectId}, not $projectId"
            }
            val id = cardId.trim()
            return planStore.allPlansIncludingArchived()
                .filter { it.kanbanCardId == id }
                .map {
                    PlanCardSummary(
                        id = it.id,
                        title = it.title,
                        summary = it.summary,
                        status = it.status,
                        version = it.version,
                        createdAt = it.createdAt,
                    )
                }
                .sortedByDescending { it.createdAt }
        }

        internal suspend fun emitVoidedPlans(
            eventBus: MutableSharedFlow<MederiEvent>, sessionId: String, planIds: List<String>
        ) {
            for (planId in planIds) {
                eventBus.emit(MederiEvent(
                    type = EventType.PLAN_PROGRESS,
                    sessionId = sessionId,
                    payload = mapOf("planId" to planId, "action" to "voided"),
                    timestamp = Instant.now().toString()
                ))
            }
        }

        /** write_plan 工具名（TurnExecutor 据此刻意写或找到挂起的计划工具调用）。 */
        val PLAN_TOOL = ToolName.WRITE_PLAN.value

        /**
         * ContractCaseArg → ContractCase（跨代理绑定契约的最终字段映射）：
          * id/kind/input/observationSource/detects 原样；manual 原样（legacy 字段，新计划恒 false）；baselineId 原样（空白 → null）；
         * expectedExact → Expected.Exact；expectedMin/expectedMax 任一非空 → Expected.Range（字符串解析为 Double）；
         * expectedCriteria → Expected.Criteria。形态冲突由 [validateContractCaseArg] 先点名拒绝。
         */
        internal fun toContractCase(arg: ContractCaseArg): ContractCase {
            val kind = runCatching { CaseKind.valueOf(arg.kind.trim().uppercase()) }
                .getOrDefault(CaseKind.DERIVED)
            val expected = when {
                !arg.expectedExact.isNullOrBlank() -> Expected.Exact(arg.expectedExact)
                !arg.expectedMin.isNullOrBlank() || !arg.expectedMax.isNullOrBlank() -> Expected.Range(
                    min = arg.expectedMin?.takeIf { it.isNotBlank() }?.toDoubleOrNull(),
                    max = arg.expectedMax?.takeIf { it.isNotBlank() }?.toDoubleOrNull()
                )
                !arg.expectedCriteria.isNullOrBlank() -> Expected.Criteria(arg.expectedCriteria)
                else -> Expected.Exact("") // 校验期必报错；转换本身不抛异常以保留聚合报错
            }
            return ContractCase(
                id = arg.id,
                kind = kind,
                input = arg.input,
                observationSource = arg.observationSource,
                expected = expected,
                baselineId = arg.baselineId?.takeIf { it.isNotBlank() },
                detects = arg.detects,
                manual = arg.manual
            )
        }

        internal fun toBaselines(args: WritePlanArgs): Map<String, BaselineRecord> =
            args.baselines.associate { record ->
                record.id to BaselineRecord(record.id, record.flow, record.measured, record.capturedAt, record.conditions)
            }

        /** 计划级基线逐项校验（id 唯一 + 必填字段）。 */
        internal fun validateBaselines(baselines: List<BaselineRecordArg>): List<String> {
            val errors = mutableListOf<String>()
            baselines.groupingBy { it.id }.eachCount().filter { it.value > 1 }.keys.forEach { id ->
                errors.add("Baseline id '$id' must be unique in the plan.")
            }
            baselines.forEach { b ->
                val label = "Baseline ${b.id.ifBlank { "<unnamed>" }}"
                if (b.id.isBlank()) errors.add("$label: id is required.")
                if (b.flow.isBlank()) errors.add("$label: flow is required — describe the reproducible measurement.")
                if (b.measured.isBlank()) errors.add("$label: measured is required — the observed baseline value.")
                if (b.capturedAt.isBlank()) errors.add("$label: capturedAt is required — when the baseline was measured.")
            }
            return errors
        }

        /** 单条 ASCII 命令门禁：CJK 散文拒绝（沿用旧 verification 报错文案）。 */
        internal fun validateCheckCommand(command: String): String? =
            if (command.any { it.code in 0x4E00..0x9FFF })
                "checkCommand 必须是单条可执行命令（ASCII），不能是散文描述。示例：`python3 -c 'assert 1+1==2'`。"
            else null

        /** 单个契约用例：形态互斥 / kind / 形态与 kind 配套 / 基线存在性 / 逐字段点名。 */
        internal fun validateContractCaseArg(
            arg: ContractCaseArg,
            baselineIds: Set<String> = emptySet()
        ): String? {
            val id = arg.id.ifBlank { "<unnamed>" }
            val kind = runCatching { CaseKind.valueOf(arg.kind.trim().uppercase()) }.getOrElse {
                return "case '$id': kind must be DERIVED|BASELINE|CLARIFIED (got '${arg.kind}'). $MANUAL_CASE_RETIRED"
            }
            val shapes = buildList {
                if (!arg.expectedExact.isNullOrBlank()) add("expectedExact")
                if (!arg.expectedMin.isNullOrBlank() || !arg.expectedMax.isNullOrBlank()) add("expectedMin/expectedMax")
                if (!arg.expectedCriteria.isNullOrBlank()) add("expectedCriteria")
            }
            if (shapes.size > 1)
                return "case '$id': expected shapes are mutually exclusive — got $shapes; " +
                    "use exactly one of expectedExact / expectedMin-expectedMax / expectedCriteria"
            if (shapes.isEmpty())
                return "case '$id': one expected shape is required " +
                    "(expectedExact / expectedMin-expectedMax / expectedCriteria)"
            if (kind == CaseKind.BASELINE && arg.baselineId.isNullOrBlank())
                return "case '$id': kind=BASELINE requires a non-blank baselineId"
            if (!arg.baselineId.isNullOrBlank() && arg.baselineId !in baselineIds)
                return "case '$id': baselineId '${arg.baselineId}' not found in plan baselines"
            listOf("expectedMin" to arg.expectedMin, "expectedMax" to arg.expectedMax).forEach { (field, value) ->
                if (!value.isNullOrBlank() && value.toDoubleOrNull() == null)
                    return "case '$id': $field='$value' must be parseable as Double"
            }
            return toContractCase(arg).validationError()
        }

        /** 每子任务 cases ≥1、checkCommand 必填；2026-12-12 终裁：MANUAL case 一律拒绝（存量解码容错保留）。 */
        internal fun validateSubtaskCases(
            index: Int,
            st: SubtaskArg,
            baselineIds: Set<String> = emptySet()
        ): List<String> {
            val label = "Subtask $index (${st.name.ifBlank { "<unnamed>" }})"
            val errors = mutableListOf<String>()
            if (st.cases.isEmpty()) {
                errors.add("$label: cases is empty — needs at least one concrete I/O contract case.")
            } else {
                st.cases.forEach { case ->
                    if (case.kind.equals("MANUAL", ignoreCase = true))
                        errors.add("$label - case '${case.id}': $MANUAL_CASE_RETIRED")
                    validateContractCaseArg(case, baselineIds)?.let { errors.add("$label - $it") }
                }
            }
            if (st.checkCommand.isBlank())
                errors.add("$label: checkCommand is required — a single ASCII command emitting one JSON object of case observations.")
            else validateCheckCommand(st.checkCommand)?.let { errors.add("$label: $it") }
            return errors
        }

        /** 2026-12-12 用户终裁：签认退役，人工验收归看板；MANUAL 只保留存量 plan.json 解码容错。 */
        const val MANUAL_CASE_RETIRED =
            "MANUAL cases are retired; use DERIVED/BASELINE/CLARIFIED — human acceptance lives in kanban review (2026-12-12 user decision)"

        /**
         * 用户在有计划待批准时直接继续对话的中性结果语料（非批准、非拒绝、非作废）。
         *
         * 这是三条硬规则之一"用户直接回复 ≠ 拒绝"的落库文本：TurnExecutor 在用户继续对话时
         * 把这条作为 write_plan 的 ToolResult 写入历史，让下一轮 AI 视图无悬空 tool call，
         * 并明确"计划仍 PENDING_APPROVAL、用户只是继续了对话"——绝不引导模型追问为什么没批准。
         */
        const val USER_REPLIED_NEUTRAL =
            "User did not approve or reject the plan; they continued the conversation. " +
            "The plan stays PENDING_APPROVAL — respond to their message, do not ask why."
    }

}
