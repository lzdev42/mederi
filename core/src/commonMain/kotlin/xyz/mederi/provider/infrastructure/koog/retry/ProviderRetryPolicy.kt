package xyz.mederi.provider.infrastructure.koog.retry

import ai.koog.http.client.KoogHttpClientException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.contentOrNull
import xyz.mederi.http.ProviderHttpException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Locale
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** 当前失败的重试决定。null 表示仍由既有网络/临时故障分类判断；不保存到下一次请求。 */
internal data class ProviderRetryAdvice(
    val retryable: Boolean? = null,
    val delayMs: Long? = null,
    val source: String? = null,
)

/**
 * 供应商失败的语义分类（供 TurnExecutor 错误分流与上下文压缩 overflow 重试链消费）。
 * 与 [ProviderRetryPolicy.inspect] 同源判定，但不改变 inspect 的重试决定。
 */
internal enum class ProviderErrorClass {
    AUTH,
    QUOTA,
    RATE_LIMIT,
    CONTEXT_OVERFLOW,
    INVALID_REQUEST,
    TRANSIENT,
    UNKNOWN,
}

/**
 * 三条 API 链路共用明确的服务端提示，不把限流桶回满(reset)时间误作重试时间。
 * 解析失败安全回到原重试分类/随机等待；不从人类可读错误消息猜等待秒数。
 */
internal object ProviderRetryPolicy {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    // insufficient_quota 在兼容端也可能表示 TPM/RPM 限流，不能据此全局拒绝重试。
    // 这里只收录明确的余额/账单/消费限额信号，未知配额语义仍按 HTTP 429 重试。
    private val permanentCodes = setOf(
        "credit_balance_exhausted", "billing_hard_limit_reached",
        "organization_spend_limit_exceeded", "project_spend_limit_exceeded",
        "organization_usage_limit_exceeded", "exceeded_current_quota_error",
    )

