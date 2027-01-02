package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.stateIn
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.ArchiveWorkspaceInput
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ChatGptAuthState
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.ConversationWorkspaceInfo
import xyz.mederi.core.contract.models.CreateWorkspaceBranchInput
import xyz.mederi.core.contract.models.HandoffInput
import xyz.mederi.core.contract.models.HandoffPreview
import xyz.mederi.core.contract.models.HandoffPreviewInput
import xyz.mederi.core.contract.models.LogChunk
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectDocCenterDoc
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectEnvironment
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.RecoveryPreview
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.RepositoryInfo
import xyz.mederi.core.contract.models.RestoreWorkspaceInput
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.WorkspaceActionInput
import xyz.mederi.core.contract.models.WorkspaceInfo
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceRecoveryInput
import xyz.mederi.core.contract.models.WorktreeSettings
import xyz.mederi.theme.AppLanguage
import xyz.mederi.theme.AppThemeMode
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.core.contract.models.McpServerStatus
import xyz.mederi.core.contract.models.RequirementItemDto
import xyz.mederi.core.contract.models.RequirementSummaryDto
import xyz.mederi.core.contract.models.UpdateRequirementInput
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArMcpStatus
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementReport
import xyz.mederi.ui.aeroui.ArRequirementSessionRecord
import xyz.mederi.ui.aeroui.ArRequirementReview
import xyz.mederi.ui.aeroui.ArRequirementRevision
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArRemoteServerState
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArTunnelState
import xyz.mederi.ui.aeroui.settings.toCoreAgentOption
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.appstate.RemoteServerUiState
import xyz.mederi.ui.appstate.TunnelUiState
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput

/**
 * ArUI 组合仓储入口：直连真实 [AiCore] 的仓储；仅承载 [ArRepository] 契约中已实现的域。
 *
 * **真域清单**：
 * - 设置域（ArSettingsRepository）：供应商 / 子代理 / 沙盒设置经 [ArCoreSettingsRepository]
 *   直通真实 [AiCore] 契约，设备级偏好经 [ArAppPreferencesSource] 读写 AppState；
 * - 会话/项目/审批域（经 [ArCoreSessionRepository]）：observeWorkspaces / createProject /
 *   renameProject / deleteProject / renameSession / deleteSession / cancelAgentJob /
 *   sendMessage / abort / resolveQuestion / resolvePlanApproval / resolveExecutionApproval /
 *   getPlanDocument / updateConversationSettings / observeCompactionThresholdPercent /
 *   setCompactionThresholdPercent，以及会话/概览观察流整域切真：observeWorkSessions /
 *   createSession（仅 WORK 型；core 会话必须挂项目）/ observeMessages /
 *   observeConversationRun / observeAgentJobs / rollbackAndSend（core 无原子版，两步组合非原子）/
 *   dismissConversationFeedback（core 无下沉契约，本地抑制）/ observeSessionOverview /
 *   compressHistory（core 靠事件通知跳过原因，适配层收敛为显式结果）；
 * - 概览域（部分，直通 [AiCore]）：setMcpServerEnabled / uninstallSkill / stopBackgroundTask /
 *   getPlanAcceptanceReport / getUsageStatistics 直通；observeMcpServers / observeSkills
 *   为冷流首版一次性拉取（core 无变更推送流，重新订阅才刷新，后续 core 加流再升级）；
 * - 需求看板域（D06，直通 [AiCore] 看板契约）：observeRequirements（observeProjectRequirements 冷流投影，
 *   概要不携带修订记录）/ addRequirement / updateRequirement（携 revisionNote）/ updateRequirementStatus（携
 *   revisionNote）/ deleteRequirement / getRequirementDetail（携修订记录）/ listDoneRequirements（onlyDone 分页）/
 *   formatOpenKanbanPrompt（拟真 helper，基于概要 DTO 构建）/ approveRequirement / rejectRequirement（人工验收，
 *   reviewer 固定 "user"）/ getRequirementPlans（卡 ↔ 计划桥）。
 *
 * **未接真域**（Core 缺口或需聚合组合）：dock / runtime 子域、文档中心、工作目录、分支切换、
 * 助理任务 / 身份 / 密码三域。这些方法已从 [ArRepository] 契约移除，ViewModel / Reducer 的对应
 * 调用点标记「实现中」并展示诚实空态——不再以假数据兜底。
 * （助理会话子域 observeAssistantSessions / createSession(ASSISTANT_*) 已切真，见下方 sessionRepository 委托。）
 */
