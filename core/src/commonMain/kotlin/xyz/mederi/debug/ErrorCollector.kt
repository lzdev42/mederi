package xyz.mederi.debug

import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.streaming.IncompleteStreamException
import xyz.mederi.infrastructure.koog.JsonRecordException
import xyz.mederi.infrastructure.koog.briefProblem
import xyz.mederi.config.MederiIdentity
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.ConnectException
import java.net.UnknownHostException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 统一错误收集器：从任何 [Throwable] 中提取真正能解决问题的结构化诊断信息。
 *
 * 本模块是错误信息的**唯一真理源**——所有 catch 块只需调一次 [collect]，
 * 内部自动完成诊断提取 + 日志输出 + 历史记录。调用方不再需要分别调
 * `DebugLog.error` / `SseDiagnostics.extract` / `StreamTrace.record`。
 *
 * 提取的信息：
 * - 异常类型（类名）+ 完整消息
 * - cause 链（完整，类名 → 首行消息，最多 8 层）
 * - 堆栈跟踪摘要（前 30 帧，去 reflect 噪音）
 * - HTTP 状态码 + 错误体（从 [KoogHttpClientException] 提取）
 * - 网络异常类型（超时/重置/TLS/DNS）
 * - 错误分类（[ErrorCategory]）+ 严重级别（[ErrorSeverity]）
 * - 发生上下文（阶段、供应商、模型、会话、工具名）
 * - 恢复建议（用户可操作的下一步）
 * - 完整人类可读诊断报告（[ErrorRecord.fullDiagnostic]）
 *
 * ## 用法
 *
 * ```
 * val record = ErrorCollector.collect(throwable, ErrorContext(
 *     phase = "model_call",
 *     sessionId = sessionId,
 *     providerName = provider.name,
 *     modelName = model.name
 * ))
 * // 内部已完成 DebugLog.error 输出，调用方无需再打
 * // 发到事件总线
 * emit(sessionId, EventType.MESSAGE_ERROR, payload = record.toPayload())
 * ```
 *
 * ## 查询
 *
 * - [recent]：获取最近 50 条错误记录（ring buffer）
 * - [recentForSession]：按会话过滤
 * - [get]：按 errorId 精确查
 *
 * ## 跨进程（server → wasmJs）
 *
 * [ErrorRecord.toPayload] 把全部字段序列化为 `Map<String, String>`，
 * 经事件总线传到 wasmJs 客户端：UI 简报读 "error"，点击详情读 "fullDiagnostic"。
 * JVM 端可通过 [get] / [recent] 访问内存历史，取回完整 [ErrorRecord]。
 */
object ErrorCollector {

    private val recentErrors = ConcurrentLinkedDeque<ErrorRecord>()

    private const val MAX_HISTORY = 50
    private const val MAX_STACK_FRAMES = 5
    private const val MAX_CAUSE_DEPTH = 8
    private const val MAX_STACK_TRACE_LEN = 1000
    private const val MAX_SERVER_MESSAGE_LEN = 300

    /** 错误体解析：宽容模式（容忍供应商/代理返回的杂 JSON），禁止手拼/手解 JSON。 */
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * 从异常中提取结构化错误记录。
     *
     * 内部自动完成：
     * 1. 诊断提取（HTTP 状态码 / 网络类型 / cause 链 / 堆栈）
     * 2. 分类 + 严重级别推导
     * 3. 恢复建议生成
     * 4. DebugLog.error 输出（调用方无需再打日志）
     * 5. 存入内存历史
     *
     * @param throwable 异常（不能为 null）
     * @param context 错误发生时的上下文
     * @return 结构化错误记录
     */
    fun collect(throwable: Throwable, context: ErrorContext = ErrorContext()): ErrorRecord {
        val diag = extractDiagnostics(throwable)
        // 流式异常把帧循环遥测挂在 suppressed 上跨调用链传递；context 显式传入时优先。
        val telemetry = extractStreamTelemetry(throwable)

        val category = categorize(throwable, diag, context.phase)
        val severity = severityOf(category)
        val causeChain = extractCauseChain(throwable)
        val stackTrace = formatStackTrace(throwable, MAX_STACK_FRAMES)
        val recovery = suggestRecovery(category, throwable, diag, context)
        val serverMessage = extractServerMessage(diag.errorBody)
        val streamElapsedMs = context.streamElapsedMs ?: telemetry?.streamElapsedMs
        val streamCharsReceived = context.streamCharsReceived ?: telemetry?.streamCharsReceived
        val fullDiagnostic = buildDiagnostic(
            throwable, category, severity, diag, stackTrace, context,
            serverMessage, streamElapsedMs, streamCharsReceived
        )

        val record = ErrorRecord(
            id = "err_${UUID.randomUUID().toString().take(8)}",
            timestamp = Instant.now().toString(),
            category = category,
            severity = severity,
            exceptionType = throwable::class.qualifiedName ?: throwable.javaClass.name,
            exceptionMessage = throwable.message ?: "",
            causeChain = causeChain,
            stackTrace = stackTrace,
            httpStatusCode = diag.httpStatusCode,
            errorBody = diag.errorBody,
            serverMessage = serverMessage,
            networkErrorType = diag.networkErrorType,
            failureMode = diag.failureMode,
            phase = context.phase,
            providerId = context.providerId,
            providerName = context.providerName,
            modelId = context.modelId,
            modelName = context.modelName,
            sessionId = context.sessionId,
            toolName = context.toolName,
            streamElapsedMs = streamElapsedMs,
            streamCharsReceived = streamCharsReceived,
            streamChunksReceived = context.streamChunksReceived ?: telemetry?.streamChunksReceived,
            recoverySuggestion = recovery,
            fullDiagnostic = fullDiagnostic
        )

        // 内部日志：调用方无需再打 DebugLog.error
        DebugLog.error("ErrorCollector", record.fullDiagnostic, throwable)

        addToHistory(record)
        return record
    }

