package xyz.mederi.http

import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.ktor.KtorKoogHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.content.OutgoingContent
import io.ktor.util.AttributeKey
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.config.MederiIdentity
import xyz.mederi.config.MederiPaths
import xyz.mederi.debug.DebugLog
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.reflect.KClass

/**
 * Mederi 出站 HTTP 客户端的唯一工厂（唯一真理源）。
 *
 * 所有经 Koog 链路的 HTTP 请求（LLM 对话、models.dev 目录、MCP registry、模型列表拉取）
 * 都必须从这里创建客户端，统一注入 User-Agent 身份头。
 *
 * **禁止**在其他位置直接调用 HTTP 工厂解析器或使用 Koog 内部默认工厂——
 * 那会绕开 User-Agent 注入，且让"如何获取 UA"这一逻辑分散到各处。
 *
 * [userAgent] 由 Mederi 装配层启动时注入（app/shared 的 `AppInfo.userAgent`）；
 * 默认值仅供 core 被单独使用（如测试）时兜底，不应被业务依赖。
 */
object MederiHttpClientFactory : KoogHttpClient.Factory {

    private const val USER_AGENT_HEADER = "User-Agent"

    /** 出站 User-Agent 值：由 Mederi 装配层（MederiAiCore / server）初始化时注入。 */
    @Volatile
    var userAgent: String = MederiIdentity.displayName + "/dev"

    // Koog 的异常不保留响应头；在它转换异常之前统一保留服务器的重试指令。
    // 使用与上游默认工厂相同的 HttpClient() 引擎选择，不替换传输引擎或流式解析器。
    private val delegate: KtorKoogHttpClient.Factory by lazy {
        KtorKoogHttpClient.Factory(baseClient = HttpClient { install(ProviderFailureMetadata) })
    }

    override fun create(
        clientName: String,
        baseUrl: String,
        headers: Map<String, String>,
        queryParameters: Map<String, String>,
        requestTimeoutMillis: Long,
        connectTimeoutMillis: Long,
        socketTimeoutMillis: Long,
        json: Json,
    ): KoogHttpClient = MederiKoogHttpClient(
        delegate.create(
            clientName = clientName,
            baseUrl = baseUrl,
            // Mederi 身份头永远权威：即使调用处传入同名头也以它为准
            headers = headers + (USER_AGENT_HEADER to userAgent),
            queryParameters = queryParameters,
            // **禁用 Koog/Ktor 的请求超时与 socket 超时（INFINITE_TIMEOUT_MS = 禁用）**。
            // 它们是从"发出请求/收到首帧"起算的总时限——超长推理（30+ 分钟甚至 1 小时）只要
            // 没在时限内跑完就会被切断，这本质是在约束 AI 的处理时长，不是真正意义的超时。
            // 流式客户端使用各自的 SSE 输入重置同一个空闲阈值 [SSE_IDLE_TIMEOUT]。
            requestTimeoutMillis = io.ktor.client.plugins.HttpTimeoutConfig.INFINITE_TIMEOUT_MS,
            connectTimeoutMillis = connectTimeoutMillis,
            socketTimeoutMillis = io.ktor.client.plugins.HttpTimeoutConfig.INFINITE_TIMEOUT_MS,
            json = json,
        )
    )
}

/**
 * Koog 1.4.0 的 [KtorKoogHttpClient.applyRequestHeaders] 错误调用了顶层 `io.ktor.http.headers { ... }`，
 * 导致每次请求传入的自定义请求头（如 `x-opencode-session`、`Accept`、`Authorization` 刷新头）全部被丢弃。
 * 通过协程上下文传递逐请求头并在 Ktor SendingRequest 钩子回填到 `request.headers`，
 * 既补全请求头又不破坏上游异常/流式/序列化行为。
 */
