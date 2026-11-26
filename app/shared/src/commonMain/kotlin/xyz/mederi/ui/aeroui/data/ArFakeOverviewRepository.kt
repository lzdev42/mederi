package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.core.contract.models.UsageStatGroup
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArDemoFixtures
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTodoItem

/**
 * 高仿真假概览仓储：模拟真实会话 Token 统计、压缩预检、MCP/Skill/后台任务、计划与验收报告。
 */
internal class ArFakeOverviewRepository : ArOverviewRepository {
    private val lock = Mutex()
    private val thresholdPercentFlow = MutableStateFlow(75)
    private val mcpsFlow = MutableStateFlow(ArDemoFixtures.sampleMcps)
    private val skillsFlow = MutableStateFlow(ArDemoFixtures.sampleSkills)
    private val skillsRootFlow = MutableStateFlow("~/.mederi/skills")

    private val sessionOverviews = mutableMapOf<String, MutableStateFlow<ArSessionOverviewSnapshot>>()
    private val acceptanceReports = mutableMapOf<String, String>()

    init {
        val defaultSessionId = ArDemoFixtures.sampleSessions.first().id
        sessionOverviews[defaultSessionId] = MutableStateFlow(
            ArSessionOverviewSnapshot(
                usedTokens = 184_200L,
                maxTokens = 1_080_000L,
                requestCount = 18,
                cacheHitPercent = 68,
                inputTokensSummary = "124.6k",
                cacheHitSummary = "84.7k (68%)",
                outputTokensSummary = "59.6k",
                bgTasks = ArDemoFixtures.sampleBgTasks,
                plans = ArDemoFixtures.samplePlans,
                todos = ArDemoFixtures.sampleTodos,
                rawMessages = ArDemoFixtures.sampleRawMessages,
            )
        )
        acceptanceReports["plan-1"] = """
            # 验收报告：消除通信链路冗余与补丁验证

            - **状态**：进行中（已完成 1 / 3 项子任务）
            - **子任务 1**：分析 Compose 与 HostBridge 事件重合点 — `PASS`
            - **子任务 2**：编写统一事件派发收敛补丁 — `IN_PROGRESS`
            - **子任务 3**：清理旧版兼容层并回归验证 — `PENDING`
        """.trimIndent()
    }

    private fun overviewFlow(sessionId: String): MutableStateFlow<ArSessionOverviewSnapshot> =
        sessionOverviews.getOrPut(sessionId) {
            MutableStateFlow(
                ArSessionOverviewSnapshot(
                    usedTokens = 0L,
                    maxTokens = 1_080_000L,
                    requestCount = 0,
                    cacheHitPercent = null,
                    inputTokensSummary = null,
                    cacheHitSummary = null,
                    outputTokensSummary = null,
                    bgTasks = emptyList(),
                    plans = emptyList(),
                    todos = emptyList(),
                    rawMessages = emptyList(),
                )
            )
        }

    override fun observeSessionOverview(sessionId: String): Flow<ArSessionOverviewSnapshot> =
        overviewFlow(sessionId).asStateFlow()

    override fun observeCompactionThresholdPercent(): Flow<Int> = thresholdPercentFlow.asStateFlow()

    override suspend fun setCompactionThresholdPercent(percent: Int): Result<Unit> = lock.withLock {
        runCatching {
            require(percent in 1..100) { "Threshold percent must be in 1..100" }
            thresholdPercentFlow.value = percent
        }
    }

