package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.interaction.ArConversationRun

/**
 * Aero UI 领域数据契约（Repository 接口）
 *
 * 保证 ViewModel 依赖于抽象契约，与数据源彻底解耦：
 * - 当前实现：[ArFakeRepository]（高仿真假数据仓库，模拟真实 Flow 与挂起调度）；
 * - 生产实现：直接注入对接 [xyz.mederi.core.contract.AiCore] 的真实生产仓库，View 与 ViewModel 零重构。
 *
 * 会话模型（ArSessionType，单向数据流）：
 * - [ArSessionType.WORK]：工作会话，必须挂载于工作区（workspaceId 非空）；
 * - [ArSessionType.ASSISTANT_MAIN] / [ArSessionType.ASSISTANT_SIDE]：助理会话，不挂工作区（workspaceId 传 null）。
 *   读取边界单向：助理可读工作会话记录，工作会话不能读助理记录（当前仅约定，落 core 时实现）；
 *   跨会话记忆由 Koog 向量插件提供，不改变本契约的会话粒度。
 *
 * 软件级工作目录（三层存储分层，启动时要求用户设定）：
 * 1. `~/.mederi`：全局配置（设置、供应商等）；
 * 2. 软件级工作目录：对话内容、skills、会话记录——本契约通过 [observeWorkingDirectory] /
 *    [setWorkingDirectory] 暴露该能力（[Core不存在-新增]）；
 * 3. 项目级工作目录（各项目下的 `./mederi`）：项目内产物（计划、备忘等工作文件）。
 */
interface ArRepository : ArSettingsRepository, ArDockRepository, ArOverviewRepository, ArRuntimeRepository {
    /** [Core已有] 对应 `AiCore.projects` */
    fun observeWorkspaces(): Flow<List<ArWorkspaceItem>>

    /** [Core已有] 观察指定工作区下的工作会话（ArSessionType.WORK）列表流 */
    fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>>

    /** [Core需改动] 观察全部助理会话（ArSessionType.ASSISTANT_MAIN 与 ASSISTANT_SIDE）；Core 目前无独立 assistant 会话类型字段 */
    fun observeAssistantSessions(): Flow<List<ArSessionItem>>

    /** [Core已有] 会话时间线流 */
    fun observeMessages(sessionId: String): Flow<List<ArMessageItem>>

    /** [Core已有] 会话运行状态与错误反馈流 */
    fun observeConversationRun(conversationId: String): Flow<ArConversationRun>

    /** [Core不存在-新增] 需求看板条目流（ArUI 新功能） */
    fun observeRequirements(workspaceId: String): Flow<List<ArRequirementItem>>

    /** [Core不存在-新增] 项目文档资产流（ArUI 新功能） */
    fun observeDocuments(workspaceId: String): Flow<List<ArDocumentItem>>

    /** [Core已有] 会话子代理状态流（对应 `ConversationState.subagents`） */
    fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>>

    /** [Core不存在-新增] 观察当前软件级工作目录流（默认 "~"） */
    fun observeWorkingDirectory(): Flow<String>

    /** [Core已有] 对应 `AiCore.resolveQuestion` */
    suspend fun resolveQuestion(conversationId: String, questionId: String, answers: List<List<String>>): Result<Unit>

    /** [Core已有] 对应 `AiCore.resolvePlanApproval` */
    suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.resolveExecutionApproval` */
    suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.getPlanDocument` */
    suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int? = null): Result<String>

    /** [Core已有] 对应 `AiCore.sendMessage` */
    suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit>

    /** [Core已有] 对应 `AiCore.rollbackToMessage` + `sendMessage`（[Core需改动] 建议合并为单原子契约） */
    suspend fun rollbackAndSend(conversationId: String, targetMessageId: String, input: ChatPromptInput): Result<Unit>

    /** [Core已有] 对应 `AiCore.abort` */
    suspend fun abort(conversationId: String): Result<Unit>

    /** [Core需改动] 关闭当前会话错误/断流提示，当前 Core 靠 UI 本地抑制，建议显式下沉到状态机 */
    suspend fun dismissConversationFeedback(conversationId: String, feedbackId: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.updateConversationSettings` */
    suspend fun updateConversationSettings(conversationId: String, input: UpdateConversationSettingsInput): Result<Unit>

    /** [Core需改动] 持久化会话级计划审批模式（目前不在 `UpdateConversationSettingsInput` 中） */
    suspend fun updateSessionPlanApproval(conversationId: String, approvalMode: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.createProject` */
    suspend fun createProject(input: CreateProjectInput): Result<ArWorkspaceItem>

    /** [Core已有] 对应 `AiCore.renameProject` */
    suspend fun renameProject(projectId: String, name: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.deleteProject` */
    suspend fun deleteProject(projectId: String): Result<Unit>

    /** [Core需改动] 切换工作区当前分支（Core 目前仅有 `listWorkspaces` / `createWorkspaceBranch`，无轻量切换项目分支契约） */
    suspend fun switchWorkspaceBranch(workspaceId: String, branch: String): Result<Unit>

    /** [Core不存在-新增] 需求看板 CRUD（ArUI 新功能） */
    suspend fun updateRequirementStatus(requirementId: String, newStatus: ArRequirementStatus): Result<Unit>
    suspend fun addRequirement(workspaceId: String, title: String, desc: String, status: ArRequirementStatus): Result<ArRequirementItem>
    suspend fun updateRequirement(requirement: ArRequirementItem): Result<Unit>
    suspend fun deleteRequirement(requirementId: String): Result<Unit>

    /** [Core需改动] 对应 `AiCore.createConversation`，需支持无工作区的 `ASSISTANT_MAIN` / `ASSISTANT_SIDE` */
    suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType): Result<ArSessionItem>

    /** [Core已有] 对应 `AiCore.renameConversation` */
    suspend fun renameSession(sessionId: String, title: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.deleteConversation` */
    suspend fun deleteSession(sessionId: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.stopSubagent` */
    suspend fun cancelAgentJob(jobId: String): Result<Unit>

    /** [Core不存在-新增] 设置软件级工作目录 */
    suspend fun setWorkingDirectory(path: String): Result<Unit>
}
