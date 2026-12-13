package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.Serializable
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.AcceptanceRun
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.RootCause
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.Expected
import xyz.mederi.plan.asText
import xyz.mederi.plan.encodeSubtasksWire
import xyz.mederi.plan.shapeLabel
import xyz.mederi.plan.VerifyStatus
import xyz.mederi.plan.VerificationResult
import xyz.mederi.plan.AcceptanceVerdict
import xyz.mederi.tools.ShellTools.CommandResult
import java.time.Instant

/** 自动验证命令的三态判定结果：exit 0→PASS；超时→TIMEOUT；非零非超时→FAIL。 */
internal enum class VerifyCommandOutcome { PASS, FAIL, TIMEOUT }

/** 三态判定：exit 0→PASS；超时→TIMEOUT；非零非超时→FAIL。 */
internal fun verifyCommandOutcome(exitCode: Int, timedOut: Boolean): VerifyCommandOutcome = when {
    timedOut -> VerifyCommandOutcome.TIMEOUT
    exitCode == 0 -> VerifyCommandOutcome.PASS
    else -> VerifyCommandOutcome.FAIL
}

/** Delegated-result review discipline migrated from the former system-prompt guide into verify_subtask. */
private val SUBAGENT_REPORT_VERIFICATION = """
# Reviewing Delegated Results

Completion events report claims, not verified success. Judge by machine evidence, in this order:

1. Machine run (sole authority): run verify_subtask — it executes the stored checkCommand
   itself. Its per-case output is the fact. The executor's reported observations are context,
   never evidence; do not compare them or weigh them. The semantic quality of a check is an
   authoring responsibility (the case encodes the acceptance scenario), not a review step.
2. Structural checks on what the executor produced — cheap and mechanical, a few shell lines:
   - Protected files: any content change to the subtask's check scripts, test files, or
     test-config files the check loads (conftest, fixtures, build scripts) is a deterministic
     violation — FAIL directly, no review needed. Judge by content (hash or diff against the
     pre-dispatch state), not by which tool made the change.
   - Heuristic signals (false-positive prone — investigate, do not auto-fail): added
     skip/xfail markers, expected-value literals pasted into source code (ignore trivial
     literals like 0, 1, "ok", empty strings), swallowed exceptions in touched code.
3. Escalation: on a heuristic signal, or when the plan marked the subtask high-risk, dispatch a
   read-only reviewer subagent to inspect the diff instead of reading large diffs into your own
   context. Require each conclusion to cite file:line evidence, and spot-check one or two
   citations yourself — do not swap trusting the executor for trusting the reviewer.

Missing evidence, unresolved blockers, or a hidden SPEC_FEEDBACK mean work remains; read
ReportPath or affected artifacts when the summary is insufficient.

For plan executors, inspect actual sources before handling SPEC_FEEDBACK:
- missing / ambiguous / vs-reality: investigate, resolve the gap, amend via generate_spec(reason=...),
  then execute directly or delegate again using the normal cost judgment.
- When generating multiple specs in one batch, check the (subtaskIndex, subtask name, case ID) triple
  for each one — generate_spec enforces alignment and hard-rejects misaligned specs.
- unsatisfiable: ask_user which requirement wins; never silently change intent.
- compile-blocked: assess scope/semantics, confirm changed decisions with the user if needed,
  then amend the spec before resuming.
For ad-hoc work, resolve blockers against the confirmed assignment without inventing a plan.
""".trimIndent()