    // 以下信号集与文案模式移植自 opencode provider-error.ts 的分类序，仅供 classify 使用；
    // inspect 的重试决定不读取这些信号（保持既有行为不变）。
    private val CONTEXT_OVERFLOW_PATTERNS = listOf(
        Regex("""prompt is too long""", RegexOption.IGNORE_CASE),
        Regex("""exceeds the context window""", RegexOption.IGNORE_CASE),
        Regex("""maximum context length""", RegexOption.IGNORE_CASE),
        Regex("""context window exceeded""", RegexOption.IGNORE_CASE),
        Regex("""context_length_exceeded""", RegexOption.IGNORE_CASE),
        Regex("""input token count.*exceeds""", RegexOption.IGNORE_CASE),
        Regex("""too large for the model'?s configured input limit""", RegexOption.IGNORE_CASE),
        Regex("""prompt (?:too long|exceeds max length|超长)""", RegexOption.IGNORE_CASE),
    )
    private val QUOTA_CODES = setOf(
        "insufficient_quota", "usage_not_included", "billing_error", "gousagelimiterror",
        "budgetlimiterror", "freeusagelimiterror", "creditlimitexceeded",
    )
    private val SERVER_CODES = setOf(
        "api_error", "internal_error", "internalserverexception", "modelstreamerrorexception",
        "overloaded_error", "server_error", "server_is_overloaded", "slow_down",
        "serviceunavailableexception",
    )
    private val AUTH_TEXT = Regex("""incorrect api key""", RegexOption.IGNORE_CASE)
    private val RATE_LIMIT_TEXT = Regex(
        """rate increased too quickly|rate[-_\s]?limit|too[_\s]?many[_\s]?requests""",
        RegexOption.IGNORE_CASE,
    )
    // token_quota_exceeded 是每分钟 token 节流（归 RATE_LIMIT），不能按配额耗尽归类，故 classify 中排除。
    private val QUOTA_TEXT = Regex(
        """insufficient[-_\s]?(?:quota|balance)|quota[-_\s]?exceeded|budget exceeded|usage limit|package has expired|plan does not yet include""",
        RegexOption.IGNORE_CASE,
    )
    private val SERVER_ERROR_TEXT = Regex(
        """\b(?:try again|(?:please |you can )?retry (?:the |this |your )?request|try (?:the |this |your )?request again|(?:currently |temporarily )?at capacity|overloaded|temporarily unavailable|service[-_\s]?unavailable|(?:server|internal)[-_\s]?error|server (?:is )?busy|provider returned (?:an )?error|resource[-_\s]?exhausted|upstream (?:connect|connection|request)|request buffer limit while retrying upstream)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** inspect 与 classify 共用的中间判定快照：同一异常链只解析一次，两条出口不各走一套判定。 */
    private class ProviderErrorSnapshot(
        val status: Int?,
        val codes: List<String>,
        val bodyTransient: Boolean,
        val permanentQuota: Boolean,
        val perDayQuota: Boolean,
        val retryDelays: List<Long>,
        private val headers: Map<String, String>,
        /** 异常链 message、解析出的 error.message 与响应体原文拼接的待扫描文本。 */
        val text: String,
        /** [text] 的小写形式，供代码字符串匹配（QUOTA_CODES/SERVER_CODES 等）。 */
        val lowerText: String,
    ) {
        fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.trim()
    }

    private fun analyze(error: Throwable): ProviderErrorSnapshot {
        val chain = generateSequence(error) { it.cause }.take(12).toList()
        val response = chain.filterIsInstance<ProviderHttpException>().firstOrNull()
        val koog = chain.filterIsInstance<KoogHttpClientException>().firstOrNull { it.statusCode != null || it.errorBody != null }
        val headers = response?.responseHeaders.orEmpty()
        val body = response?.responseBody ?: koog?.errorBody
        val envelope = body?.let { runCatching { json.decodeFromString<ErrorEnvelope>(it) }.getOrNull() }
        val detail = envelope?.error
        val codes = listOfNotNull(content(detail?.code), content(detail?.type)).map { it.lowercase() }
        // 供应商扩展或某一条格式错误的详情不能破坏错误码及其他合法详情。
        val details = (detail?.details as? JsonArray).orEmpty().mapNotNull {
            runCatching { json.decodeFromJsonElement<ProviderErrorDetail>(it) }.getOrNull()
        }
        val permanentQuota = codes.any { it in permanentCodes }
        val perDayQuota = details.any { d ->
            d.type in setOf("type.googleapis.com/google.rpc.QuotaFailure", "google.rpc.QuotaFailure") &&
                d.violations.any { it.quotaId?.contains("PerDay", ignoreCase = true) == true }
        }
        val status = response?.statusCode ?: koog?.statusCode
        val bodyTransient = content(detail?.code) in setOf("408", "429", "500", "502", "503", "504") ||
            content(detail?.status) == "RESOURCE_EXHAUSTED"
        val retryDelays = details.filter {
            it.type == "type.googleapis.com/google.rpc.RetryInfo" || it.type == "google.rpc.RetryInfo"
        }.mapNotNull { it.retryDelay?.let(::protobufDurationMillis) }
        val text = buildList {
            chain.forEach { throwable -> throwable.message?.let { add(it) } }
            listOfNotNull(content(detail?.message), response?.responseBody, koog?.errorBody, body).forEach { add(it) }
        }.filter { it.isNotBlank() }.joinToString("\n")
        return ProviderErrorSnapshot(
            status, codes, bodyTransient, permanentQuota, perDayQuota, retryDelays, headers, text, text.lowercase(),
        )
    }

    fun inspect(error: Throwable, nowMillis: Long = System.currentTimeMillis()): ProviderRetryAdvice {
        val snapshot = analyze(error)
        fun header(name: String) = snapshot.header(name)
        val status = snapshot.status
        val bodyTransient = snapshot.bodyTransient
        // 明确的余额/消费限额优先于重试头，避免有短 retryDelay 的永久429死循环。
        if (snapshot.permanentQuota) return ProviderRetryAdvice(retryable = false)
        // 产品策略：明确日配额耗尽不能靠数秒重试恢复，反馈用户并结束本轮。
        if (snapshot.perDayQuota) return ProviderRetryAdvice(retryable = false)
        if (status == 400 && !bodyTransient) return ProviderRetryAdvice(retryable = false)
        if (status in setOf(401, 403, 404, 405, 422)) return ProviderRetryAdvice(retryable = false)
        if (header("x-should-retry").equals("false", ignoreCase = true)) return ProviderRetryAdvice(retryable = false)
        val retryable = when {
            header("x-should-retry").equals("true", ignoreCase = true) -> true
            status in setOf(408, 429, 500, 502, 503, 504, 529) -> true
            bodyTransient -> true
            status != null -> false
            else -> null
        }
        header("retry-after-ms")?.let { decimalMillis(it, BigDecimal.ONE) }?.let {
            return ProviderRetryAdvice(if (status == 402) true else retryable, it, "retry-after-ms")
        }
        header("retry-after")?.let { value ->
            val millis = decimalMillis(value, BigDecimal(1000)) ?: httpDateDelay(value, header("date"), nowMillis)
            millis?.let { return ProviderRetryAdvice(if (status == 402) true else retryable, it, "retry-after") }
        }
        // 多个RetryInfo都视为下限，取最大值；不把QuotaFailure或reset时间当等待时间。
        snapshot.retryDelays.maxOrNull()?.let { return ProviderRetryAdvice(retryable, it, "google.rpc.RetryInfo") }
        return ProviderRetryAdvice(retryable)
    }

    /**
     * 按与 inspect 共享的快照做语义分类。判定顺序：永久/日配额 → 400 上下文溢出 →
     * 400 临时体码 → 鉴权 → 配额 → 限流 → 服务端临时故障 → 其余 4xx → 未知。
     * 本函数只新增语义出口，不改变 inspect/isTransientError 的重试决定。
     */
    fun classify(error: Throwable): ProviderErrorClass {
        val snapshot = analyze(error)
        val status = snapshot.status
        val text = snapshot.text
        fun hasCode(codesToMatch: Set<String>): Boolean =
            snapshot.codes.any { it in codesToMatch } || codesToMatch.any { snapshot.lowerText.contains(it) }
        if (snapshot.permanentQuota) return ProviderErrorClass.QUOTA
        if (snapshot.perDayQuota) return ProviderErrorClass.QUOTA
        if (status == 400 && CONTEXT_OVERFLOW_PATTERNS.any { it.containsMatchIn(text) }) {
            return ProviderErrorClass.CONTEXT_OVERFLOW
        }
        if (status == 400 && snapshot.bodyTransient) return ProviderErrorClass.TRANSIENT
        if (status == 401 || status == 403) return ProviderErrorClass.AUTH
        if (status == 400 && AUTH_TEXT.containsMatchIn(text)) return ProviderErrorClass.AUTH
        if (status == 402 || hasCode(QUOTA_CODES)) return ProviderErrorClass.QUOTA
        if (!snapshot.lowerText.contains("token_quota_exceeded") && QUOTA_TEXT.containsMatchIn(text)) {
            return ProviderErrorClass.QUOTA
        }
        val rateLimitCode = snapshot.codes.any {
            it.contains("rate_limit") || it == "too_many_requests" || it == "throttlingexception"
        } || listOf("rate_limit", "too_many_requests", "throttlingexception").any { snapshot.lowerText.contains(it) }
        if (status == 429 || rateLimitCode || RATE_LIMIT_TEXT.containsMatchIn(text)) {
            return ProviderErrorClass.RATE_LIMIT
        }
        if (
            status in setOf(408, 409, 529) || (status != null && status >= 500) ||
                hasCode(SERVER_CODES) || SERVER_ERROR_TEXT.containsMatchIn(text)
        ) {
            return ProviderErrorClass.TRANSIENT
        }
        if (status != null && status in 400..499) return ProviderErrorClass.INVALID_REQUEST
        return ProviderErrorClass.UNKNOWN
    }

    /**
     * 转储治理：判断一次 HTTP 失败是否为终态（确定性）失败，仅这类失败值得落盘。
     * 复用 [classify] 的共享快照：429/限流与 5xx/服务端临时故障会被重试策略消化，不落盘；
     * 其余 4xx（含上下文溢出、鉴权、配额耗尽、invalid_request 等）落盘。
     * 不改变 [inspect]/[classify] 的重试决定与语义出口。
     */
    internal fun isDeterministicFailure(status: Int, body: String): Boolean {
        // 429 与所有 5xx 由重试策略消化；其余 4xx 才可能是终态失败。
        if (status !in 400..499 || status == 429) return false
        // 4xx 中携带临时体码/服务端过载信号的同样会被重试消化，排除掉。
        return when (classify(KoogHttpClientException(statusCode = status, errorBody = body))) {
            ProviderErrorClass.RATE_LIMIT, ProviderErrorClass.TRANSIENT -> false
            else -> true
        }
    }

    private fun decimalMillis(value: String, multiplier: BigDecimal): Long? = runCatching {
        // 禁止NaN/Infinity/负值/指数记法；亚毫秒向上取整，不能早于服务端下限。
        if (!value.matches(Regex("[0-9]+(?:\\.[0-9]+)?"))) return null
        BigDecimal(value).multiply(multiplier).setScale(0, RoundingMode.CEILING).longValueExact()
    }.getOrNull()

    private fun protobufDurationMillis(value: String): Long? {
        if (!value.matches(Regex("[0-9]+(?:\\.[0-9]{1,9})?s"))) return null
        return decimalMillis(value.dropLast(1), BigDecimal(1000))
    }

    private fun content(value: JsonElement?): String? = (value as? JsonPrimitive)?.contentOrNull

    private fun httpDateDelay(value: String, serverDate: String?, nowMillis: Long): Long? = runCatching {
        val target = parseHttpDate(value, nowMillis) ?: return null
        // 有Date时按服务器时钟算差，避免本机时钟快导致提前重试。
        val baseline = serverDate?.let { parseHttpDate(it, nowMillis) } ?: Instant.ofEpochMilli(nowMillis)
        java.time.Duration.between(baseline, target).toMillis().coerceAtLeast(0)
    }.getOrNull()

    /** RFC 9110要求接收方兼容IMF-fixdate及两种历史HTTP-date格式。 */
    private fun parseHttpDate(value: String, nowMillis: Long): Instant? {
        runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
            .getOrNull()?.let { return it }
        val currentYear = Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC).year
        val rfc850 = DateTimeFormatterBuilder().parseCaseInsensitive()
            .appendPattern("EEEE, dd-MMM-")
            .appendValueReduced(ChronoField.YEAR, 2, 2, currentYear - 49)
            .appendPattern(" HH:mm:ss zzz").toFormatter(Locale.US)
        runCatching { ZonedDateTime.parse(value, rfc850).toInstant() }.getOrNull()?.let { return it }
        val asctime = DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss uuuu", Locale.US)
        return runCatching {
            LocalDateTime.parse(value.replace(Regex("\\s+"), " "), asctime).toInstant(ZoneOffset.UTC)
        }.getOrNull()
    }

}

@Serializable
private data class ErrorEnvelope(val error: ProviderError? = null)

@Serializable
private data class ProviderError(
    val code: JsonElement? = null,
    val type: JsonElement? = null,
    val status: JsonElement? = null,
    val message: JsonElement? = null,
    val details: JsonElement? = null,
)

@Serializable
private data class ProviderErrorDetail(
    @SerialName("@type") val type: String? = null,
    val retryDelay: String? = null,
    val violations: List<QuotaViolation> = emptyList(),
)

@Serializable
private data class QuotaViolation(val quotaId: String? = null)
