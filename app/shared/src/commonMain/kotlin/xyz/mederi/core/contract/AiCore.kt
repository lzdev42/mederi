package xyz.mederi.core.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import xyz.mederi.core.contract.dto.*
import xyz.mederi.core.contract.models.*

interface AiCore {
    val isReady: StateFlow<Boolean>
    suspend fun initialize(): Result<Unit>

    val projects: StateFlow<List<Project>>
    val providers: StateFlow<List<ProviderConfig>>
    val availableModels: StateFlow<List<ModelOption>>
    val availableAgents: StateFlow<List<AgentOption>>

    /** 内置供应商预设名列表（来自 BuiltinProviders.allEntries 展开，含端点如 "Agnes SG"）。 */
    val builtinPresets: List<String>

    /** 宿主配置/缓存基路径（如 "~/.mederi"）；纯 Web/无持久存储的客户端返回 null。 */
    val configDir: String? get() = null

    /**
     * 软件工作目录观察流：首帧给出当前值（core settings 键为唯一真理源），null = 未设置。
     * 默认空值流 = 宿主不支持工作目录设置。
     */
    fun observeWorkingDirectory(): Flow<String?> = flowOf(null)

    /**
     * 设置软件工作目录：校验可写 + 落 settings 键 + 建骨架 + 重绑助理项目；
     * 不搬移存量数据，新路径在下次重启后完全生效。默认失败 = 宿主不支持。
     */
    suspend fun setWorkingDirectory(path: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Working directory unavailable"))

    /**
     * 旧版单根布局残留提示（桌面宿主配置根下仍有 data/ 等旧目录）：需提示用户手动搬移。
     * 遥控端不暴露宿主文件路径，默认 false（与工作目录契约默认一致）。
     */
    suspend fun legacyDataDirectoryHint(): Boolean = false

    /** 权限配置按项目保存于执行宿主；遥控端必须显式提供项目 ID。 */
    suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> = Result.failure(UnsupportedOperationException("Sandbox settings unavailable"))
    suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> = Result.failure(UnsupportedOperationException("Sandbox settings unavailable"))
    suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> = Result.failure(UnsupportedOperationException("Sandbox status unavailable"))
    suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean): Result<Unit> =
        Result.failure(UnsupportedOperationException("Execution approvals unavailable"))

    suspend fun createProject(input: CreateProjectInput): Result<Project>
    suspend fun renameProject(projectId: String, name: String): Result<Unit>
    /** 删除项目。内部遍历其下所有会话统一走 [deleteConversation]（唯一封装入口），最后删项目记录。 */
    suspend fun deleteProject(projectId: String): Result<Unit>

    suspend fun createConversation(projectId: String, agent: AgentOption? = null): Result<Conversation>
    suspend fun createConversation(input: CreateConversationInput): Result<Conversation> =
        createConversation(input.projectId, input.agent)
    /**
     * 删除会话的**唯一**封装入口（硬性约定，UI 层与 deleteProject 级联都只准走这里）：
     * abortAndJoin 运行中 turn → 删 session/history/diff 表 → 删 .mederi 下 Mermaid png → 清本地缓存。
     */
    suspend fun deleteConversation(conversationId: String): Result<Unit>
    suspend fun renameConversation(conversationId: String, title: String): Result<Unit>
    fun observeConversation(conversationId: String): Flow<ConversationSnapshot>
    /** 构建会话当前完整快照（不订阅事件流）。客户端建立快照流时的初始状态来源。 */
    suspend fun getSnapshot(conversationId: String): Result<ConversationSnapshot>

    /**
     * 助理会话列表流（隐藏系统项目 assistant 的全部会话：主聊置顶 + updatedAt 倒序）。
     * MederiAiCore 进程内直读 core；ServerAiCore 拉 GET /v1/assistant/sessions 并随事件重拉。
     * 默认空流 = 宿主不支持助理会话（UI 不显示该分区）。
     */
    fun observeAssistantConversations(): Flow<List<Conversation>> = flowOf(emptyList())

