package xyz.mederi.ui.common

/**
 * 重试状态的结构化信息，由 [parseRetryHint] 从 statusHint 字符串中解析。
 * [attempt] 是本次请求的重试次数；[max] 仅保留旧格式兼容，不再展示。
 * [serverMsg] 是供应商返回的真实错误原因。
 */
data class RetryHint(
    val attempt: String,
    val max: String,
    val serverMsg: String?,
    val retryAtMillis: Long? = null,
)

/**
 * 将 SnapshotReducer 存入 statusHint 的格式（"attempt/max"、"attempt/max|serverMsg" 或 "attempt/max|serverMsg|retryAt"）
 * 解析成结构体，供重试状态条按需渲染。
 */
fun parseRetryHint(statusHint: String?): RetryHint? {
    if (statusHint == null) return null
    val firstPipe = statusHint.indexOf('|')
    // 无 '|'：仅 "attempt/max"
    if (firstPipe < 0) {
        val progress = statusHint.split("/")
        return RetryHint(
            attempt = progress.getOrNull(0) ?: "?",
            max = progress.getOrNull(1) ?: "?",
            serverMsg = null,
            retryAtMillis = null,
        )
    }
    val progress = statusHint.substring(0, firstPipe).split("/")
    val attempt = progress.getOrNull(0) ?: "?"
    val max = progress.getOrNull(1) ?: "?"
    val rest = statusHint.substring(firstPipe + 1) // "serverMsg|retryAt" 或 "serverMsg"
    val lastPipe = rest.lastIndexOf('|')
    if (lastPipe < 0) {
        // 仅 serverMsg，无 retryAt
        return RetryHint(attempt, max, serverMsg = rest.takeIf { it.isNotBlank() }, retryAtMillis = null)
    }
    val possibleRetryAt = rest.substring(lastPipe + 1).toLongOrNull()
    return if (possibleRetryAt != null) {
        // 末段是数字 → retryAt，中间是 serverMsg（可含 |）
        RetryHint(
            attempt = attempt,
            max = max,
            serverMsg = rest.substring(0, lastPipe).takeIf { it.isNotBlank() },
            retryAtMillis = possibleRetryAt,
        )
    } else {
        // 末段非数字 → 整个 rest 是 serverMsg，无 retryAt
        RetryHint(attempt, max, serverMsg = rest.takeIf { it.isNotBlank() }, retryAtMillis = null)
    }
}