/**
 * 验证工具。主代理在子任务执行完成后调用 verify_subtask。
 *
 * **I/O 契约判定**：唯一真理源是 Subtask.cases + Subtask.check。检查命令**无条件执行**
 * （不依赖模型自觉），stdout 必须是 `{"caseId": 标量}` JSON 对象；机器按 Expected
 * （Exact 严格相等 / Range 闭区间含端点）逐 case 比对；2026-12-12 用户终裁：计划层签认退役，
 * 人工验收归看板：
 *
 * 1. exit 非零 / stdout 解析失败 / 比对 FAIL / 观测缺失 → 机器 FAIL，声明的 PASS 不落库
 * 2. 超时 → inconclusive（不存 PASS，也不硬拒——超时可能是缓存未热），不记验证结果
 * 3. 存量全 MANUAL 子任务（或无机器 case）没有命令：直接收口为 COMPLETED，结果注明人工验收归看板
 * 4. 机器判定通过、模型却坚持未通过（矛盾）→ 按未通过记录，标 `machineMismatch`，
 *    并要求主代理**如实告知用户**这是异常态（机器证明预期达成、模型判定不同）
 *
 * **归因两分支**：未通过时必须给 rootCause，判定顺序是硬性的——先对照真实代码确认执行器
 * 是否照 spec 执行（IMPLEMENTATION 错），只有在实现无误时才可归因于计划本身（PLAN 错）。
 * 验证方法对不对是计划的问题，不是验证器的问题。
 *
 * **真实证据落盘**：[VerificationResult.commandOutput]/[VerificationResult.commandExitCode]
 * 存机器真实输出与退出码，与模型自述的 evidence 分开——审计不经模型转述。
 */
