package xyz.mederi.tools.subagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlin.coroutines.coroutineContext
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.artifact.ArtifactMaterializer
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.debug.DebugLog
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.project.ProjectManager
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.skills.SkillManager
import xyz.mederi.plan.PlanStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.ModelRequestStore
import java.time.Instant
import java.util.UUID
/**
 * [SubagentRunner] 的默认实现。
 *
 * 在内存中创建临时 Session 和 HistoryStore，使用独立的 [TurnExecutor] 运行单 turn。
 * 子 Agent 使用 AUTONOMOUS agentMode。
 * 子 Agent 是否继承 MCP / skills 由中心化 [xyz.mederi.domain.model.AgentCapabilities] 表
 * 决定（runTurn 内部据此开关），本类只负责把父级注入的 [mcpConnector] / [skills] 传递下去。
 * 所有异常都在内部 catch 并转换为错误信息字符串返回，不会抛到父 Agent。
 */
class SubagentRunnerImpl(
    private val sandboxManager: xyz.mederi.tools.sandbox.SandboxManager = xyz.mederi.tools.sandbox.SandboxManager(),
    private val providerManager: ProviderManager,
    private val projectManager: ProjectManager,
    private val mcpConnector: McpConnector? = null,
    private val skills: SkillManager? = null,
    private val compactionThresholdPercent: () -> Int = { 70 },
    private val workspaceResolver: xyz.mederi.workspace.ExecutionWorkspaceResolver? = null,
    /** RF-02：子代理继承父级 LLM 传输工厂（集成测试注入确定性 fake LLM）。 */
    private val llmClientFactory: (xyz.mederi.provider.domain.model.Provider, String) -> ai.koog.prompt.executor.clients.LLMClient = xyz.mederi.provider.infrastructure.koog.KoogClientFactory::create,
    /** RF-07：工作区执行租约（父级注入）。子代理 turn 同样持租约，归档等待窗口覆盖活跃子代理。 */
    private val leaseManager: xyz.mederi.workspace.WorkspaceLeaseManager? = null,
    /** 子代理会话存储（TurnExecutor 经 EphemeralSessionStore 装饰注入；测试可传 InMemory 实现）。 */
    private val sessionStore: xyz.mederi.store.SessionStore,
    /** 子代理历史存储（同上，EphemeralHistoryStore 装饰注入）。 */
    private val historyStore: xyz.mederi.store.HistoryStore,
    private val modelRequestStore: ModelRequestStore = InMemoryModelRequestStore(),
    private val usageEventBus: MutableSharedFlow<MederiEvent>? = null,
    private val usageOwnerSessionId: String? = null,
    /** 软件工作目录下的项目数据根，转交子代理 TurnExecutor / WORKER 的 PlanStore。 */
    private val projectsDir: java.io.File? = null,
    /** 父级注入的 artifact 物化器：报告全文提取后才调用，子代理自己的 TurnExecutor 不重复挂。 */
    private val artifactMaterializer: ArtifactMaterializer? = null,
) : SubagentRunner {
    override suspend fun run(
        task: String,
        briefing: String?,
        plan: String?,
        role: SubagentRole,
        directories: List<String>,
        aiModel: AIModel,
        reasoningLevel: ReasoningLevel,
        projectId: String,
        parentSessionId: String,
        apiKeyId: String?,
        planId: String?,
        executorSubtaskIndex: Int?,
        planStore: PlanStore?,
        agentId: String?,
        onProgress: (suspend (MederiEvent) -> Unit)?
    ): String {
        val sessionId = agentId ?: "sub_${UUID.randomUUID().toString().take(8)}"
        val now = Instant.now().toString()

        // 无持久化会话注册：子代理会话纯内存（永不落 data.db），turn 结束 finally 清理
        sessionStore.registerEphemeral(sessionId)
        historyStore.registerEphemeral(sessionId)
        val eventBus = MutableSharedFlow<MederiEvent>(replay = 64)
        // 文件写入缓冲：子代理的文件工具经 onFileTouched 回调 append，turn 结束 finally 时 flush 到 PlanStore。
        val touchedFiles = java.util.concurrent.ConcurrentLinkedQueue<String>()

        val execWs = runCatching { workspaceResolver?.resolve(parentSessionId) }.getOrNull()
        val session = Session(
            id = sessionId,
            projectId = projectId,
            title = "Subagent",
            status = SessionStatus.IDLE,
            agentMode = AgentMode.AUTONOMOUS,
            aiModel = aiModel,
            reasoningLevel = reasoningLevel,
            workspaceId = execWs?.workspaceId,
            env = emptyMap(),
            createdAt = now,
            updatedAt = now
        )
        sessionStore.insert(session)

        val executionJob = SupervisorJob(coroutineContext[Job])
        val turnExecutor = TurnExecutor(
            sandboxManager = sandboxManager,
            approvalConversationId = parentSessionId,
            sessionStore = sessionStore,
            historyStore = historyStore,
            eventBus = eventBus,
            providerManager = providerManager,
            projectManager = projectManager,
            diffStore = null,
            mcpConnector = mcpConnector,
            skills = skills,
            // 继承调用方协程上下文：外部取消（SubagentManager.stop）能级联取消内部 turn，
            // 避免"外层 job 取消但内层 Koog turn 继续跑"的资源泄漏。
            scope = CoroutineScope(coroutineContext + executionJob),
            // 文件写入追踪：写工具成功后回调入队，turn 结束时 flush（见 flushTouchedFiles）
            onFileTouched = { path -> touchedFiles.add(path) },
            // 子 turn 的 TurnDiff 回传：合并进父会话当前活跃 turn 的 diff tracker——
            // 修复"turn 结束改动摘要不含子代理改动"（子代理 diffStore 为 null，这是唯一出口）。
            // 父 turn 已结束时 mergeInto 按注册表缺失丢弃并记日志（见 ParentDiffRegistry）。
            onTurnDiff = { diff ->
                xyz.mederi.tools.diff.ParentDiffRegistry.mergeInto(parentSessionId, diff.changes, originWorkspaceId = diff.workspaceId)
            },
            compactionThresholdPercent = compactionThresholdPercent,
            workspaceResolver = workspaceResolver,
            inheritedWorkspace = execWs,
            llmClientFactory = llmClientFactory,
            // RF-07：子代理 turn 持执行租约，归档/配额等待含子代理执行。
            leaseManager = leaseManager,
            modelRequestStore = modelRequestStore,
            usageOwnerSessionId = usageOwnerSessionId ?: parentSessionId,
            usageEventBus = usageEventBus ?: eventBus,
            projectsDir = projectsDir,
        )

        // WORKER 计划落隐藏项目（助理模式 D6b）：WORKER 可能自建计划再派 EXECUTOR，
        // 报告/touched files 以隐藏项目 id 对应的计划根为准（与 WORKER 自身 TurnExecutor
        // 用的 PlanStore 一致）；未注入 projectsDir 时回落传入 planStore。
        val effectivePlanStore = if (role == SubagentRole.WORKER && projectsDir != null) {
            PlanStore(
                ProjectManager.ASSISTANT_PROJECT_ID,
                xyz.mederi.config.MederiPaths.projectPlansRoot(projectsDir, ProjectManager.ASSISTANT_PROJECT_ID)
            )
        } else planStore

        // 统一子代理 `# Active Plan` 通道：所有角色经同一分发函数按角色填充（当前仅 EXECUTOR 非空）。
        // 挂载于系统提示词（压缩中原样保留），首条 User 消息只发简洁触发句。
        val subagentActivePlan = buildSubagentActivePlan(role, task, briefing, plan)

        val inputText = when (role) {
            SubagentRole.EXECUTOR -> buildExecutorInput(task, briefing, plan)
            SubagentRole.WORKER -> buildWorkerInput(task, briefing)
            SubagentRole.RESEARCHER -> buildResearcherInput(task, briefing)
            SubagentRole.BROWSER_OPERATOR,
            SubagentRole.BROWSER_BRAIN ->
                throw IllegalStateException("BROWSER_* roles are configuration-only: browser tasks run via BrowserTaskManager, not SubagentRunner")
        }

        // 一个消费者拥有聚合器与终态确认；终态必须在所有先前事件转发后才可返回。
        val terminal = CompletableDeferred<MederiEvent>()
        val progressBatch = SubagentProgressBatch()
        val forwardedTypes = setOf(EventType.SESSION_UPDATED, EventType.MESSAGE_DELTA,
            EventType.TOOL_CALLED, EventType.TOOL_RESULT, EventType.MESSAGE_COMPLETED,
            EventType.MESSAGE_ERROR, EventType.STATUS)
        val progressJob = CoroutineScope(coroutineContext).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                eventBus.filter { it.sessionId == sessionId }.takeWhile { event ->
                    if (event.type in forwardedTypes) {
                        for (frame in progressBatch.add(event)) onProgress?.invoke(frame)
                    }
                    val isTerminal = event.type == EventType.MESSAGE_COMPLETED || event.type == EventType.MESSAGE_ERROR
                    if (isTerminal) terminal.complete(event)
                    !isTerminal
                }.collect { }
            } catch (e: Throwable) {
                terminal.completeExceptionally(e)
                throw e
            } finally {
                withContext(NonCancellable) {
                    progressBatch.flushNow()?.let { onProgress?.invoke(it) }
                }
            }
        }

        return try {
            turnExecutor.sendMessage(
                sessionId = sessionId,
                request = SendMessageRequest(
                    agentConfig = AgentConfig(
                        agentMode = AgentMode.AUTONOMOUS,
                        aiModel = aiModel,
                        reasoningLevel = reasoningLevel
                    ),
                    parts = listOf(MessagePart.Text(inputText)),
                    // 继承父 Agent 选定 key：子代理与父代理同供应商，用同一把 key
                    apiKeyId = apiKeyId
                ),
                // 子代理标记：切换系统提示词与能力表（AgentCapabilities），工具集按角色裁剪
                subagentRole = role,
                // 统一 `# Active Plan` 通道：按角色填充（当前仅 EXECUTOR 非空），挂到系统提示词
                subagentActivePlan = subagentActivePlan
            )

            // 阻塞等待子 Agent turn 结束
            val terminalEvent = terminal.await()

            if (terminalEvent.type == EventType.MESSAGE_ERROR) return subagentErrorReport(terminalEvent.payload)
            if (terminalEvent.payload["finalMessageId"].isNullOrBlank()) {
                // 兼容旧完成事件：已有诊断必须保真传递，不能覆盖为无上下文的通用错误。
                if (!terminalEvent.payload["error"].isNullOrBlank()) {
                    onProgress?.invoke(terminalEvent.copy(type = EventType.MESSAGE_ERROR))
                    return subagentErrorReport(terminalEvent.payload)
                }
                // 没有完整交付也必须进入统一诊断出口，不能只返回一句无上下文的失败字符串。
                val record = xyz.mederi.debug.ErrorCollector.collect(
                    IllegalStateException("Subagent finished without a complete final response."),
                    xyz.mederi.debug.ErrorContext(phase = "subagent_completion", sessionId = sessionId,
                        modelId = aiModel.id, modelName = aiModel.name))
                onProgress?.invoke(MederiEvent(type = EventType.MESSAGE_ERROR, sessionId = sessionId,
                    payload = record.toPayload(), timestamp = record.timestamp))
                return subagentErrorReport(record.toPayload())
            }

            val messages = historyStore.load(sessionId)
            val assistantMessage = messages.lastOrNull { it.role == MessageRole.ASSISTANT }
            val fullText = assistantMessage?.parts
                ?.filterIsInstance<MessagePart.Text>()
                ?.joinToString("") { it.text }
                ?: "[subagent completed with no response]"
            // 落盘报告：有 planId+planStore 时写盘并返回摘要+路径（减少父上下文 token），
            // 否则全文回灌（无 plan 上下文的 researcher 保持原行为）。
            val report = persistReportAndReturnSummary(fullText, role, planId, executorSubtaskIndex, effectivePlanStore)
            // 顺序不变量：先用完整正文落报告/生成返回摘要，再摘 artifact。
            // 子代理自己的 TurnExecutor 不挂 materializer，避免父报告拿到 DocumentRef 而非正文。
            val artifactProjectId = projectId.takeIf { it.isNotBlank() }
            val materializer = artifactMaterializer
            if (materializer != null && artifactProjectId != null && assistantMessage != null) {
                runCatching {
                    materializer.materializeTurn(sessionId, assistantMessage.turnId, artifactProjectId)
                }.onFailure { error ->
                    DebugLog.error("Subagent", "Artifact materialization failed (raw text kept): ${error.message}", error)
                }.getOrNull()?.takeIf { !it.success }?.let { result ->
                    DebugLog.error(
                        "Subagent",
                        "Artifact materialization failed (raw text kept): ${result.failures.joinToString("; ")}"
                    )
                }
            }
            report
        } catch (e: CancellationException) {
            // 协程规范：取消必须重新抛出，不得吞掉（外部 SubagentManager 据此标记 STOPPED）
            throw e
        } catch (e: Throwable) {
            val record = xyz.mederi.debug.ErrorCollector.collect(e, xyz.mederi.debug.ErrorContext(
                phase = "subagent", sessionId = sessionId, modelId = aiModel.id, modelName = aiModel.name))
            onProgress?.invoke(MederiEvent(type = EventType.MESSAGE_ERROR, sessionId = sessionId,
                payload = record.toPayload(), timestamp = record.timestamp))
            subagentErrorReport(record.toPayload())
        } finally {
            // 聚合器仅由订阅协程操作，避免finally与collect并发冲刷造成乱序/重复。
            withContext(NonCancellable) {
                progressJob.cancelAndJoin()
                executionJob.cancelAndJoin()
            }
            // 无论成功/失败/取消，都把已写入的文件清单 flush 回 PlanStore——agent 丢失后父代理可据此恢复/查越界。
            if (planId != null && executorSubtaskIndex != null && effectivePlanStore != null && touchedFiles.isNotEmpty()) {
                val files = touchedFiles.toList()
                effectivePlanStore.updatePlan(planId) { p ->
                    p.copy(subtasks = p.subtasks.map { st ->
                        if (st.index == executorSubtaskIndex) st.copy(executorTouchedFiles = (st.executorTouchedFiles + files).distinct())
                        else st
                    })
                }
            }
            // 无持久化会话清理：turn 结束（成功/失败/取消）删除 overlay + 注销登记（对齐旧 GC 生命周期）
            withContext(NonCancellable) {
                sessionStore.delete(sessionId)
                historyStore.delete(sessionId)
            }
        }
    }

    /**
     * 落盘子代理报告并返回摘要（父上下文用）。
     *
     * - EXECUTOR + planId：写 `{planId}/reports/NN-executor.md`，返回"已保存+尾部1500字符"。
     *   尾部捕获 SPEC_FEEDBACK（位于报告末尾，父 agent 据此决定 re-generate_spec / ask_user）。
     * - RESEARCHER + planId：写 `{planId}/research.md`，返回"已保存+头部800字符"。
     *   头部通常是核心结论。
     * - RESEARCHER 无 planId：写 `.mederi/research/{timestamp}.md`，返回"已保存+头部800字符"。
     *   研究报告始终落盘——不让全量报告撑大父上下文。
     * - EXECUTOR 无 planId / planStore 为 null / 写盘失败：回退全文回灌。
     */
    private fun persistReportAndReturnSummary(
        fullText: String,
        role: SubagentRole,
        planId: String?,
        executorSubtaskIndex: Int?,
        planStore: PlanStore?
    ): String {
        if (planStore == null) return fullText
        return when (role) {
            SubagentRole.EXECUTOR -> {
                if (planId == null) return fullText
                val idx = executorSubtaskIndex ?: return fullText
                val path = runCatching { planStore.writeExecutorReport(planId, idx, fullText) }
                    .getOrNull() ?: return fullText
                buildString {
                    appendLine("[executor report saved to $path]")
                    appendLine("Tail (last 1500 chars — SPEC_FEEDBACK lives here if any):")
                    append(fullText.takeLast(1500))
                }
            }
            SubagentRole.RESEARCHER -> {
                val path = if (planId != null) {
                    runCatching { planStore.writeResearchReport(planId, fullText) }.getOrNull()
                } else {
                    runCatching { planStore.writeStandaloneResearchReport(fullText) }.getOrNull()
                } ?: return fullText
                buildString {
                    appendLine("[research report saved to $path]")
                    appendLine("Summary (first 800 chars):")
                    append(fullText.take(800))
                }
            }
            // WORKER：自治任务的最终汇报——向助理（父）回报结果与证据，全文回灌（父上下文用）。
            // WORKER 不自带 planId（ad-hoc 派工），其自建的计划产物已落在隐藏项目 planStore。
            SubagentRole.WORKER -> fullText
            SubagentRole.BROWSER_OPERATOR, SubagentRole.BROWSER_BRAIN -> fullText
        }
    }

    companion object {
        /**
         * 统一子代理 `# Active Plan` 组装分发——**所有子代理共用同一条注入通道**
         * （SubagentRunnerImpl → TurnExecutor → SystemPrompts.dynamicSuffix）。
         *
         * 当前仅 EXECUTOR 把 Task / Briefing（如有）/ Spec 组装成 `# Active Plan` 段内容；
         * 其余角色（RESEARCHER / WORKER / BROWSER_*）一律返回 null——不添加任何内容，
         * 但仍走同一通道（`subagentActivePlan = null`）。后续扩展只需在对应角色分支补内容。
         */
        internal fun buildSubagentActivePlan(
            role: SubagentRole,
            task: String,
            briefing: String?,
            spec: String?,
        ): String? = when (role) {
            SubagentRole.EXECUTOR -> buildExecutorActivePlan(task, briefing, spec)
            SubagentRole.RESEARCHER,
            SubagentRole.WORKER,
            SubagentRole.BROWSER_OPERATOR,
            SubagentRole.BROWSER_BRAIN -> null
        }

        /**
         * 组装 EXECUTOR 的 `# Active Plan` 段内容：依次收集非空段落（`## Task` / `## Briefing` / `## Spec`），
         * 用 `\n\n` 连接；全空返回 null（不添加任何内容）。
         */
        private fun buildExecutorActivePlan(task: String, briefing: String?, spec: String?): String? {
            val sections = buildList {
                if (task.isNotBlank()) add("## Task\n${task.trim()}")
                if (!briefing.isNullOrBlank()) add("## Briefing\n${briefing.trim()}")
                if (!spec.isNullOrBlank()) add("## Spec\n${spec.trim()}")
            }
            return if (sections.isEmpty()) null else sections.joinToString("\n\n")
        }

        /**
         * 组装执行器首条 User 触发消息（纯函数，供实际派工与测试共用）。
         *
         * Task / Briefing（如有）/ Spec 已持久化挂载于系统提示词 `# Active Plan`
         * （见 [buildSubagentActivePlan]），首条 User 消息不再冗余复制整段 spec/briefing，
         * 只发简洁执行触发句（LLM API 要求非空 User 消息）。系统提示词在历史压缩中原样保留，
         * 因此指令不会像旧实现（整段 spec 塞进首条 User 消息）那样被摘要压缩丢失。
         *
         * 纪律指令（SPEC_FEEDBACK 类别、不猜边界、编译命令由 spec 指定等）全部在执行器系统提示词
         * [xyz.mederi.prompt.SystemPrompts.forSubagent] 中，此函数不重复——避免两处漂移。
         */
        internal fun buildExecutorInput(task: String, briefing: String?, plan: String?): String {
            return if (!plan.isNullOrBlank()) {
                // Plan 路径：Task/Briefing/Spec 挂在 # Active Plan，触发句指向系统提示词
                "Execute the assigned task strictly following the Task, Briefing (if provided), and Spec under # Active Plan."
            } else {
                // Ad-hoc 路径：Task/Briefing 挂在 # Active Plan，无 Spec
                "Execute the assigned task following the Task and Briefing (if provided) under # Active Plan."
            }
        }

        /**
         * 组装 WORKER 输入文本（纯函数，供实际派工与测试共用）。
         *
         * task 原文 + 助理 briefing + 一句自治执行上下文。WORKER 的自治执行细节（自己分析、
         * 建不建计划、派谁干、计划免审批、回报证据）全部在系统提示词
         * [xyz.mederi.prompt.SystemPrompts.forSubagent] 的 WORKER 分支中，此处不重复——避免两处漂移。
         */
        internal fun buildWorkerInput(task: String, briefing: String?): String {
            return buildString {
                append(task)
                if (!briefing.isNullOrBlank()) {
                    append("\n\nAdditional info from the assistant:\n")
                    append(briefing)
                }
            }
        }

        /**
         * 组装 RESEARCHER 首条 User 消息：纯触发句 + 任务正文 + briefing 尾注（同 EXECUTOR 的分工）。
         *
         * 只读身份与工具边界（"You are a research subagent" / "NO write tools and NO command
         * execution"）只在 [xyz.mederi.prompt.SystemPrompts.forSubagent] 的 RESEARCHER 分支声明，
         * 此处不重复——避免两处漂移。RESEARCHER 无 `# Active Plan`，任务正文必须直接进 User 消息；
         * 触发句本身非空，空 task 时首条消息也不会为空。
         */
        internal fun buildResearcherInput(task: String, briefing: String?): String {
            return buildString {
                append("Investigate the research task below following the read-only guidelines in your system prompt.")
                append("\n\n")
                append(task.trim())
                if (!briefing.isNullOrBlank()) {
                    append("\n\nBackground info from the parent:\n")
                    append(briefing.trim())
                }
            }
        }
    }
}
