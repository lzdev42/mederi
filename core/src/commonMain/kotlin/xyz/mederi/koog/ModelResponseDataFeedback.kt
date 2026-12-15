package xyz.mederi.infrastructure.koog

import kotlinx.coroutines.CancellationException

/** 沿 cause 链识别模型响应数据非法；工具参数失败与取消不算在内。 */
internal fun findModelResponseDataFailure(error: Throwable): JsonRecordException? {
    // 只走有限层数并用引用同一性防环，避免异常 cause 自引用导致死循环。
    val visited = ArrayList<Throwable>(8)
    var current: Throwable? = error
    while (current != null && visited.size < 8) {
        val node = current
        if (node is JsonRecordException &&
            (node.kind == JsonRecordKind.SSE_EVENT || node.kind == JsonRecordKind.RESPONSE_BODY)
        ) {
            return node
        }
        if (visited.any { it === node }) return null
        visited.add(node)
        current = node.cause
    }
    return null
}

/** 把响应数据非法包装成专用异常，同时保留原始异常供最终报错诊断。 */
internal class ModelResponseDataException(
    val jsonRecord: JsonRecordException,
    val original: Throwable,
) : RuntimeException(original.message, original)

/** 仅包装模型响应数据非法；取消与其他失败一律原样上抛。 */
internal fun wrapModelResponseDataFailure(error: Throwable): Throwable {
    if (error is CancellationException) return error
    val record = findModelResponseDataFailure(error) ?: return error
    return ModelResponseDataException(record, error)
}

/** 英文 Harness 反馈：只回带已脱敏的 JSON 记录，不拼任何原始响应内容。 */
internal object ModelResponseFeedback {
    fun forInvalidResponse(record: JsonRecordException): String = buildString {
        appendLine("[Harness notice — not a message from the user]")
        appendLine("This is an automatic notice from the harness, not a message from the user.")
        appendLine("Reason: ${record.message ?: "Model response data was malformed"}")
        appendLine(record.record)
        appendLine("Nothing in the malformed data was repaired or accepted.")
        appendLine(
            "Send a valid response now. If you had already produced part of the answer, " +
                "continue from where you stopped and complete it.",
        )
        append("This is an automatic retry (1 of 1) sent by the harness.")
    }
}