    /**
     * 确保「助理主聊」会话存在（幂等：已存在直接返回现有会话，不新建）。
     * 工作目录未设置时以错误返回（隐藏助理项目挂在 `<工作目录>/assistant/`）。
     */
    suspend fun ensureMainAssistantConversation(): Result<Conversation> =
        Result.failure(UnsupportedOperationException("Assistant conversation not available"))

    /** 创建「助理旁聊」会话（挂隐藏系统项目 assistant）。 */
    suspend fun createAssistantConversation(title: String): Result<Conversation> =
        Result.failure(UnsupportedOperationException("Assistant conversation not available"))

    /** ChatGPT 授权登录仅由运行 core 的桌面宿主提供（loopback 回调在该机器，浏览器亦在该机器打开）；遥控端不支持，不渲染授权入口。 */
    val supportsChatGptLogin: Boolean get() = false
    suspend fun startChatGptLogin(providerId: String? = null): Result<ChatGptAuthState> =
        Result.failure(UnsupportedOperationException("ChatGPT authorization unavailable"))
    suspend fun getChatGptAuthState(providerId: String): Result<ChatGptAuthState> =
        Result.failure(UnsupportedOperationException("ChatGPT authorization unavailable"))
    suspend fun cancelChatGptLogin(providerId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("ChatGPT authorization unavailable"))
    suspend fun disconnectChatGpt(providerId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("ChatGPT authorization unavailable"))
    suspend fun readChatGptUsage(providerId: String): Result<ChatGptUsage> =
        Result.failure(UnsupportedOperationException("ChatGPT usage unavailable"))

    suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit>
    /**
     * 单独设置供应商 LLM 重试配置（自动重试开关 + 最大退避延迟）。
     * @param autoRetryEnabled 自动重试开关；false = 不重试，临时故障立即上抛。
     * @param retryMaxDelaySeconds 最大随机退避秒数；null = 全局默认区间；0 = 无延迟立即重试；N≥1 = 随机 1~N 秒。
     *   重试时服务端 Retry-After 建议优先。
     */
    suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Result<Unit>
    suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig>
    suspend fun deleteProvider(providerId: String): Result<Unit>
    suspend fun addProviderModel(providerId: String, providerModelId: String, name: String, supportsThinking: Boolean = false, supportsImages: Boolean = false, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String> = emptyList(), isEnabled: Boolean = true): Result<Unit>
    suspend fun updateProviderModel(providerId: String, modelId: String, name: String? = null, supportsThinking: Boolean? = null, supportsImages: Boolean? = null, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String>? = null, isEnabled: Boolean? = null, optimizeForRequestCount: Boolean? = null): Result<Unit>
    suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit>
    suspend fun setModelEnabled(providerId: String, modelId: String, enabled: Boolean): Result<Unit>
    suspend fun refreshProviderModels(providerId: String, overrideExisting: Boolean = false): Result<List<String>>

    /**
     * 「自动设置」：显式把 models.dev 目录元数据应用到该供应商全部 FETCHED 模型
     * （目录数据进入存量模型的唯一通道——系统不做任何自动纠正；用户覆盖 supportsImagesOverride 优先）。
     *
     * @return 实际更新（字段发生变化）的模型数。
     */
    suspend fun autoSetupProviderModels(providerId: String): Result<Int>
    suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig>

    suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean = false): Result<ApiKeyOption>
    suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit>
    suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit>

    /** 统一输入入口：Core 决定开始工作、运行中插话或解除交互挂起。 */
    suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit>
    /** 兼容旧客户端；语义与 sendMessage 完全相同。 */
    suspend fun steerMessage(conversationId: String, input: ChatPromptInput): Result<Unit>
    suspend fun abort(conversationId: String): Result<Unit>
    suspend fun rollbackToMessage(conversationId: String, messageId: String): Result<Unit>
    /** declined=true 表示用户拒绝并填写了原因，此时 answers 视为空。 */
    suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean = false,
        declineReason: String? = null
    ): Result<Unit>

    /**
     * 更新会话输入框设置（不依赖发送即落库）。
     *
     * 把输入框设置（模型 / Agent / API Key / 推理档位 / 草稿）写到该会话，使改动随会话保留、
     * 切换会话后恢复。全量覆盖写：调用方每次传入所有字段的当前值，底层 updateComposeState 做
     * SET（非 COALESCE），null 直接写 null（清空语义）。
     * 调用时机：选择器改动且已绑定会话时（未发送也立即持久化）。
     */
    suspend fun updateConversationSettings(
        conversationId: String,
        input: UpdateConversationSettingsInput
    ): Result<Unit>

    /**
     * 回复计划审批。
     *
     * @param model 批准时刻输入框选中的模型：非 null 且批准时，core 把它写入 session
     * （"最后一次选择"语义）——create_plan 挂起等批准期间用户可能切了模型，
     * 同一 turn 后续 spawn_agent 动态读 session，子代理按批准时刻的模型执行。
     * null = 不改变（旧客户端兼容，行为同以往）。
     * @param thinkingLevel 批准时刻的推理档位，与 [model] 成对（唯一真理源 effectiveThinkingLevel）。
     */
    suspend fun resolvePlanApproval(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit>
    /** 批准/拒绝 APPROVAL 模式下挂起的作废请求；与草案审批 [resolvePlanApproval] 分离。 */
    suspend fun resolvePlanVoidRequest(
        conversationId: String,
        planId: String,
        approved: Boolean
    ): Result<Unit> = Result.failure(UnsupportedOperationException("Plan void request unavailable"))
    /** 当前或归档计划的验收报告，按所属会话和计划定位。 */
    suspend fun getPlanAcceptanceReport(conversationId: String, planId: String): Result<String>

    /**
     * 项目级计划列表：活跃 + 已归档/已作废计划的全量投影，按 [ProjectPlanItem.updatedAt] 降序。
     * 状态用 core PlanStatus.name 原值、版本号原样带出，不在数据层压成二态；
     * 纯遥控端契约默认失败，由 [xyz.mederi.core.bridge.ServerAiCore] 走 REST 实现。
     */
    suspend fun getProjectPlans(projectId: String): Result<List<ProjectPlanItem>> =
        Result.failure(UnsupportedOperationException("Project plans unavailable"))

    /**
      * 看板卡关联计划：按项目的会话枚举路径（活跃 + 归档 + 作废）取全部计划，
      * 仅保留 [kanbanCardId] == [cardId] 的计划（空卡 ID 不返回任何计划）。
      * 与 [getProjectPlans] 共用聚合口径——不做目录扫描，会话被删的计划同样不出现。
      * 默认失败实现：纯遥控端由 [xyz.mederi.core.bridge.ServerAiCore] 走 REST 实现。
      */
    suspend fun getRequirementPlans(projectId: String, cardId: String): Result<List<ProjectPlanItem>> =
        Result.failure(UnsupportedOperationException("Requirement plans unavailable"))

    /**
     * 标记该计划的完成汇报已读（幂等）；不改计划状态与正文，只写宿主的项目级已读表。
     * 桌面经 [xyz.mederi.core.bridge.MederiAiCore] 写计划存储；遥控端经
     * [xyz.mederi.core.bridge.ServerAiCore] POST 路由。默认失败 = 宿主不支持。
     */
    suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Plan report read unavailable"))

    /**
     * 项目级计划观察流：首帧全量列表，此后 PLAN_PROGRESS / PLAN_APPROVAL_REQUESTED /
     * PLAN_APPROVAL_RESOLVED 事件到达即整表重拉（不按项目精确过滤，聚合本身按 projectId 收集）。
     * MederiAiCore 进程内订阅会话事件总线；ServerAiCore 经 `GET /v1/projects/{id}/plans/stream`
     * 接收全量快照帧。默认空流 = 宿主不支持计划观察。
     */
    fun observeProjectPlans(projectId: String): Flow<List<ProjectPlanItem>> = flowOf(emptyList())

    /**
     * 项目级计划详情：按项目 + 计划 ID 只读读取计划及子任务的存量人工确认项（2026-12-12 签认退役，
     * 仅供存量数据展示，不再提交签认）。`PlanDetail.sessionId` 来自计划自身；纯遥控端契约默认失败，
     * 由 [xyz.mederi.core.bridge.ServerAiCore] 走 `GET /v1/projects/{id}/plans/{planId}/detail` 实现。
     */
    suspend fun getPlanDetail(projectId: String, planId: String): Result<PlanDetail> =
        Result.failure(UnsupportedOperationException("Plan detail unavailable"))

    /** 按需读取计划正文及预览用修订记录，或指定子任务的 Spec 原文。 */
    suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int? = null): Result<String> =
        Result.failure(UnsupportedOperationException("Plan document unavailable"))

    /**
     * 项目级文档正文读取：消息里只有 DocumentRef，正文按 (projectId, docId) 取回。
     * 返回 Markdown 文本；纯遥控端/不支持宿主默认失败，由 [xyz.mederi.core.bridge.ServerAiCore] 走 REST 实现。
     */
    suspend fun getProjectDocument(projectId: String, docId: String): Result<String> =
        Result.failure(UnsupportedOperationException("Project document unavailable"))

    /**
     * 项目文档列表（只读概要，不含正文与内部路径）：看板第四栏文档中心的数据源。
     * desktop/server 从 core 的 documents 索引投影；遥控端走 `GET /v1/projects/{id}/documents`。
     */
    suspend fun listProjectDocuments(projectId: String): Result<List<ProjectDocumentSummary>> =
        Result.failure(UnsupportedOperationException("Project documents unavailable"))

    // === 项目文档中心（目录即真理源；已读状态落 data.db，全端同步） ===

    /** 文档中心列表：最新版元数据 + 是否未读。desktop/server 扫描 docs/ 目录；遥控端走 REST。 */
    suspend fun listProjectDocCenter(projectId: String): Result<List<ProjectDocCenterItem>> =
        Result.failure(UnsupportedOperationException("Project doc center unavailable"))

    /** 打开文档中心文档：最新版正文 + 修订记录（展示层拼接）。 */
    suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> =
        Result.failure(UnsupportedOperationException("Project doc center document unavailable"))

    /** 标记文档中心文档已读（按项目键控，幂等）。 */
    suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Project doc read state unavailable"))

    /** 标记会话已读到当前时间（最后已读消息时间 epoch 毫秒，供列表 hasUnread 投影）。 */
    suspend fun markSessionRead(conversationId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session read state unavailable"))

    suspend fun compressHistory(conversationId: String): Result<Unit>
    /** 自动压缩触发阈值百分比（1-100，默认 70）。UI 拖拽设置，core TurnExecutor 压缩判定读取此值。 */
    val compactionThresholdPercent: StateFlow<Int>
    /** 设置自动压缩触发阈值百分比。core 端即时生效（下次压缩判定即用新值）。 */
    suspend fun setCompactionThresholdPercent(percent: Int)
    suspend fun listMessages(conversationId: String): Result<List<ChatMessage>>
    /** 消息页：消息列表 + token 统计（快照流对齐落库数据用；wasmJs 无法从契约消息重算 token）。 */
    suspend fun listMessagesPage(conversationId: String): Result<MessagesPage>
    suspend fun getMessage(conversationId: String, messageId: String): Result<ChatMessage>
    /** 原始消息直读（调试用）：落库时的原始 JSON payload，不解析不映射。 */
    suspend fun listRawMessages(conversationId: String): Result<List<RawMessageDto>>

    /**
     * 宿主进程资源真实占用（CPU / 堆 / RSS，诊断"卡是程序还是机器"）。
     * desktop/server 返回本进程；遥控端经 REST 拿到的是被遥控端 server 进程的数据。
     * UI 建议 500ms~1s 轮询；失败（Result）时按无数据显示，勿重试风暴。
     */
    suspend fun getProcessStats(): Result<ProcessStats>

    /**
     * 跨会话累计使用统计：按 供应商 + API Key + 上游模型 分组聚合全库 model_requests 账本
     * （不是单会话口径——会话投影见 [MessagesPage.cost]）。
     * desktop/server 在本进程聚合；遥控端经 REST（`GET /v1/usage/statistics`）拿到被遥控端数据。
     */
    suspend fun getUsageStatistics(): Result<UsageStatistics> =
        Result.failure(UnsupportedOperationException("Usage statistics unavailable"))

    /**
     * 项目级累计使用统计：与 [getUsageStatistics] 共用聚合管线与双价估价，
     * 只把账本记录限定为归属该项目会话的请求。遥控端走 `GET /v1/projects/{id}/usage`。
     */
    suspend fun getProjectUsageStatistics(projectId: String): Result<UsageStatistics> =
        Result.failure(UnsupportedOperationException("Project usage statistics unavailable"))

    fun events(): Flow<CoreEvent>

    suspend fun getFileDiffs(conversationId: String, messageId: String? = null): Result<List<FileDiff>>

    /**
     * 将 Office 文档（.docx/.xlsx/.pptx）转换为 HTML，供 UI 内置浏览器预览。
     * path 解析与会话所属项目目录同源。返回完整 HTML 文档字符串。
     */
    suspend fun previewOffice(conversationId: String, path: String): Result<String>

    // ==========================================
    // 需求看板（D06 看板域）
    // ==========================================

    /**
     * 项目看板观察流：冷流首帧拉一次概要列表（[RequirementSummaryDto]），之后任一
     * [CoreEventType.REQUIREMENTS_CHANGED] 事件到达整表重拉（首版事件驱动重拉，无 server 推送）。
     * 默认空列表（旧客户端 / 未支持宿主降级空看板）。
     */
    fun observeProjectRequirements(projectId: String): Flow<List<RequirementSummaryDto>> = flowOf(emptyList())

    /**
     * 项目下条目概要列表（updated_at 降序）：[onlyDone]=true 仅 DONE（分页），否则仅非 DONE（open，分页被忽略）。
     */
    suspend fun listRequirementSummaries(
        projectId: String,
        onlyDone: Boolean = false,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<RequirementSummaryDto>> =
        Result.failure(UnsupportedOperationException("listRequirementSummaries not supported"))

    /** 按 id 取条目全量详情（含 summary/detail/修订记录）。 */
    suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> =
        Result.failure(UnsupportedOperationException("getRequirementDetail not supported"))

    /** 新建条目（[input] 见 [AddRequirementInput]）；标题空白由 core 门禁拒绝。 */
    suspend fun addRequirement(projectId: String, input: AddRequirementInput): Result<RequirementItemDto> =
        Result.failure(UnsupportedOperationException("addRequirement not supported"))

    /** 全量更新条目（[input] 见 [UpdateRequirementInput]）；修订说明空白由 core 门禁拒绝。 */
    suspend fun updateRequirement(requirementId: String, input: UpdateRequirementInput): Result<Unit> =
        Result.failure(UnsupportedOperationException("updateRequirement not supported"))

    /** 仅更新状态：[newStatus] 为枚举名；修订说明空白由 core 门禁拒绝。 */
    suspend fun updateRequirementStatus(requirementId: String, newStatus: String, revisionNote: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("updateRequirementStatus not supported"))

    /** 删除条目并连带删其修订行（原子）。 */
    suspend fun deleteRequirement(requirementId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("deleteRequirement not supported"))

    /**
     * DONE 卡人工验收：验收=用户裁决，不进 AI 工具面（UI/桌面桥专用，KanbanTools 只读）。
     * 通过仅 DONE 可用；驳回原因空白由 core 门禁拒绝，驳回后卡回 BACKLOG 并留 review=REJECTED。
     */
    suspend fun approveRequirement(requirementId: String, reviewer: String): Result<RequirementItemDto> =
        Result.failure(UnsupportedOperationException("approveRequirement not supported"))

    suspend fun rejectRequirement(requirementId: String, reviewer: String, reason: String): Result<RequirementItemDto> =
        Result.failure(UnsupportedOperationException("rejectRequirement not supported"))

    // ==========================================
    // MCP Server 管理契约
    // ==========================================
    /** [projectId] 为空时只投影全局 unavailable；非空时再投影该项目的关闭名单。 */
    suspend fun listMcpServers(projectId: String? = null): Result<List<McpServerItem>> = Result.success(emptyList())
    suspend fun setMcpServerEnabledForProject(projectId: String, name: String, enabled: Boolean): Result<Unit> = Result.success(Unit)
    suspend fun installMcpServer(json: String): Result<Unit> = Result.success(Unit)
    suspend fun updateMcpServer(name: String, json: String): Result<Unit> = Result.success(Unit)
    suspend fun deleteMcpServer(name: String): Result<Unit> = Result.success(Unit)
    suspend fun verifyMcpServer(name: String): Result<Unit> = Result.success(Unit)
    suspend fun getMcpServerJson(name: String): Result<String> = Result.success("{}")

    // ==========================================
    // Skill 管理契约（UI 薄触发，文件操作全在 core）
    // ==========================================
    suspend fun listSkills(): Result<List<SkillItem>> = Result.success(emptyList())
    suspend fun installSkill(url: String): Result<SkillItem> = Result.failure(IllegalStateException("skills 未启用"))
    suspend fun setSkillEnabled(name: String, enabled: Boolean): Result<Unit> = Result.failure(IllegalStateException("skills 未启用"))
    suspend fun uninstallSkill(name: String): Result<Unit> = Result.success(Unit)
    /** 触发一次官方技能同步（GitHub/CDN 拉新，含仓库新增技能），完成后列表由 [listSkills] 读本地。 */
    suspend fun syncSkills(): Result<Unit> = Result.success(Unit)

    // ==========================================
    // 会话级 Skill 激活契约（UI 薄触发，全文挂载由 TurnExecutor 注入系统提示词）
    // ==========================================
    suspend fun listActiveSkills(conversationId: String): Result<List<SkillItem>> = Result.success(emptyList())
    suspend fun activateSkill(conversationId: String, skillName: String): Result<SkillItem> = Result.failure(IllegalStateException("skills 未启用"))
    suspend fun deactivateSkill(conversationId: String, skillName: String): Result<Unit> = Result.success(Unit)

    // ==========================================
    // 子代理模型配置契约
    // ==========================================
    suspend fun listSubagentConfigs(): Result<List<SubagentConfigItem>> = Result.success(emptyList())
    suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit> = Result.success(Unit)
    suspend fun getSubagentGlobalSettings(): Result<SubagentGlobalSettings> = Result.success(SubagentGlobalSettings())
    suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> = Result.success(Unit)
    /** 会话覆盖优先于系统默认；null 输入删除覆盖，恢复实时继承系统默认值。 */
    suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> =
        Result.failure(UnsupportedOperationException("Session subagent settings are not supported"))
    suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session subagent settings are not supported"))
    suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> =
        Result.failure(UnsupportedOperationException("Session subagent settings are not supported"))
    suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> =
        Result.failure(UnsupportedOperationException("Session subagent settings are not supported"))
    suspend fun getSubagentReport(agentId: String): Result<SubagentReportDto> =
        Result.failure(IllegalStateException("getSubagentReport not implemented for agent: $agentId"))
    suspend fun stopSubagent(agentId: String): Result<Unit> = Result.success(Unit)

    // ==========================================
    // 后台任务管理（UI 概览面板查询/停止后台命令和定时器）
    // ==========================================
    suspend fun listBackgroundTasks(sessionId: String): Result<List<BackgroundTaskInfo>> =
        Result.success(emptyList())
    suspend fun stopBackgroundTask(taskId: String): Result<Unit> = Result.success(Unit)
    /** 停止指定的浏览器任务并关闭其浏览器；taskId 不存在时返回失败。 */
    suspend fun stopBrowserTask(taskId: String): Result<Unit> = Result.success(Unit)

    // ==========================================
    // AGENTS.md 生成契约（API 形态，暂无命令/UI 入口）
    // ==========================================

    /**
     * 扫描项目并生成（已存在则原地改进）项目根的 AGENTS.md，返回写入的内容。
     * 读取与注入是代码级自动完成的（系统提示词 + 工具懒发现），本方法只提供"生成/改进"能力。
     *
     * @param projectId 项目 ID。
     * @param modelId 生成用模型 ID；null 时用项目最近会话选用的模型，都没有则 failure。
     */
    suspend fun generateAgentsFile(projectId: String, modelId: String? = null): Result<String> =
        Result.failure(IllegalStateException("AGENTS.md 生成未启用"))

    // ==========================================
    // Worktree 工作区管理契约 (D05)
    // ==========================================
    suspend fun getRepositoryInfo(projectId: String): Result<RepositoryInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun listWorkspaces(projectId: String): Result<List<WorkspaceInfo>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun getConversationWorkspace(sessionId: String): Result<ConversationWorkspaceInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun previewWorkspaceHandoff(sessionId: String, input: HandoffPreviewInput): Result<HandoffPreview> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun handoffWorkspace(sessionId: String, input: HandoffInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun restoreWorkspace(workspaceId: String, input: RestoreWorkspaceInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun archiveWorkspace(workspaceId: String, input: ArchiveWorkspaceInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun createWorkspaceBranch(workspaceId: String, input: CreateWorkspaceBranchInput): Result<WorkspaceInfo> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun getWorkspaceOperation(id: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun cancelWorkspaceOperation(id: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun listWorkspaceOperations(projectId: String): Result<List<WorkspaceOperation>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun setConversationArchived(sessionId: String, archived: Boolean, requestId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun setConversationPinned(sessionId: String, pinned: Boolean): Result<Conversation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun getWorktreeSettings(): Result<WorktreeSettings> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun listProjectEnvironments(projectId: String, workspaceId: String? = null): Result<List<ProjectEnvironment>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun saveProjectEnvironment(projectId: String, environment: ProjectEnvironment, expectedVersion: Long, workspaceId: String? = null): Result<ProjectEnvironment> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun runWorkspaceAction(workspaceId: String, input: WorkspaceActionInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun getWorkspaceOperationLog(id: String, afterOffset: Long = 0L, maxBytes: Int = 262144): Result<LogChunk> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun listWorkspaceFiles(workspaceId: String, path: String = "", area: WorkspaceFileArea = WorkspaceFileArea.PROJECT): Result<List<WorkspaceFileEntry>> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun readWorkspaceFile(workspaceId: String, path: String, offset: Long = 0L, maxBytes: Int = 262144, area: WorkspaceFileArea = WorkspaceFileArea.PROJECT): Result<WorkspaceFileContent> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun retryWorkspacePreparation(sessionId: String, failedOperationId: String, requestId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun retryWorkspaceSetup(workspaceId: String, failedOperationId: String, expectedEnvironmentHash: String, requestId: String): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun previewWorkspaceRecovery(operationId: String, strategy: RecoveryStrategy, snapshotId: String? = null, keepWorkspaceId: String? = null): Result<RecoveryPreview> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
    suspend fun recoverWorkspaceOperation(operationId: String, input: WorkspaceRecoveryInput): Result<WorkspaceOperation> =
        Result.failure(UnsupportedOperationException("Workspace operations unavailable"))
}
