package xyz.mederi.tools.subagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.plan.PlanStore
import xyz.mederi.provider.domain.model.ReasoningLevel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * 子 Agent 生命周期管理。
 *
 * 把 [SubagentRunner] 的阻塞执行包进后台协程，返回 agentId 而非结果字符串，
 * 让父 Agent 的 turn 不被子 Agent 阻塞——子 Agent 运行期间父 Agent 可以继续对话、
 * 派发新任务、查询状态、主动停止。
 *
 * 职责：
 * - [spawn]：后台启动子 Agent，立即返回 agentId（不阻塞）。
 * - [status]：查询子 Agent 状态（RUNNING/COMPLETED/ERROR/STOPPED）。
 * - [stop]：取消子 Agent，返回部分结果。
 * - [wait]：带超时地等待子 Agent 完成，返回最终状态与结果。
 * - [stopAllForSession]：abort 级联收割（TurnExecutor.abort/abortAndJoin 调用）。
 *
 * 生命周期事件（可选注入 [eventBus] 时发射，与 BROWSER_TASK_* 同模式）：
 * SUBAGENT_STARTED（spawn 注册后，带 task/模型/推理档位全量元数据——UI 据此显示
 * "主代理派了什么命令、用什么模型在跑"）→ COMPLETED / ERROR / STOPPED（终态）。
 * sessionId = 父会话 ID；不注入 eventBus 时静默跳过（测试/无事件场景）。
 *
 * 所有复杂状态都收敛在 [agents] 表里，外部（工具/UI）只通过这里的方法交互。
 *
 * 并发上限（2026-09，代码级硬门禁）：[spawn] 在注册前原子检查"该父会话 RUNNING 子代理数"，
 * 达到 [maxConcurrentProvider] 返回的上限即抛 [SubagentLimitReachedException]（工具层转成
 * Error 文案给模型）。上限与子代理类型无关（EXECUTOR/RESEARCHER 同池计数）；浏览器任务
 * （BrowserTaskManager 驱动）不经本 Manager，天然排除在外——BROWSER_* 角色即便经 spawn
 * 也显式豁免。provider 为 null（测试/未装配）时不设限。
 */