    /** 便捷重载 */
    fun collect(throwable: Throwable, phase: String, sessionId: String? = null): ErrorRecord =
        collect(throwable, ErrorContext(phase = phase, sessionId = sessionId))

    /**
     * 收集无异常上下文的结构化警告记录（不依赖 [Throwable]）。
     *
     * 断流（流式连接提前结束且无 finish 标记）等"静默失败"不是异常、进不了 [collect]，
     * 但仍是用户需要知道的不完整事件。统一走本出口生成 WARNING 级 [ErrorRecord]，
     * 经同一事件通道 → UI 单一错误展示（ErrorBoard / 详细报告），不再散落进各消息。
     */
    fun collectWarning(
        message: String,
        detail: String? = null,
        context: ErrorContext = ErrorContext()
    ): ErrorRecord {
        val fullDiagnostic = buildString {
            appendLine(headerLine(ErrorSeverity.WARNING, ErrorCategory.NETWORK, FailureMode.PREMATURE_CLOSE))
            appendLine("Problem: The streaming reply may be incomplete.")
            appendLine("Facts:")
            appendLine("  Phase: ${context.phase}")
            context.sessionId?.takeIf { it.isNotBlank() }?.let { appendLine("  Session: $it") }
            context.providerName?.takeIf { it.isNotBlank() }?.let {
                appendLine("  Provider: $it (${context.providerId ?: "?"})")
            }
            context.modelName?.takeIf { it.isNotBlank() }?.let {
                appendLine("  Model: $it (${context.modelId ?: "?"})")
            }
            appendLine("Exception chain (innermost): none (silent stream interruption)")
            appendLine("Suggestion: Resend the message or press Continue.")
        }
        val record = ErrorRecord(
            id = "err_${UUID.randomUUID().toString().take(8)}",
            timestamp = Instant.now().toString(),
            category = ErrorCategory.NETWORK,
            severity = ErrorSeverity.WARNING,
            exceptionType = "StreamInterrupted",
            exceptionMessage = message,
            causeChain = emptyList(),
            stackTrace = "(silent stream interruption, no exception)",
            failureMode = FailureMode.PREMATURE_CLOSE,
            phase = context.phase,
            providerId = context.providerId,
            providerName = context.providerName,
            modelId = context.modelId,
            modelName = context.modelName,
            sessionId = context.sessionId,
            toolName = context.toolName,
            recoverySuggestion = "The reply may be incomplete. Resend the message or press Continue.",
            fullDiagnostic = fullDiagnostic
        )
        DebugLog.error("ErrorCollector", "WARNING: $message")
        addToHistory(record)
        return record
    }

    /** 获取最近 N 条错误记录（新的在前） */
    fun recent(): List<ErrorRecord> = recentErrors.toList()

    /** 获取指定会话的最近错误记录 */
    fun recentForSession(sessionId: String): List<ErrorRecord> =
        recentErrors.filter { it.sessionId == sessionId }.toList()

    /** 按 errorId 精确查询 */
    fun get(errorId: String): ErrorRecord? = recentErrors.find { it.id == errorId }

    /** 清空历史 */
    fun clearHistory() { recentErrors.clear() }

    /**
     * 流式遥测载体：以 suppressed 异常挂在流异常上，使 [collect] 无需改变上层调用链即可取到帧循环计数。
     */
    internal class StreamTelemetryCarrier(
        val streamElapsedMs: Long,
        val streamCharsReceived: Long,
        val streamChunksReceived: Int
    ) : Throwable("stream telemetry")

    /** 把断流前累计的流式遥测附加到异常上，随异常传到 [collect]。 */
    fun attachStreamTelemetry(
        throwable: Throwable,
        elapsedMs: Long,
        charsReceived: Long,
        chunksReceived: Int
    ) {
        throwable.addSuppressed(StreamTelemetryCarrier(elapsedMs, charsReceived, chunksReceived))
    }

