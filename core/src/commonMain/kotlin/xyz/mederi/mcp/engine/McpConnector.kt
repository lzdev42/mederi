package xyz.mederi.mcp.engine

import ai.koog.agents.core.tools.ToolBase
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.mcp.DefaultMcpToolDescriptorParser
import ai.koog.agents.mcp.McpToolDescriptorParser
import ai.koog.agents.mcp.metadata.McpMetadataKeys
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.mcpStreamableHttpTransport
import io.modelcontextprotocol.kotlin.sdk.shared.Transport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.headers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.mederi.api.exception.MederiException
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.mcp.servers.domain.McpConnection
import xyz.mederi.mcp.servers.domain.McpDiscoveryResult
import xyz.mederi.mcp.servers.domain.McpServerConfig
import xyz.mederi.mcp.servers.domain.McpToolInfo
import xyz.mederi.mcp.servers.domain.McpVerifyResult
import xyz.mederi.store.McpServersStore
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds

/**
 * 内核 MCP 引擎：mederi 与已安装 MCP server 的唯一连接入口。
 *
 * 基于 Koog `agents-mcp`（`McpToolRegistryProvider`）+ MCP Kotlin SDK，负责三件事：
 *
 * 1. 把 [McpConnection]（config.db 里的结构化配置）翻译成 MCP SDK 的 [Transport]
 *    - stdio → jvmMain 桥起进程 → Koog `defaultStdioTransport`
 *    - remote sse → `SseClientTransport`（headers 注入 ktor client）
 *    - remote streamable-http（默认，含未标注 type）→ `mcpStreamableHttpTransport`
 * 2. 按 server 名给每个 MCP 工具加前缀命名空间（`serverName_toolName`），防止多 server
 *    工具名冲突、也防止与 mederi 内置工具名撞车。
 * 3. 生命周期：每次使用现连现断（[discover] / [verify] 用后即关；[openSession] 为单个
 *    turn 持有连接，turn 结束由调用方 [McpSession.close]）。
 */