internal class ArCoreRepository(
    private val aiCore: AiCore,
    appPreferences: ArAppPreferencesSource,
    remoteHost: ArRemoteControlSource? = null,
) : ArRepository {

    private val settingsRepository = ArCoreSettingsRepository(aiCore, appPreferences, remoteHost)
    private val sessionRepository = ArCoreSessionRepository(aiCore)
    /** 技能无 core 变更流；写成功后自增，触发 observeSkills 的 map 重拉一次。 */
    private val skillsRevision = MutableStateFlow(0)
    /** 技能域私有 scope：refresh 的同步请求不占用调用方上下文。 */
    private val skillsRepositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** MCP 写成功后自增，与 core MCP_CHANGED 事件合并触发 observeMcpServers 重拉。 */
    private val mcpRevision = MutableStateFlow(0)

    // ───── ArSettingsRepository 域：真实现（透传 [settingsRepository]） ─────

    override fun observeSettings(): Flow<ArSettingsData> = settingsRepository.observeSettings()

    override fun observeWorkingDirectory(): Flow<String?> = settingsRepository.observeWorkingDirectory()

    override suspend fun setWorkingDirectory(path: String): Result<Unit> =
        settingsRepository.setWorkingDirectory(path)

    override suspend fun legacyDataDirectoryHint(): Boolean = settingsRepository.legacyDataDirectoryHint()

    override suspend fun setTheme(theme: ArThemeMode): Result<Unit> = settingsRepository.setTheme(theme)

    override suspend fun setLanguage(language: String): Result<Unit> = settingsRepository.setLanguage(language)

    override fun observeSidebarCollapsed(): Flow<ArSidebarCollapsed> = settingsRepository.observeSidebarCollapsed()

    override suspend fun setSidebarCollapsed(collapsed: ArSidebarCollapsed): Result<Unit> =
        settingsRepository.setSidebarCollapsed(collapsed)

    /** 上次打开项目：透传 [settingsRepository]（AppState 设备级偏好同源，恢复上次工作区用）。 */
    override fun observeLastProjectId(): Flow<String?> = settingsRepository.observeLastProjectId()

    /**
     * 记录上次打开项目：透传 [settingsRepository]；偏好写失败不阻断切项目（此处忽略失败，见 [ArRepository.setLastProjectId] KDoc）。
     */
    override suspend fun setLastProjectId(projectId: String?) {
        settingsRepository.setLastProjectId(projectId)
    }

    /** 上次打开会话：透传 [settingsRepository]（AppState 设备级偏好同源，恢复上次会话用）。 */
    override fun observeLastSessionId(): Flow<String?> = settingsRepository.observeLastSessionId()

    /** 记录上次打开会话：透传 [settingsRepository]；偏好写失败不阻断会话切换。 */
    override suspend fun setLastSessionId(sessionId: String?) {
        settingsRepository.setLastSessionId(sessionId)
    }

    override suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig> =
        settingsRepository.createCustomProvider(input)

    override suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig> =
        settingsRepository.addBuiltinProvider(name, apiKey)

    override suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit> =
        settingsRepository.configureProvider(providerId, input)

    override suspend fun deleteProvider(providerId: String): Result<Unit> =
        settingsRepository.deleteProvider(providerId)

    override suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Result<Unit> =
        settingsRepository.setProviderRetrySetting(providerId, autoRetryEnabled, retryMaxDelaySeconds)

    override suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean): Result<ApiKeyOption> =
        settingsRepository.addProviderApiKey(providerId, name, key, isDefault)

    override suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit> =
        settingsRepository.deleteProviderApiKey(providerId, keyId)

    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit> =
        settingsRepository.setDefaultProviderApiKey(providerId, keyId)

    override suspend fun addProviderModel(
        providerId: String, providerModelId: String, name: String, supportsThinking: Boolean, supportsImages: Boolean,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>, isEnabled: Boolean,
    ): Result<Unit> = settingsRepository.addProviderModel(
        providerId, providerModelId, name, supportsThinking, supportsImages, contextWindow, maxTokens, reasoningLevels, isEnabled,
    )

    override suspend fun updateProviderModel(
        providerId: String, modelId: String, name: String?, supportsThinking: Boolean?, supportsImages: Boolean?,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?,
    ): Result<Unit> = settingsRepository.updateProviderModel(
        providerId, modelId, name, supportsThinking, supportsImages, contextWindow, maxTokens, reasoningLevels, isEnabled, optimizeForRequestCount,
    )

    override suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit> =
        settingsRepository.deleteProviderModel(providerId, modelId)

    override suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean): Result<Unit> =
        settingsRepository.setProviderModelsEnabled(providerId, enabled)

    override suspend fun refreshProviderModels(providerId: String): Result<List<String>> =
        settingsRepository.refreshProviderModels(providerId)

    override suspend fun autoSetupProviderModels(providerId: String): Result<Int> =
        settingsRepository.autoSetupProviderModels(providerId)

    override suspend fun startChatGptLogin(providerId: String?): Result<ChatGptAuthState> =
        settingsRepository.startChatGptLogin(providerId)

    override suspend fun disconnectChatGpt(providerId: String): Result<Unit> =
        settingsRepository.disconnectChatGpt(providerId)

    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit> =
        settingsRepository.updateSubagentConfig(role, input)

    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> =
        settingsRepository.updateSubagentGlobalSettings(input)

    // ───── 子代理设置·会话级：真实现（透传 [settingsRepository] → AiCore，绝不回落 Fake） ─────

    override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> =
        settingsRepository.listSessionSubagentConfigs(conversationId)

    override suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> =
        settingsRepository.updateSessionSubagentConfig(conversationId, role, input)

    override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> =
        settingsRepository.getSessionSubagentGlobalSettings(conversationId)

    override suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> =
        settingsRepository.updateSessionSubagentGlobalSettings(conversationId, input)

    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> =
        settingsRepository.updateSandboxSettings(projectId, settings)

    /** [Core已有] 读取沙盒设置：走真实 AiCore 并经 [ArCoreSettingsRepository] 回填 sandboxes 投影（不回落 Fake）。 */
    override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
        settingsRepository.getSandboxSettings(projectId)

    override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> =
        settingsRepository.getSandboxStatus(projectId)

    override suspend fun saveRemoteSettings(remote: ArRemoteSettingsData): Result<Unit> =
        settingsRepository.saveRemoteSettings(remote)

    override suspend fun retryRemoteServer(): Result<Unit> =
        settingsRepository.retryRemoteServer()

    override suspend fun dismissNotification(id: String): Result<Unit> =
        settingsRepository.dismissNotification(id)

    // ───── 会话/项目/审批域：真实现（透传 [sessionRepository]） ─────

    override fun observeWorkspaces(): Flow<List<ArWorkspaceItem>> =
        sessionRepository.observeWorkspaces()

    override suspend fun createProject(input: CreateProjectInput): Result<ArWorkspaceItem> =
        sessionRepository.createProject(input)

    override suspend fun renameProject(projectId: String, name: String): Result<Unit> =
        sessionRepository.renameProject(projectId, name)

    override suspend fun deleteProject(projectId: String): Result<Unit> =
        sessionRepository.deleteProject(projectId)

    override suspend fun renameSession(sessionId: String, title: String): Result<Unit> =
        sessionRepository.renameSession(sessionId, title)

    override suspend fun deleteSession(sessionId: String): Result<Unit> =
        sessionRepository.deleteSession(sessionId)

    override suspend fun cancelAgentJob(jobId: String): Result<Unit> =
        sessionRepository.cancelAgentJob(jobId)

    override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> =
        sessionRepository.sendMessage(conversationId, input)

    override suspend fun abort(conversationId: String): Result<Unit> =
        sessionRepository.abort(conversationId)

    override suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean,
        declineReason: String?,
    ): Result<Unit> =
        sessionRepository.resolveQuestion(conversationId, questionId, answers, declined, declineReason)

    override suspend fun getPendingQuestion(conversationId: String): QuestionRequest? =
        sessionRepository.getPendingQuestion(conversationId)

    override suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit> =
        sessionRepository.resolvePlanApproval(conversationId, planId, approved)

    override suspend fun resolvePlanVoidRequest(conversationId: String, planId: String, approved: Boolean): Result<Unit> =
        sessionRepository.resolvePlanVoidRequest(conversationId, planId, approved)

    override suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> =
        sessionRepository.resolveExecutionApproval(conversationId, requestId, approved)

    override suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int?): Result<String> =
        sessionRepository.getPlanDocument(conversationId, planId, subtaskIndex)

    /** 项目文档卡正文：直通 [AiCore.getProjectDocument]，不读消息里的本地绝对路径。 */
    override suspend fun readProjectDocument(projectId: String, docId: String): Result<String> =
        aiCore.getProjectDocument(projectId, docId)

    /** 项目中心文档中心列表：冷流每次订阅直调 [AiCore.listProjectDocCenter]（含未读标记），失败交 VM guardedRead。 */
    override fun observeProjectDocCenter(projectId: String): Flow<List<ProjectDocCenterItem>> = flow {
        emit(aiCore.listProjectDocCenter(projectId).getOrThrow())
    }

    /** 文档中心正文：直通 [AiCore.readProjectDocCenterDoc]，正文 + 修订记录同源。 */
    override suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> =
        aiCore.readProjectDocCenterDoc(projectId, docId)

    /** 文档已读：直通 [AiCore.markProjectDocRead]（幂等）。 */
    override suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> =
        aiCore.markProjectDocRead(projectId, docId)

    /** 会话已读：打开/选中会话时直通 [AiCore.markSessionRead]（幂等，推进 last_read_at）。 */
    override suspend fun markSessionRead(conversationId: String): Result<Unit> =
        aiCore.markSessionRead(conversationId)

    override suspend fun updateConversationSettings(conversationId: String, input: UpdateConversationSettingsInput): Result<Unit> =
        sessionRepository.updateConversationSettings(conversationId, input)

    /**
     * [Core需改动] 会话计划审批档位：直接走真实 [AiCore.updateConversationSettings]。
     *
     * 读-改-写：`updateConversationSettings` 是整列覆盖写（null 字段直接写入、清空旧值），只下发 agent 会把
     * 模型 / API Key / 推理档 / 草稿一并清掉。故先取当前会话快照，把其余设置原样带出（model 按 modelId 从
     * availableModels 回查），仅替换 agent 档位（"manual"→APPROVAL，其余→AUTONOMOUS），再整体落库。
     */
    override suspend fun updateSessionPlanApproval(conversationId: String, approvalMode: String): Result<Unit> {
        val snapshot = aiCore.getSnapshot(conversationId).getOrElse { return Result.failure(it) }
        val conversation = snapshot.conversation
        val model = conversation.modelId?.let { id -> aiCore.availableModels.value.firstOrNull { it.id == id } }
        return sessionRepository.updateConversationSettings(
            conversationId,
            UpdateConversationSettingsInput(
                model = model,
                agent = approvalMode.toCoreAgentOption(),
                apiKeyId = conversation.apiKeyId,
                thinkingLevel = conversation.thinkingLevel,
                draftText = conversation.draftText ?: "",
            ),
        )
    }

    // ── 会话/概览观察流：切真（透传 [sessionRepository]） ──

    /** 工作会话列表流：真数据（core 项目/会话流投影）。 */
    override fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>> =
        sessionRepository.observeWorkSessions(workspaceId)

    /** 跨项目全量会话流：真数据（core 全部项目会话合并投影，按 updatedAt 倒序，携带 projectName）。 */
    override fun observeAllWorkSessions(): Flow<List<ArSessionItem>> =
        sessionRepository.observeAllWorkSessions()

    /** 助理会话列表流：真数据（observeAssistantConversations 投影，主聊置顶 + 旁聊 updatedAt 倒序）。 */
    override fun observeAssistantSessions(): Flow<List<ArSessionItem>> =
        sessionRepository.observeAssistantSessions()

    /**
     * 创建会话：真数据。WORK 型挂项目走 [AiCore.createConversation]；
     * ASSISTANT_MAIN 幂等确保主聊；ASSISTANT_SIDE 新建旁聊（均挂隐藏系统项目 assistant）。
     */
    override suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType): Result<ArSessionItem> =
        when (type) {
            ArSessionType.ASSISTANT_MAIN -> sessionRepository.ensureMainAssistantSession().map { it.toArSessionItem() }
            ArSessionType.ASSISTANT_SIDE -> sessionRepository.createAssistantSession(title).map { it.toArSessionItem() }
            ArSessionType.WORK -> sessionRepository.createSession(workspaceId, title, type)
        }

    /** 会话消息时间线流：真数据（observeConversation 快照按 blocks 拆分投影）。 */
    override fun observeMessages(sessionId: String): Flow<List<ArMessageItem>> =
        sessionRepository.observeMessages(sessionId)

    /** 当前会话 BROWSER_OPENED 事件流：真数据（透传 [sessionRepository]）。 */
    override fun observeBrowserOpenRequests(sessionId: String): Flow<xyz.mederi.core.contract.models.CoreEvent> =
        sessionRepository.observeBrowserOpenRequests(sessionId)

    /** 拉取会话真实文件 diff：透传 [sessionRepository]（[AiCore.getFileDiffs] 契约直用）。 */
    override suspend fun loadTurnDiffs(sessionId: String, messageId: String?): Result<List<FileDiff>> =
        sessionRepository.loadTurnDiffs(sessionId, messageId)

    /** 会话运行态/错误反馈流：真数据（status + errorMessage 投影，已忽略错误本地过滤）。 */
    override fun observeConversationRun(conversationId: String): Flow<ArConversationRun> =
        sessionRepository.observeConversationRun(conversationId)

    /** 会话子代理列表流：真数据（ConversationState.subagents 投影）。 */
    override fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>> =
        sessionRepository.observeAgentJobs(sessionId)

    /** 会话单个子代理完整状态流：真数据（ConversationState.subagents 按 agentId 索引，无此 agent 发 null）。 */
    override fun observeSubagent(sessionId: String, agentId: String): Flow<SubagentState?> =
        sessionRepository.observeSubagent(sessionId, agentId)

    /** 回滚并重发：真数据（rollbackToMessage + sendMessage 两步组合，非原子，失败原样透传）。 */
    override suspend fun rollbackAndSend(conversationId: String, targetMessageId: String, input: ChatPromptInput): Result<Unit> =
        sessionRepository.rollbackAndSend(conversationId, targetMessageId, input)

    /** 关闭错误/断流提示：core 无下沉契约，本地记录已忽略 ID 过滤（[Core需改动]）。 */
    override suspend fun dismissConversationFeedback(conversationId: String, feedbackId: String): Result<Unit> =
        sessionRepository.dismissConversationFeedback(conversationId, feedbackId)

    /** 会话概览观察流：真数据（快照 token/计划/待办 + 冷数据 raw/bgTasks 组合）。 */
    override fun observeSessionOverview(sessionId: String): Flow<ArSessionOverviewSnapshot> =
        sessionRepository.observeSessionOverview(sessionId)

    /** 手动上下文压缩：真数据（core 事件监听收敛跳过原因为显式结果）。 */
    override suspend fun compressHistory(conversationId: String): Result<ArCompactionOutcome> =
        sessionRepository.compressHistory(conversationId)

    // ───── 需求看板域：切真（D06 看板域，透传 [aiCore] 看板契约） ─────

    /** 看板观察流：真数据（[AiCore.observeProjectRequirements] 冷流投影概要，不携带修订记录）。 */
    override fun observeRequirements(workspaceId: String): Flow<List<ArRequirementItem>> =
        aiCore.observeProjectRequirements(workspaceId)
            .map { summaries -> summaries.map { it.toArRequirementItem() } }

    /**
     * 项目计划：直通 [AiCore.observeProjectPlans]（首帧 + 计划相关事件整表重拉）；
     * 上游异常由 VM guardedRead 上浮 Toast + 退避重订阅，不在仓储层吞掉。默认契约实现
     * （不支持观察流的宿主）正常结束后补做一次一次性读取，只为暴露该宿主的读错误（ST9 守卫）；
     * 真宿主的事件流不结束，不会额外拉取。
     */
    override fun observeProjectPlans(projectId: String): Flow<List<ProjectPlanItem>> =
        aiCore.observeProjectPlans(projectId).onCompletion { cause ->
            if (cause == null) aiCore.getProjectPlans(projectId).getOrThrow()
        }

    /** 计划详情 / 人工签认：直通真 AiCore，UI 不造数据、不猜会话 ID。 */
    override suspend fun getPlanDetail(projectId: String, planId: String): Result<xyz.mederi.core.contract.models.PlanDetail> =
        aiCore.getPlanDetail(projectId, planId)

    /** 汇报已读：直通真 AiCore（只写项目级读表，不改 plan.json；不吞错，失败由 VM Toast）。 */
    override suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> =
        aiCore.markPlanReportRead(projectId, planId)

    override suspend fun addRequirement(
        workspaceId: String,
        title: String,
        summary: String,
        detail: String,
        status: ArRequirementStatus,
        type: ArRequirementType,
    ): Result<ArRequirementItem> =
        aiCore.addRequirement(
            workspaceId,
            AddRequirementInput(
                type = type.name,
                title = title,
                summary = summary,
                detail = detail,
                status = status.name,
            ),
        ).map { it.toArRequirementItem() }

    override suspend fun updateRequirement(requirement: ArRequirementItem, revisionNote: String): Result<Unit> =
        aiCore.updateRequirement(
            requirement.id,
            UpdateRequirementInput(
                title = requirement.title,
                summary = requirement.summary,
                detail = requirement.detail,
                type = requirement.type.name,
                status = requirement.status.name,
                revisionNote = revisionNote,
            ),
        )

    override suspend fun updateRequirementStatus(
        requirementId: String,
        newStatus: ArRequirementStatus,
        revisionNote: String,
    ): Result<Unit> =
        aiCore.updateRequirementStatus(requirementId, newStatus.name, revisionNote)

    override suspend fun deleteRequirement(requirementId: String): Result<Unit> =
        aiCore.deleteRequirement(requirementId)

    override suspend fun getRequirementDetail(requirementId: String): Result<ArRequirementItem> =
        aiCore.getRequirementDetail(requirementId).map { it.toArRequirementItem() }

    override suspend fun approveRequirement(requirementId: String, reviewer: String): Result<ArRequirementItem> =
        aiCore.approveRequirement(requirementId, reviewer).map { it.toArRequirementItem() }

    override suspend fun rejectRequirement(
        requirementId: String,
        reviewer: String,
        reason: String,
    ): Result<ArRequirementItem> =
        aiCore.rejectRequirement(requirementId, reviewer, reason).map { it.toArRequirementItem() }

    override suspend fun getRequirementPlans(projectId: String, cardId: String): Result<List<ProjectPlanItem>> =
        aiCore.getRequirementPlans(projectId, cardId)

    override suspend fun listDoneRequirements(
        workspaceId: String,
        page: Int,
        pageSize: Int,
    ): Result<List<ArRequirementItem>> = runCatching {
        require(page >= 1 && pageSize >= 1) { "page / pageSize 必须 >= 1" }
        aiCore.listRequirementSummaries(workspaceId, onlyDone = true, page = page, pageSize = pageSize)
            .getOrThrow()
            .map { it.toArRequirementItem() }
    }

    /**
     * 看板提示词后缀（拟真 helper，真实流不热用；真实系统提示词后缀由核心侧 RequirementManager 生成）。
     * 概要 DTO 不含 summary，本实现基于 [RequirementSummaryDto]（type/title/status）构建；done 计数取首页。
     */
    override suspend fun formatOpenKanbanPrompt(workspaceId: String): Result<String> = runCatching {
        val open = aiCore.listRequirementSummaries(workspaceId, onlyDone = false).getOrThrow()
        val done = aiCore.listRequirementSummaries(workspaceId, onlyDone = true, page = 1, pageSize = 1000).getOrThrow()
        if (open.isEmpty() && done.isEmpty()) {
            ""
        } else {
            buildString {
                open.sortedByDescending { it.updatedAt }.forEach { s ->
                    appendLine("- [${s.type.toArRequirementType().label}] ${s.title}(${s.id}) | ${s.status.toArRequirementStatus().label}")
                }
                if (done.isNotEmpty()) appendLine("另有 ${done.size} 个已完成条目（历史详情经 kanban_tool 查询）。")
            }
        }
    }

    // ───── 看板域 DTO ↔ ArRequirementItem 映射（type/status 枚举名 ↔ 枚举，未知值降级） ─────

    private fun RequirementSummaryDto.toArRequirementItem(): ArRequirementItem {
        val now = xyz.mederi.currentTimeMillis()
        return ArRequirementItem(
            id = id,
            projectId = projectId,
            type = type.toArRequirementType(),
            title = title,
            status = status.toArRequirementStatus(),
            createdAt = createdAt,
            updatedAt = updatedAt,
            createdAtLabel = formatRelativeTime(createdAt, now),
            updatedAtLabel = formatRelativeTime(updatedAt, now),
            review = reviewStatus?.takeIf { it.isNotBlank() }?.let { status ->
                ArRequirementReview(
                    status = status,
                    reviewer = reviewReviewer.orEmpty(),
                    reviewedAt = reviewReviewedAt.orEmpty(),
                    rejectionReason = reviewRejectionReason,
                )
            },
        )
    }

    private fun RequirementItemDto.toArRequirementItem(): ArRequirementItem {
        val now = xyz.mederi.currentTimeMillis()
        return ArRequirementItem(
            id = id,
            projectId = projectId,
            type = type.toArRequirementType(),
            title = title,
            summary = summary,
            detail = detail,
            status = status.toArRequirementStatus(),
            createdAt = createdAt,
            updatedAt = updatedAt,
            createdAtLabel = formatRelativeTime(createdAt, now),
            updatedAtLabel = formatRelativeTime(updatedAt, now),
            reports = reports.map { report ->
                ArRequirementReport(
                    title = report.title,
                    content = report.content,
                    createdAt = report.createdAt,
                    sessionId = report.sessionId,
                )
            },
            sessionRecords = sessionRecords.map { record ->
                ArRequirementSessionRecord(
                    sessionId = record.sessionId,
                    title = record.title,
                    roles = record.roles,
                    updatedAt = record.updatedAt,
                )
            },
            revisions = revisions.map { r ->
                ArRequirementRevision(
                    revisionNote = r.revisionNote,
                    createdAt = r.createdAt,
                    createdAtLabel = formatRelativeTime(r.createdAt, now),
                    changedFields = r.changedFields,
                )
            },
            review = reviewStatus?.takeIf { it.isNotBlank() }?.let { status ->
                ArRequirementReview(
                    status = status,
                    reviewer = reviewReviewer.orEmpty(),
                    reviewedAt = reviewReviewedAt.orEmpty(),
                    rejectionReason = reviewRejectionReason,
                )
            },
        )
    }

    private fun String.toArRequirementType(): ArRequirementType =
        ArRequirementType.values().firstOrNull { it.name == this } ?: ArRequirementType.REQUIREMENT

    private fun String.toArRequirementStatus(): ArRequirementStatus =
        ArRequirementStatus.values().firstOrNull { it.name == this } ?: ArRequirementStatus.BACKLOG

    // ───── 概览域（部分）：真实现（直通 [aiCore]；MCP 由 revision + MCP_CHANGED 事件触发重拉，Skill 由 revision 触发） ─────

    override fun observeCompactionThresholdPercent(): Flow<Int> =
        sessionRepository.observeCompactionThresholdPercent()

    override suspend fun setCompactionThresholdPercent(percent: Int): Result<Unit> =
        sessionRepository.setCompactionThresholdPercent(percent)

    /**
     * MCP 服务列表：按当前项目投影 enabled；重拉由本地写操作 [mcpRevision] 与 core MCP_CHANGED 事件共同驱动，
     * 拉取失败按空列表降级，事件订阅失败只记日志不抛出。
     */
    override fun observeMcpServers(projectId: String?): Flow<List<ArMcpItem>> =
        merge(mcpRevision.map { Unit }, mcpChangedEvents()).map {
            aiCore.listMcpServers(projectId).getOrDefault(emptyList()).map { item ->
                ArMcpItem(
                    name = item.name,
                    enabled = item.enabled,
                    toolsCount = item.toolCount,
                    summary = item.summary,
                    status = item.status.toArMcpStatus(),
                    lastError = item.lastError,
                    unavailable = item.unavailable,
                )
            }
        }

    /** core MCP_CHANGED 事件驱动的重拉信号；订阅失败只记日志，不向 UI 上浮异常。 */
    private fun mcpChangedEvents(): Flow<Unit> = flow {
        aiCore.events()
            .filter { it.type == CoreEventType.MCP_CHANGED }
            .catch { error ->
                xyz.mederi.ui.DebugLog.error("ArCoreRepository", "订阅 MCP_CHANGED 失败：${error.message}")
            }
            .collect { emit(Unit) }
    }

    override fun refreshMcpServers() {
        mcpRevision.value++
    }

    private fun McpServerStatus.toArMcpStatus(): ArMcpStatus = when (this) {
        McpServerStatus.OK -> ArMcpStatus.OK
        McpServerStatus.FAILED -> ArMcpStatus.FAILED
        McpServerStatus.UNCHECKED -> ArMcpStatus.UNCHECKED
    }

    override suspend fun setMcpServerEnabled(projectId: String, name: String, enabled: Boolean): Result<Unit> =
        aiCore.setMcpServerEnabledForProject(projectId, name, enabled).also { if (it.isSuccess) refreshMcpServers() }

    override suspend fun installMcpServer(json: String): Result<Unit> =
        aiCore.installMcpServer(json).also { if (it.isSuccess) refreshMcpServers() }

    override suspend fun getMcpServerJson(name: String): Result<String> =
        aiCore.getMcpServerJson(name)

    override suspend fun updateMcpServer(name: String, json: String): Result<Unit> =
        aiCore.updateMcpServer(name, json).also { if (it.isSuccess) refreshMcpServers() }

    override suspend fun deleteMcpServer(name: String): Result<Unit> =
        aiCore.deleteMcpServer(name).also { if (it.isSuccess) refreshMcpServers() }

    override suspend fun verifyMcpServer(name: String): Result<Unit> =
        aiCore.verifyMcpServer(name).also { if (it.isSuccess) refreshMcpServers() }

    /** Skill 列表：读侧每次由 [skillsRevision] 触发拉取，失败按空列表降级（写操作后显式 refresh）。 */
    override fun observeSkills(): Flow<List<ArSkillItem>> = skillsRevision.map {
        aiCore.listSkills().getOrDefault(emptyList()).map { item ->
            ArSkillItem(
                name = item.name,
                desc = item.description,
                enabled = item.enabled,
                builtin = item.builtin,
            )
        }
    }

    override fun refreshSkills() {
        skillsRepositoryScope.launch {
            // 刷新 = 先官方同步（拉新）再读本地；同步失败降级为仅列本地，读侧已有空列表降级。
            aiCore.syncSkills().onFailure {
                xyz.mederi.ui.DebugLog.error("ArCoreRepository", "Sync skills failed: ${it.message}", it)
            }
            skillsRevision.value++
        }
    }

    override suspend fun uninstallSkill(name: String): Result<Unit> =
        aiCore.uninstallSkill(name).also { if (it.isSuccess) refreshSkills() }

    override suspend fun setSkillEnabled(name: String, enabled: Boolean): Result<Unit> =
        aiCore.setSkillEnabled(name, enabled).also { if (it.isSuccess) refreshSkills() }

    override suspend fun installSkill(url: String): Result<Unit> =
        aiCore.installSkill(url).map { Unit }.also { if (it.isSuccess) refreshSkills() }

    override suspend fun stopBackgroundTask(taskId: String): Result<Unit> =
        aiCore.stopBackgroundTask(taskId)

    override suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String> =
        aiCore.getPlanAcceptanceReport(conversationId, planId)

    override suspend fun getUsageStatistics(): Result<UsageStatistics> =
        aiCore.getUsageStatistics()

    /** 项目级用量：与全局 [getUsageStatistics] 共用聚合管线，只把账本限定在本项目会话。 */
    override suspend fun getProjectUsageStatistics(projectId: String): Result<UsageStatistics> =
        aiCore.getProjectUsageStatistics(projectId)

    // ───── Worktree 工作区管理域（D05，直通 [aiCore]，不吞错误、不兜底） ─────

    override suspend fun getRepositoryInfo(projectId: String): Result<RepositoryInfo> =
        aiCore.getRepositoryInfo(projectId)

    override suspend fun listWorkspaces(projectId: String): Result<List<WorkspaceInfo>> =
        aiCore.listWorkspaces(projectId)

    override suspend fun getConversationWorkspace(sessionId: String): Result<ConversationWorkspaceInfo> =
        aiCore.getConversationWorkspace(sessionId)

    override suspend fun getWorkspaceOperation(operationId: String): Result<WorkspaceOperation> =
        aiCore.getWorkspaceOperation(operationId)

    override suspend fun listWorkspaceOperations(projectId: String): Result<List<WorkspaceOperation>> =
        aiCore.listWorkspaceOperations(projectId)

    override suspend fun getWorkspaceOperationLog(operationId: String, afterOffset: Long, maxBytes: Int): Result<LogChunk> =
        aiCore.getWorkspaceOperationLog(operationId, afterOffset, maxBytes)

    override suspend fun previewWorkspaceHandoff(sessionId: String, input: HandoffPreviewInput): Result<HandoffPreview> =
        aiCore.previewWorkspaceHandoff(sessionId, input)

    override suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<WorkspaceOperation> =
        aiCore.handoffWorkspace(sessionId, input)

    override suspend fun restoreWorkspace(workspaceId: String, input: RestoreWorkspaceInput): Result<WorkspaceOperation> =
        aiCore.restoreWorkspace(workspaceId, input)

    override suspend fun archiveWorkspace(workspaceId: String, input: ArchiveWorkspaceInput): Result<WorkspaceOperation> =
        aiCore.archiveWorkspace(workspaceId, input)

    override suspend fun createWorkspaceBranch(workspaceId: String, input: CreateWorkspaceBranchInput): Result<WorkspaceInfo> =
        aiCore.createWorkspaceBranch(workspaceId, input)

    override suspend fun cancelWorkspaceOperation(operationId: String): Result<WorkspaceOperation> =
        aiCore.cancelWorkspaceOperation(operationId)

    override suspend fun retryWorkspacePreparation(sessionId: String, failedOperationId: String, requestId: String): Result<WorkspaceOperation> =
        aiCore.retryWorkspacePreparation(sessionId, failedOperationId, requestId)

    override suspend fun retryWorkspaceSetup(workspaceId: String, failedOperationId: String, expectedEnvironmentHash: String, requestId: String): Result<WorkspaceOperation> =
        aiCore.retryWorkspaceSetup(workspaceId, failedOperationId, expectedEnvironmentHash, requestId)

    override suspend fun previewWorkspaceRecovery(operationId: String, strategy: RecoveryStrategy, snapshotId: String?, keepWorkspaceId: String?): Result<RecoveryPreview> =
        aiCore.previewWorkspaceRecovery(operationId, strategy, snapshotId, keepWorkspaceId)

    override suspend fun recoverWorkspaceOperation(operationId: String, input: WorkspaceRecoveryInput): Result<WorkspaceOperation> =
        aiCore.recoverWorkspaceOperation(operationId, input)

    override suspend fun getWorktreeSettings(): Result<WorktreeSettings> =
        aiCore.getWorktreeSettings()

    override suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> =
        aiCore.updateWorktreeSettings(settings)

    override suspend fun listProjectEnvironments(projectId: String, workspaceId: String?): Result<List<ProjectEnvironment>> =
        aiCore.listProjectEnvironments(projectId, workspaceId)

    override suspend fun saveProjectEnvironment(projectId: String, environment: ProjectEnvironment, expectedVersion: Long, workspaceId: String?): Result<ProjectEnvironment> =
        aiCore.saveProjectEnvironment(projectId, environment, expectedVersion, workspaceId)

    override suspend fun runWorkspaceAction(workspaceId: String, input: WorkspaceActionInput): Result<WorkspaceOperation> =
        aiCore.runWorkspaceAction(workspaceId, input)

    override suspend fun setConversationPinned(sessionId: String, pinned: Boolean): Result<Unit> =
        aiCore.setConversationPinned(sessionId, pinned).map { }

    override suspend fun setConversationArchived(sessionId: String, archived: Boolean, requestId: String): Result<Unit> =
        aiCore.setConversationArchived(sessionId, archived, requestId).map { }
}