    override suspend fun compressHistory(conversationId: String): Result<ArCompactionOutcome> = lock.withLock {
        runCatching {
            val flow = overviewFlow(conversationId)
            val snap = flow.value
            when {
                snap.rawMessages.size < 2 -> ArCompactionOutcome.SKIPPED_TOO_FEW
                snap.usedTokens < 8_000L -> ArCompactionOutcome.SKIPPED_LOW_TOKENS
                else -> {
                    val compactedTokens = (snap.usedTokens * 0.45).toLong().coerceAtLeast(1_200L)
                    val nextSeq = (snap.rawMessages.maxOfOrNull { it.seq } ?: 0) + 1
                    val summaryRaw = ArRawMessageItem(
                        seq = nextSeq,
                        role = "summary",
                        time = "刚刚",
                        tokens = "${compactedTokens / 1000}k",
                        json = "{\n  \"seq\": $nextSeq,\n  \"role\": \"summary\",\n  \"beforeTokens\": ${snap.usedTokens},\n  \"afterTokens\": $compactedTokens\n}",
                    )
                    flow.value = snap.copy(
                        usedTokens = compactedTokens,
                        inputTokensSummary = formatCompactTokens((compactedTokens * 0.68).toLong()),
                        rawMessages = listOf(summaryRaw) + snap.rawMessages,
                    )
                    ArCompactionOutcome.COMPACTED
                }
            }
        }
    }

    override fun observeMcpServers(): Flow<List<ArMcpItem>> = mcpsFlow.asStateFlow()

    override suspend fun setMcpServerEnabled(name: String, enabled: Boolean): Result<Unit> = lock.withLock {
        runCatching {
            val exists = mcpsFlow.value.any { it.name == name }
            require(exists) { "MCP server not found: $name" }
            mcpsFlow.update { list ->
                list.map { item ->
                    if (item.name == name) item.copy(
                        enabled = enabled,
                        summary = if (enabled && item.summary == "已禁用") "已启用" else if (!enabled) "已禁用" else item.summary,
                    ) else item
                }
            }
        }
    }

    override fun observeSkills(): Flow<List<ArSkillItem>> = skillsFlow.asStateFlow()

    override fun observeSkillsRoot(): Flow<String> = skillsRootFlow.asStateFlow()

    override suspend fun uninstallSkill(name: String): Result<Unit> = lock.withLock {
        runCatching {
            val exists = skillsFlow.value.any { it.name == name }
            require(exists) { "Skill not found: $name" }
            skillsFlow.update { list -> list.filterNot { it.name == name } }
        }
    }

    override suspend fun stopBackgroundTask(taskId: String): Result<Unit> = lock.withLock {
        runCatching {
            var found = false
            sessionOverviews.values.forEach { flow ->
                if (flow.value.bgTasks.any { it.id == taskId }) {
                    found = true
                    flow.update { snap ->
                        snap.copy(bgTasks = snap.bgTasks.map { task ->
                            if (task.id == taskId) task.copy(status = "stopped") else task
                        })
                    }
                }
            }
            require(found) { "Background task not found: $taskId" }
        }
    }

    override suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String> = lock.withLock {
        runCatching {
            val plan = overviewFlow(conversationId).value.plans.firstOrNull { it.id == planId }
                ?: error("Plan not found: $planId")
            acceptanceReports[planId] ?: buildString {
                appendLine("# 验收报告：${plan.title}")
                appendLine()
                appendLine("- **计划状态**：${plan.status}")
                plan.subtasks.forEach { sub ->
                    appendLine("- **子任务 ${sub.index + 1}**：${sub.name} — `${sub.status}`")
                }
            }
        }
    }