class McpConnector(
    private val store: McpServersStore,
    private val clientName: String = MederiIdentity.PRODUCT_NAME,
    private val clientVersion: String = "1.0.0",
    private val timeout: Duration = 20.seconds
) {

    // ==================== 公共 API ====================

    /**
     * 发现：连接单个 server，拉取它提供的全部工具（带 server 名前缀）。
     * 连接失败不抛异常，返回 [McpDiscoveryResult.error]。
     */
    suspend fun discover(serverName: String): McpDiscoveryResult {
        val config = store.get(serverName)
            ?: return McpDiscoveryResult(ok = false, error = "MCP server not found: $serverName")
        return discover(config)
    }

    /** 同上，直接传配置。 */
    suspend fun discover(config: McpServerConfig): McpDiscoveryResult {
        val started = TimeSource.Monotonic.markNow()
        val server = try {
            connect(config.connection, config.name)
        } catch (e: Exception) {
            return McpDiscoveryResult(ok = false, error = describe(config, e))
        }
        return try {
            McpDiscoveryResult(
                ok = true,
                tools = server.tools.map { McpToolInfo(name = it.name, description = it.descriptor.description) }
            )
        } catch (e: Exception) {
            McpDiscoveryResult(ok = false, error = "工具发现失败: ${e.message}")
        } finally {
            server.close()
        }
    }

    /**
     * 可用性检查：connect + initialize + listTools 计数后关闭。
     * 不校验 API key 的业务有效性——语义就是"协议层活着"。
     */
    suspend fun verify(connection: McpConnection): McpVerifyResult {
        val started = TimeSource.Monotonic.markNow()
        val server = try {
            connect(connection, "verify")
        } catch (e: Exception) {
            return McpVerifyResult.failure(started.elapsedNow().inWholeMilliseconds, describe(connection, e))
        }
        return try {
            McpVerifyResult.success(
                latencyMs = started.elapsedNow().inWholeMilliseconds,
                serverInfo = server.client.serverVersion
                    ?.let { listOfNotNull(it.name, it.version).joinToString(" ").ifBlank { null } },
                toolCount = server.tools.size
            )
        } catch (e: Exception) {
            McpVerifyResult.failure(started.elapsedNow().inWholeMilliseconds, "工具发现失败: ${e.message}")
        } finally {
            server.close()
        }
    }

    /**
     * 打开一个长连接会话：连接 [projectId] 可见的全部 server，收集它们的工具。
     * 单个 server 失败记录诊断并跳过；返回的 [McpSession] 由调用方负责 [McpSession.close]。
     */
    suspend fun openSession(projectId: String? = null): McpSession {
        val configs = visibleConfigs(projectId)
        if (configs.isEmpty()) return McpSession(emptyList(), emptyList())

        val results = coroutineScope {
            configs.map { config ->
                async {
                    try {
                        config.name to Result.success(connect(config.connection, config.name))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DebugLog.error("McpConnector", "连接 MCP server ${config.name} 失败: ${describe(config, e)}", e)
                        config.name to Result.failure(e)
                    }
                }
            }.awaitAll()
        }

        val servers = results.mapNotNull { (_, result) -> result.getOrNull() }
        val failures = results.mapNotNull { (name, result) ->
            result.exceptionOrNull()?.let { error ->
                McpConnectionFailure(name, describeFailure(error))
            }
        }
        val tools = servers.flatMap { it.tools }
        if (servers.isEmpty()) DebugLog.event("McpConnector", "openSession: 无可用 MCP server")
        else DebugLog.event("McpConnector", "openSession: ${servers.size} server, ${tools.size} tools")
        return McpSession(tools, servers.map { server -> { server.close() } }, failures)
    }

    /**
     * 已配置服务目录（状态段数据源）：只读 store，不连接、不列工具、不含连接参数与密钥。
     * 一行一个可见服务：服务名 + 配置里的说明（raw.description，缺失时退回 command/URL）。
     * [projectId] 为空时只排除全局 unavailable；非空时再排除该项目的关闭名单。
     */
    suspend fun catalog(projectId: String? = null): List<McpCatalogServer> = visibleConfigs(projectId).map { config ->
        McpCatalogServer(config.name, config.catalogDescription())
    }

    /**
     * 单服务按需连接（懒加载入口）：仅连 [serverName]，返回工具元信息（名 + 说明 + input schema JSON）
     * 与调用入口；不把 schema 合并进工具表。连接失败抛异常，由调用方 [describeFailure] 转成脱敏文本。
     */
    suspend fun connectForLazyUse(serverName: String): McpLazyConnection {
        val config = store.get(serverName)
            ?: throw McpRuntimeUnavailableException("MCP server '$serverName' is not configured. Use mcp_catalog with a server listed under # MCP Servers.")
        if (config.unavailable) {
            throw McpRuntimeUnavailableException("MCP server '$serverName' is currently unavailable and has been disabled. Re-verify it in MCP settings to restore.")
        }
        val transport = createTransport(config.connection)
        val client = Client(clientInfo = Implementation(clientName, clientVersion))
        try {
            client.connect(transport)
            val tools = client.listTools().tools.map { sdkTool ->
                McpLazyToolInfo(
                    name = sdkTool.name,
                    description = sdkTool.description.orEmpty(),
                    inputSchemaJson = Json.encodeToString(ToolSchema.serializer(), sdkTool.inputSchema),
                )
            }
            return McpLazyConnection(config.name, tools, client)
        } catch (e: CancellationException) {
            runCatching { client.close() }
            throw e
        } catch (e: Exception) {
            runCatching { client.close() }
            throw e
        }
    }

    /**
     * 连接失败回喂模型的脱敏口径（McpConnectionFailure 同源）：运行时缺失给安装指引，
     * 其余只报异常类名，绝不回显 command / args / url / headers / env。
     */
    fun describeFailure(e: Throwable): String = if (e is McpRuntimeUnavailableException) {
        e.message.orEmpty()
    } else {
        "Connection or tool discovery failed (${e.javaClass.simpleName}). See MCP settings for details."
    }

    // ==================== 连接 ====================

    /** 建立单条连接 + 发现工具；失败抛异常（由调用方转成错误信息）。 */
    private suspend fun connect(connection: McpConnection, serverName: String): ConnectedServer {
        val transport = createTransport(connection)
        val client = Client(clientInfo = Implementation(clientName, clientVersion))
        // 显式 connect：listTools 需要已建立的连接
        client.connect(transport)
        val parser = PrefixedMcpToolDescriptorParser(serverName)

        // 手动构建 ToolRegistry（而非 koog fromClient）：
        // - 描述符名字带 server 前缀（LLM 侧防冲突）
        // - 工具用 MederiMcpTool：server 调用回落原始工具名（metadata 里存 ToolId）
        val sdkTools = client.listTools().tools
        val registry = ToolRegistry {
            sdkTools.forEach { sdkTool ->
                try {
                    val descriptor = parser.parse(sdkTool)
                    tool(
                        MederiMcpTool(
                            mcpClient = client,
                            serverToolName = sdkTool.name,
                            descriptor = descriptor,
                            metadata = mapOf(McpMetadataKeys.ToolId to sdkTool.name)
                        )
                    )
                } catch (e: Throwable) {
                    DebugLog.error("McpConnector", "[$serverName] MCP 工具 ${sdkTool.name} 描述符解析失败: ${e.message}", e)
                }
            }
        }
        return ConnectedServer(serverName, client, registry.tools)
    }

    // ==================== 传输 ====================

    private fun createTransport(connection: McpConnection): Transport = when (connection) {
        is McpConnection.Stdio -> mcpStdioTransport(connection.command, connection.args, connection.env)
        is McpConnection.Remote -> createRemoteTransport(connection)
    }

    private fun createRemoteTransport(remote: McpConnection.Remote): Transport {
        val httpClient = HttpClient {
            install(SSE)
            defaultRequest {
                remote.headers.forEach { (k, v) -> headers.append(k, v) }
            }
        }
        val transport = when (remote.transportType) {
            // 显式标注 sse → 传统 SSE 传输（GET 建连 + 消息全走 SSE）
            "sse" -> SseClientTransport(
                client = httpClient,
                urlString = remote.url,
                reconnectionTime = timeout,
                requestBuilder = {}
            )
            // 未标注或 streamable-http → 现代 streamable HTTP（POST + SSE 回读）
            else -> httpClient.mcpStreamableHttpTransport(remote.url)
        }
        // MCP SDK 的 transport close 不释放 ktor client——注册 onClose 兜底回收，
        // 避免每次连接泄漏一个 HttpClient。
        transport.onClose { runCatching { httpClient.close() } }
        return transport
    }

    // ==================== 内部 ====================

    private fun describe(config: McpServerConfig, e: Exception): String = describe(config.connection, e)

    /** 可见配置：排除全局 unavailable，并按项目关闭名单过滤（projectId == null 不做项目过滤）。 */
    private suspend fun visibleConfigs(projectId: String?): List<McpServerConfig> {
        val disabled = projectId?.let { store.listProjectDisabled(it) }.orEmpty()
        return store.list().filter { !it.unavailable && it.name !in disabled }
    }

    private fun describe(connection: McpConnection, e: Exception): String {
        val target = when (connection) {
            is McpConnection.Stdio -> listOf(connection.command) + connection.args
            is McpConnection.Remote -> connection.url
        }
        return "连接失败（$target）: ${e.message ?: e.javaClass.simpleName}"
    }

    /** 配置里的说明：raw.description（若有），否则退回 command / URL；不带 args、headers、env。 */
    private fun McpServerConfig.catalogDescription(): String {
        val rawDescription = (raw as? JsonObject)?.get("description") as? JsonPrimitive
        val described = rawDescription?.content?.replace('\r', ' ')?.replace('\n', ' ')?.trim()?.take(160)
        if (!described.isNullOrBlank()) return described
        return when (connection) {
            is McpConnection.Stdio -> connection.command
            is McpConnection.Remote -> connection.url
        }
    }

    // ==================== 结果类型 ====================

    private class ConnectedServer(
        val name: String,
        val client: Client,
        val tools: List<ToolBase<*, *>>
    ) {
        suspend fun close() {
            runCatching { client.close() }
                .onFailure { DebugLog.error("McpConnector", "关闭 MCP 连接 $name 失败: ${it.message}", it) }
        }
    }
}