/**
 * 基于 [AppState] 的 [ArAppPreferencesSource]：设备级偏好（主题 / 语言）
 * 唯一真理源在 AppState（AGENTS.md §5.7），本类只做类型映射与转发。
 *
 * - theme：AppThemeMode ↔ ArThemeMode 一一对应（DARK / LIGHT / BLACK 三档都落库、都能读回）；
 * - language：读 [AppLanguage.tag]（空串 = 跟随系统，与 ArGeneralSettings 的 `tag.orEmpty()` 约定一致），
 *   写经 [AppLanguage.fromString]（name/tag 均匹配，未匹配回落 SYSTEM）；
 * - lastProjectId：直读 [AppState.selectedProjectId]（恢复上次工作区），
 *   写经 [AppState.selectProject]（写状态 + 持久化 workspace.lastProjectId）。
 * - lastSessionId：直读 [AppState.selectedConversationId]（恢复上次会话），
 *   写经 [AppState.selectConversation]（写状态 + 持久化 workspace.lastConversationId）。
 */
internal class AppStateArPreferencesSource(
    private val appState: AppState,
) : ArAppPreferencesSource {

    // 读侧要求 StateFlow：上游 StateFlow 经 map 立即共享（Eagerly，生命周期随本仓储/ViewModel）
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val theme: StateFlow<ArThemeMode> =
        appState.theme.map { it.toArThemeMode() }
            .stateIn(scope, SharingStarted.Eagerly, appState.theme.value.toArThemeMode())

    override val language: StateFlow<String> =
        appState.language.map { it.tag.orEmpty() }
            .stateIn(scope, SharingStarted.Eagerly, appState.language.value.tag.orEmpty())

    /** 上次打开项目：与 [AppState.selectedProjectId] 同源（设备级偏好，恢复上次工作区用）。 */
    override val lastProjectId: StateFlow<String?> = appState.selectedProjectId

    /** 上次打开会话：与 [AppState.selectedConversationId] 同源（设备级偏好，恢复上次会话用）。 */
    override val lastSessionId: StateFlow<String?> = appState.selectedConversationId

    override val leftSidebarCollapsed: StateFlow<Boolean> = appState.arLeftSidebarCollapsed

    override val rightSidebarCollapsed: StateFlow<Boolean> = appState.arRightSidebarCollapsed

    override suspend fun setTheme(theme: ArThemeMode) {
        appState.setTheme(theme.toAppThemeMode())
    }

    override suspend fun setLanguage(language: String) {
        appState.setLanguage(AppLanguage.fromString(language))
    }

    override suspend fun setLeftSidebarCollapsed(collapsed: Boolean) {
        appState.setArLeftSidebarCollapsed(collapsed)
    }

    override suspend fun setRightSidebarCollapsed(collapsed: Boolean) {
        appState.setArRightSidebarCollapsed(collapsed)
    }

    override suspend fun setLastProjectId(projectId: String?) {
        appState.selectProject(projectId)
    }

    override suspend fun setLastSessionId(sessionId: String?) {
        appState.selectConversation(sessionId)
    }

    private fun AppThemeMode.toArThemeMode(): ArThemeMode = when (this) {
        AppThemeMode.LIGHT -> ArThemeMode.LIGHT
        AppThemeMode.DARK -> ArThemeMode.DARK
        AppThemeMode.BLACK -> ArThemeMode.BLACK
    }

    private fun ArThemeMode.toAppThemeMode(): AppThemeMode = when (this) {
        ArThemeMode.LIGHT -> AppThemeMode.LIGHT
        ArThemeMode.DARK -> AppThemeMode.DARK
        ArThemeMode.BLACK -> AppThemeMode.BLACK
    }
}