class VerifyTools(
    private val sessionId: String,
    private val planStore: PlanStore,
    private val eventBus: MutableSharedFlow<MederiEvent>,
    private val shellTools: ShellTools? = null
) {

    @Serializable
    data class VerifySubtaskArgs(
        @LLMDescription("Plan ID.")
        val planId: String,
        @LLMDescription("Subtask index (0-based).")
        val subtaskIndex: Int,
        @LLMDescription("Verification result: PASS, PARTIAL, or FAIL.")
        val status: String,
        @LLMDescription("What you checked and what you found. Must reference real code or command output, not assumptions.")
        val evidence: String,
        @LLMDescription(
            "Required for PARTIAL/FAIL. Root cause — decide the order STRICTLY: first read the real code and " +
                "confirm whether the executor followed the spec (if it did not → IMPLEMENTATION); only if it " +
                "did → PLAN (the plan's own cases / expectations / collector command is wrong)."
        )
        val rootCause: String? = null,
        @LLMDescription("For FAIL: how to fix. Required when status is FAIL.")
        val remediation: String? = null,
        @LLMDescription("default runs the stored check command in the sandbox. network/off requests one-time user permission for that exact check command; it never changes the stored I/O contract.")
        val sandbox: String = "default"
    )

    inner class VerifySubtaskTool : SimpleTool<VerifySubtaskArgs>(
        argsType = typeToken<VerifySubtaskArgs>(),
        name = ToolName.VERIFY_SUBTASK.value,
        description = "Verifies a subtask against its stored I/O contract cases. The check command is ALWAYS " +
            "executed; it must print exactly one JSON object on stdout mapping case IDs to observed scalar " +
            "values — {\"caseId\": observedScalar, ...}. Only JSON values are observations: exit status, " +
            "success markers and prose are not, and banned expected literals include PASS, ALL PASS, " +
            "BUILD SUCCESSFUL, CHECK_PASS, BEHAVIOR_CHECK_PASS. The machine compares each observed value " +
            "with its approved expectation: Exact requires equality with expectedExact; Range is the closed " +
            "numeric interval [expectedMin, expectedMax]. A timeout is inconclusive, not PASS. Declaring " +
            "PASS while the per-case comparison fails is refused; if the machine verdict differs from your " +
            "FAIL/PARTIAL assessment, report what it established and what it missed (machineMismatch=true). " +
            "Use sandbox=network/off to elevate this exact stored command (never changes the contract). " +
            "Legacy all-MANUAL subtasks are closed as COMPLETED with a kanban-review note. " +
            "Records PASS/PARTIAL/FAIL with a required root cause (IMPLEMENTATION vs PLAN) when " +
            "not passing.\n\n" + SUBAGENT_REPORT_VERIFICATION
    ) {
        override suspend fun execute(args: VerifySubtaskArgs): String {
            val plan = planStore.load(args.planId)
                ?: return "Error: Plan not found: ${args.planId}"
            val subtask = plan.subtasks.getOrNull(args.subtaskIndex)
                ?: return "Error: Subtask index ${args.subtaskIndex} not found (0..${plan.subtasks.size - 1})"

            if (plan.sessionId != sessionId || plan.status !in setOf(PlanStatus.APPROVED, PlanStatus.IN_PROGRESS))
                return "Error: Only this session's approved active plan can be verified."

            // 旧格式守卫：stdout 字面量契约无法按新的 I/O 契约判定，不记录任何验证结果。
            if (subtask.cases.isEmpty()) {
                if (subtask.verification != null)
                    return "Error: legacy plan format (stdout-literal contract) is no longer verifiable — " +
                        "recreate the plan with I/O contract cases (write_plan 新版本)"
                return "Error: This subtask has no I/O contract cases — recreate the plan with write_plan."
            }

            val declaredStatus = try {
                VerifyStatus.valueOf(args.status)
            } catch (e: IllegalArgumentException) {
                return "Error: Invalid status '${args.status}'. Use PASS, PARTIAL, or FAIL."
            }

            val rootCause = args.rootCause?.let {
                try { RootCause.valueOf(it) } catch (e: IllegalArgumentException) { null }
            }

            if (declaredStatus != VerifyStatus.PASS && rootCause == null) {
                return "Error: rootCause is required when status is PARTIAL or FAIL. Use IMPLEMENTATION " +
                    "(the spec said it clearly but the execution did not deliver) or PLAN (the execution " +
                    "matched the spec, but the plan's cases/expectations/collector are wrong). " +
                    "Decide in this order, strictly: first confirm against the real code that the executor " +
                    "followed the spec; only if it did may you attribute the failure to the plan."
            }

            if (declaredStatus == VerifyStatus.FAIL && args.remediation.isNullOrBlank()) {
                return "Error: remediation is required when status is FAIL."
            }

            // 检查命令无条件执行（2026-09-24 起）：exit 码 + stdout JSON 的逐 case 比对是机器判据。
            // 缺命令/无 shell 属配置故障，记为 BLOCKED 而非模型判断；超时属 inconclusive。
            val verifyCmd = subtask.check?.command?.takeIf { it.isNotBlank() }
            var blocked: String? = when {
                verifyCmd == null -> "The approved collector command is missing."
                shellTools == null -> "The shell runner is unavailable."
                else -> null
            }
            val autoVerify: CommandResult? = if (verifyCmd != null && blocked == null) {
                val shell = checkNotNull(shellTools)
                try {
                    shell.runCommand(
                        verifyCmd,
                        subtask.check?.timeoutSeconds ?: 30,
                        subtask.check?.cwd,
                        args.sandbox,
                        "verify_subtask"
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    blocked = "Collector could not execute: ${failure.message}"
                    null
                }
            } else null
            if (autoVerify?.timedOut == true) blocked = "Collector timed out."

            val acceptanceRun = AcceptanceRun.evaluate(
                subtask.cases,
                autoVerify?.output.orEmpty(),
                autoVerify?.takeUnless { it.timedOut }?.exitCode,
                blocked
            ).copy(
                executionNotes = listOfNotNull(args.evidence.takeIf { it.isNotBlank() }, args.remediation)
                    .joinToString("\n").take(8000)
            )

            // 2026-12-12 用户终裁：签认退役，人工验收归看板。存量全 MANUAL（或无机器 case）
            // 子任务不再挂在机器上等人签认，verify 直接收口为 COMPLETED 并如实标注 legacy。
            val machineCases = subtask.cases.filterNot { it.manual }
            if (machineCases.isEmpty()) {
                val legacyNotice =
                    "legacy manual subtask — human acceptance lives in kanban review (2026-12-12); " +
                        "2026-12-12 用户终裁：签认退役，人工验收归看板"
                val legacyRun = AcceptanceRun(
                    id = java.util.UUID.randomUUID().toString(),
                    timestamp = Instant.now().toString(),
                    exitCode = null,
                    detail = legacyNotice,
                    observations = emptyList(),
                )
                return storeAndReport(
                    args = args,
                    planId = args.planId,
                    subtask = subtask,
                    verifyStatus = VerifyStatus.PASS,
                    rootCause = null,
                    autoVerify = null,
                    acceptanceRun = legacyRun,
                    contradiction = false,
                    prefix = "Legacy MANUAL subtask closed as COMPLETED without a machine check. $legacyNotice\n\n",
                    evidenceSuffix = "\n$legacyNotice",
                )
            }
            val machineIds = machineCases.map { it.id }.toSet()
            val machineObservations = acceptanceRun.observations.filter { it.caseId in machineIds }
            val commandOutcome = autoVerify?.let { verifyCommandOutcome(it.exitCode, it.timedOut) }
            val machinePass = blocked == null && commandOutcome == VerifyCommandOutcome.PASS &&
                machineObservations.isNotEmpty() &&
                machineObservations.all { it.verdict == AcceptanceVerdict.PASS }

            // 声明 PASS：机器未放行 → 拒绝存储声明的 PASS。超时/阻塞是不结论，连验证结果都不记；
            // exit 非零 / 解析失败 / 比对 FAIL → 记 FAIL 并把逐 case 对比摆到桌面要求重判。
            if (declaredStatus == VerifyStatus.PASS) {
                when {
                    blocked != null -> return "Machine verdict is inconclusive: $blocked\n" +
                        "No PASS was stored. Retry verify_subtask once the collector can run decisively."
                    commandOutcome == VerifyCommandOutcome.TIMEOUT -> return "Verification command (auto-executed) " +
                        "TIMED OUT (inconclusive):\n  $verifyCmd\nOutput:\n${autoVerify.output.take(2000)}\n\n" +
                        "PASS is not stored. Re-run verify_subtask after warming the cache."
                    !machinePass -> {
                        val detail = describeMachineFailure(machineCases, autoVerify, acceptanceRun)
                        // 落库为 FAIL（而非声明的 PASS）——真实输出与逐 case 判定不经过模型转述。
                        return storeAndReport(
                            args = args,
                            planId = args.planId,
                            subtask = subtask,
                            verifyStatus = VerifyStatus.FAIL,
                            rootCause = rootCause,
                            autoVerify = autoVerify,
                            acceptanceRun = acceptanceRun,
                            contradiction = false,
                            prefix = "Verification command (auto-executed from plan):\n  $verifyCmd\n$detail\n\n" +
                                "The observed values do NOT match every machine-checkable case — do NOT declare " +
                                "PASS. Re-examine the real output and call verify_subtask again with the correct " +
                                "status (FAIL with remediation + rootCause, or PARTIAL with rootCause)."
                        )
                    }
                }
            }

            // 机器判定通过、模型却坚持未通过 → 异常态：算未通过，但必须让主代理如实告知用户。
            val contradiction = declaredStatus != VerifyStatus.PASS && machinePass

            val contradictionNotice = if (contradiction)
                buildContradictionNotice(machineCases, acceptanceRun, declaredStatus.name)
            else ""

            return storeAndReport(
                args = args,
                planId = args.planId,
                subtask = subtask,
                verifyStatus = declaredStatus,
                rootCause = rootCause,
                autoVerify = autoVerify,
                acceptanceRun = acceptanceRun,
                contradiction = contradiction,
                prefix = contradictionNotice
            )
        }
    }

    /**
     * 原子落库验证结果 + 收尾 + 事件 + 返回文本。所有分支共用，保证并行 verify 不互相覆盖。
     * [prefix] 是分支专属的前置说明（机器失败对比 / 异常态告知）。
     */
    private suspend fun storeAndReport(
        args: VerifyTools.VerifySubtaskArgs,
        planId: String,
        subtask: Subtask,
        verifyStatus: VerifyStatus,
        rootCause: RootCause?,
        autoVerify: CommandResult?,
        acceptanceRun: AcceptanceRun,
        contradiction: Boolean,
        prefix: String,
        evidenceSuffix: String = ""
    ): String {
        val result = VerificationResult(
            status = verifyStatus,
            evidence = args.evidence + evidenceSuffix,
            rootCause = rootCause,
            remediation = args.remediation,
            // 机器真实输出/退出码（截断存储，审计用；未经模型转述）
            commandOutput = autoVerify?.output?.take(4000),
            commandExitCode = autoVerify?.takeIf { !it.timedOut }?.exitCode,
            machineMismatch = contradiction
        )

        val newStatus = when (verifyStatus) {
            VerifyStatus.PASS -> SubtaskStatus.COMPLETED
            VerifyStatus.PARTIAL, VerifyStatus.FAIL -> SubtaskStatus.FAILED
        }

        // 原子写入验证结果与子任务状态：工具支持并行调度，裸 load→copy→save 会让后写的 plan
        // 覆盖先写的结果。全部子任务 PASS 时顺带收尾：plan status → COMPLETED（随后归档）。
        val finalizedPlan = planStore.updatePlan(planId) { p ->
            val current = p.subtasks.getOrNull(args.subtaskIndex) ?: return@updatePlan null
            if (p.sessionId != sessionId || p.status !in setOf(PlanStatus.APPROVED, PlanStatus.IN_PROGRESS) ||
                current.cases != subtask.cases || current.check != subtask.check)
                return@updatePlan null
            val withResult = p.copy(
                subtasks = p.subtasks.map { st ->
                    if (st.index == args.subtaskIndex) st.copy(
                        status = newStatus,
                        verificationResult = result,
                        acceptanceRuns = st.acceptanceRuns + acceptanceRun
                    )
                    else st
                }
            )
            if (verifyStatus == VerifyStatus.PASS && withResult.isAllCompleted)
                withResult.copy(status = PlanStatus.COMPLETED)
            else withResult
        } ?: return "Error: The plan or its prerequisite evidence changed during the run. Reload the plan and retry."
        if (finalizedPlan.status == PlanStatus.COMPLETED) {
            // 先落 Walkthrough（结果总结，自动装配自 Plan 数据）再归档——归档只移整个计划目录
            runCatching { planStore.writeWalkthrough(finalizedPlan) }
            runCatching { planStore.archive(planId) }
        }

        val passed = finalizedPlan.subtasks.count { it.status == SubtaskStatus.COMPLETED }
        val failed = finalizedPlan.subtasks.count { it.status == SubtaskStatus.FAILED }
        val pending = finalizedPlan.subtasks.count { it.status == SubtaskStatus.PENDING }
        val subtasksJson = encodeSubtasksWire(finalizedPlan.subtasks)

        eventBus.emit(MederiEvent(
            type = EventType.PLAN_PROGRESS,
            sessionId = sessionId,
            payload = mapOf(
                "planId" to planId,
                "action" to if (finalizedPlan.status == PlanStatus.COMPLETED) "completed" else "verified",
                "passed" to passed.toString(),
                "failed" to failed.toString(),
                "pending" to pending.toString(),
                "lastSubtaskIndex" to args.subtaskIndex.toString(),
                "lastSubtaskStatus" to verifyStatus.name,
                "lastSubtaskRootCause" to (args.rootCause ?: ""),
                "subtasks" to subtasksJson
            ),
            timestamp = Instant.now().toString()
        ))

        val verifyNote = acceptanceRunSummary(subtask.cases, acceptanceRun)
        val guard = guidanceFor(rootCause)

        return when {
            finalizedPlan.status == PlanStatus.COMPLETED ->
                "Subtask #${args.subtaskIndex} verified: PASS. Plan $planId archived. " +
                    "Open the acceptance report. Explain individual results and evidence." +
                    "$verifyNote$prefix"
            verifyStatus == VerifyStatus.PASS ->
                "Subtask #${args.subtaskIndex} (0-based, of ${subtaskCount(finalizedPlan)}) verified: PASS. " +
                    "($passed passed, $failed failed, $pending pending)$verifyNote$prefix"
            else ->
                "Subtask #${args.subtaskIndex} (0-based, of ${subtaskCount(finalizedPlan)}) verified: " +
                    "${verifyStatus.name}" + (rootCause?.let { " ($it)" } ?: "") +
                    ". ($passed passed, $failed failed, $pending pending) $guard$verifyNote$prefix"
        }
    }

    private fun subtaskCount(plan: xyz.mederi.plan.Plan): Int = plan.subtasks.size

    /** 机器失败的具体原因：退出码 + 逐 case expected/observed/verdict + 原始输出。 */
    private fun describeMachineFailure(
        cases: List<ContractCase>,
        autoVerify: CommandResult?,
        run: AcceptanceRun
    ): String = buildString {
        appendLine("Exit code: ${autoVerify?.exitCode?.toString() ?: "(none)"}")
        if (run.detail.isNotBlank()) appendLine("Reason: ${run.detail}")
        appendLine("Per-case comparison (approved I/O contract):")
        run.observations.forEach { item ->
            val shape = cases.firstOrNull { it.id == item.caseId }?.expected?.shapeLabel() ?: "?"
            appendLine("- ${item.caseId}: ${item.verdict}, expected=$shape:${item.expected}, " +
                "observed=${item.actual ?: "(missing)"}")
        }
        autoVerify?.output?.take(2000)?.let { appendLine("Output:\n$it") }
    }.trimEnd()

    /** 逐 case 判定汇总：Expected 形态点名 + 实测值 + 判定；legacy Criteria 只说明已退役。 */
    private fun acceptanceRunSummary(cases: List<ContractCase>, run: AcceptanceRun): String = buildString {
        appendLine()
        appendLine("Acceptance run ${run.id}: ${run.detail}")
        cases.forEach { case ->
            val item = run.observations.firstOrNull { it.caseId == case.id }
            val expected = case.expected
            appendLine("- ${case.id}: ${item?.verdict ?: "NOT RUN"}, expected=${expected.shapeLabel()}:${expected.asText()}, " +
                "observed=${item?.actual ?: "(missing)"}")
            if (expected is Expected.Criteria)
                appendLine("  Legacy Criteria ('${expected.description}'): sign-off retired; human acceptance lives in kanban review.")
            if (case.kind == xyz.mederi.plan.CaseKind.BASELINE && case.baselineId != null)
                appendLine("  Reference: baseline ${case.baselineId} (measured before approval).")
        }
    }

    /** 机器判定通过、模型判定未通过 → 异常态告知模板（要求主代理向用户如实说明）。 */
    private fun buildContradictionNotice(
        cases: List<ContractCase>,
        run: AcceptanceRun,
        declaredStatus: String
    ): String = buildString {
        appendLine()
        appendLine("⚠ MACHINE/MODEL CONTRADICTION — ABNORMAL STATE (machineMismatch=true)")
        appendLine("The plan's check command was auto-executed and the MACHINE verdict is PASS for every " +
            "machine-checkable I/O case:")
        cases.filterNot { it.manual }.forEach { case ->
            val item = run.observations.firstOrNull { it.caseId == case.id }
            appendLine("  ${case.id}: expected=${case.expected.shapeLabel()}:${case.expected.asText()}, " +
                "observed=${item?.actual ?: "(missing)"}")
        }
        appendLine("You nonetheless declared $declaredStatus. When the machine-checked expectations hold this")
        appendLine("should not happen, so it was recorded as $declaredStatus (non-PASS, machineMismatch=true).")
        appendLine("You MUST tell the user about this anomaly explicitly and in their language: state that the")
        appendLine("machine verified the plan's expectations were met while your own assessment differed, and say")
        appendLine("what you believe the machine's check missed. Do not silently proceed and do not hide the")
        appendLine("disagreement.")
    }

    /** 归因两分支 → 下一步动作（IMPLEMENTATION=追加补救；PLAN=提交新计划版本）。 */
    private fun guidanceFor(rootCause: RootCause?): String = when (rootCause) {
        RootCause.IMPLEMENTATION ->
            "Root cause = IMPLEMENTATION: the spec was clear but the execution did not deliver it. " +
                "Call converge_plan to append remediation subtasks, then re-execute."
        RootCause.PLAN ->
            "Root cause = PLAN: the execution matched the spec, so the plan itself is wrong (its cases, " +
                "expectations, or collector command). Submit a replacement plan via write_plan; if the " +
                "execution spec also needs correcting, use generate_spec with a reason."
        null -> ""
    }
}
