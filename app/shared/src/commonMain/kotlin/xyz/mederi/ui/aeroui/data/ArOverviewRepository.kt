package xyz.mederi.ui.aeroui.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem

/**
 * 会话概览聚合快照。
 *
 * [API 标注]
 * - [Core已有] token / requestCount / cacheHit 由 `AiCore.listMessagesPage` + `observeConversation` 投影；
 *   `bgTasks` 对应 `listBackgroundTasks`；`rawMessages` 对应 `listRawMessages`；
 *   `plans` / `todos` 对应 `ConversationState.planApprovals` / `todos`。
 * - [Core需改动] Core 目前无单一口径的合并概览流，接真 Core 时在适配器层组合以上数据源，View/VM 无需改动。
 */
@Immutable
data class ArSessionOverviewSnapshot(
    val usedTokens: Long = 0L,
    val maxTokens: Long = 0L,
    val requestCount: Int? = null,
    val cacheHitPercent: Int? = null,
    val inputTokensSummary: String? = null,
    val cacheHitSummary: String? = null,
    val outputTokensSummary: String? = null,
    val bgTasks: List<ArBgTaskItem> = emptyList(),
    val plans: List<ArPlanOverviewItem> = emptyList(),
    val todos: List<ArTodoItem> = emptyList(),
    val rawMessages: List<ArRawMessageItem> = emptyList(),
)

/**
 * 手动上下文压缩执行结果。
 *
 * [API 标注] [Core需改动] `AiCore.compressHistory(conversationId)` 目前返回 `Result<Unit>`，
 * 跳过预检通过 `STATUS{scope=compaction, code=SKIPPED}` 事件通知；此处直接返回显式结果便于 MVI 处理。
 */
enum class ArCompactionOutcome {
    COMPACTED,
    SKIPPED_LOW_TOKENS,
    SKIPPED_TOO_FEW,
}

/**
 * 会话概览、MCP、Skill 与用量统计仓储契约。
 */
interface ArOverviewRepository {
    /** [Core需改动] 会话级概览观察流（真 Core 适配器由 ConversationState + listMessagesPage + listBackgroundTasks + listRawMessages 组合） */
    fun observeSessionOverview(sessionId: String): Flow<ArSessionOverviewSnapshot>

    /** [Core已有] 对应 `AiCore.compactionThresholdPercent` */
    fun observeCompactionThresholdPercent(): Flow<Int>

    /** [Core已有] 对应 `AiCore.setCompactionThresholdPercent` */
    suspend fun setCompactionThresholdPercent(percent: Int): Result<Unit>

    /** [Core需改动] 对应 `AiCore.compressHistory`，收敛跳过原因为显式返回值 */
    suspend fun compressHistory(conversationId: String): Result<ArCompactionOutcome>

    /** [Core已有] 对应 `AiCore.listMcpServers(projectId)` 的响应式流封装；projectId = null 为全局展示 */
    fun observeMcpServers(projectId: String?): Flow<List<ArMcpItem>>

    /** [Core已有] 对应 `AiCore.setMcpServerEnabledForProject` */
    suspend fun setMcpServerEnabled(projectId: String, name: String, enabled: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.installMcpServer`（标准 mcpServers JSON；校验失败全有或全无，不入库任何条目） */
    suspend fun installMcpServer(json: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.getMcpServerJson`（取当前配置 JSON） */
    suspend fun getMcpServerJson(name: String): Result<String>

    /** [Core已有] 对应 `AiCore.updateMcpServer`（单条，条目名须与服务名一致） */
    suspend fun updateMcpServer(name: String, json: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.deleteMcpServer` */
    suspend fun deleteMcpServer(name: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.verifyMcpServer`（重新检测并刷新状态缓存） */
    suspend fun verifyMcpServer(name: String): Result<Unit>

    /** 本地写操作兜底刷新：递增刷新计数，让 [observeMcpServers] 重发一次快照（另由 core MCP_CHANGED 事件驱动）。 */
    fun refreshMcpServers()

    /** [Core已有] 对应 `AiCore.listSkills` 的响应式流封装 */
    fun observeSkills(): Flow<List<ArSkillItem>>

    /** [Core已有] 对应 `AiCore.uninstallSkill` */
    suspend fun uninstallSkill(name: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.setSkillEnabled`（设备级禁用集合，禁用项仍在列表展示可恢复） */
    suspend fun setSkillEnabled(name: String, enabled: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.installSkill`（下载 zip → 解压 → 按根目录动态解析安装） */
    suspend fun installSkill(url: String): Result<Unit>

    /** 技能元数据无推送流：成功写操作后递增 revision，让 [observeSkills] 重发快照。 */
    fun refreshSkills()

    /** [Core已有] 对应 `AiCore.stopBackgroundTask` */
    suspend fun stopBackgroundTask(taskId: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.getPlanAcceptanceReport` */
    suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String>

    /** [Core已有] 对应 `AiCore.getUsageStatistics` */
    suspend fun getUsageStatistics(): Result<UsageStatistics>
}
