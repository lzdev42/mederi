package xyz.mederi.store

import xyz.mederi.mcp.servers.domain.McpServerConfig
import java.util.concurrent.ConcurrentHashMap

/**
 * 内存版 [McpServersStore]（不持久化）。
 *
 * 用于无 configDir 的纯内存模式与测试。
 */
class InMemoryMcpServersStore : McpServersStore {

    private val cache = ConcurrentHashMap<String, McpServerConfig>()
    private val projectDisabled = ConcurrentHashMap.newKeySet<Pair<String, String>>()

    override suspend fun list(): List<McpServerConfig> = cache.values.toList()

    override suspend fun get(name: String): McpServerConfig? = cache[name]

    override suspend fun save(config: McpServerConfig) {
        cache[config.name] = config
    }

    override suspend fun delete(name: String) {
        cache.remove(name)
    }

    override suspend fun listProjectDisabled(projectId: String): Set<String> =
        projectDisabled.filter { it.first == projectId }.mapTo(LinkedHashSet()) { it.second }

    override suspend fun setProjectEnabled(projectId: String, serverName: String, enabled: Boolean) {
        if (enabled) projectDisabled.remove(projectId to serverName)
        else projectDisabled.add(projectId to serverName)
    }

    override suspend fun deleteProjectDisabledFor(serverName: String) {
        projectDisabled.removeIf { it.second == serverName }
    }

    /** 内存实现无历史库，无需搬运。 */
    override suspend fun migrateGlobalEnabledToProjects() = Unit
}
