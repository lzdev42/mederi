package xyz.mederi.plan

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName

/**
 * 契约用例参照值来源（I/O 契约体系）。
 *
 * - DERIVED：需求直接推导出的预期；
 * - BASELINE：批准前在真实环境实测的基线（用 [ContractCase.baselineId] 指向计划级 [BaselineRecord]）；
 * - CLARIFIED：由用户澄清确认的预期；
 * - MANUAL：2026-12-12 用户终裁：签认退役，人工验收归看板；仅存量 plan.json 解码容错。
 */
@Serializable
enum class CaseKind {
    DERIVED, BASELINE, CLARIFIED,
    @Deprecated("legacy：仅存量 plan.json 解码容错，2026-12-12 终裁退役，人工验收归看板")
    MANUAL,
}

/**
 * 契约用例的预期形态。机器验收只做三种确定性比对：
 *
 * - [Exact]：观测标量严格相等（字符串相等）；
 * - [Range]：数值闭区间，min/max 任一为 null 表示单边无界，两者都非 null 时 min <= x <= max；
 * - [Criteria]：legacy 人工判定标准，只用于存量 [CaseKind.MANUAL] 用例的解码与报告渲染；新计划不再产生。
 */
@Serializable
sealed interface Expected {
    @Serializable
    @SerialName("Exact")
    data class Exact(val value: String) : Expected

    @Serializable
    @SerialName("Range")
    data class Range(val min: Double? = null, val max: Double? = null) : Expected

    @Serializable
    @SerialName("Criteria")
    data class Criteria(val description: String) : Expected
}

/** 预期值的存储/展示文本：与 stdout 协议标量或人工判定标准一一对应。 */
internal fun Expected.asText(): String = when (this) {
    is Expected.Exact -> value
    is Expected.Range -> when {
        min != null && max != null -> "$min..$max"
        min != null -> ">=$min"
        max != null -> "<=$max"
        else -> "(empty range)"
    }
    is Expected.Criteria -> description
}

/**
 * 单个 I/O 契约用例：输入 → 观测点 → 预期。
 *
 * stdout 协议为一个 JSON 对象 `{"caseId": 标量}`；机器按 [expected] 逐 case 比对。
 */
@Serializable
data class ContractCase(
    val id: String,
    val kind: CaseKind,
    val input: String,
    val observationSource: String,
    val expected: Expected,
    val baselineId: String? = null,
    val detects: String,
    val manual: Boolean = false
)

/** 子任务的取证命令（机器验收时执行，stdout 按契约 JSON 协议回传）。 */
@Serializable
data class CheckSpec(
    val command: String,
    val cwd: String? = null,
    val timeoutSeconds: Int? = null
)

/**
 * 计划级实测基线：批准前在可复现流程下实测得到的参照值。
 *
 * [flow] 是复现该测量值的流程说明（如何执行、在什么状态下测量），
 * [conditions] 是环境/前置条件补充。
 */
@Serializable
data class BaselineRecord(
    val id: String,
    val flow: String,
    val measured: String,
    val capturedAt: String,
    val conditions: String = ""
)
