package xyz.mederi.plan

/** 预期形态的展示标签：严格相等 / 闭区间 / 人工标准，避免把形态藏在裸值里。 */
internal fun Expected.shapeLabel(): String = when (this) {
    is Expected.Exact -> "Exact（严格相等）"
    is Expected.Range -> "Range（闭区间）"
    is Expected.Criteria -> "Criteria（人工标准）"
}

/** 契约参照来源：谁给出的预期值，BASELINE 同时点名计划级基线 id。 */
internal fun ContractCase.referenceLabel(): String = when (kind) {
    CaseKind.DERIVED -> "DERIVED（需求推导）"
    CaseKind.BASELINE -> "BASELINE←${baselineId ?: "(缺少基线 id)"}（基线实测）"
    CaseKind.CLARIFIED -> "CLARIFIED（用户澄清）"
    CaseKind.MANUAL -> "MANUAL（legacy 存量用例，签认已退役）"
}

/** 计划 Markdown / 验收报告共用的单个契约用例渲染。 */
internal fun appendAcceptanceCase(
    report: StringBuilder,
    case: ContractCase,
    baseline: BaselineRecord? = null,
    heading: String = "####"
) {
    report.appendLine()
    report.appendLine("$heading ${case.id} · ${case.kind}")
    report.appendLine()
    report.appendLine("- **输入**　${case.input}")
    report.appendLine("- **观测点**　${case.observationSource}")
    report.appendLine("- **预期值**　${case.expected.shapeLabel()}·${case.expected.asText()}")
    if (case.kind == CaseKind.BASELINE) {
        report.appendLine("- **基线参照**　${case.baselineId ?: "(缺少基线 id)"}")
        if (baseline != null) {
            report.appendLine("- **基线实测**　${baseline.measured}（${baseline.capturedAt}）")
            if (baseline.conditions.isNotBlank()) report.appendLine("- **基线条件**　${baseline.conditions}")
        }
    }
    report.appendLine("- **参照来源**　${case.referenceLabel()}")
    report.appendLine("- **能发现的问题**　${case.detects}")
}

/** 按用例列出最近一次预期/实测/判定；manual 通道已退役，只保留存量数据的如实标注。 */
internal fun appendCaseVerdicts(report: StringBuilder, task: Subtask, prefix: String = "- ") {
    task.cases.forEach { case ->
        val run = task.acceptanceRuns.lastOrNull { attempt ->
            attempt.observations.any { it.caseId == case.id }
        }
        val observation = run?.observations?.firstOrNull { it.caseId == case.id }
        // 2026-12-12 用户终裁：签认退役，人工验收归看板；计划层不再标注"待人签认"。
        val verdict = observation?.verdict?.name ?: "未验证"
        report.appendLine("${prefix}${case.id}：预期 ${case.expected.shapeLabel()}·${case.expected.asText()}" +
            " · 实测 ${observation?.actual ?: "(无)"} · 判定 $verdict · 来源 ${case.referenceLabel()}")
    }
}

