package xyz.mederi.session

import kotlinx.coroutines.flow.Flow
import xyz.mederi.api.AgentConfig
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.domain.model.FileDiff
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.ModelRequestRecord
import xyz.mederi.domain.model.Session
import xyz.mederi.question.PendingQuestion
import xyz.mederi.skills.domain.SkillInfo
import xyz.mederi.store.RawMessageRecord

/**
 * 会话管理器。
 *
 * Session 的唯一真理源。所有 Session 的生命周期管理、消息收发、事件流都必须通过 SessionManager。
 *
 * 核心职责：
 * - Session CRUD（创建时校验 Project 和 Agent mode）
 * - 消息发送（委托 TurnExecutor 执行 Agent loop）
 * - 对话历史查询
 * - 事件流管理
 * - 级联删除：删除 Session 时级联删除其对话历史
 */
interface SessionManager {

    suspend fun list(): List<Session>
    suspend fun listByProject(projectId: String): List<Session>
    suspend fun get(id: String): Session?
    suspend fun require(id: String): Session

    suspend fun create(
        agentConfig: AgentConfig,
        projectId: String,
        title: String,
        env: Map<String, String>
    ): Session

    /**
     * 幂等获取/创建「助理主聊」会话（挂隐藏系统项目 assistant，sessionType = ASSISTANT_MAIN）。
     * 已存在则返回 updatedAt 最新一条，不存在则创建（title = "主要聊天"，AUTONOMOUS）。
     * @throws xyz.mederi.api.exception.MederiStateException 工作目录未设置时。
     */
    suspend fun ensureMainAssistantConversation(): Session

    /**
     * 创建「助理旁聊」会话（挂隐藏系统项目 assistant，sessionType = ASSISTANT_SIDE）。
     * @throws xyz.mederi.api.exception.MederiStateException 工作目录未设置时。
     */
    suspend fun createAssistantConversation(title: String): Session

    suspend fun rename(id: String, title: String): Session

    suspend fun delete(id: String)
    suspend fun abort(id: String)
    /** 中止并等待 turn 完全终止；对"进程重启残留的 RUNNING 状态"兜底复位为 IDLE。 */
    suspend fun abortAndJoin(id: String)

    suspend fun sendMessage(id: String, request: SendMessageRequest)
    suspend fun resumeWorkspaceInput(id: String, workspaceId: String)
    suspend fun steerMessage(id: String, request: SendMessageRequest)
    suspend fun rollbackToMessage(id: String, messageId: String)
    /**
     * 更新会话的 Agent 配置（agentMode / aiModel / reasoningLevel / apiKeyId），不依赖发送即落库。
     * 各参数可空 = null 表示不改变该项。用于输入框设置会话级持久化。
     */
    suspend fun updateAgentConfig(
        id: String,
        agentMode: xyz.mederi.domain.model.AgentMode? = null,
        aiModel: xyz.mederi.domain.model.AIModel? = null,
        reasoningLevel: xyz.mederi.provider.domain.model.ReasoningLevel? = null,
        apiKeyId: String? = null
    )

    /**
     * 全量覆盖写会话 compose state（非 COALESCE，null 写 null）。
     * 用于输入框设置统一保存。
     */
    suspend fun updateComposeState(
        id: String,
        agentMode: xyz.mederi.domain.model.AgentMode,
        aiModel: xyz.mederi.domain.model.AIModel?,
        reasoningLevel: xyz.mederi.provider.domain.model.ReasoningLevel?,
        apiKeyId: String?,
        draftText: String
    )

    suspend fun resolveQuestion(
        id: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null
    )
    /** 当前会话仍挂起的提问（core 内存真相）；无挂起返回 null。纯内存读，不查库。 */
    suspend fun getPendingQuestion(id: String): PendingQuestion?
    /** 会话是否正等待用户（挂起提问 / 待批计划 / 待批执行批准任一存在）；core 内存真相，不查库。 */
    suspend fun isWaitingOnUser(id: String): Boolean
    suspend fun getPlanAcceptanceReport(id: String, planId: String): String

    suspend fun resolvePlanApproval(
        id: String,
        planId: String,
        approved: Boolean
    )
    suspend fun resolvePlanVoidRequest(
        id: String,
        planId: String,
        approved: Boolean
    )
    suspend fun compressHistory(id: String)
    suspend fun listMessages(id: String): List<Message>
    suspend fun listModelRequests(id: String): List<ModelRequestRecord> = emptyList()
    /** 全库跨会话列出全部请求账本记录（跨会话累计统计入口）。 */
    suspend fun listAllModelRequests(): List<ModelRequestRecord> = emptyList()
    suspend fun getMessage(id: String, messageId: String): Message

    /** 当前上下文占用（token），口径与压缩判定同源（AI 视图窗口：压缩后走估算，否则用 API 报告的真实 inputTokens）。 */
    suspend fun contextUsedTokens(id: String): Int

    /** 原始消息直读（调试用）：落库时的原始 JSON payload，不解析不映射。 */
    suspend fun listRawMessages(id: String): List<RawMessageRecord>

    /** 读取子代理任务汇报。 */
    fun getSubagentReport(agentId: String): xyz.mederi.tools.subagent.SubagentManager.SubagentReportData?

    /** 列出指定会话的全部子代理（RUNNING + 未丢弃终态，按 startedAt 排序）。 */
    fun listSubagentsForSession(sessionId: String): List<xyz.mederi.tools.subagent.SubagentManager.BackgroundAgent>

    /** 停止指定的子代理。 */
    fun stopSubagent(agentId: String, reason: String = "被用户关闭"): String

    /** 列出指定会话的全部后台任务（Command / Timer，按 startedAt 倒序）。 */
    fun listBackgroundTasksForSession(sessionId: String): List<xyz.mederi.tools.background.BackgroundTaskManager.BackgroundTaskEntry>

    /** 停止指定的后台任务；taskId 不存在时返回 null。 */
    fun stopBackgroundTask(taskId: String): String?

    /** 停止指定的浏览器任务并关闭其浏览器；返回停止后状态名，taskId 不存在返回 null。 */
    fun stopBrowserTask(taskId: String): String?

    suspend fun listActiveSkills(id: String): List<SkillInfo>
    suspend fun activateSkill(id: String, skillName: String): SkillInfo
    suspend fun deactivateSkill(id: String, skillName: String)

    suspend fun getFileDiffs(id: String, messageId: String? = null): List<FileDiff>

    fun events(sessionId: String): Flow<MederiEvent>
    fun events(): Flow<MederiEvent>
}
