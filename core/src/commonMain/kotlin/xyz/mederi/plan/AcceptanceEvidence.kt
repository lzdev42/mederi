package xyz.mederi.plan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.util.UUID
/**
 * LEGACY：双体系时代的验收用例，已被 [ContractCase] 取代。
 *
 * 仅为存量 plan.json / 旧报告的数据形状保留；新计划不得再写入本类型。
 * TODO(重构阶段后续：verify引擎/渲染重写)：删除残留引用后移除本类。
 */
@Serializable
@Deprecated("legacy acceptance case; use ContractCase instead")
data class AcceptanceCase(
    val id: String = "",
    val objective: String = "",
    val setup: String = "",
    val input: String = "",
    val steps: String = "",
    val observationSource: String = "",
    val expected: String = "",
    val detects: String = "",
    val manual: Boolean = false
) {
    internal fun isValid() = validationError() == null

    internal fun validationError(): String? {
        if (!id.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")))
            return "acceptance case id '$id' must match [A-Za-z][A-Za-z0-9_-]{0,63} (letter first, <= 64 chars)"
        val banned = setOf("PASS", "ALL PASS", "BUILD SUCCESSFUL", "CHECK_PASS", "BEHAVIOR_CHECK_PASS")
        if (expected.trim().uppercase() in banned)
            return "acceptance case '$id': expected='$expected' is a content-free literal " +
                "(banned: PASS / ALL PASS / BUILD SUCCESSFUL / CHECK_PASS / BEHAVIOR_CHECK_PASS) — " +
                "state the concrete observed value that proves the requirement, not a pass marker"
        return null
    }
}

/** 契约用例逐字段校验：逐点名而非整体匿名拒绝，模型一轮就能改对。 */
internal fun ContractCase.validationError(): String? {
    if (!id.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")))
        return "contract case id '$id' must match [A-Za-z][A-Za-z0-9_-]{0,63} (letter first, <= 64 chars)"
    listOf("input" to input, "observationSource" to observationSource, "detects" to detects)
        .forEach { (field, value) ->
            if (value.isBlank()) return "contract case '$id': field '$field' is blank"
            if (value.length > 4000) return "contract case '$id': field '$field' exceeds 4000 chars"
        }
    if (kind == CaseKind.MANUAL && !manual)
        return "contract case '$id': kind=MANUAL requires manual=true"
    if (kind != CaseKind.MANUAL && manual)
        return "contract case '$id': manual=true requires kind=MANUAL"
    when (kind) {
        CaseKind.MANUAL -> if (expected !is Expected.Criteria)
            return "contract case '$id': kind=MANUAL requires expectedCriteria"
        CaseKind.BASELINE -> {
            if (baselineId.isNullOrBlank())
                return "contract case '$id': kind=BASELINE requires a non-blank baselineId"
            val range = expected as? Expected.Range
                ?: return "contract case '$id': kind=BASELINE requires a Range expectation (expectedMin/expectedMax)"
            if (range.min == null && range.max == null)
                return "contract case '$id': Range requires at least one of min/max"
        }
        CaseKind.DERIVED, CaseKind.CLARIFIED ->
            if (expected !is Expected.Exact && expected !is Expected.Range)
                return "contract case '$id': kind=$kind requires Exact or Range expectation"
    }
    when (val exp = expected) {
        is Expected.Exact -> {
            val banned = setOf("PASS", "ALL PASS", "BUILD SUCCESSFUL", "CHECK_PASS", "BEHAVIOR_CHECK_PASS")
            if (exp.value.trim().uppercase() in banned)
                return "contract case '$id': expected='${exp.value}' is a content-free literal " +
                    "(banned: PASS / ALL PASS / BUILD SUCCESSFUL / CHECK_PASS / BEHAVIOR_CHECK_PASS) — " +
                    "state the concrete observed value that proves the requirement, not a pass marker"
        }
        is Expected.Range -> {
            if (exp.min == null && exp.max == null)
                return "contract case '$id': Range requires at least one of min/max"
            listOf("min" to exp.min, "max" to exp.max).forEach { (field, value) ->
                if (value != null && (!value.isFinite() || value.toString().toDoubleOrNull() == null))
                    return "contract case '$id': expectedMin/Max '$field' must be a finite parseable Double"
            }
            if (exp.min != null && exp.max != null && exp.min > exp.max)
                return "contract case '$id': Range min ${exp.min} exceeds max ${exp.max}"
        }
        is Expected.Criteria ->
            if (exp.description.isBlank())
                return "contract case '$id': expectedCriteria description is blank"
    }
    return null
}

@Serializable
enum class AcceptanceVerdict { PASS, FAIL, INSUFFICIENT_EVIDENCE, BLOCKED }

@Serializable
data class AcceptanceObservation(
    val caseId: String,
    val expected: String,
    val actual: String?,
    val verdict: AcceptanceVerdict
)

/** 一次取证运行的逐 case 比对记录；字段形状沿用旧体系，供 acceptanceRuns 复用。 */
@Serializable
data class AcceptanceRun(
    val id: String,
    val timestamp: String,
    val exitCode: Int?,
    val detail: String,
    val observations: List<AcceptanceObservation>,
    val output: String = "",
    val confirmedBy: String? = null,
    val sourceDigests: Map<String, String> = emptyMap(),
    val executionNotes: String = ""
) {
    val passed: Boolean get() = observations.isNotEmpty() && observations.all { it.verdict == AcceptanceVerdict.PASS }

    companion object {
        /** Stdout protocol: one JSON object, with a scalar observation under each case ID. */
        internal fun evaluate(
            cases: List<ContractCase>,
            output: String,
            exitCode: Int?,
            blocked: String? = null
        ): AcceptanceRun {
            val values = if (blocked == null) {
                runCatching { Json.parseToJsonElement(output).jsonObject }.getOrNull()
            } else null
            val observations = cases.map { case ->
                val actual = (values?.get(case.id) as? JsonPrimitive)
                    ?.takeUnless { it is JsonNull }?.content?.takeIf { it.length <= 4000 }
                val verdict = when {
                    blocked != null -> AcceptanceVerdict.BLOCKED
                    exitCode != 0 -> AcceptanceVerdict.FAIL
                    actual == null -> AcceptanceVerdict.INSUFFICIENT_EVIDENCE
                    else -> when (val exp = case.expected) {
                        is Expected.Exact -> if (actual == exp.value) AcceptanceVerdict.PASS else AcceptanceVerdict.FAIL
                        is Expected.Range -> {
                            val number = actual.toDoubleOrNull()
                            if (number == null) AcceptanceVerdict.FAIL
                            else {
                                val inMin = exp.min == null || number >= exp.min
                                val inMax = exp.max == null || number <= exp.max
                                if (inMin && inMax) AcceptanceVerdict.PASS else AcceptanceVerdict.FAIL
                            }
                        }
                        // Criteria 是人工判定标准，机器取证不做替代判定。
                        is Expected.Criteria -> AcceptanceVerdict.INSUFFICIENT_EVIDENCE
                    }
                }
                AcceptanceObservation(case.id, case.expected.asText(), actual, verdict)
            }
            val detail = when {
                blocked != null -> blocked
                exitCode != 0 -> "Collector exited with code $exitCode."
                values == null -> "Collector did not return a JSON observation object."
                else -> "Core compared each observed scalar with its approved I/O contract expectation."
            }
            return AcceptanceRun(UUID.randomUUID().toString(), Instant.now().toString(), exitCode, detail,
                observations, output.take(16000))
        }
    }
}
