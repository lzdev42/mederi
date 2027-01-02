package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.ArchiveWorkspaceInput
import xyz.mederi.core.contract.models.ConversationWorkspaceInfo
import xyz.mederi.core.contract.models.CreateWorkspaceBranchInput
import xyz.mederi.core.contract.models.HandoffInput
import xyz.mederi.core.contract.models.HandoffPreview
import xyz.mederi.core.contract.models.HandoffPreviewInput
import xyz.mederi.core.contract.models.LogChunk
import xyz.mederi.core.contract.models.PlanDetail
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectDocCenterDoc
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectEnvironment
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.RecoveryPreview
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.RepositoryInfo
import xyz.mederi.core.contract.models.RestoreWorkspaceInput
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.core.contract.models.WorkspaceActionInput
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceRecoveryInput
import xyz.mederi.core.contract.models.WorktreeSettings
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.interaction.ArConversationRun

/**
 * Aero UI 领域数据契约（Repository 接口）
 *
 * 保证 ViewModel 依赖于抽象契约，与数据源彻底解耦：
 * - 唯一实现：[ArCoreRepository]，直连真实 [xyz.mederi.core.contract.AiCore] 契约；
 * - 仅收敛已实现域：设置 / 会话 / 项目 / 审批 / 看板 / 概览（部分）/ 助理会话（部分）。
 *   未接真域（文档中心、dock、runtime、工作目录、分支切换、助理任务/身份/密码）已从契约移除，
 *   对应 UI 调用点在 ViewModel / Reducer 标记「实现中」，不再以假数据掩盖空态。
 *
 * 会话模型（ArSessionType，单向数据流）：
 * - [ArSessionType.WORK]：工作会话，必须挂载于工作区（workspaceId 非空）；
 * - [ArSessionType.ASSISTANT_MAIN] / [ArSessionType.ASSISTANT_SIDE]：助理会话，不挂工作区（workspaceId 传 null）。
 *   读取边界单向：助理可读工作会话记录，工作会话不能读助理记录（当前仅约定，落 core 时实现）；
 *   跨会话记忆由 Koog 向量插件提供，不改变本契约的会话粒度。
 *
 * 软件级工作目录（三层存储分层，后续以真实现重新接入仓储契约）：
 * 1. `~/.mederi`：全局配置（设置、供应商等）；
 * 2. 软件级工作目录：对话内容、skills、会话记录（[Core不存在-新增]，当前契约暂不暴露）；
 * 3. 项目级工作目录（各项目下的 `./mederi`）：项目内产物（计划、备忘等工作文件）。
 *
 * 助理会话（ASSISTANT_MAIN / ASSISTANT_SIDE）已切真；助理任务 / 身份 / 密码三域（[ArAssistantRepository]）
 * 为 [Core不存在-新增] 且暂无实现，未纳入本契约；密码域的安全设计（钥匙串加密、
 * AI 仅按 `fill_credentials(siteKey, credentialId)` 自动填入）见 [ArCredentialItem] KDoc。
 */
interface ArRepository : ArSettingsRepository, ArOverviewRepository {
    /** [Core已有] 对应 `AiCore.projects` */
    fun observeWorkspaces(): Flow<List<ArWorkspaceItem>>

    /** [Core已有] 观察指定工作区下的工作会话（ArSessionType.WORK）列表流 */
    fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>>

    /** [Core已有] 跨项目全量工作会话流（首页「最近会话」/ 全部会话弹窗数据源），按 updatedAt 倒序，条目携带 projectName */
    fun observeAllWorkSessions(): Flow<List<ArSessionItem>>

    /**
     * [Core不存在-新增] 观察上次打开项目（设备级偏好，与 AppState 同源；null = 无记录）。
     * 用于 ArUI 启动「恢复上次工作区」：占位工作区匹配不到真项目时选此持久化项目。
     */
    fun observeLastProjectId(): Flow<String?>

    /**
     * [Core不存在-新增] 记录上次打开项目（null = 清除记录）。
     *
     * 偏好写入失败不阻断主流程（切项目）：调用方可忽略失败（fire-and-forget）。
     */
    suspend fun setLastProjectId(projectId: String?)

    /**
     * [Core不存在-新增] 观察上次打开会话（设备级偏好，与 AppState 同源；null = 无记录）。
     * 用于 ArUI 启动「恢复上次会话」；默认实现恒 null，不破坏测试替身。
     */
    fun observeLastSessionId(): Flow<String?> = flowOf(null)