internal class MederiKoogHttpClient(
    private val delegate: KtorKoogHttpClient,
) : KoogHttpClient by delegate {
    val ktorClient: HttpClient get() = delegate.ktorClient

    override suspend fun <R : Any> get(
        path: String,
        responseType: KClass<R>,
        parameters: Map<String, String>,
        headers: Map<String, String>,
    ): R = if (headers.isEmpty()) {
        delegate.get(path, responseType, parameters, headers)
    } else {
        withContext(PendingRequestHeaders(headers)) {
            delegate.get(path, responseType, parameters, headers)
        }
    }

    override suspend fun <T : Any, R : Any> post(
        path: String,
        requestBody: T,
        requestBodyType: KClass<T>,
        responseType: KClass<R>,
        parameters: Map<String, String>,
        headers: Map<String, String>,
    ): R = if (headers.isEmpty()) {
        delegate.post(path, requestBody, requestBodyType, responseType, parameters, headers)
    } else {
        withContext(PendingRequestHeaders(headers)) {
            delegate.post(path, requestBody, requestBodyType, responseType, parameters, headers)
        }
    }

    override fun <T : Any, R : Any, O : Any> sse(
        path: String,
        requestBody: T,
        requestBodyType: KClass<T>,
        dataFilter: (String?) -> Boolean,
        decodeStreamingResponse: (String) -> R,
        processStreamingChunk: (R) -> O?,
        parameters: Map<String, String>,
        headers: Map<String, String>,
    ): Flow<O> {
        val upstream = delegate.sse(
            path, requestBody, requestBodyType, dataFilter, decodeStreamingResponse, processStreamingChunk, parameters, headers,
        )
        return if (headers.isEmpty()) upstream else upstream.flowOn(PendingRequestHeaders(headers))
    }

    override fun <T : Any> lines(
        path: String,
        requestBody: T,
        requestBodyType: KClass<T>,
        parameters: Map<String, String>,
        headers: Map<String, String>,
    ): Flow<String> {
        val upstream = delegate.lines(path, requestBody, requestBodyType, parameters, headers)
        return if (headers.isEmpty()) upstream else upstream.flowOn(PendingRequestHeaders(headers))
    }
}

private class PendingRequestHeaders(
    val headers: Map<String, String>,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PendingRequestHeaders>
}

private val ProviderFailureDumpBodyKey = AttributeKey<OutgoingContent>("ProviderHttpDumpBody")

/** 只截取失败响应；成功的 SSE/lines 响应必须保持流式消费。 */
@OptIn(InternalAPI::class)
private val ProviderFailureMetadata = createClientPlugin("MederiProviderFailureMetadata") {
    // 请求体在发送阶段已渲染为 OutgoingContent；此处只暂存引用（零拷贝），
    // 仅在响应失败时才解码并落盘，避免成功路径为每次请求保留一份正文副本。
    on(SendingRequest) { request, content ->
        currentCoroutineContext()[PendingRequestHeaders]?.headers?.forEach { (name, value) ->
            if (!name.equals(HttpHeaders.ContentType, ignoreCase = true) &&
                !name.equals("User-Agent", ignoreCase = true)
            ) {
                request.headers.remove(name)
                request.headers.append(name, value)
            }
        }
        request.attributes.put(ProviderFailureDumpBodyKey, content)
    }
    onResponse { response ->
        if (response.status.value >= 400) {
            // SSE 的 bodyAsText 会再次进入 SSE 变换器并吞掉失败体。
            // 这里只在 >=400 时读取原始字节，绕过成功流专用的 SSE 变换器。
            val body = response.rawContent.readRemaining().readString()
            val headers = response.headers.entries()
                .filter { (name, _) -> name.lowercase() in PROVIDER_RETRY_HEADERS }
                .associate { (name, values) -> name.lowercase() to values.joinToString(",") }
            // 诊断落盘必须吞掉自身失败：写盘异常不得改变异常传播路径（下方的 throw 保持原样）。
            val dumpPath = runCatching {
                writeProviderHttpDump(
                    status = response.status.value,
                    url = runCatching { response.request.url.toString() }.getOrNull()
                        ?.let { sanitizeProviderDumpUrl(it) }
                        .orEmpty(),
                    requestBody = runCatching {
                        val captured = response.request.attributes.getOrNull(ProviderFailureDumpBodyKey)
                            ?: response.request.content
                        captured.extractProviderDumpBodyText()
                    }.getOrNull(),
                    responseBody = body,
                    responseHeaders = headers,
                )
            }.onFailure { DebugLog.error("ProviderHttp", "provider HTTP dump failed: ${it.message}", it) }
                .getOrNull()
            DebugLog.event(
                "ProviderHttp",
                "HTTP ${response.status.value}; retryHeaders=$headers" +
                    (dumpPath?.let { "; dump=$it" } ?: ""),
            )
            throw ProviderHttpException(
                statusCode = response.status.value,
                responseHeaders = headers,
                responseBody = body,
                // 保持 ErrorCollector 原有的 Koog HTTP 诊断提取链路。
                cause = KoogHttpClientException(statusCode = response.status.value, errorBody = body),
            )
        }
    }
}