    private fun extractStreamTelemetry(throwable: Throwable): StreamTelemetryCarrier? {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            cur.suppressed.firstNotNullOfOrNull { it as? StreamTelemetryCarrier }?.let { return it }
            cur = cur.cause
            depth++
        }
        return null
    }

    // ==================================================================
    // 诊断提取（原 SseDiagnostics 逻辑，吸收为内部）
    // ==================================================================

    /** 断流模式分类——回答"谁的责任" */
    enum class FailureMode {
        HTTP_ERROR,      // 服务端返回了非 2xx HTTP 状态码
        PREMATURE_CLOSE, // HTTP 2xx 但流提前结束
        NETWORK_ERROR,   // 网络层异常（超时/重置/TLS/DNS）
        CANCELLED,       // 用户中止
        UNKNOWN
    }

    /** 从异常链中提取的诊断信息 */
    data class DiagnosticInfo(
        val failureMode: FailureMode,
        val httpStatusCode: Int? = null,
        val errorBody: String? = null,
        val networkErrorType: String? = null,
        val networkErrorMessage: String? = null,
        val causeChain: List<String> = emptyList()
    ) {
        /** 人类可读摘要 */
        fun summary(): String = when (failureMode) {
            FailureMode.HTTP_ERROR -> buildString {
                append("HTTP $httpStatusCode")
                errorBody?.take(120)?.let { if (it.isNotBlank()) append(": $it") }
            }
            FailureMode.PREMATURE_CLOSE -> when (networkErrorType) {
                "SseIdleTimeout" -> "流式连接空闲超时：服务器长时间未输出后续数据"
                IncompleteStreamException::class.simpleName -> "流式响应结束时未收到结束帧"
                else -> "服务器关闭连接但未发送结束标记"
            }
            FailureMode.NETWORK_ERROR -> buildString {
                append("网络错误")
                networkErrorType?.let { append("($it)") }
                networkErrorMessage?.take(120)?.let { append(": $it") }
            }
            FailureMode.CANCELLED -> "用户中止"
            FailureMode.UNKNOWN -> buildString {
                networkErrorType?.let { append(it) }
                networkErrorMessage?.take(120)?.let { append(": $it") } ?: run {
                    if (networkErrorType == null) append("未知错误")
                }
            }
        }

        /** 责任方判定 */
        val responsibleParty: String get() = when (failureMode) {
            // 429 语义是服务端限流，虽属 4xx 仍归 SERVER；无状态码时不翻案，维持 SERVER。
            FailureMode.HTTP_ERROR -> when {
                httpStatusCode == 429 || httpStatusCode in 500..599 -> "SERVER"
                httpStatusCode in 400..499 -> "CLIENT"
                else -> "SERVER"
            }
            FailureMode.PREMATURE_CLOSE ->
                if (networkErrorType == IncompleteStreamException::class.simpleName) "UNKNOWN" else "SERVER"
            FailureMode.NETWORK_ERROR -> "NETWORK"
            FailureMode.CANCELLED -> "CLIENT"
            FailureMode.UNKNOWN -> "UNKNOWN"
        }
    }

    /**
     * 从 HTTP 错误体（errorBody JSON）中提取供应商返回的真实错误信息。
     *
     * 各供应商错误 JSON 形状不一：OpenAI/OpenRouter/Google 为 `{"error":{"message":"..."}}`、
     * Anthropic 为 `{"error":{"type":"...","message":"..."}}`、FastAPI 为 `{"detail":"..."}`。
     * 解析失败（非 JSON，如代理返回纯文本）时回退到错误体首行非空文本。
     *
     * 提取出的真实信息用于 ErrorBoard 简报——429 时用户需要区分"欠费"还是"限流"，
     * 而不是只看到 `Error from client: xxx (HTTP 429)` 这种干瘪异常名。
     */
    fun extractServerMessage(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        val root = runCatching {
            lenientJson.parseToJsonElement(errorBody)
        }.getOrNull()
        val found = root?.let(::findErrorMessage)
        if (!found.isNullOrBlank()) return found.trim().take(MAX_SERVER_MESSAGE_LEN)
        // 非 JSON 错误体：取首行非空文本
        return errorBody.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(MAX_SERVER_MESSAGE_LEN)
    }

    /**
     * [extractServerMessage] 的 [Throwable] 重载：沿 cause 链找
     * [KoogHttpClientException].errorBody 再解析。供重试提示等轻量场景复用同一套提取逻辑。
     */
    fun extractServerMessage(throwable: Throwable?): String? =
        throwable?.let { extractServerMessage(extractDiagnostics(it).errorBody) }

    private fun findErrorMessage(el: JsonElement?): String? {
        if (el == null || el is JsonNull) return null
        return when (el) {
            is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            is JsonObject ->
                el["message"]?.let(::findErrorMessage)
                    ?: el["error"]?.let(::findErrorMessage)
                    ?: el["detail"]?.let(::findErrorMessage)
                    ?: (el["promptFeedback"] as? JsonObject)?.get("blockReason")
                        ?.let(::findErrorMessage)?.let { "Google blocked the prompt ($it)" }
            is JsonArray -> el.firstNotNullOfOrNull { findErrorMessage(it) }
        }
    }

    /**
     * 从异常链中提取诊断信息。
     *
     * 沿 cause 链最多查 8 层，优先找 [KoogHttpClientException]（含 HTTP 状态码），
     * 其次识别底层网络异常类型。CancellationException 直接判 CANCELLED。
     */
    fun extractDiagnostics(throwable: Throwable?): DiagnosticInfo {
        if (throwable == null) return DiagnosticInfo(FailureMode.UNKNOWN)
        if (throwable is kotlinx.coroutines.CancellationException) {
            return DiagnosticInfo(
                failureMode = FailureMode.CANCELLED,
                networkErrorType = throwable::class.simpleName,
                networkErrorMessage = throwable.message
            )
        }

        val chain = mutableListOf<String>()
        var koogException: KoogHttpClientException? = null
        var networkException: Throwable? = null
        var networkType: String? = null
        var sseTimeoutException: Throwable? = null
        var incompleteStream: IncompleteStreamException? = null

        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            val cls = cur::class.qualifiedName ?: cur.javaClass.name
            val msg = cur.message?.lineSequence()?.firstOrNull()?.take(120)
            chain.add(if (msg != null) "$cls → $msg" else cls)

            if (sseTimeoutException == null && (cur is xyz.mederi.http.SseIdleTimeoutException || cur::class.simpleName == "SseIdleTimeoutException" || cur.message?.contains("SSE idle timeout") == true)) {
                sseTimeoutException = cur
            }

            if (cur is IncompleteStreamException) incompleteStream = cur

            // SSE/LLM 包装层可能只有 message，优先保留内层状态码或原始错误体。
            if (cur is KoogHttpClientException) {
                val previous = koogException
                if (previous == null || (previous.statusCode == null && cur.statusCode != null) ||
                    (previous.statusCode == cur.statusCode && previous.errorBody.isNullOrBlank() &&
                        !cur.errorBody.isNullOrBlank())) {
                    koogException = cur
                }
            }

            if (networkException == null && isNetworkException(cur)) {
                networkException = cur
                networkType = networkExceptionType(cur)
            }

            cur = cur.cause
            depth++
        }

        // 流式闲置超时直接判定为 PREMATURE_CLOSE（断流，触发 UI 自动/手动 Continue 续写）
        if (sseTimeoutException != null) {
            return DiagnosticInfo(
                failureMode = FailureMode.PREMATURE_CLOSE,
                networkErrorType = "SseIdleTimeout",
                networkErrorMessage = sseTimeoutException.message?.lineSequence()?.firstOrNull()?.take(120) ?: "流式连接空闲超时",
                causeChain = chain
            )
        }

        // 优先用 HTTP 状态码判定
        if (koogException != null && (koogException.statusCode != null || !koogException.errorBody.isNullOrBlank())) {
            return DiagnosticInfo(
                failureMode = FailureMode.HTTP_ERROR,
                httpStatusCode = koogException.statusCode,
                errorBody = koogException.errorBody,
                networkErrorType = throwable::class.simpleName,
                networkErrorMessage = throwable.message?.lineSequence()?.firstOrNull()?.take(120),
                causeChain = chain
            )
        }

        if (incompleteStream != null) {
            return DiagnosticInfo(
                failureMode = FailureMode.PREMATURE_CLOSE,
                networkErrorType = IncompleteStreamException::class.simpleName,
                networkErrorMessage = throwable.message?.lineSequence()?.lastOrNull { it.isNotBlank() }?.take(200)
                    ?: incompleteStream.message,
                causeChain = chain,
            )
        }

        // 其次用网络异常类型判定
        if (networkException != null) {
            return DiagnosticInfo(
                failureMode = FailureMode.NETWORK_ERROR,
                networkErrorType = networkType ?: networkException::class.simpleName,
                networkErrorMessage = networkException.message?.lineSequence()?.firstOrNull()?.take(120),
                causeChain = chain
            )
        }

        // KoogHttpClientException 但没有 statusCode（流读取中途异常）
        if (koogException != null) {
            return DiagnosticInfo(
                failureMode = FailureMode.NETWORK_ERROR,
                networkErrorType = throwable::class.simpleName,
                networkErrorMessage = koogException.message?.lineSequence()?.firstOrNull()?.take(120)
                    ?: throwable.message?.lineSequence()?.firstOrNull()?.take(120),
                causeChain = chain
            )
        }

        return DiagnosticInfo(
            failureMode = FailureMode.UNKNOWN,
            networkErrorType = throwable::class.simpleName,
            networkErrorMessage = throwable.message?.lineSequence()?.firstOrNull()?.take(120),
            causeChain = chain
        )
    }

    internal fun isNetworkException(e: Throwable): Boolean {
        if (e is xyz.mederi.http.SseIdleTimeoutException || e::class.simpleName == "SseIdleTimeoutException" ||
            e is SocketException || e is SocketTimeoutException || e is ConnectException ||
            e is UnknownHostException || e is SSLException || e is SSLHandshakeException ||
            e is java.io.EOFException || e is java.nio.channels.ClosedChannelException
        ) return true
        val className = e::class.simpleName ?: e.javaClass.simpleName
        if (className.contains("StreamReset") || className.contains("Http2") || className.contains("H2Stream")) return true
        val msg = (e.message ?: "").lowercase()
        return msg.contains("stream reset") || msg.contains("connection reset") || msg.contains("broken pipe")
    }

    internal fun networkExceptionType(e: Throwable): String = when {
        e is xyz.mederi.http.SseIdleTimeoutException || e::class.simpleName == "SseIdleTimeoutException" -> "SseIdleTimeout"
        e is java.io.EOFException -> "连接提前结束(EOF)"
        e is java.nio.channels.ClosedChannelException -> "网络通道已关闭"
        e is SocketTimeoutException -> "SocketTimeout"
        e is ConnectException -> "ConnectionRefused"
        e is UnknownHostException -> "DNS解析失败"
        e is SSLHandshakeException -> "TLS握手失败"
        e is SSLException -> "TLS错误"
        e is SocketException -> when {
            e.message?.lowercase()?.contains("reset") == true -> "连接被重置"
            e.message?.lowercase()?.contains("closed") == true -> "连接已关闭"
            e.message?.lowercase()?.contains("broken") == true -> "连接断裂"
            else -> "Socket异常"
        }
        (e::class.simpleName ?: e.javaClass.simpleName).contains("StreamReset") ||
            (e.message ?: "").lowercase().contains("stream reset") -> "HTTP/2流被重置"
        (e.message ?: "").lowercase().contains("connection reset") -> "连接被重置"
        (e.message ?: "").lowercase().contains("broken pipe") -> "连接断裂"
        else -> e::class.simpleName ?: "网络异常"
    }

    // ==================================================================
    // 分类与严重级别
    // ==================================================================

    private fun categorize(
        throwable: Throwable,
        diag: DiagnosticInfo,
        phase: String
    ): ErrorCategory {
        if (throwable is kotlinx.coroutines.CancellationException) return ErrorCategory.CANCELLED

        if (phase.startsWith("tool") || phase == "tool_call") return ErrorCategory.TOOL

        val msg = (throwable.message ?: "").lowercase()
        if (msg.contains("no api key") || msg.contains("apikey") || msg.contains("api key")) return ErrorCategory.CONFIG
        if (msg.contains("model not found") || msg.contains("provider for model") || msg.contains("no ai model")) return ErrorCategory.CONFIG

        val httpStatus = diag.httpStatusCode
        if (httpStatus != null) {
            if (httpStatus == 401 || httpStatus == 403) return ErrorCategory.AUTH
            if (httpStatus == 429) return ErrorCategory.RATE_LIMIT
            if (httpStatus in 400..499) return ErrorCategory.API
            if (httpStatus in 500..599) return ErrorCategory.API
        }

        if (searchCauseChain(throwable, listOf("invalid api key", "unauthorized", "forbidden", "authentication"))) return ErrorCategory.AUTH
        if (searchCauseChain(throwable, listOf("429", "rate limit", "ratelimit", "quota", "rpm", "tpm", "too many requests"))) return ErrorCategory.RATE_LIMIT
        if (diag.failureMode == FailureMode.HTTP_ERROR) return ErrorCategory.API
        if (diag.failureMode == FailureMode.NETWORK_ERROR || diag.failureMode == FailureMode.PREMATURE_CLOSE) return ErrorCategory.NETWORK
        if (searchCauseChain(throwable, listOf("serialization", "deserialization", "json", "parse", "no creators", "missing field"))) return ErrorCategory.SERIALIZATION
        if (throwable is IllegalStateException) return ErrorCategory.STATE

        return ErrorCategory.INTERNAL
    }

    private fun severityOf(category: ErrorCategory): ErrorSeverity = when (category) {
        ErrorCategory.CANCELLED -> ErrorSeverity.WARNING
        ErrorCategory.RATE_LIMIT -> ErrorSeverity.RECOVERABLE
        ErrorCategory.NETWORK -> ErrorSeverity.RECOVERABLE
        ErrorCategory.CONFIG -> ErrorSeverity.FATAL
        ErrorCategory.AUTH -> ErrorSeverity.FATAL
        ErrorCategory.API -> ErrorSeverity.FATAL
        ErrorCategory.TOOL -> ErrorSeverity.WARNING
        ErrorCategory.SERIALIZATION -> ErrorSeverity.FATAL
        ErrorCategory.STATE -> ErrorSeverity.FATAL
        ErrorCategory.INTERNAL -> ErrorSeverity.FATAL
    }

    private fun suggestRecovery(
        category: ErrorCategory,
        throwable: Throwable,
        diag: DiagnosticInfo,
        context: ErrorContext
    ): String = when (category) {
        ErrorCategory.AUTH -> "API Key 无效或已过期。请在设置页检查 ${context.providerName ?: "供应商"} 的 API Key。"
        ErrorCategory.RATE_LIMIT -> "供应商限流/配额用尽。请稍后重试，或切换到其他供应商/模型。"
        ErrorCategory.NETWORK -> when (diag.networkErrorType) {
            "SseIdleTimeout" ->
                "${MederiIdentity.displayName} 因 SSE 空闲超过等待阈值而停止本次请求，这不证明网络断开。自动续写未恢复时，可发送 Continue。"
            IncompleteStreamException::class.simpleName ->
                "${MederiIdentity.displayName} 未收到流式响应的结束帧。自动续写未恢复时，可发送 Continue。"
            else -> "网络连接异常（${diag.networkErrorType ?: "未知"}）。请检查网络/代理/VPN 后重试。"
        }
        ErrorCategory.CONFIG -> "配置错误：${throwable.message ?: "未知"}。请检查模型/供应商设置。"
        ErrorCategory.API -> {
            val status = diag.httpStatusCode
            val body = diag.errorBody?.take(200)
            val response = status?.let { "API 返回错误 HTTP $it" } ?: "API 返回错误"
            "$response${body?.let { ": $it" } ?: ""}。请检查模型参数或联系供应商。"
        }
        ErrorCategory.TOOL -> "工具执行失败（${context.toolName ?: "未知工具"}）。请检查工具参数或重试。"
        ErrorCategory.SERIALIZATION -> "数据序列化/反序列化错误。可能是模型输出格式异常，请重试或切换模型。"
        ErrorCategory.STATE -> "会话状态错误：${throwable.message ?: "未知"}。请尝试重新发送或重启会话。"
        ErrorCategory.CANCELLED -> "操作已被取消。"
        ErrorCategory.INTERNAL -> "内部错误。请查看完整诊断日志，必要时重启应用。"
    }

    // ==================================================================
    // cause 链与堆栈
    // ==================================================================

    private fun extractCauseChain(throwable: Throwable): List<String> {
        val chain = mutableListOf<String>()
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            val cls = cur::class.qualifiedName ?: cur.javaClass.name
            val msg = cur.message?.lineSequence()?.firstOrNull()?.take(200)
            chain.add(if (msg != null) "$cls → $msg" else cls)
            cur = cur.cause
            depth++
        }
        return chain
    }

    private fun formatStackTrace(throwable: Throwable, maxFrames: Int): String {
        val frames = throwable.stackTrace.filter { frame ->
            val cls = frame.className
            cls.startsWith("xyz.mederi.") || cls.startsWith("ai.koog.")
        }
        if (frames.isEmpty()) return ""
        val result = buildString {
            for (frame in frames.take(maxFrames)) {
                val cls = frame.className.substringAfterLast('.')
                val method = if (frame.methodName != cls) "${cls}.${frame.methodName}" else cls
                val file = frame.fileName ?: "<unknown>"
                appendLine("    at $method($file:${frame.lineNumber})")
            }
        }
        return if (result.length > MAX_STACK_TRACE_LEN) result.take(MAX_STACK_TRACE_LEN) else result
    }

    private fun searchCauseChain(throwable: Throwable, markers: List<String>): Boolean {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 6) {
            val text = ((cur.message ?: "") + " " + cur.javaClass.simpleName).lowercase()
            if (markers.any { text.contains(it) }) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    // ==================================================================
    // 完整诊断报告
    // ==================================================================

    private fun appVersion(): String =
        System.getProperty("app.version")?.takeIf { it.isNotBlank() } ?: "dev"

    private fun headerLine(
        severity: ErrorSeverity,
        category: ErrorCategory,
        failureMode: FailureMode
    ): String = "[$severity] ${category.name} / ${failureMode.name} · ${Instant.now()} · " +
        "${MederiIdentity.displayName} ${appVersion()} (${System.getProperty("os.name")}/${System.getProperty("os.arch")})"

    /** 单行事实文本：剥离换行并按上限截断，避免撑爆报告行数。 */
    private fun singleLineFact(text: String?, stripClientWrapper: Boolean = false): String? {
        if (text.isNullOrBlank()) return null
        val cleaned = if (stripClientWrapper) text.replace("Error from client:", "") else text
        return cleaned.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() }
            ?.take(200)
            ?.takeIf { it.isNotEmpty() }
    }

    /** 表 1：按 ErrorCategory 生成一句话 Problem（带 serverMessage 槽位）。 */
    private fun problemForCategory(
        category: ErrorCategory,
        diag: DiagnosticInfo,
        serverMessage: String?
    ): String {
        val detail = singleLineFact(serverMessage)?.let { ": $it" } ?: ""
        return when (category) {
            ErrorCategory.NETWORK -> "The streaming connection was interrupted and the reply may be incomplete.$detail"
            ErrorCategory.API -> if (diag.responsibleParty == "CLIENT") {
                "Provider rejected the request.$detail"
            } else {
                "Provider returned a server-side error.$detail"
            }
            ErrorCategory.AUTH -> "The API key is invalid or expired.$detail"
            ErrorCategory.RATE_LIMIT -> "The provider is rate-limiting requests or the quota is exhausted.$detail"
            ErrorCategory.CONFIG -> "Configuration is invalid.$detail"
            ErrorCategory.SERIALIZATION -> "The response data could not be parsed.$detail"
            ErrorCategory.STATE -> "Session state is invalid.$detail"
            ErrorCategory.TOOL -> "Tool execution failed.$detail"
            ErrorCategory.CANCELLED -> "The operation was cancelled by the user.$detail"
            ErrorCategory.INTERNAL -> "An internal error occurred.$detail"
        }
    }

    /** 表 2：按 FailureMode 选字段；只输出有值的行，并补项目帧/会话/供应商/模型。 */
    private fun englishNetworkType(type: String?): String? = when (type) {
        null -> null
        "连接提前结束(EOF)" -> "PrematureEof"
        "网络通道已关闭" -> "ChannelClosed"
        "SocketTimeout" -> "SocketTimeout"
        "ConnectionRefused" -> "ConnectionRefused"
        "DNS解析失败" -> "DnsResolutionFailed"
        "TLS握手失败" -> "TlsHandshakeFailed"
        "TLS错误" -> "TlsError"
        "连接被重置" -> "ConnectionReset"
        "连接已关闭" -> "ConnectionClosed"
        "连接断裂" -> "BrokenPipe"
        "Socket异常" -> "SocketError"
        "HTTP/2流被重置" -> "Http2StreamReset"
        "网络异常" -> "NetworkError"
        else -> type
    }

    private fun factsForMode(
        diag: DiagnosticInfo,
        serverMessage: String?,
        context: ErrorContext,
        streamElapsedMs: Long?,
        streamCharsReceived: Long?,
        innermost: Throwable,
        stackTrace: String,
        throwable: Throwable
    ): List<String> = buildList {
        when (diag.failureMode) {
            FailureMode.HTTP_ERROR -> {
                val message = singleLineFact(serverMessage) ?: singleLineFact(diag.errorBody)
                val status = diag.httpStatusCode?.let { "HTTP $it" }
                if (status != null || message != null) {
                    add(listOfNotNull(status, message).joinToString(" · "))
                }
                add("Responsible: ${diag.responsibleParty}")
            }
            FailureMode.PREMATURE_CLOSE -> {
                if (streamElapsedMs != null && streamCharsReceived != null) {
                    add("Stream duration: ${streamElapsedMs}ms, ${streamCharsReceived} chars received")
                }
                englishNetworkType(diag.networkErrorType)?.let { add("Network: $it") }
            }
            FailureMode.NETWORK_ERROR -> {
                englishNetworkType(diag.networkErrorType)?.let { add("Network: $it") }
                singleLineFact(innermost.message, stripClientWrapper = true)?.let { add("Detail: $it") }
            }
            FailureMode.CANCELLED -> add("Cancelled by user")
            FailureMode.UNKNOWN -> Unit
        }
        // JSON 解析失败：报告只补一行「错在哪 + 期望什么」，仿 Foundation 的一句话定位，
        // 不带栈/字段全集/原文片段（JsonRecordException 不保留参数值，此处只取脱敏摘要）。
        generateSequence(throwable) { it.cause }.take(MAX_CAUSE_DEPTH)
            .filterIsInstance<JsonRecordException>()
            .firstOrNull()
            ?.let { add("JSON error (${it.kind.label}): ${it.briefProblem(exact = false)}") }
        val firstFrame = stackTrace.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        add(firstFrame?.let { "Last project frame: $it" } ?: "no project frames (network-level error)")
        if (context.phase.isNotBlank()) add("Phase: ${context.phase}")
        context.sessionId?.takeIf { it.isNotBlank() }?.let { add("Session: $it") }
        context.providerName?.takeIf { it.isNotBlank() }?.let { name ->
            val id = context.providerId?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            add("Provider: $name$id")
        }
        context.modelName?.takeIf { it.isNotBlank() }?.let { name ->
            val id = context.modelId?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
            add("Model: $name$id")
        }
    }

    /** 表 3：按 ErrorCategory 生成一句可操作的英文建议，不重复 Facts 内容。 */
    private fun suggestionForCategory(category: ErrorCategory): String = when (category) {
        ErrorCategory.NETWORK ->
            "Resend or press Continue. If streams die consistently on this provider, check network/proxy or switch provider."
        ErrorCategory.RATE_LIMIT -> "Wait and retry, or switch to another provider/model."
        ErrorCategory.AUTH -> "Check the API key for this provider in Settings."
        ErrorCategory.API -> "Check the request parameters or model settings, or contact the provider."
        ErrorCategory.CONFIG -> "Check the provider and model settings, then retry."
        ErrorCategory.SERIALIZATION -> "Retry or switch to another model if the response format stays invalid."
        ErrorCategory.STATE -> "Resend the message or restart the session."
        ErrorCategory.TOOL -> "Check the tool arguments or retry the action."
        ErrorCategory.CANCELLED -> "No action needed; resend if you want to continue."
        ErrorCategory.INTERNAL -> "Retry, and restart the app if the error persists."
    }

    private fun buildDiagnostic(
        throwable: Throwable,
        category: ErrorCategory,
        severity: ErrorSeverity,
        diag: DiagnosticInfo,
        stackTrace: String,
        context: ErrorContext,
        serverMessage: String?,
        streamElapsedMs: Long?,
        streamCharsReceived: Long?
    ): String {
        val innermost = generateSequence(throwable) { it.cause }.take(MAX_CAUSE_DEPTH).last()
        val exceptionLine = buildString {
            append(innermost::class.qualifiedName ?: innermost.javaClass.name)
            singleLineFact(innermost.message, stripClientWrapper = true)?.let { append(": $it") }
        }
        val facts = factsForMode(
            diag, serverMessage, context, streamElapsedMs, streamCharsReceived, innermost, stackTrace, throwable
        )
        return buildString {
            appendLine(headerLine(severity, category, diag.failureMode))
            appendLine("Problem: ${problemForCategory(category, diag, serverMessage)}")
            appendLine("Facts:")
            facts.forEach { appendLine("  $it") }
            appendLine("Exception chain (innermost): $exceptionLine")
            appendLine("Suggestion: ${suggestionForCategory(category)}")
        }
    }

    // ==================================================================
    // 历史管理
    // ==================================================================

    private fun addToHistory(record: ErrorRecord) {
        recentErrors.addFirst(record)
        while (recentErrors.size > MAX_HISTORY) {
            recentErrors.removeLast()
        }
    }
}