    override suspend fun getUsageStatistics(): Result<UsageStatistics> = lock.withLock {
        runCatching {
            val totalRequests = sessionOverviews.values.sumOf { it.value.requestCount ?: 0 }.coerceAtLeast(18)
            val totalInput = sessionOverviews.values.sumOf { it.value.usedTokens }.coerceAtLeast(184_200L)
            val groups = listOf(
                UsageStatGroup(
                    providerId = "gemini",
                    providerName = "Google Gemini",
                    apiKeyId = "gemini-main",
                    apiKeyName = "Development",
                    modelId = "gemini-4-neon",
                    modelName = "Gemini 4 Neon",
                    inputTokens = (totalInput * 0.55).toLong(),
                    outputTokens = 32_400L,
                    cacheReadTokens = (totalInput * 0.36).toLong(),
                    cacheWriteTokens = 8_200L,
                    successfulRequests = (totalRequests * 0.65).toInt().coerceAtLeast(1),
                    totalRequests = (totalRequests * 0.65).toInt().coerceAtLeast(1),
                    pricedRequests = (totalRequests * 0.65).toInt().coerceAtLeast(1),
                    estimate = 0.42,
                    providerEstimate = 0.42,
                ),
                UsageStatGroup(
                    providerId = "gateway",
                    providerName = "Team Gateway",
                    apiKeyId = "gateway-main",
                    apiKeyName = "Workspace",
                    modelId = "nex-n2.6",
                    modelName = "nex-n2.6",
                    inputTokens = (totalInput * 0.45).toLong(),
                    outputTokens = 27_200L,
                    cacheReadTokens = (totalInput * 0.24).toLong(),
                    cacheWriteTokens = null,
                    successfulRequests = (totalRequests * 0.35).toInt().coerceAtLeast(1),
                    totalRequests = (totalRequests * 0.35).toInt().coerceAtLeast(1),
                    pricedRequests = (totalRequests * 0.35).toInt().coerceAtLeast(1),
                    estimate = 0.29,
                    providerEstimate = null,
                ),
            )
            UsageStatistics(
                groups = groups,
                totalEstimatedCost = groups.sumOf { it.estimate ?: 0.0 },
                totalProviderEstimatedCost = 0.42,
                pricedRequests = groups.sumOf { it.pricedRequests },
                totalRequests = groups.sumOf { it.totalRequests },
                currency = "USD",
            )
        }
    }

    internal suspend fun recordUserPrompt(sessionId: String, modelId: String?, text: String) = lock.withLock {
        val flow = overviewFlow(sessionId)
        flow.update { snap ->
            val addedInput = (text.length * 4 + 1200L)
            val nextUsed = snap.usedTokens + addedInput + 680L
            val nextReq = (snap.requestCount ?: 0) + 1
            val nextSeq = (snap.rawMessages.maxOfOrNull { it.seq } ?: 0) + 1
            val rawEntry = ArRawMessageItem(
                seq = nextSeq,
                role = "user",
                time = "刚刚",
                tokens = formatCompactTokens(addedInput),
                json = "{\n  \"seq\": $nextSeq,\n  \"role\": \"user\",\n  \"model\": \"${modelId ?: "default"}\",\n  \"chars\": ${text.length}\n}",
            )
            snap.copy(
                usedTokens = nextUsed,
                requestCount = nextReq,
                cacheHitPercent = snap.cacheHitPercent ?: 64,
                inputTokensSummary = formatCompactTokens((nextUsed * 0.68).toLong()),
                cacheHitSummary = "${formatCompactTokens((nextUsed * 0.44).toLong())} (${snap.cacheHitPercent ?: 64}%)",
                outputTokensSummary = formatCompactTokens((nextUsed * 0.32).toLong()),
                rawMessages = (listOf(rawEntry) + snap.rawMessages).take(50),
            )
        }
    }

    internal suspend fun recordPlanCreatedOrDecided(
        sessionId: String,
        planId: String,
        title: String,
        status: String,
        subtasks: List<xyz.mederi.ui.aeroui.ArSubtaskOverview>,
    ) = lock.withLock {
        val flow = overviewFlow(sessionId)
        flow.update { snap ->
            val item = ArPlanOverviewItem(
                id = planId,
                title = title,
                status = status,
                subtasks = subtasks,
                createdAt = xyz.mederi.currentTimeMillis(),
            )
            val existing = snap.plans.indexOfFirst { it.id == planId }
            val updated = if (existing >= 0) {
                snap.plans.toMutableList().apply { this[existing] = item }
            } else {
                listOf(item) + snap.plans
            }
            snap.copy(plans = updated)
        }
    }

    internal fun findPlan(conversationId: String, planId: String): ArPlanOverviewItem? =
        overviewFlow(conversationId).value.plans.firstOrNull { it.id == planId }

    internal suspend fun removeSession(sessionId: String) = lock.withLock {
        sessionOverviews.remove(sessionId)
    }

    private fun formatCompactTokens(tokens: Long): String = when {
        tokens >= 1_000_000 -> "${((tokens / 100_000).toDouble() / 10.0)}M"
        tokens >= 1_000 -> "${((tokens / 100).toDouble() / 10.0)}k"
        else -> "$tokens"
    }
}