    /**
     * [Core不存在-新增] 记录上次打开会话（null = 清除记录）。默认空实现，不破坏测试替身。
     */
    suspend fun setLastSessionId(sessionId: String?) {}

    /** [Core需改动] 观察全部助理会话（ArSessionType.ASSISTANT_MAIN 与 ASSISTANT_SIDE）；Core 目前无独立 assistant 会话类型字段 */
    fun observeAssistantSessions(): Flow<List<ArSessionItem>>

    /** [Core已有] 会话时间线流 */
    fun observeMessages(sessionId: String): Flow<List<ArMessageItem>>

    /** [Core已有] 当前会话的 BROWSER_OPENED 事件流（browser 工具 action=OPEN 的 UI 消费入口）；不支持宿主恒空流。 */
    fun observeBrowserOpenRequests(sessionId: String): Flow<CoreEvent> = emptyFlow()

    /**
     * [Core已有] 拉取会话（可选按 messageId 限定 turn）真实文件 diff。
     * 不支持宿主默认空列表（diff 面板空态兜底）。
     */
    suspend fun loadTurnDiffs(sessionId: String, messageId: String? = null): Result<List<FileDiff>> =
        Result.success(emptyList())

    /** [Core已有] 会话运行状态与错误反馈流 */
    fun observeConversationRun(conversationId: String): Flow<ArConversationRun>

    /** [Core不存在-新增] 需求看板条目流（ArUI 新功能） */
    fun observeRequirements(workspaceId: String): Flow<List<ArRequirementItem>>

    /**
     * [Core已有] 项目级计划列表流（对应 `AiCore.getProjectPlans`）：活跃 + 归档计划全量，
     * status / version 原样保留；冷流，切换 projectId 或重新订阅时重新拉取。
     */
    fun observeProjectPlans(projectId: String): Flow<List<ProjectPlanItem>>

    /** [Core已有] 对应 `AiCore.getPlanDetail`：计划详情（人话汇报数据源 + 人工确认项，只读）。 */
    suspend fun getPlanDetail(projectId: String, planId: String): Result<PlanDetail> =
        Result.failure(UnsupportedOperationException("Plan detail unavailable"))

    /** [Core已有] 标记计划完成汇报已读：幂等，只写已读表，不改计划状态。 */
    suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Mark plan report read unavailable"))

    /** [Core已有] 会话子代理状态流（对应 `ConversationState.subagents`） */
    fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>>

    /** 会话单个子代理完整状态流（面板用；null = 无此 agent）。[Core已有] 对应 `AiCore.observeConversation` 快照 subagents。 */
    fun observeSubagent(sessionId: String, agentId: String): Flow<SubagentState?>

