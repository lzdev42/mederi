package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.engine.McpLazyConnection

/**
 * MCP 懒加载工具面（方案 A）：目录便宜常驻，操作细节与连接按需。
 *
 * - `mcp_catalog(server)`：首用时连接该服务，返回工具名 + 一句话说明 + input schema（JSON 文本）。
 * - `mcp_call(server, tool, arguments)`：复用同一连接执行；服务端校验失败把错误原文回喂模型自纠；
 *   连接失败回喂 [McpConnector.describeFailure] 的脱敏文本（不泄露连接参数/环境变量）。
 *
 * 连接按服务名缓存在本实例内；本实例由 TurnExecutor 每 turn 建一个，turn 结束 [closeAll] 统一关闭。
 * schema 永不合并进 ToolRegistry——注册表里只有这两个固定工具。
 */
class McpLazyTools(
    private val connector: McpConnector?,
    /** 连接失败（进程起不来 / 握手失败）回调：装配层据此停用服务并触发全量体检；call 阶段的服务端错误不触发。 */
    private val onConnectionFailure: suspend (serverName: String) -> Unit = {},
) {

    private val connections = mutableMapOf<String, McpLazyConnection>()
    private val mutex = Mutex()

    /** 打开或复用连接；返回 (连接, null) 或 (null, 回喂模型的错误文本)。 */
    private suspend fun openOrError(server: String): Pair<McpLazyConnection?, String?> = mutex.withLock {
        connections[server]?.let { return@withLock it to null }
        val service = connector
            ?: return@withLock null to "Error: MCP is not configured for this session."
        val opened = try {
            service.connectForLazyUse(server)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 仅 connectForLazyUse 抛出的连接类异常走这里；call 阶段的服务端校验错误在 [call] 单独处理，不停用服务。
            runCatching { onConnectionFailure(server) }
            return@withLock null to "Error: ${service.describeFailure(e)}"
        }
        connections[server] = opened
        opened to null
    }

    /** turn 结束释放全部按需连接（stdio 进程 / ktor client）。 */
    suspend fun closeAll() {
        val open = mutex.withLock {
            val snapshot = connections.values.toList()
            connections.clear()
            snapshot
        }
        open.forEach { it.close() }
    }

    suspend fun catalog(server: String): String {
        val (connection, error) = openOrError(server)
        if (connection == null) return error!!
        if (connection.toolCatalog.isEmpty()) return "MCP server '$server' exposes no tools."
        return buildString {
            appendLine("MCP server '$server' exposes ${connection.toolCatalog.size} tool(s). Call mcp_call(server, tool, arguments) to invoke one; arguments must be a JSON object matching the input schema.")
            connection.toolCatalog.forEach { info ->
                appendLine()
                appendLine("- ${info.name}: ${oneLine(info.description, "(no description provided)")}")
                appendLine("  input schema: ${info.inputSchemaJson.replace('\r', ' ').replace('\n', ' ')}")
            }
        }.trimEnd()
    }

    suspend fun call(server: String, tool: String, arguments: String): String {
        val parsed = try {
            val element = Json.parseToJsonElement(arguments)
            require(element is JsonObject) { "arguments must be a JSON object" }
            element
        } catch (e: Exception) {
            return "Error: invalid arguments JSON: ${e.message ?: e.javaClass.simpleName}. Pass a JSON object string, e.g. '{\"key\":\"value\"}'."
        }
        val (connection, error) = openOrError(server)
        if (connection == null) return error!!
        if (connection.toolCatalog.none { it.name == tool }) {
            val available = connection.toolCatalog.joinToString(", ") { it.name }
            return "Error: unknown MCP tool '$tool' on server '$server'. Available: ${available.ifBlank { "(none)" }}. Call mcp_catalog(server) for input schemas."
        }
        val result = try {
            connection.call(tool, parsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Error: ${connector?.describeFailure(e) ?: e.message ?: e.javaClass.simpleName}"
        }
        return formatResult(result)
    }

    /** 服务端 isError 原文回喂（带 Error: 前缀供模型识别并自纠），正常结果只留文本内容。 */
    private fun formatResult(result: CallToolResult): String {
        val texts = result.content.filterIsInstance<TextContent>().map { it.text }.filter { it.isNotBlank() }
        val formatted = when {
            result.isError == true ->
                "Error: " + texts.joinToString("\n").ifBlank { "MCP server reported a tool error with no text detail." }
            texts.isNotEmpty() -> texts.joinToString("\n")
            else -> "MCP tool returned no text content (raw result: ${Json.encodeToString(CallToolResult.serializer(), result)})."
        }
        return boundedToolResult(formatted)
    }

    private fun oneLine(value: String, fallback: String): String =
        value.replace('\r', ' ').replace('\n', ' ').trim().ifBlank { fallback }

    class McpCatalogTool(private val lazyTools: McpLazyTools) : SimpleTool<McpCatalogArgs>(
        argsType = typeToken<McpCatalogArgs>(),
        name = ToolName.MCP_CATALOG.value,
        description = "List one configured MCP server's tools. Parameter: server (a name from the '# MCP Servers' section). Returns each tool's name, one-line purpose, and its JSON input schema. The server connection is opened on first use and cached for this turn.",
    ) {
        override suspend fun execute(args: McpCatalogArgs): String = lazyTools.catalog(args.server)
    }

    class McpCallTool(private val lazyTools: McpLazyTools) : SimpleTool<McpCallArgs>(
        argsType = typeToken<McpCallArgs>(),
        name = ToolName.MCP_CALL.value,
        description = "Invoke one tool on a configured MCP server. Pass the server name, the exact tool name from mcp_catalog, and arguments as a JSON object string matching that tool's input schema. The server connection is opened on first use and reused within this turn. Calls may have side effects on external systems — act only when the action is intended. A server-side validation error is returned verbatim (prefixed 'Error: ') so you can correct the arguments; connection failures are reported without exposing credentials.",
    ) {
        override suspend fun execute(args: McpCallArgs): String =
            lazyTools.call(args.server, args.tool, args.arguments)
    }
}

@Serializable
data class McpCatalogArgs(val server: String)

@Serializable
data class McpCallArgs(val server: String, val tool: String, val arguments: String)
