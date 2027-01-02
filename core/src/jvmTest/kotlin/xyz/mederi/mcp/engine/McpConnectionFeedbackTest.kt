package xyz.mederi.mcp.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import xyz.mederi.mcp.servers.domain.McpConnection
import xyz.mederi.mcp.servers.domain.McpServerConfig
import xyz.mederi.store.InMemoryMcpServersStore
import xyz.mederi.tools.McpCallArgs
import xyz.mederi.tools.McpCatalogArgs
import xyz.mederi.tools.McpLazyTools
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MCP 连接失败的诚实回喂与脱敏口径（懒加载路径）。
 *
 * SystemPrompts.withMcpConnectionFailures 已随预连方案退役；失败现在由 mcp_catalog / mcp_call
 * 的结果直接回喂模型。这里锁定等价语义：如实报错 + 不回显 command / args / env 中的凭据。
 */
class McpConnectionFeedbackTest {
    @Test
    fun connectionFailureReachesModelThroughLazyToolsWithoutExposingCredentials() = runBlocking {
        val enabled = McpServerConfig(
            name = "python-search",
            raw = JsonObject(emptyMap()),
            connection = McpConnection.Stdio(
                command = "definitely-not-a-real-mcp-binary",
                args = listOf("example-mcp", "--token", "argument-secret"),
                env = mapOf("PATH" to "", "TOKEN" to "environment-secret"),
            ),
        )
        val store = InMemoryMcpServersStore()
        store.save(enabled)
        store.save(enabled.copy(name = "unavailable-server", unavailable = true))

        val connector = McpConnector(store)
        val lazyTools = McpLazyTools(connector)
        try {
            // 懒加载目录只列可用服务：unavailable（自动停用）服务不暴露给模型。
            // 全局 enabled 列已退役，项目级开关由 catalog(projectId) 按项目过滤。
            val catalog = connector.catalog()
            assertTrue(catalog.any { it.name == "python-search" })
            assertFalse(catalog.any { it.name == "unavailable-server" })

            // 连接失败经两个懒加载工具的结果如实回喂；脱敏口径不变。
            val catalogResult = McpLazyTools.McpCatalogTool(lazyTools).execute(McpCatalogArgs("python-search"))
            val callResult = McpLazyTools.McpCallTool(lazyTools).execute(
                McpCallArgs("python-search", "search", "{}")
            )
            listOf(catalogResult, callResult).forEach { result ->
                assertTrue(result.startsWith("Error:"), "连接失败必须如实回喂: $result")
                assertFalse(result.contains("argument-secret"), "不得回显 args 凭据: $result")
                assertFalse(result.contains("environment-secret"), "不得回显 env 凭据: $result")
                assertFalse(result.contains("definitely-not-a-real-mcp-binary"), "不得回显 command: $result")
            }

            // 脱敏口径同源：describeFailure 只报异常类名，不回显连接参数。
            val failure = checkNotNull(runCatching { connector.connectForLazyUse("python-search") }.exceptionOrNull())
            val described = connector.describeFailure(failure)
            assertFalse(described.contains("argument-secret"), described)
            assertFalse(described.contains("environment-secret"), described)
        } finally {
            lazyTools.closeAll()
        }
    }
}