    /** [Core已有] 对应 `AiCore.resolveQuestion` */
    suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null,
    ): Result<Unit>

    /**
     * [Core已有] 读取会话当前挂起的提问（core 内存真相）；无挂起返回 null。
     * 默认实现直接失败：新增仓储必须显式实现，避免静默返回 null 把卡片误判为「已失效」。
     */
    suspend fun getPendingQuestion(conversationId: String): QuestionRequest? =
        error("getPendingQuestion is not supported by ${this::class.simpleName}")

    /** [Core已有] 对应 `AiCore.resolvePlanApproval` */
    suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.resolvePlanVoidRequest`：批准作废或保留计划。 */
    suspend fun resolvePlanVoidRequest(conversationId: String, planId: String, approved: Boolean): Result<Unit> =
        error("resolvePlanVoidRequest is not supported by ${this::class.simpleName}")

    /** [Core已有] 对应 `AiCore.resolveExecutionApproval` */
    suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit>

    /** [Core已有] 对应 `AiCore.getPlanDocument` */
    suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int? = null): Result<String>

    /**
     * [Core已有] 项目文档正文读取（对应 `AiCore.getProjectDocument`）：只按 projectId + docId，
     * 不传消息里的本地路径。默认失败，避免新增仓储假造正文。
     */
    suspend fun readProjectDocument(projectId: String, docId: String): Result<String> =
        Result.failure(UnsupportedOperationException("Project document unavailable"))

    /**
     * [Core已有] 项目文档中心列表冷流（对应 `AiCore.listProjectDocCenter`）：项目中心第四栏文档区数据源。
     * 每次订阅拉取一次最新版元数据（含未读标记）；failure 由调用侧 guardedRead 上浮 Toast + 退避重订阅，
     * 不在仓储层伪造空态。标记已读后 VM 触发重新订阅刷新未读态。
     */
    fun observeProjectDocCenter(projectId: String): Flow<List<ProjectDocCenterItem>> =
        flow { throw UnsupportedOperationException("Project doc center unavailable") }

    /** [Core已有] 文档中心正文（对应 `AiCore.readProjectDocCenterDoc`）：正文 + 修订记录。 */
    suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> =
        Result.failure(UnsupportedOperationException("Project doc center document unavailable"))

    /** [Core已有] 标记文档中心文档已读（对应 `AiCore.markProjectDocRead`，幂等）。 */
    suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Project doc read state unavailable"))

    /**
     * [Core已有] 标记会话已读到当前时间（对应 `AiCore.markSessionRead`，幂等）。
     * 打开/选中会话时由 VM 调用，推进 sessions.last_read_at → 列表 hasUnread 投影收敛。
     * 默认失败，避免不支持宿主伪装成已读。
     */
    suspend fun markSessionRead(conversationId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session read state unavailable"))

    /**
     * [Core已有] 项目级用量统计（对应 `AiCore.getProjectUsageStatistics`）：看板第四栏仪表盘数据源。
     * 默认失败（不支持宿主不伪装成「零用量」），单次读取失败由 VM 上浮 Toast。
     */
    suspend fun getProjectUsageStatistics(projectId: String): Result<UsageStatistics> =
        Result.failure(UnsupportedOperationException("Project usage statistics unavailable"))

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

    /** [Core已有] 需求看板 CRUD（D06 看板域，已切真：`AiCore.listRequirementSummaries` 等） */
    /**
     * 允许任意 6 状态迁移（含 DONE → IN_PROGRESS 重开）；[requirementId] 不存在时返回 failure。
     * [revisionNote] 为修订说明（**必填**，空白被数据层门禁拒绝；状态未变返回 failure）。
     */
    suspend fun updateRequirementStatus(
        requirementId: String,
        newStatus: ArRequirementStatus,
        revisionNote: String,
    ): Result<Unit>
    /**
     * [Core不存在-新增] 新建需求条目。
     *
     * [title] 为空白时返回 failure；[summary] 为一行摘要（卡片 / open-items 提示词后缀），
     * [detail] 为长文详情（需求逻辑或缺陷症状+复现步骤，不进提示词后缀）。
     */
    suspend fun addRequirement(
        workspaceId: String,
        title: String,
        summary: String = "",
        detail: String = "",
        status: ArRequirementStatus = ArRequirementStatus.BACKLOG,
        type: ArRequirementType = ArRequirementType.REQUIREMENT,
    ): Result<ArRequirementItem>
    /**
     * 全量更新（标题空白返回 failure；条目不存在返回 failure）；createdAt 保持创建时不变，updatedAt 由数据层刷新。
     * [revisionNote] 为修订说明（**必填**，空白被数据层门禁拒绝）；无实际变更（六字段全同）返回 failure。
     */
    suspend fun updateRequirement(requirement: ArRequirementItem, revisionNote: String): Result<Unit>
    suspend fun deleteRequirement(requirementId: String): Result<Unit>

    /**
     * [Core不存在-新增] 按 ID 取需求全量详情（含 [ArRequirementItem.detail]，对应 `kanban_tool` 详情查询）；
     * 条目不存在返回 failure。
     */
    suspend fun getRequirementDetail(requirementId: String): Result<ArRequirementItem>

    /** DONE 卡人工验收通过；reviewer 由调用方固定为本地用户标识 "user"。 */
    suspend fun approveRequirement(requirementId: String, reviewer: String): Result<ArRequirementItem> =
        Result.failure(UnsupportedOperationException("approveRequirement unavailable"))

    /** DONE 卡人工验收驳回（原因必填，由 UI 守卫）；驳回后卡回 BACKLOG 并留 REJECTED 标记。 */
    suspend fun rejectRequirement(requirementId: String, reviewer: String, reason: String): Result<ArRequirementItem> =
        Result.failure(UnsupportedOperationException("rejectRequirement unavailable"))

    /** 看板卡关联计划（活跃 + 归档 + 作废，仅该卡绑定的计划）。 */
    suspend fun getRequirementPlans(projectId: String, cardId: String): Result<List<ProjectPlanItem>> =
        Result.failure(UnsupportedOperationException("Requirement plans unavailable"))

    /**
     * [Core不存在-新增] 分页查询工作区 `DONE` 条目（对应 `kanban_tool` 已完成历史查询），
     * 按 `updatedAt` 降序；`page < 1` / `pageSize < 1` 返回 failure。
     */
    suspend fun listDoneRequirements(workspaceId: String, page: Int = 1, pageSize: Int = 20): Result<List<ArRequirementItem>>

    /**
     * [Core不存在-新增] 格式化工作区 open items（非 `DONE`）供系统提示词动态后缀追加：
     * 每行 `- [需求] #<id> <title> | <状态> | <摘要>`（摘要为空时省略尾部），
     * **永不包含 [ArRequirementItem.detail]**；有 `DONE` 条目时附完成数 footer（提示经 `kanban_tool` 查询）。
     * 无 open 且无 done 时返回空串。
     */
    suspend fun formatOpenKanbanPrompt(workspaceId: String): Result<String>

    /** [Core需改动] 对应 `AiCore.createConversation`，需支持无工作区的 `ASSISTANT_MAIN` / `ASSISTANT_SIDE` */
    suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType): Result<ArSessionItem>

    /** [Core已有] 对应 `AiCore.renameConversation` */
    suspend fun renameSession(sessionId: String, title: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.deleteConversation` */
    suspend fun deleteSession(sessionId: String): Result<Unit>

    /** [Core已有] 对应 `AiCore.stopSubagent` */
    suspend fun cancelAgentJob(jobId: String): Result<Unit>

    // ─── Worktree 工作区管理域（D05，透传 AiCore，默认失败不伪造） ───

    /** [Core已有] 对应 `AiCore.getRepositoryInfo` */
    suspend fun getRepositoryInfo(projectId: String): Result<RepositoryInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.listWorkspaces` */
    suspend fun listWorkspaces(projectId: String): Result<List<WorkspaceInfo>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.getConversationWorkspace` */
    suspend fun getConversationWorkspace(sessionId: String): Result<ConversationWorkspaceInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.getWorkspaceOperation` */
    suspend fun getWorkspaceOperation(operationId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.listWorkspaceOperations` */
    suspend fun listWorkspaceOperations(projectId: String): Result<List<WorkspaceOperation>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.getWorkspaceOperationLog` */
    suspend fun getWorkspaceOperationLog(operationId: String, afterOffset: Long = 0L, maxBytes: Int = 262144): Result<LogChunk> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.previewWorkspaceHandoff` */
    suspend fun previewWorkspaceHandoff(sessionId: String, input: HandoffPreviewInput): Result<HandoffPreview> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.handoffWorkspace` */
    suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.restoreWorkspace` */
    suspend fun restoreWorkspace(workspaceId: String, input: RestoreWorkspaceInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.archiveWorkspace` */
    suspend fun archiveWorkspace(workspaceId: String, input: ArchiveWorkspaceInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.createWorkspaceBranch` */
    suspend fun createWorkspaceBranch(workspaceId: String, input: CreateWorkspaceBranchInput): Result<WorkspaceInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.cancelWorkspaceOperation` */
    suspend fun cancelWorkspaceOperation(operationId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.retryWorkspacePreparation` */
    suspend fun retryWorkspacePreparation(sessionId: String, failedOperationId: String, requestId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.retryWorkspaceSetup` */
    suspend fun retryWorkspaceSetup(workspaceId: String, failedOperationId: String, expectedEnvironmentHash: String, requestId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.previewWorkspaceRecovery` */
    suspend fun previewWorkspaceRecovery(operationId: String, strategy: RecoveryStrategy, snapshotId: String? = null, keepWorkspaceId: String? = null): Result<RecoveryPreview> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.recoverWorkspaceOperation` */
    suspend fun recoverWorkspaceOperation(operationId: String, input: WorkspaceRecoveryInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.getWorktreeSettings` */
    suspend fun getWorktreeSettings(): Result<WorktreeSettings> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.updateWorktreeSettings` */
    suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.listProjectEnvironments` */
    suspend fun listProjectEnvironments(projectId: String, workspaceId: String? = null): Result<List<ProjectEnvironment>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.saveProjectEnvironment` */
    suspend fun saveProjectEnvironment(projectId: String, environment: ProjectEnvironment, expectedVersion: Long, workspaceId: String? = null): Result<ProjectEnvironment> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.runWorkspaceAction` */
    suspend fun runWorkspaceAction(workspaceId: String, input: WorkspaceActionInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.setConversationPinned`（归一为 Result<Unit>） */
    suspend fun setConversationPinned(sessionId: String, pinned: Boolean): Result<Unit> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

    /** [Core已有] 对应 `AiCore.setConversationArchived`（归一为 Result<Unit>） */
    suspend fun setConversationArchived(sessionId: String, archived: Boolean, requestId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))

}