internal fun buildAcceptanceReport(plan: Plan): String = buildString {
    appendLine("# 验收证据报告 · ${plan.title}")
    appendLine()
    appendLine("计划版本 `${plan.id}` · v${plan.version} · ${plan.status}")
    appendLine()
    if (plan.summary.isNotBlank()) {
        appendLine(plan.summary)
        appendLine()
    }
    plan.subtasks.forEach { task ->
        appendLine("## 任务 ${task.index + 1} · ${task.name}")
        appendLine()
        appendLine(task.planDetail)
        appendLine()
        val taskState = when (task.status) {
            SubtaskStatus.PENDING -> "待执行"
            SubtaskStatus.IN_PROGRESS -> "进行中"
            SubtaskStatus.COMPLETED -> if (task.cases.isEmpty()) "旧版任务已结束，缺少结构化证据" else "已完成"
            SubtaskStatus.FAILED -> "验收未通过"
            SubtaskStatus.REMEDIATED -> "已补救"
        }
        appendLine("**任务状态**　$taskState")
        appendLine()
        if (task.executorTouchedFiles.isNotEmpty()) {
            appendLine("执行器记录的改动文件：${task.executorTouchedFiles.joinToString()}")
            appendLine()
        }
        task.verificationResult?.let { notes ->
            appendLine("执行说明（代理提供）")
            appendLine()
            if (notes.evidence.isNotBlank()) appendLine("> " + notes.evidence.lines().joinToString("\n> "))
            notes.rootCause?.let { appendLine("> 归因：$it") }
            notes.remediation?.let { appendLine("> 处理：$it") }
            if (notes.machineMismatch) appendLine("> 异常：自动观测与代理判断有分歧，任务未完成。")
            appendLine()
        }
        if (task.cases.isEmpty()) {
            // 旧格式计划（stdout 字面量契约）的报告保持存量的"证据不足"提示，可读但不冒充 I/O 契约证据。
            appendLine("证据不足 · 此任务没有结构化用例和可对照的实测值。")
            appendLine()
        } else {
            task.cases.forEach { case ->
                appendLine("### ${case.id} · ${case.kind} · ${case.input}")
                appendLine()
                val run = task.acceptanceRuns.lastOrNull { attempt -> attempt.observations.any { it.caseId == case.id } }
                val observation = run?.observations?.firstOrNull { it.caseId == case.id }
                appendLine("- **预期值**　${case.expected.shapeLabel()}·${case.expected.asText()}")
                appendLine("- **参照来源**　${case.referenceLabel()}")
                if (observation == null) {
                    appendLine("- **实测值**　无")
                    appendLine("- **判定**　未验证")
                } else {
                    val actual = observation.actual?.let { kotlinx.serialization.json.JsonPrimitive(it).toString() } ?: "无"
                    appendLine("- **实测值**　$actual")
                    val why = when (observation.verdict) {
                        AcceptanceVerdict.PASS -> "实测值满足批准的 I/O 契约预期。"
                        AcceptanceVerdict.FAIL -> if (run.exitCode != null && run.exitCode != 0) run.detail
                            else "实测值与批准的 I/O 契约预期不符。"
                        AcceptanceVerdict.INSUFFICIENT_EVIDENCE -> "运行未提供此用例的有效观测值。"
                        AcceptanceVerdict.BLOCKED -> run.detail
                    }
                    appendLine("- **判定**　**${observation.verdict}** · $why")
                    val attemptNumber = task.acceptanceRuns.indexOf(run) + 1
                    appendLine("- **证据**　第 $attemptNumber 次运行 [^run-${run.id}]")
                }
                appendLine()
                appendAcceptanceCase(this, case, plan.baselines[case.baselineId], heading = "#### 契约维度")
                appendLine()
            }
            if (task.check?.command?.isNotBlank() == true || task.acceptanceRuns.isNotEmpty()) {
                appendLine("### 运行历史（acceptanceRuns）")
                appendLine()
            }
            if (task.check?.command?.isNotBlank() == true) appendLine("- **取证命令**　${task.check?.command}")
            task.acceptanceRuns.forEachIndexed { index, run ->
                appendLine()
                val marker = if (task.cases.any { case ->
                    task.acceptanceRuns.lastOrNull { attempt -> attempt.observations.any { it.caseId == case.id } } == run
                }) "[^run-${run.id}]: " else ""
                appendLine("${marker}第 ${index + 1} 次运行 · ${run.timestamp} · `${run.id}` · 退出码 ${run.exitCode ?: "无"} · ${run.detail}")
                val indent = if (marker.isEmpty()) "" else "    "
                run.observations.forEach { item ->
                    val expected = kotlinx.serialization.json.JsonPrimitive(item.expected)
                    val actual = item.actual?.let { kotlinx.serialization.json.JsonPrimitive(it).toString() } ?: "无"
                    appendLine("$indent- ${item.caseId} · ${item.verdict} · 预期 $expected · 实测 $actual")
                }
                if (run.sourceDigests.isNotEmpty()) {
                    appendLine("${indent}运行时声明的改动文件与指纹：")
                    run.sourceDigests.forEach { (path, digest) -> appendLine("$indent- `$path` · `$digest`") }
                }
                if (run.executionNotes.isNotBlank()) {
                    appendLine("${indent}过程说明（代理提供）：")
                    run.executionNotes.lines().forEach { appendLine("$indent> $it") }
                }
                if (run.output.isNotBlank()) {
                    appendLine()
                    val fence = "`".repeat(maxOf(3, (Regex("`+").findAll(run.output).maxOfOrNull { it.value.length } ?: 0) + 1))
                    appendLine("$indent$fence")
                    run.output.lines().forEach { appendLine("$indent$it") }
                    appendLine("$indent$fence")
                }
            }
            appendLine()
        }
    }
}