/**
 * 基于 [AppState] 的 [ArRemoteControlSource]：远程遥控真值唯一在 AppState（宿主 hooks 启停 server/隧道），
 * 本类只做 StateFlow 类型映射与转发，不在 ArUI 数据层复制状态机。
 *
 * - serverState / tunnelState：宿主状态 → ArUI 自有映射类型（UiMessage 失败原因原样透传）；
 * - localAddress / isCloudflaredInstalled 是 hooks 上的普通属性（非 StateFlow），随服务状态/宿主注入变化粗粒度刷新；
 * - supported 直接读 [AppState.remoteControlSupported]（宿主未注入 hooks 时为 false）。
 */
internal class AppStateArRemoteHost(
    private val appState: AppState,
) : ArRemoteControlSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _localAddress = MutableStateFlow(appState.remoteControl?.localAddress)
    private val _cloudflaredInstalled = MutableStateFlow(appState.remoteControl?.isCloudflaredInstalled() ?: false)

    init {
        // hooks 普通属性随服务启停/宿主注入变化刷新（粗粒度足够：LAN 地址随 server 启动才可得）
        scope.launch {
            combine(appState.remoteControlSupported, appState.remoteServerState) { _, _ ->
                _localAddress.value = appState.remoteControl?.localAddress
                _cloudflaredInstalled.value = appState.remoteControl?.isCloudflaredInstalled() ?: false
            }.collect { }
        }
    }

    override val enabled: StateFlow<Boolean> = appState.remoteControlEnabled

    override val password: StateFlow<String> =
        appState.remoteControlPassword.map { it.orEmpty() }
            .stateIn(scope, SharingStarted.Eagerly, appState.remoteControlPassword.value.orEmpty())

    override val apiToken: StateFlow<String> = appState.tunnelApiToken

    override val tunnelToken: StateFlow<String> = appState.tunnelToken

    override val domain: StateFlow<String> = appState.tunnelDomain

    override val port: StateFlow<Int> = appState.remotePort

    override val localAddress: StateFlow<String?> = _localAddress

    override val cloudflaredInstalled: StateFlow<Boolean> = _cloudflaredInstalled

    override val supported: StateFlow<Boolean> = appState.remoteControlSupported

    override val serverState: StateFlow<ArRemoteServerState> =
        appState.remoteServerState.map { it.toArServerState() }
            .stateIn(scope, SharingStarted.Eagerly, appState.remoteServerState.value.toArServerState())

    override val tunnelState: StateFlow<ArTunnelState> =
        appState.tunnelState.map { it.toArTunnelState() }
            .stateIn(scope, SharingStarted.Eagerly, appState.tunnelState.value.toArTunnelState())

    override suspend fun setEnabled(enabled: Boolean, password: String?) =
        appState.setRemoteControl(enabled, password)

    override suspend fun setPort(port: Int) = appState.setRemotePort(port)

    override suspend fun setApiToken(token: String) = appState.setTunnelApiToken(token)

    override suspend fun setTunnelToken(token: String) = appState.setTunnelToken(token)

    override suspend fun setDomain(domain: String) = appState.setTunnelDomain(domain)

    override suspend fun startTunnel() = appState.startTunnel()

    override suspend fun stopTunnel() = appState.stopTunnel()

    override suspend fun retryServer() = appState.startRemoteControl()

    private fun RemoteServerUiState.toArServerState() = when (this) {
        RemoteServerUiState.Idle -> ArRemoteServerState.Idle
        RemoteServerUiState.Starting -> ArRemoteServerState.Starting
        is RemoteServerUiState.Running -> ArRemoteServerState.Running(port, portFallback)
        is RemoteServerUiState.Failed -> ArRemoteServerState.Failed(reason)
    }

    private fun TunnelUiState.toArTunnelState() = when (this) {
        TunnelUiState.Idle -> ArTunnelState.Idle
        TunnelUiState.Starting -> ArTunnelState.Starting
        is TunnelUiState.Running -> ArTunnelState.Running(url)
        is TunnelUiState.Failed -> ArTunnelState.Failed(reason, notInstalled)
    }
}