// 不收集 Set-Cookie、鉴权或其它无关响应头，避免把敏感元数据带入诊断。
private val PROVIDER_RETRY_HEADERS = setOf(
    "retry-after", "retry-after-ms", "x-ms-retry-after-ms", "x-should-retry", "date",
)

private const val PROVIDER_HTTP_DUMP_PREFIX = "provider-http-"
private const val MAX_PROVIDER_HTTP_DUMPS = 50
private val PROVIDER_HTTP_DUMP_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault())

/**
 * 把一次失败响应的状态、请求/响应正文写成诊断 JSON（文件名按时间戳排序即时间序），
 * 并顺带清理同目录内最旧的转储，只保留最近 [MAX_PROVIDER_HTTP_DUMPS] 个。
 * 只写白名单重试头，不落任何鉴权头；调用方用 runCatching 包裹，失败不阻断错误传播。
 * 返回落盘文件的绝对路径，供日志索引。
 */
private fun writeProviderHttpDump(
    status: Int,
    url: String,
    requestBody: String?,
    responseBody: String,
    responseHeaders: Map<String, String>,
): String {
    val dir = providerHttpDumpDir() ?: return ""
    val now = Instant.now()
    dir.mkdirs()
    val file = File(dir, "$PROVIDER_HTTP_DUMP_PREFIX${PROVIDER_HTTP_DUMP_TIME_FORMAT.format(now)}-$status.json")
    file.writeText(
        providerHttpDumpJson(now.toString(), status, url, requestBody, responseBody, responseHeaders),
        Charsets.UTF_8,
    )
    runCatching { pruneProviderHttpDumps(dir) }
    return file.absolutePath
}

private fun providerHttpDumpJson(
    timestamp: String,
    status: Int,
    url: String,
    requestBody: String?,
    responseBody: String,
    responseHeaders: Map<String, String>,
): String = buildJsonObject {
    put("timestamp", timestamp)
    put("status", status)
    put("url", url)
    // if/else 分别定型，避开 Elvis 在 JsonNull 与 String* 间的 Any 推断
    if (requestBody != null) {
        put("requestBody", requestBody)
    } else {
        put("requestBody", JsonNull)
    }
    put("responseBody", responseBody)
    put("responseHeaders", buildJsonObject {
        responseHeaders.forEach { (name, value) -> put(name, value) }
    })
}.toString()

private fun pruneProviderHttpDumps(dir: File) {
    val dumps = dir.listFiles { file ->
        file.isFile && file.name.startsWith(PROVIDER_HTTP_DUMP_PREFIX) && file.name.endsWith(".json")
    }?.sortedBy { it.name } ?: return
    val excess = dumps.size - MAX_PROVIDER_HTTP_DUMPS
    if (excess > 0) dumps.take(excess).forEach { it.delete() }
}