// ======================================================================
// 数据模型
// ======================================================================

enum class ErrorCategory {
    NETWORK, API, AUTH, RATE_LIMIT, TOOL, CONFIG, SERIALIZATION, STATE, CANCELLED, INTERNAL
}

enum class ErrorSeverity {
    FATAL, RECOVERABLE, WARNING
}

data class ErrorContext(
    val phase: String = "unknown",
    val sessionId: String? = null,
    val providerId: String? = null,
    val providerName: String? = null,
    val modelId: String? = null,
    val modelName: String? = null,
    val toolName: String? = null,
    /** 流开始到断开的毫秒数 */
    val streamElapsedMs: Long? = null,
    /** 断开前已收输出字符数 */
    val streamCharsReceived: Long? = null,
    /** 断开前已收 SSE 帧数 */
    val streamChunksReceived: Int? = null
)

data class ErrorRecord(
    val id: String,
    val timestamp: String,
    val category: ErrorCategory,
    val severity: ErrorSeverity,
    val exceptionType: String,
    val exceptionMessage: String,
    val causeChain: List<String>,
    val stackTrace: String,
    val httpStatusCode: Int? = null,
    val errorBody: String? = null,
    val serverMessage: String? = null,
    val networkErrorType: String? = null,
    val failureMode: ErrorCollector.FailureMode = ErrorCollector.FailureMode.UNKNOWN,
    val phase: String,
    val providerId: String? = null,
    val providerName: String? = null,
    val modelId: String? = null,
    val modelName: String? = null,
    val sessionId: String? = null,
    val toolName: String? = null,
    val recoverySuggestion: String? = null,
    val streamElapsedMs: Long? = null,
    val streamCharsReceived: Long? = null,
    val streamChunksReceived: Int? = null,
    val fullDiagnostic: String
) {
    /**
     * 转为事件 payload（Map<String, String>）——发到事件总线供 UI 消费。
     *
     * UI 读 "error" 显示简报，读 "errorId" 调 ErrorCollector.get(id) 取完整详情。
     * wasmJs 端无 ErrorCollector 访问，可直接读 "fullDiagnostic" 等字段。
     */
    fun toPayload(): Map<String, String> = buildMap {
        put("error", formatShortMessage())
        put("errorId", id)
        put("errorCategory", category.name)
        put("errorSeverity", severity.name)
        put("errorType", exceptionType)
        put("errorPhase", phase)
        httpStatusCode?.let { put("httpStatus", it.toString()) }
        errorBody?.let { put("errorBody", it) }
        serverMessage?.let { put("serverMessage", it) }
        networkErrorType?.let { put("networkErrorType", it) }
        put("failureMode", failureMode.name)
        providerName?.let { put("providerName", it) }
        modelName?.let { put("modelName", it) }
        toolName?.let { put("toolName", it) }
        streamElapsedMs?.let { put("streamElapsedMs", it.toString()) }
        streamCharsReceived?.let { put("streamCharsReceived", it.toString()) }
        streamChunksReceived?.let { put("streamChunksReceived", it.toString()) }
        recoverySuggestion?.let { put("recoverySuggestion", it) }
        put("fullDiagnostic", fullDiagnostic)
        if (causeChain.isNotEmpty()) put("causeChain", causeChain.joinToString("\n"))
    }

    /** 短消息——给 UI 简报用（一行，有分类前缀 + 上下文） */
    fun formatShortMessage(): String = buildString {
        // 优先展示供应商错误体里解析出的真实信息（如 429 是欠费还是限流），
        // 而不是异常类型 + message 首行（对 HTTP 错误往往只是干瘪的 client/status 描述）。
        val serverMsg = serverMessage?.trim()?.take(200)
        if (!serverMsg.isNullOrBlank()) {
            append("[$category] $serverMsg")
            httpStatusCode?.let { append(" (HTTP $it)") }
            return@buildString
        }
        if (category == ErrorCategory.NETWORK && causeChain.size > 1) {
            append("[$category] ")
            networkErrorType?.let { append(it).append(": ") }
            append(causeChain.last().take(200))
            return@buildString
        }
        val shortType = exceptionType.substringAfterLast('.')
        append("[$category] $shortType")
        if (exceptionMessage.isNotBlank()) {
            append(": ")
            append(exceptionMessage.lineSequence().firstOrNull()?.take(150) ?: exceptionMessage.take(150))
        }
        httpStatusCode?.let { append(" (HTTP $it)") }
    }
}
