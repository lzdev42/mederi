package xyz.mederi.api

import kotlinx.coroutines.flow.Flow
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.FileDiff
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.ModelRequestRecord
import xyz.mederi.domain.model.Session
import xyz.mederi.question.PendingQuestion
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.skills.domain.SkillInfo

/**
 * Session API。
 */
interface SessionApi {

    suspend fun list(): List<Session>
    suspend fun create(request: CreateSessionRequest): Session
    /**
     * 幂等获取/创建「助理主聊」会话（挂隐藏系统项目 assistant，sessionType = ASSISTANT_MAIN）。
     * @throws xyz.mederi.api.exception.MederiStateException 工作目录未设置时。
     */
    suspend fun ensureMainAssistantConversation(): Session
    /**
     * 创建「助理旁聊」会话（挂隐藏系统项目 assistant，sessionType = ASSISTANT_SIDE）。
     * @throws xyz.mederi.api.exception.MederiStateException 工作目录未设置时。
     */
    suspend fun createAssistantConversation(title: String): Session
    suspend fun get(id: String): Session
    suspend fun rename(id: String, request: RenameSessionRequest): Session
    suspend fun delete(id: String)
    suspend fun abort(id: String)
    /** 中止并等待 turn 完全终止；对进程重启残留的 RUNNING 状态兜底复位为 IDLE（供启动清理用）。 */
    suspend fun abortAndJoin(id: String)

    suspend fun sendMessage(sessionId: String, request: SendMessageRequest)
    suspend fun steerMessage(sessionId: String, request: SendMessageRequest)
    suspend fun rollbackToMessage(sessionId: String, messageId: String)
    /**
     * 更新会话的 Agent 配置（agentMode / aiModel / reasoningLevel / apiKeyId），不依赖发送即落库。
     * 各参数可空 = null 表示不改变该项（COALESCE 保留原值）。
     * 用于输入框设置会话级持久化：选择器改动时立即写到会话。
     */
    suspend fun updateAgentConfig(
        sessionId: String,
        agentMode: AgentMode? = null,
        aiModel: AIModel? = null,
        reasoningLevel: ReasoningLevel? = null,
        apiKeyId: String? = null
    )

    /**
     * 全量覆盖写会话 compose state（非 COALESCE：null 写 null，清空语义）。
     * 用于输入框设置统一保存：UI 任意设置变化时全量写当前值。
     */
    suspend fun updateComposeState(
        sessionId: String,
        agentMode: AgentMode,
        aiModel: AIModel?,
        reasoningLevel: ReasoningLevel?,
        apiKeyId: String?,
        draftText: String
    )

    suspend fun resolveQuestion(
        sessionId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null
    )
    /** 当前会话仍挂起的提问（core 内存真相）；无挂起返回 null。纯内存读，作为快照 pendingQuestion 的唯一真相源。 */
    suspend fun getPendingQuestion(sessionId: String): PendingQuestion?
    /** 会话是否正等待用户（挂起提问 / 待批计划 / 待批执行批准任一存在）；core 内存真相。 */
    suspend fun isWaitingOnUser(sessionId: String): Boolean
    suspend fun getPlanAcceptanceReport(sessionId: String, planId: String): String

    suspend fun resolvePlanApproval(
        sessionId: String,
        planId: String,
        approved: Boolean
    )
    suspend fun resolvePlanVoidRequest(
        sessionId: String,
        planId: String,
        approved: Boolean
    )
    suspend fun compressHistory(sessionId: String)
    suspend fun listMessages(sessionId: String): List<Message>
    /** 主会话与其子代理已发起的模型请求，按发起顺序。 */
    suspend fun listModelRequests(sessionId: String): List<ModelRequestRecord> = emptyList()
    /** 全库跨会话的模型请求账本（跨会话累计统计数据源），按全库 sequence 升序。 */
    suspend fun listAllModelRequests(): List<ModelRequestRecord> = emptyList()
    suspend fun getMessage(sessionId: String, messageId: String): Message

    /** 当前上下文占用（token），口径与压缩判定同源（AI 视图窗口：压缩后走估算，否则用 API 报告的真实 inputTokens）。 */
    suspend fun contextUsedTokens(sessionId: String): Int

    /** 原始消息直读（调试用）：落库时的原始 JSON payload，不解析不映射。 */
    suspend fun listRawMessages(sessionId: String): List<RawMessageDto>

    /** 读取子代理任务汇报。找不到或未生成时返回 null。 */
    suspend fun getSubagentReport(agentId: String): xyz.mederi.tools.subagent.SubagentManager.SubagentReportData?