/**
 * 失败转储目录：优先取 [xyz.mederi.Mederi.create] 装配时注入的软件工作目录 `debug/`
 * （经 [xyz.mederi.debug.DebugLog.logDirectory]）；未装配时（例如独立测试直接用工厂）
 * 按「JVM 属性 → 环境变量」解析其下 `debug/`。两者都没有 = 不落盘（纯内存模式不写家目录）。
 */
private fun providerHttpDumpDir(): File? {
    DebugLog.logDirectory?.let { return it }
    val configured = System.getProperty(MederiIdentity.PRODUCT_NAME + ".config.dir")?.takeIf { it.isNotBlank() }
        ?: System.getenv(MederiIdentity.configDirEnvVar)?.takeIf { it.isNotBlank() }
        ?: return null
    val rootPath = configured.let { path ->
        when {
            path == "~" -> System.getProperty("user.home")
            path.startsWith("~/") -> System.getProperty("user.home") + path.substring(1)
            else -> path
        }
    }
    return File(rootPath, MederiPaths.DEBUG_DIR_NAME)
}

/**
 * 从已渲染的请求正文中提取可读文本：字节型正文直接解码，包装型正文（如 SSE）
 * 解包到内层正文；渠道型正文已被引擎消费、不可重读，返回 null。
 */
private fun OutgoingContent.extractProviderDumpBodyText(): String? = when (this) {
    is OutgoingContent.ByteArrayContent -> runCatching { bytes().decodeToString() }.getOrNull()
    is OutgoingContent.ContentWrapper -> delegate().extractProviderDumpBodyText()
    else -> null
}

// 部分供应商把 API key 放在 URL 查询参数里（如 Google 的 ?key=），落盘 URL 必须先脱敏。
private val PROVIDER_HTTP_DUMP_SENSITIVE_QUERY_PARAMS = setOf(
    "key", "api-key", "apikey", "api_key", "access_token", "token",
    "authorization", "password", "secret", "x-goog-api-key",
)

private fun sanitizeProviderDumpUrl(rawUrl: String): String {
    val withoutUserInfo = sanitizeProviderDumpUrlUserInfo(rawUrl)
    val queryStart = withoutUserInfo.indexOf('?')
    if (queryStart < 0) return withoutUserInfo
    val fragmentStart = withoutUserInfo.indexOf('#', queryStart)
    val queryEnd = if (fragmentStart >= 0) fragmentStart else withoutUserInfo.length
    val query = withoutUserInfo.substring(queryStart + 1, queryEnd)
    if (query.isBlank()) return withoutUserInfo
    val sanitizedQuery = query.split('&').joinToString("&") { part ->
        val separator = part.indexOf('=')
        val name = if (separator >= 0) part.substring(0, separator) else part
        if (separator >= 0 && name.lowercase() in PROVIDER_HTTP_DUMP_SENSITIVE_QUERY_PARAMS) {
            "$name=REDACTED"
        } else {
            part
        }
    }
    return withoutUserInfo.substring(0, queryStart + 1) + sanitizedQuery + withoutUserInfo.substring(queryEnd)
}

/** URL authority 中的 userinfo（user:password@host）同样可能携带凭据，落盘前整段替换。 */
private fun sanitizeProviderDumpUrlUserInfo(rawUrl: String): String {
    val schemeEnd = rawUrl.indexOf("://")
    if (schemeEnd < 0) return rawUrl
    val authorityStart = schemeEnd + 3
    val slash = rawUrl.indexOf('/', authorityStart)
    val question = rawUrl.indexOf('?', authorityStart)
    val authorityEnd = listOf(slash, question).filter { it >= 0 }.minOrNull() ?: rawUrl.length
    val at = rawUrl.indexOf('@', authorityStart)
    if (at < 0 || at >= authorityEnd) return rawUrl
    return rawUrl.substring(0, authorityStart) + "REDACTED" + rawUrl.substring(at)
}
