package xyz.mederi.store.sqlite

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.mcp.servers.domain.McpServerConfig
import xyz.mederi.store.McpServersStore

/**
 * 基于 SQLDelight + SQLite（配置库 config.db）的 McpServersStore 实现。
 *
 * McpServerConfig 整行 JSON 存 payload 列（raw 是任意 JsonElement，天然整行存），
 * name 为主键（保存语义：以 name 为键 upsert）。
 * enabled 列仅保留兼容旧库，开关由 mcp_project_disabled 承载；
 * 首次构造时把旧库 enabled=0 一次性搬运到项目关闭名单（幂等）。
 *
 * @param driver 配置库 driver（由 Mederi 装配层创建并共享）。
 */
class SqliteMcpServersStore(driver: SqlDriver) : McpServersStore {

    private val queries = MederiConfigDatabase(driver).configDatabaseQueries
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        migrateGlobalEnabledToProjectsBlocking()
    }

    override suspend fun list(): List<McpServerConfig> = withContext(Dispatchers.IO) {
        queries.listMcpServers().executeAsList().map { decode(it.payload) }
    }

    override suspend fun get(name: String): McpServerConfig? = withContext(Dispatchers.IO) {
        queries.getMcpServer(name).executeAsOneOrNull()?.let { decode(it.payload) }
    }

    override suspend fun save(config: McpServerConfig): Unit = withContext(Dispatchers.IO) {
        queries.upsertMcpServer(
            name = config.name,
            enabled = 1L, // 旧列不再当开关使用，恒写 1
            payload = json.encodeToString(McpServerConfig.serializer(), config)
        )
    }

    override suspend fun saveAll(configs: List<McpServerConfig>): Unit = withContext(Dispatchers.IO) {
        queries.transaction {
            configs.forEach { config ->
                queries.upsertMcpServer(
                    name = config.name,
                    enabled = 1L, // 旧列不再当开关使用，恒写 1
                    payload = json.encodeToString(McpServerConfig.serializer(), config)
                )
            }
        }
    }

    override suspend fun delete(name: String): Unit = withContext(Dispatchers.IO) {
        queries.deleteMcpServer(name)
    }

    override suspend fun listProjectDisabled(projectId: String): Set<String> = withContext(Dispatchers.IO) {
        queries.listMcpProjectDisabled(projectId).executeAsList().toSet()
    }

    override suspend fun setProjectEnabled(projectId: String, serverName: String, enabled: Boolean): Unit =
        withContext(Dispatchers.IO) {
            if (enabled) queries.enableMcpProjectServer(projectId, serverName)
            else queries.disableMcpProjectServer(projectId, serverName)
        }

    override suspend fun deleteProjectDisabledFor(serverName: String): Unit = withContext(Dispatchers.IO) {
        queries.deleteMcpProjectDisabledFor(serverName)
    }

    override suspend fun migrateGlobalEnabledToProjects(): Unit = withContext(Dispatchers.IO) {
        migrateGlobalEnabledToProjectsBlocking()
    }

    /** 同步搬运（构造阶段直接调用；SQLDelight 查询本身是同步的）。 */
    private fun migrateGlobalEnabledToProjectsBlocking() {
        val disabledNames = queries.selectMcpServersWithEnabledZero().executeAsList()
        if (disabledNames.isEmpty()) return
        val projectIds = queries.listProjects().executeAsList().map { it.id }
        if (projectIds.isEmpty()) return // 纯新库无项目，无事可做
        queries.transaction {
            disabledNames.forEach { name ->
                projectIds.forEach { projectId ->
                    queries.disableMcpProjectServer(projectId, name)
                }
            }
            queries.clearMcpEnabledZero()
        }
    }

    private fun decode(payload: String): McpServerConfig =
        json.decodeFromString(McpServerConfig.serializer(), payload)
}