class SubagentManager(
    private val subagentRunner: SubagentRunner,
    private val scope: CoroutineScope,
    private val eventBus: MutableSharedFlow<MederiEvent>? = null,
    /** 单会话并发上限提供者（每次 spawn 现读设置存储，改设置即时生效）；null = 不限制。 */
    private val maxConcurrentProvider: (suspend () -> Int)? = null,
    /** 按父会话动态读取覆盖；保留无参提供者兼容已有独立使用者。 */
    private val sessionMaxConcurrentProvider: (suspend (String) -> Int)? = null
) {

    enum class SubagentStatus { RUNNING, COMPLETED, ERROR, STOPPED }

    data class BackgroundAgent(
        val agentId: String,
        val role: SubagentRole,
        /** 父会话 ID：abort 级联收割（stopAllForSession）的索引键。 */
        val parentSessionId: String,
        @Volatile var job: kotlinx.coroutines.Job,
        @Volatile var status: SubagentStatus,
        @Volatile var result: String?,
        @Volatile var reportPath: String? = null,
        @Volatile var progress: String,
        /** spawn 实际使用的模型/推理档位（动态读 session 后的值）——事件与 status() 的元数据来源。 */
        val aiModel: AIModel? = null,
        val reasoningLevel: ReasoningLevel? = null,
        /** 主代理派发的命令（task）与补充说明（briefing）——SUBAGENT_STARTED payload。 */
        val task: String = "",
        val briefing: String? = null,
        /** spawn 传入的 plan 参数（= 执行器 spec 全文）。不进事件 payload（避免撑爆 UI 状态），
         *  仅 STATUS 观测用：据此计算 specMounted / specChars。 */
        val spec: String? = null,
        /** spawn 时间戳（ISO 8601，java.time.Instant），列表排序键。 */
        val startedAt: String = "",
        /** 子代理的 plan 归属（EXECUTOR 与有活跃 plan 的 RESEARCHER 都传入）。
         *  用于丢失后恢复：executor 据此查 touchedFiles，researcher 据此恢复报告路径认知。 */
        val planId: String? = null,
        val executorSubtaskIndex: Int? = null,
        val planStore: PlanStore? = null,
        @Volatile var stopReason: String? = null,
        @Volatile var isDiscarded: Boolean = false,
        @Volatile var completedAt: String? = null,
        /** 正常化的子会话事件快照，用于重连水合；与实时转发使用同一序列。 */
        val progressEvents: MutableList<MederiEvent> = java.util.Collections.synchronizedList(mutableListOf())
    )

    @Serializable
    data class SubagentReportData(
        val agentId: String,
        val role: SubagentRole,
        val status: SubagentStatus,
        val reportPath: String?,
        val content: String?
    )

    private val agents = ConcurrentHashMap<String, BackgroundAgent>()

    /** spawn 原子门禁锁：并行工具调用同消息并发 spawn 时，"计数 + 注册"必须原子，防止超发。 */
    private val spawnLock = Any()

    /**
     * 已结束/丢失 agent 的恢复记录（内存驻留，供 agent_status 的 NOT_FOUND 兜底）。
     * 执行器崩溃后父代理凭此拿到「改过哪些文件」的部分认知，而非纯 NOT_FOUND。
     */
    data class AgentRecoveryInfo(
        val status: String,
        val progress: String,
        val result: String?,
        val role: String? = null,
        val reportPath: String? = null,
        val touchedFiles: List<String>,
        val subtaskIndex: Int?,
        /** agent 结束时是否已挂载 spec（观测用，与 STATUS 返回同源）。 */
        val specMounted: Boolean = false,
        /** 已挂载 spec 的字符数（观测用，可与 PlanStore 中 spec 长度比对查错挂）。 */
        val specChars: Int? = null,
        val atMs: Long,
        val parentSessionId: String? = null,
        /** 仅供人的报告读取使用，不进入 STATUS/model-facing result。 */
        val diagnosticReport: String? = null
    )

    private val retired = ConcurrentHashMap<String, AgentRecoveryInfo>()

    /**
     * 生命周期事件发射（eventBus 未注入时静默跳过）。
     * NonCancellable：终态发射常处于协程取消路径（STOPPED / abort 级联收割），
     * 裸 emit 会在挂起点抛 CancellationException 把事件吞掉。
     */
    private suspend fun emitEvent(sessionId: String, type: EventType, payload: Map<String, String>) {
        val bus = eventBus ?: return
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            bus.emit(
                MederiEvent(
                    type = type,
                    sessionId = sessionId,
                    payload = payload,
                    timestamp = java.time.Instant.now().toString()
                )
            )
        }
    }

    /**
     * 后台启动子 Agent，返回 agentId。
     * 复用 [SubagentRunner.run] 的全部逻辑（内存 store + 独立 TurnExecutor + 阻塞等终态），
     * 只是把它放进后台协程，不阻塞调用方。
     *
     * 并发门禁：注册前原子检查该父会话 RUNNING 子代理数，达到上限抛
     * [SubagentLimitReachedException]（工具层捕获转 Error 文案）。检查与注册同锁，
     * 并行工具调用同消息并发 spawn 不会超发。
     */
    suspend fun spawn(
        task: String,
        briefing: String?,
        plan: String?,
        role: SubagentRole,
        directories: List<String>,
        aiModel: AIModel,
        reasoningLevel: ReasoningLevel,
        projectId: String,
        parentSessionId: String,
        apiKeyId: String? = null,
        /** 子代理的 plan 归属（EXECUTOR 由 SpawnAgentTool 传、RESEARCHER 由 SpawnResearcherTool 在有活跃 plan 时传）。 */
        planId: String? = null,
        executorSubtaskIndex: Int? = null,
        planStore: PlanStore? = null
    ): String {
        val agentId = "sub_${UUID.randomUUID().toString().take(8)}"
        // 并发上限（浏览器角色显式豁免——浏览器任务本就不经 spawn，此处是规则显式化）
        val limit = if (role == SubagentRole.BROWSER_OPERATOR || role == SubagentRole.BROWSER_BRAIN) {
            Int.MAX_VALUE
        } else {
            (sessionMaxConcurrentProvider?.invoke(parentSessionId) ?: maxConcurrentProvider?.invoke())
                ?.coerceAtLeast(1) ?: Int.MAX_VALUE
        }
        val (bg, agentJob) = synchronized(spawnLock) {
            val running = agents.values.count {
                it.parentSessionId == parentSessionId && it.status == SubagentStatus.RUNNING
            }
            if (running >= limit) {
                throw SubagentLimitReachedException(running = running, limit = limit)
            }
            val agentJob = Job(scope.coroutineContext[Job])
            val bg = BackgroundAgent(
                agentId = agentId,
                role = role,
                parentSessionId = parentSessionId,
                job = agentJob,
                status = SubagentStatus.RUNNING,
                result = null,
                progress = "starting",
                aiModel = aiModel,
                reasoningLevel = reasoningLevel,
                task = task,
                briefing = briefing,
                spec = plan,
                startedAt = java.time.Instant.now().toString(),
                planId = planId,
                executorSubtaskIndex = executorSubtaskIndex,
                planStore = planStore
            )
            agents[agentId] = bg
            bg to agentJob
        }

        // ATOMIC 让派发后立刻取消也能进入终态处理。runner 只在取消检查通过后执行。
        @OptIn(ExperimentalCoroutinesApi::class)
        val job = scope.launch(agentJob, start = CoroutineStart.ATOMIC) {
            suspend fun forwardProgress(event: MederiEvent) {
                val sequence = synchronized(bg.progressEvents) {
                    bg.progressEvents.add(event)
                    bg.progressEvents.size.toLong()
                }
                emitEvent(parentSessionId, EventType.SUBAGENT_PROGRESS, mapOf(
                    "agentId" to agentId, "role" to role.name,
                    "sequence" to sequence.toString(), "eventJson" to Json.encodeToString(event)))
            }
            try {
                bg.progress = "running"
                emitEvent(parentSessionId, EventType.SUBAGENT_STARTED, mapOf(
                    "agentId" to agentId,
                    "role" to role.name,
                    "modelId" to aiModel.id,
                    "modelName" to aiModel.name,
                    "reasoningLevel" to reasoningLevel.name,
                    "task" to task,
                    "startedAt" to bg.startedAt
                ) + (briefing?.takeIf { it.isNotBlank() }?.let { mapOf("briefing" to it) } ?: emptyMap()))
                ensureActive()
                val result = subagentRunner.run(
                    task = task,
                    briefing = briefing,
                    plan = plan,
                    role = role,
                    directories = directories,
                    aiModel = aiModel,
                    reasoningLevel = reasoningLevel,
                    projectId = projectId,
                    parentSessionId = parentSessionId,
                    apiKeyId = apiKeyId,
                    planId = planId,
                    executorSubtaskIndex = executorSubtaskIndex,
                    planStore = planStore,
                    agentId = agentId,
                    onProgress = { event -> forwardProgress(event) }
                )
                bg.result = result
                val failed = synchronized(bg.progressEvents) {
                    bg.progressEvents.any { it.type == EventType.MESSAGE_ERROR }
                }
                bg.status = if (failed || result.startsWith("[subagent error]")) {
                    SubagentStatus.ERROR
                } else {
                    SubagentStatus.COMPLETED
                }
                bg.progress = if (bg.status == SubagentStatus.ERROR) "error" else "completed"
            } catch (e: CancellationException) {
                if (bg.isDiscarded) {
                    bg.status = SubagentStatus.STOPPED
                    bg.progress = "discarded"
                    throw e
                }
                val reason = bg.stopReason ?: e.message?.takeIf { it.isNotBlank() } ?: "cancelled"
                bg.result = if (reason == REASON_STOPPED_BY_USER || reason == REASON_STOPPED_BY_MAIN_AGENT) {
                    reason
                } else {
                    "[stopped] $reason"
                }
                bg.status = SubagentStatus.STOPPED
                bg.progress = "stopped"
                throw e
            } catch (e: Throwable) {
                val record = xyz.mederi.debug.ErrorCollector.collect(e, xyz.mederi.debug.ErrorContext(
                    phase = "subagent", sessionId = agentId, modelId = aiModel.id, modelName = aiModel.name))
                bg.result = subagentErrorReport(record.toPayload())
                bg.status = SubagentStatus.ERROR
                bg.progress = "error"
                forwardProgress(MederiEvent(type = EventType.MESSAGE_ERROR, sessionId = agentId,
                    payload = record.toPayload(), timestamp = record.timestamp))
            } finally {
                if (bg.isDiscarded) {
                    emitEvent(
                        parentSessionId,
                        EventType.SUBAGENT_DISCARDED,
                        mapOf(
                            "agentId" to agentId,
                            "role" to role.name
                        )
                    )
                    agents.remove(agentId)
                    retired.remove(agentId)
                } else {
                    val reportPath = bg.result?.let { extractReportPath(it) }
                    bg.reportPath = reportPath
                    val completedAt = java.time.Instant.now().toString()
                    bg.completedAt = completedAt

                    val payload = buildMap {
                        if (bg.status == SubagentStatus.ERROR) {
                            synchronized(bg.progressEvents) {
                                bg.progressEvents.lastOrNull { it.type == EventType.MESSAGE_ERROR }?.payload
                            }?.let { putAll(it) }
                        }
                        put("agentId", agentId)
                        put("role", role.name)
                        put("status", bg.status.name)
                        put("completedAt", completedAt)
                        reportPath?.let { put("reportPath", it) }
                        bg.result?.let { put("result", it) }
                        bg.planId?.let { put("planId", it) }
                        bg.executorSubtaskIndex?.let { put("subtaskIndex", it.toString()) }
                    }

                    // 终态事件（与状态机同分支：runner 报错文本也算 ERROR）
                    emitEvent(parentSessionId, when (bg.status) {
                        SubagentStatus.COMPLETED -> EventType.SUBAGENT_COMPLETED
                        SubagentStatus.STOPPED -> EventType.SUBAGENT_STOPPED
                        else -> EventType.SUBAGENT_ERROR
                    }, payload)

                    // 归档恢复记录：agent 丢失/归档后，agent_status 的 NOT_FOUND 也能返回部分认知
                    val touched = bg.planId?.let { pid ->
                        bg.planStore?.load(pid)?.subtasks
                            ?.getOrNull(bg.executorSubtaskIndex ?: -1)
                            ?.executorTouchedFiles
                            .orEmpty()
                    }.orEmpty()
                    retired[agentId] = AgentRecoveryInfo(
                        status = bg.status.name,
                        progress = bg.progress,
                        result = bg.result,
                        role = role.name,
                        reportPath = reportPath,
                        touchedFiles = touched,
                        subtaskIndex = bg.executorSubtaskIndex,
                        specMounted = !bg.spec.isNullOrBlank(),
                        specChars = bg.spec?.takeIf { it.isNotBlank() }?.length,
                        atMs = System.currentTimeMillis(),
                        parentSessionId = parentSessionId,
                        diagnosticReport = if (bg.status == SubagentStatus.ERROR) diagnosticReport(bg) else null
                    )
                }
            }
        }
        job.invokeOnCompletion { agentJob.complete() }
        return agentId
    }

    /** 查询子 Agent 状态，返回 JSON 字符串。 */
    fun status(agentId: String): String {
        val bg = agents[agentId]
        if (bg != null) {
            return Json.encodeToString(
                StatusResult(
                    agentId = agentId,
                    status = bg.status.name,
                    progress = bg.progress,
                    result = if (bg.status == SubagentStatus.COMPLETED) bg.result else null,
                    reportPath = bg.reportPath,
                    specMounted = !bg.spec.isNullOrBlank(),
                    specChars = bg.spec?.takeIf { it.isNotBlank() }?.length,
                    modelId = bg.aiModel?.id,
                    modelName = bg.aiModel?.name,
                    reasoningLevel = bg.reasoningLevel?.name
                )
            )
        }
        // agent 已不在内存表（丢失/归档）：从 retired 恢复部分认知，而不是纯 NOT_FOUND
        val rec = retired[agentId]
        if (rec != null) {
            return Json.encodeToString(
                StatusResult(
                    agentId = agentId,
                    status = "NOT_FOUND",
                    progress = rec.progress,
                    result = rec.result,
                    reportPath = rec.reportPath,
                    specMounted = rec.specMounted,
                    specChars = rec.specChars,
                    recovery = buildString {
                        append("agent no longer active (last status ${rec.status}). ")
                        if (rec.subtaskIndex != null) append("subtaskIndex=${rec.subtaskIndex}. ")
                        if (rec.touchedFiles.isNotEmpty()) {
                            append("touchedFiles=[${rec.touchedFiles.joinToString(", ")}] ")
                        } else {
                            append("no touched files recorded. ")
                        }
                        append("恢复：父代理可据此判断该子任务已改动的文件（与 targetFiles 比对查越界），再决定重跑或接受部分成果。")
                    }
                )
            )
        }
        return Json.encodeToString(StatusResult(agentId = agentId, status = "NOT_FOUND"))
    }

    /**
     * 取消子 Agent，返回 JSON（含部分结果）。
     *
     * @param operator 操作者标识（传入非空值如 [OPERATOR_MAIN_AGENT] 表示由主 Agent 主动关闭；未传/为 null 表示由用户关闭）。
     * @param reason 关闭原因文本（未显式指定时按 [operator] 决定：[REASON_STOPPED_BY_MAIN_AGENT] 或 [REASON_STOPPED_BY_USER]）。
     */
    fun stop(
        agentId: String,
        operator: String? = null,
        reason: String = if (!operator.isNullOrBlank()) REASON_STOPPED_BY_MAIN_AGENT else REASON_STOPPED_BY_USER
    ): String {
        val bg = agents[agentId]
            ?: return Json.encodeToString(StatusResult(agentId = agentId, status = "NOT_FOUND"))
        bg.stopReason = reason
        bg.job.cancel(CancellationException(reason))
        return Json.encodeToString(
            StatusResult(
                agentId = agentId,
                status = SubagentStatus.STOPPED.name,
                progress = "stopped",
                result = bg.result ?: if (reason == REASON_STOPPED_BY_USER || reason == REASON_STOPPED_BY_MAIN_AGENT) reason else null
            )
        )
    }

    /**
     * 级联停止一个父会话的所有 RUNNING 子代理（abort / abortAndJoin 调用）。
     *
     * 子代理跑在本 Manager 的全局 scope 上，不随父 turn job 取消而亡——
     * 用户点"停止"若只 cancel 父 turn，旧模型的后台子代理会成为孤儿：
     * 继续写文件、与"继续"后重 spawn 的新代理并发写同一批 targetFiles。
     * 调用方应先 cancel 父 turn job（阻断新 spawn），再调本方法收割存量。
     * 已终态（COMPLETED/ERROR/STOPPED）的 agent 不受影响；方法幂等。
     *
     * @return 实际取消的 RUNNING 子代理数量
     */
    fun stopAllForSession(parentSessionId: String): Int {
        var stopped = 0
        for (bg in agents.values) {
            if (bg.parentSessionId == parentSessionId && bg.status == SubagentStatus.RUNNING) {
                bg.job.cancel()
                stopped++
            }
        }
        return stopped
    }

    /**
     * 查询一个父会话当前 RUNNING 子代理数（纯读，agents 为 ConcurrentHashMap，无需加锁）。
     *
     * 用途：STATUS 拦截轮询（有 RUNNING 子代理时禁止父代理 STATUS 轮询，改为结束 turn 等自动唤醒）；
     * SPAWN 返回值 runningCount 增强；TurnExecutor 事件冲刷前检查（仍有 RUNNING 子代理时延后派发，
     * 等全部终态事件聚合后再一次性唤醒）。
     */
    fun runningCountForSession(parentSessionId: String): Int =
        agents.values.count { it.parentSessionId == parentSessionId && it.status == SubagentStatus.RUNNING }

    /**
     * 列出指定父会话的全部子代理（RUNNING + 未丢弃的终态），按 [BackgroundAgent.startedAt] 排序。
     *
     * 数据源 = [agents] 内存表（含 COMPLETED/ERROR/STOPPED 未丢弃的终态记录）。
     * 不查 [retired] 表——retired 是丢弃/回滚后的兜底恢复记录，字段不全。
     */
    fun listForSession(parentSessionId: String): List<BackgroundAgent> =
        agents.values.filter { it.parentSessionId == parentSessionId }.sortedBy { it.startedAt }

    /**
     * 回滚对话历史时，丢弃在回滚目标消息时尚未创立的子 Agent。
     *
     * 对不在 [keptAgentIds] 中的子 Agent：
     * - 若仍在 RUNNING：标记 [BackgroundAgent.isDiscarded] = true，取消执行协程。
     *   finally 块检测到 isDiscarded 时发射 SUBAGENT_DISCARDED 事件，通知前端 SubagentTracker 移除，
     *   **坚决不发射** SUBAGENT_STOPPED 事件，避免 TurnExecutor 产生 <event_message> 派发给 AI。
     * - 若已处于终态（在 agents 或 retired 中）：发射 SUBAGENT_DISCARDED 并从表中彻底移除。
     *
     * @param parentSessionId 父会话 ID
     * @param keptAgentIds 在回退点之前已经创立（在保留历史中存在）的子代理 ID 集合
     * @return 实际丢弃的子代理 ID 列表
     */
    suspend fun rollbackSubagents(parentSessionId: String, keptAgentIds: Set<String>): List<String> {
        val discarded = mutableListOf<String>()

        // 1. 处理 agents 活跃/内存表
        for ((agentId, bg) in agents) {
            if (bg.parentSessionId == parentSessionId && agentId !in keptAgentIds) {
                discarded.add(agentId)
                bg.isDiscarded = true
                if (bg.status == SubagentStatus.RUNNING) {
                    bg.job.cancel(CancellationException("SILENT_ROLLBACK"))
                } else {
                    emitEvent(
                        parentSessionId,
                        EventType.SUBAGENT_DISCARDED,
                        mapOf(
                            "agentId" to agentId,
                            "role" to bg.role.name
                        )
                    )
                    agents.remove(agentId)
                }
            }
        }

        // 2. 处理 retired 表中的历史归档
        for ((agentId, rec) in retired) {
            if (rec.parentSessionId == parentSessionId && agentId !in keptAgentIds) {
                if (agentId !in discarded) discarded.add(agentId)
                retired.remove(agentId)
                emitEvent(
                    parentSessionId,
                    EventType.SUBAGENT_DISCARDED,
                    mapOf(
                        "agentId" to agentId
                    )
                )
            }
        }

        return discarded
    }

    private fun diagnosticReport(bg: BackgroundAgent): String? {
        val payload = synchronized(bg.progressEvents) {
            bg.progressEvents.lastOrNull { it.type == EventType.MESSAGE_ERROR }?.payload
        }
        return payload?.let(::subagentDiagnosticReport) ?: bg.result
    }

    /**
     * 获取指定子 Agent 的任务汇报详情（供 Server / UI 读取）。
     * 若已落盘则读取磁盘文件内容；若未落盘则返回内存中的完整 result。
     */
    fun getReport(agentId: String): SubagentReportData? {
        val bg = agents[agentId]
        if (bg != null) {
            val path = bg.reportPath
            val content = if (bg.status == SubagentStatus.ERROR) diagnosticReport(bg) else path?.let { p ->
                runCatching { java.io.File(p).takeIf { it.exists() }?.readText() }.getOrNull()
            } ?: bg.result
            return SubagentReportData(
                agentId = agentId,
                role = bg.role,
                status = bg.status,
                reportPath = path,
                content = content
            )
        }
        val rec = retired[agentId] ?: return null
        val path = rec.reportPath
        val content = if (rec.status == SubagentStatus.ERROR.name) rec.diagnosticReport ?: rec.result else path?.let { p ->
            runCatching { java.io.File(p).takeIf { it.exists() }?.readText() }.getOrNull()
        } ?: rec.result
        return SubagentReportData(
            agentId = agentId,
            role = rec.role?.let { runCatching { SubagentRole.valueOf(it) }.getOrNull() } ?: SubagentRole.EXECUTOR,
            status = runCatching { SubagentStatus.valueOf(rec.status) }.getOrDefault(SubagentStatus.COMPLETED),
            reportPath = path,
            content = content
        )
    }

    @Serializable
    data class StatusResult(
        val agentId: String,
        val status: String,
        val progress: String? = null,
        val result: String? = null,
        val reportPath: String? = null,
        /** spawn 实际使用的模型元数据（动态读 session 后的值）——父代理/用户可查"哪个模型在干活"。 */
        val modelId: String? = null,
        val modelName: String? = null,
        val reasoningLevel: String? = null,
        /** 执行器 spec 是否已挂载进系统提示词（spawn plan 参数非空即挂载，见 buildSubagentActivePlan）。 */
        val specMounted: Boolean? = null,
        /** 已挂载 spec 的字符数（与 generate_spec 时已知长度比对，可发现错挂）。 */
        val specChars: Int? = null,
        /** agent 已从内存表移除（丢失/归档）时，携带可恢复的部分认知（touched files 等）。 */
        val recovery: String? = null
    )

    companion object {
        const val OPERATOR_MAIN_AGENT = "MAIN_AGENT"
        const val REASON_STOPPED_BY_USER = "被用户关闭"
        const val REASON_STOPPED_BY_MAIN_AGENT = "已被主agent关闭"

        /** 从报告文本中提取报告落盘路径。格式形如：`[executor report saved to /path/to/file]` */
        fun extractReportPath(text: String): String? {
            val regex = Regex("""\[(?:executor|research)\s+report\s+saved\s+to\s+([^]]+)]""")
            return regex.find(text)?.groupValues?.get(1)?.trim()
        }
    }
}

/**
 * 并发上限拒绝异常（[SubagentManager.spawn] 原子门禁抛出）。
 *
 * 内部控制流异常：工具层（SpawnAgentTool / SpawnResearcherTool）捕获后把 [modelGuidance]
 * 作为 Error 文案返回给模型——模型据此停止派发、结束 turn，等子代理完成的自动唤醒再补派。
 */
class SubagentLimitReachedException(
    /** 拒绝时该父会话已在运行的子代理数。 */
    val running: Int,
    /** 当前配置的单会话并发上限。 */
    val limit: Int
) : RuntimeException("subagent concurrency limit reached: $running/$limit RUNNING") {
    /** 给模型的可操作指引（工具层直接作为工具结果返回）。 */
    val modelGuidance: String
        get() = "Error: subagent concurrency limit reached (limit=$limit, running=$running in this session). " +
            "Do NOT spawn more sub-agents now — end your turn. You will be woken up automatically " +
            "as running sub-agents finish; spawn the remaining sub-tasks in that turn."
}