/**
 * 一次 [McpConnector.openSession] 的产物：已连接 server 的工具 + 待关闭的连接。
 * turn 结束后必须 [close]，释放 stdio 进程 / ktor 客户端。
 */
class McpSession internal constructor(
    val tools: List<ToolBase<*, *>>,
    private val closeActions: List<suspend () -> Unit>,
    internal val connectionFailures: List<McpConnectionFailure> = emptyList(),
) {
    suspend fun close() = closeActions.forEach { it() }
}

internal data class McpConnectionFailure(val serverName: String, val reason: String)

internal class McpRuntimeUnavailableException(message: String) : MederiException(message)

/** [McpConnector.catalog] 的一行：服务名 + 配置说明（不含工具、不含连接参数）。 */
data class McpCatalogServer(val name: String, val description: String)

/** [McpConnector.connectForLazyUse] 返回的单个工具元信息。 */
data class McpLazyToolInfo(val name: String, val description: String, val inputSchemaJson: String)

/**
 * 单服务按需连接句柄：由 [McpConnector.connectForLazyUse] 打开，Turn 结束由
 * [xyz.mederi.tools.McpLazyTools.closeAll] 关闭（复用每 turn 生命周期）。
 */
class McpLazyConnection internal constructor(
    val serverName: String,
    val toolCatalog: List<McpLazyToolInfo>,
    private val client: Client,
) {
    /** 工具名用目录里的原始名（无需 server 前缀，server 由句柄本身确定）。 */
    suspend fun call(tool: String, arguments: JsonObject): CallToolResult =
        client.callTool(name = tool, arguments = arguments)

    suspend fun close() {
        runCatching { client.close() }
            .onFailure { DebugLog.error("McpConnector", "关闭按需 MCP 连接 $serverName 失败: ${it.message}", it) }
    }
}

/**
 * 给 MCP 工具名加 server 前缀的解析器（`serverName_toolName`），避免与 mederi 内置工具
 * 及其他 server 的工具撞名。底层委托 Koog 默认解析器做 schema 转换。
 */
private class PrefixedMcpToolDescriptorParser(
    private val serverName: String
) : McpToolDescriptorParser {

    private val delegate: McpToolDescriptorParser = DefaultMcpToolDescriptorParser
    private val prefix: String = serverName
        .map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '_' }
        .joinToString("") + "_"

    override fun parse(tool: Tool): ToolDescriptor =
        delegate.parse(tool).copy(name = "$prefix${tool.name}")
}