    /** 列出指定会话的全部子代理（RUNNING + 未丢弃终态，按 startedAt 排序）。 */
    suspend fun listSubagentsForSession(sessionId: String): List<xyz.mederi.tools.subagent.SubagentManager.BackgroundAgent>

    /** 停止指定的子代理。 */
    suspend fun stopSubagent(agentId: String)

    /** 列出指定会话的全部后台任务（Command / Timer，按 startedAt 倒序）。 */
    suspend fun listBackgroundTasksForSession(sessionId: String): List<xyz.mederi.tools.background.BackgroundTaskManager.BackgroundTaskEntry>

    /** 停止指定的后台任务；taskId 不存在时返回 null。 */
    suspend fun stopBackgroundTask(taskId: String): String?

    /** 停止指定的浏览器任务并关闭其浏览器；taskId 不存在时返回 null。 */
    suspend fun stopBrowserTask(taskId: String): String?

    /** 列出会话已激活的 skill（摘要，不含全文——全文由 TurnExecutor 注入系统提示词）。 */
    suspend fun listActiveSkills(sessionId: String): List<SkillInfo>

    /**
     * 激活 skill：写入 session.activeSkills，下一轮 turn 重建系统提示词时由 TurnExecutor 挂载全文。
     * 不进对话历史。重复激活幂等（已激活不重复加入）。skill 不存在抛 MederiNotFoundException。
     */
    suspend fun activateSkill(sessionId: String, skillName: String): SkillInfo

    /**
     * 卸载 skill：从 session.activeSkills 移除，下一轮 turn 重建系统提示词时不再挂载。
     * 未激活的 skill 卸载幂等（no-op）。
     */
    suspend fun deactivateSkill(sessionId: String, skillName: String)

    suspend fun getFileDiffs(sessionId: String, messageId: String? = null): List<FileDiff>

    fun events(sessionId: String): Flow<MederiEvent>
    fun events(): Flow<MederiEvent>
}

/**
 * Agent 运行时配置。
 *
 * @param agentMode 执行策略（APPROVAL / AUTONOMOUS），决定系统提示词。
 * @param aiModel 选用的模型。null 时继承 Session 记住的模型。
 * @param reasoningLevel 推理等级。null 时继承 Session 记住的等级。
 */
data class AgentConfig(
    val agentMode: AgentMode,
    val aiModel: AIModel? = null,
    val reasoningLevel: ReasoningLevel? = null
)

/**
 * 创建 Session 请求。
 *
 * @param agentConfig Agent 运行时配置，agentMode 必填，aiModel 可选。
 * @param projectId 项目 ID。
 * @param title 标题。
 * @param env 会话环境变量。
 */
data class CreateSessionRequest(
    val agentConfig: AgentConfig,
    val projectId: String,
    val title: String = "",
    val env: Map<String, String> = emptyMap(),
    val workspaceSelection: xyz.mederi.workspace.WorkspaceSelection? = null
)

/**
 * 重命名 Session 请求。
 *
 * @param title 新标题，不能为空。
 */
data class RenameSessionRequest(
    val title: String
)

/**
 * 发送消息请求。
 *
 * @param agentConfig 本次消息使用的 Agent 配置，必填，不能为 null。
 * @param parts 用户消息内容片段。
 */
data class SendMessageRequest(
    val agentConfig: AgentConfig,
    val parts: List<MessagePart>,
    /**
     * 本次消息选定的供应商 API Key 的 ID。null = 用该供应商默认 key。
     * 唯一真理源 = 每次发送携带的 apiKeyId，本 turn 内所有操作（主链路/压缩/子代理/浏览器）继承。
     */
    val apiKeyId: String? = null,
    /** 客户端生成的稳定消息 ID；用于接收确认与重试去重。 */
    val messageId: String? = null
)

/**
 * 原始消息记录（调试用）：[payload] 是消息落库时的原始 JSON 字符串，原样透传不解析。
 * UI 的"原始消息"查看器直接展示这个 JSON——存储层即真相，渲染层只是投影。
 */
data class RawMessageDto(
    val seq: Long,
    val messageId: String?,
    val role: String,
    val payload: String,
    val createdAt: String,
    /** 诊断列：来自 RawMessageRecord 落库诊断列，null = 无该诊断数据 */
    val modelId: String? = null,
    val durationMs: Long? = null,
    val finishReason: String? = null,
    val status: String? = null
)
