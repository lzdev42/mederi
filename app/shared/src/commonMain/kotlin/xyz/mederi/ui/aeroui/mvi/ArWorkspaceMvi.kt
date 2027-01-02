package xyz.mederi.ui.aeroui.mvi

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.API_KEY_ROTATION_ID
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.RecoveryStrategy
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArArtifactItem
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArChatItem
import xyz.mederi.ui.aeroui.ArDocCategory
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArMcpEditDraft
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRequirementType
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.resolveTurnArtifacts
import xyz.mederi.ui.aeroui.data.ArAssistantMemory
import xyz.mederi.ui.aeroui.data.ArAssistantPersona
import xyz.mederi.ui.aeroui.data.ArAssistantTask
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.data.ArCredentialItem
import xyz.mederi.ui.aeroui.data.ArCredentialSite
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.settings.ArSettingsCommand
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsScreenState
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockFile
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import org.jetbrains.compose.resources.StringResource

/**
 * 单个会话的输入框设置快照（模型 / 推理档 / API Key / 计划审批档）。
 *
 * 草稿 350ms 防抖与切会话冲刷均为延迟落库：协程真正执行时全局 current* 可能已被切到别的会话。
 * 落库侧改读本会话快照而非全局 current*，避免 core 整列覆盖写把别的会话设置串写进本会话。
 */
@Immutable
data class ArSessionComposerSettings(
    val model: String,
    val reasoning: String,
    val apiKeyId: String?,
    val planApproval: String,
)

/**
 * Aero UI 宏观工作台不可变业务状态（单一真理源）
 *
 * 严格遵循 MVI 范式：纯数据载体，所有字段均为不可变 val。
 * 业务变更只能由 Reducer 基于原状态 copy 出全新状态，或由 Repository 上游 Flow 驱动派生。
 */
@Immutable
data class ArWorkspaceUiState(
    /** 当前激活的工作区（项目） */
    val currentWorkspace: ArWorkspaceItem,
    /** 可选工作区列表 */
    val workspaces: List<ArWorkspaceItem> = emptyList(),
    /** 当前激活的会话 */
    val currentSession: ArSessionItem? = null,
    /** 当前工作区下的会话列表 */
    val sessions: List<ArSessionItem> = emptyList(),
    val sessionTimeline: ArSessionTimeline? = null,
    val rollbackDrafts: Map<String, ArRollbackDraft> = emptyMap(),
    val dock: ArDockUiState = ArDockUiState(),
    val interactions: ArInteractionUiState = ArInteractionUiState(),
    /** 阅读抽屉唯一真理源；null = 未打开。 */
    val reader: ArReaderUiState? = null,
    /** 当前工作区需求看板项列表 */
    val requirements: List<ArRequirementItem> = emptyList(),
    /** 当前工作区沉淀的文档中心资产 */
    val documents: List<ArDocumentItem> = emptyList(),
    // 项目中心第四栏（activeRoute == BOARD 时有效）：与老 documents 资产、设置页全局 usageStatistics 分离。
    /** 文档中心列表（observeProjectDocCenter 冷流经 guardedRead 回填；空列表 = 无数据） */
    val docCenterItems: List<ProjectDocCenterItem> = emptyList(),
    /** 项目级用量统计（null = 未加载）；「项目消耗」区数据源 */
    val projectCenterUsage: UsageStatistics? = null,
    val projectCenterUsageLoading: Boolean = false,
    /** 用量加载失败（null = 无失败）；UI 显示重试入口 */
    val projectCenterUsageError: String? = null,
    /** 当前会话的子代理任务列表 */
    val agentJobs: List<ArAgentJob> = emptyList(),
    /** 子代理面板打开中的 agentId（UI-only 本地态：Open/Close 即时切换，切会话收起；null = 收起） */
    val subagentPanelAgentId: String? = null,
    /** 子代理面板数据切片（完整 SubagentState + 主对话管线投影时间线；VM 流驱动，按 sessionId+agentId 双匹配防陈旧） */
    val subagentPanel: ArSubagentPanel? = null,
    /** 会话子代理设置弹窗（概览子 Agent 行齿轮打开；null = 关闭）。 */
    val sessionAgentDialog: ArSessionAgentDialogState? = null,
    /** 助理模式会话列表（主聊与旁聊），由 observeAssistantSessions collector 填充 */
    val assistantSessions: List<ArSessionItem> = emptyList(),
    /** 跨项目全量工作会话（按 updatedAt 倒序，条目携带 projectName；「全部会话」弹窗数据源） */
    val allWorkSessions: List<ArSessionItem> = emptyList(),

    /** 助理模式右侧三 Tab 面板：当前 Tab / 打开中的任务详情 ID（null = 列表态） */
    val assistantPanelTab: ArAssistantPanelTab = ArAssistantPanelTab.TASKS,
    val assistantTaskDetailId: String? = null,
    /** 助理任务列表（ArAssistantRepository Flow 驱动，Fake 预置演示数据） */
    val assistantTasks: List<ArAssistantTask> = emptyList(),
    /** 助理人设（名称 + 描述，Fake 内存可编辑） */
    val assistantPersona: ArAssistantPersona = ArAssistantPersona("", ""),
    /** 助理记忆列表（只读；真实现对接 session_summaries 记忆系统） */
    val assistantMemories: List<ArAssistantMemory> = emptyList(),
    /** 密码站点列表（有序；站点是凭证的归属容器，AI 按 siteKey 匹配；安全设计见 ArCredentialItem KDoc） */
    val assistantCredentialSites: List<ArCredentialSite> = emptyList(),
    /** 密码凭据列表（扁平，按 siteId 归属站点，UI 分组展示；AI 绝对不可见） */
    val assistantCredentials: List<ArCredentialItem> = emptyList(),
    /** 软件级工作目录（会话数据/skills/浏览器数据/助理工作目录保存于此；与 `~/.mederi` 配置分层；"-" = 缺数据占位，UI 渲染 "-"） */
    val workingDirectory: String? = "-",
    /** 旧版单根布局残留提示（桌面宿主探测 ~/.mederi 下 data/ 等目录；遥控端恒 false） */
    val legacyDataDirectoryHint: Boolean = false,
    /** 托管工作区（worktree）子状态；全部默认值，裸构造不崩 */
    val worktree: ArWorktreeUiState = ArWorktreeUiState(),
    /** 首页独立对话列表（保留向后兼容字段） */
    val chats: List<ArChatItem> = emptyList(),

    /** 顶栏交互模式：CHAT 对话 vs AGENT 任务工程 */
    val appMode: ArAppMode = ArAppMode.CHAT,
    /** 左栏 segment 当前显示的会话列表类型（与首页标题/首发/新建会话联动，不改当前打开的会话与页面布局） */
    val sessionListMode: ArAppMode = ArAppMode.CHAT,
    /** 当前屏幕主路由 (HOME / WORKSPACE / BOARD) */
    val activeRoute: ArScreenRoute = ArScreenRoute.HOME,
    /** 全局色彩模式 (LIGHT / DARK / BLACK，默认深色鼠尾草绿) */
    val themeMode: ArThemeMode = ArThemeMode.DARK,
    val settingsData: ArSettingsData = ArSettingsData(),
    val settingsTab: ArSettingsTab? = null,
    val settingsProviderId: String? = null,
    val settingsSandboxProjectId: String? = null,
    val settingsSaveFailed: Boolean = false,
    val usageStatistics: UsageStatistics? = null,

    /** 工作台左右栏折叠状态 */
    val isLeftPaneVisible: Boolean = true,
    val isRightPaneVisible: Boolean = true,

    /** 工作台当前代码与执行配置 */
    val currentBranch: String = "main",
    val currentSandbox: String = "full",
    /** 助理模式沙盒档（per-project "assistant"）：NEEDS_APPROVAL→"controlled"（默认需批准）/ FULL_ACCESS→"full"（完全访问） */
    val assistantSandbox: String = "controlled",
    val currentPlanApproval: String = "auto",
    val currentApiKey: String = "default",
    val currentApiKeyId: String? = null,
    /**
     * per-provider 显式选择的 API Key 记忆（providerId → keyId；value null = 显式选默认密钥；absent = 未记忆）。
     * 仅在用户显式 ChangeApiKey 时写入；切模型联动 / 会话 hydrate 只读不写。
     */
    val selectedApiKeyIds: Map<String, String?> = emptyMap(),
    val currentModel: String = "",
    val currentReasoning: String = "HIGH",
    val pendingAttachments: List<FileAttachment> = emptyList(),
    /** 待发送剪贴板图片（真实剪贴板粘贴 / 图片按钮；发送时映射为 FileAttachment，模型不支持图片时剔除放行） */
    val pendingImages: List<ImageAttachment> = emptyList(),
    /** 待发送粘贴大文本卡（真实剪贴板粘贴；发送时经 PromptComposer 组装为 <pasted_text> 标签） */
    val pendingPastedTexts: List<PastedTextAttachment> = emptyList(),
    /** 图片被剔除的一次性轻提示（模型名；非 null 时 composer 展示提示条） */
    val imageStrippedNotice: String? = null,
    /**
     * 当前模型图片输入能力（派生唯一真理源）：由 uiState combine 依 currentModel + settingsData.providers
     * 经 [resolveArModelOption] 解析 supportsImages；providers 为空或未匹配时安全回落 true（仅明确匹配到不支持才 false）。
     */
    val modelSupportsImages: Boolean = true,
    val sessionDrafts: Map<String, String> = emptyMap(),
    /** per-session 输入框设置快照（延迟落库读此快照，防切会话竞态串档；键为 sessionId） */
    val sessionComposerSettings: Map<String, ArSessionComposerSettings> = emptyMap(),
    /**
     * 「已显式清空、禁止从 core 回填旧草稿」的会话集合（发送即清的守卫）。
     *
     * 发送时同步加入：此刻 core 投影可能仍是已发送的原文（清空写与发送链路并行），
     * [xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel.hydrateFromSession] 对集合内会话一律不采用
     * core 的 draftText，直到 core 投影回报该会话草稿为空才释放标记；用户重新输入草稿时也会释放。
     */
    val clearedDrafts: Set<String> = emptySet(),
    val homeDraft: String = "",

    /** 右侧会话概览 10 项手风琴数据与激活项（由 ArOverviewRepository Flow 驱动） */
    val overviewExpandedRow: String = "context",
    /** 已用 token；-1 = 缺数据占位（UI 渲染 "-"），不得伪装为真实的 0 */
    val usedTokens: Long = -1L,
    /** token 上限；-1 = 缺数据占位（UI 渲染 "-"），不得伪装为真实的 0 */
    val maxTokens: Long = -1L,
    /** 自动压缩阈值是功能性设置默认值，不是观测数据，保持 20 */
    val thresholdPercent: Int = 20,
    /** 请求次数；null = 缺数据（三态，UI 渲染 "-"） */
    val requestCount: Int? = null,
    /** 缓存命中率；null = 缺数据（三态，UI 渲染 "-"） */
    val cacheHitPercent: Int? = null,
    /** 下游摘要文本；null = 缺数据（三态，UI 渲染 "-"） */
    val inputTokensSummary: String? = null,
    /** 下游摘要文本；null = 缺数据（三态，UI 渲染 "-"） */
    val cacheHitSummary: String? = null,
    /** 下游摘要文本；null = 缺数据（三态，UI 渲染 "-"） */
    val outputTokensSummary: String? = null,
    val bgTasks: List<ArBgTaskItem> = emptyList(),
    val plans: List<ArPlanOverviewItem> = emptyList(),
    /** 当前项目级计划（活跃 + 归档，status/version 为 core 原值）；无数据即空列表，不造占位条目 */
    val projectPlans: List<ProjectPlanItem> = emptyList(),
    val todos: List<ArTodoItem> = emptyList(),
    val mcps: List<ArMcpItem> = emptyList(),
    val skills: List<ArSkillItem> = emptyList(),
    val rawMessages: List<ArRawMessageItem> = emptyList(),
    val expandedRawSeqs: Set<Int> = emptySet(),

    /** 弹窗开合状态 */
    val isWorkspaceModalOpen: Boolean = false,
    val isAddTaskModalOpen: Boolean = false,
    val isDocCreateModalOpen: Boolean = false,
    val isCompactModalOpen: Boolean = false,
    /** MCP 编辑草稿：非 null = 编辑弹窗打开（JSON 由 OpenMcpEdit 异步取回）；关闭即清空 */
    val mcpEditDraft: ArMcpEditDraft? = null,

    /** 当前右侧滑出的抽屉目标（null 表示收起） */
    val activeDocDrawer: ArDocumentItem? = null,
    val activeRequirementDrawer: ArRequirementItem? = null,
    /**
     * 需求抽屉的全量详情（含 summary/detail/修订记录），由 [ArWorkspaceIntent.LoadRequirementDetail] 按需拉取。
     * [activeRequirementDrawer] 是观察流概要（不携带修订记录 / 长文），本字段补全抽屉编辑与修订区所需数据。
     */
    val activeRequirementDetail: ArRequirementItem? = null,
    /** 卡内关联计划（按当前抽屉需求 ID 过滤）；null 的归属 ID = 尚未拉取，不伪造占位计划。 */
    val activeRequirementPlansForId: String? = null,
    val activeRequirementPlans: List<ProjectPlanItem> = emptyList(),
    /** 人工验收提交中（通过/驳回），按需求 ID 禁重复提交。 */
    val reviewSubmittingRequirementIds: Set<String> = emptySet(),

    val sessionRun: ArSessionRun? = null,
    /**
     * 发送在途会话 ID 集合（发送前置位、发送结果返回后清除；turn 级运行态仍由 core 快照驱动，
     * 本集合只覆盖「已提交、turn 未开始」的空窗，驱动会话流尾「工作中」指示）。
     */
    val sendingSessionIds: Set<String> = emptySet(),
    /**
     * 本地发送失败错误条（sessionId → feedback）：core 直发失败时快照无 errorMessage，
     * 本地补一条输入框上方可关错误条（与 toast 并存，可经 DismissConversationFeedback 清除）。
     */
    val localSendFeedbacks: Map<String, ArConversationFeedback> = emptyMap(),
    /**
     * 乐观用户气泡（首页「新建会话首发」专用）：发送瞬间本地插入、不等 core 快照。
     * key = 会话 ID；[timeline] 只在当前会话匹配时并入，core 快照出现同一消息 ID 后由
     * [settledOptimisticIds] 对齐撤下（发送失败同样撤下，绝不冒充已接纳）。
     * 已接真的普通会话发送仍只由 core 快照驱动，不进本表。
     */
    val optimisticUserMessages: Map<String, List<ArMessageItem>> = emptyMap(),
    val openDiagnostic: ArInteractionKey? = null,
    val resuming: Set<ArInteractionKey> = emptySet(),

    /** 运行时工具链与环境安装状态（由 ArRuntimeRepository Flow 驱动） */
    val runtimeTools: List<ArRuntimeToolItem> = emptyList(),
    val installStage: ArInstallStage = ArInstallStage.IDLE,
    val terminalLogs: List<String> = emptyList(),
    val isInstallingTools: Boolean = false,
    val isWelcomeModalOpen: Boolean = false
) {
    /** 当前会话待对齐的乐观用户气泡（已按 core 快照里的同 ID 消息过滤，显示层零重复）。 */
    private val activeOptimisticMessages: List<ArMessageItem>
        get() {
            val sessionId = currentSession?.id ?: return emptyList()
            val pending = optimisticUserMessages[sessionId].orEmpty()
            if (pending.isEmpty()) return emptyList()
            val coreItems = sessionTimeline?.takeIf { it.sessionId == sessionId }?.items.orEmpty()
            return pending.filterNot { candidate -> coreItems.any { it.hasMessageId(candidate.id) } }
        }

    val timeline: List<ArTimelineItem>
        get() {
            // 状态层即持有已解析数据（生成物与 requirements/projectPlans 同源），View 零逻辑；
            // 观察流首帧空表 = 未知，不据此判「已删除」，缺失标记只在非空表查无此 ID 时置位。
            val base = sessionTimeline?.takeIf { it.sessionId == currentSession?.id }?.items.orEmpty()
                .resolveTurnArtifacts(requirements, projectPlans, currentWorkspace.id)
            val optimistic = activeOptimisticMessages
            return if (optimistic.isEmpty()) base else base + optimistic.map { ArTimelineItem.Message(it) }
        }
    /**
     * 当前会话的历史消息是否已到达（骨架屏挂载信号；sessionTimeline 为 null = 未到达，与空会话区分）。
     * 存在乐观气泡时视为已就绪：新会话本无历史，骨架屏会把刚发出的气泡盖住。
     */
    val isTimelineLoaded: Boolean
        get() = sessionTimeline?.sessionId == currentSession?.id ||
            currentSession?.id?.let { optimisticUserMessages[it].orEmpty().isNotEmpty() } == true
    val rollbackDraft: ArRollbackDraft?
        get() = currentSession?.id?.let(rollbackDrafts::get)
    val run: ArConversationRun
        get() = sessionRun?.takeIf { it.sessionId == currentSession?.id }?.run ?: ArConversationRun()
    val composerDraft: String
        get() = currentSession?.id?.let(sessionDrafts::get) ?: homeDraft
    /** 当前阅读器的底栏动作投影（由 reader 请求 + projectPlans 纯推导）。 */
    val readerFooter: ArReaderFooter?
        get() = readerFooterFor(reader?.request, projectPlans)

    fun toSettingsScreenState(): ArSettingsScreenState = ArSettingsScreenState(
        tab = settingsTab,
        data = settingsData,
        providerId = settingsProviderId,
        sandboxProjectId = settingsSandboxProjectId,
        saveFailed = settingsSaveFailed,
        themeMode = themeMode,
        workspaces = workspaces,
        currentWorkspace = currentWorkspace,
        currentModel = currentModel,
        workingDirectory = workingDirectory,
        legacyDataDirectoryHint = legacyDataDirectoryHint,
        usageStatistics = usageStatistics,
    )
}

@Immutable
data class ArSessionRun(val sessionId: String, val run: ArConversationRun)

/** 项目文档 reader 的三态：加载中 / 正文 / 错误（含 404「已删除或不存在」）。 */
@Immutable
sealed interface ArDocumentReaderState {
    val document: ArDocumentRef

    @Immutable
    data class Loading(override val document: ArDocumentRef) : ArDocumentReaderState

    @Immutable
    data class Content(override val document: ArDocumentRef, val markdown: String) : ArDocumentReaderState

    @Immutable
    data class Error(override val document: ArDocumentRef, val message: String) : ArDocumentReaderState
}

/**
 * 统一阅读请求：四类正文（计划全文 / 验收汇报 / 项目文档 / 行内 Markdown）。
 * [key] 是异步回包防陈旧的唯一标识；同一请求重试时 key 不变。
 */
@Immutable
sealed interface ArReaderRequest {
    val key: String
    val title: String

    @Immutable
    data class PlanDocument(
        val projectId: String,
        val planId: String,
        val sessionId: String,
        override val title: String,
    ) : ArReaderRequest {
        override val key get() = "plan-doc:$planId"
    }

    @Immutable
    data class PlanReport(
        val projectId: String,
        val planId: String,
        val sessionId: String,
        override val title: String,
    ) : ArReaderRequest {
        override val key get() = "plan-report:$planId"
    }

    @Immutable
    data class Document(
        val projectId: String,
        val docId: String,
        override val title: String,
    ) : ArReaderRequest {
        override val key get() = "doc:$projectId:$docId"
    }

    /** 项目中心文档中心文档：走 readProjectDocCenterDoc（正文 + 修订记录），与老 documents 资产读取分离。 */
    @Immutable
    data class DocCenter(
        val projectId: String,
        val docId: String,
        override val title: String,
    ) : ArReaderRequest {
        override val key get() = "doc-center:$projectId:$docId"
    }

    @Immutable
    data class Inline(
        val id: String,
        override val title: String,
        val markdown: String,
    ) : ArReaderRequest {
        override val key get() = "inline:$id"
    }
}

/** 阅读外壳的加载 / 正文 / 失败三态；[missing] 区分「文档已删除/不存在」与普通失败。 */
@Immutable
data class ArReaderUiState(
    val request: ArReaderRequest,
    val loading: Boolean = true,
    val markdown: String? = null,
    val error: String? = null,
    val missing: Boolean = false,
)

/** 阅读器底栏种类：待批准决策 / 执行中进度 / 已完成验收报告 / 无动作。 */
enum class ArReaderFooterKind(val wire: String) {
    APPROVE("approve"),
    PROGRESS("progress"),
    REPORT("report"),
    NONE("none"),
}

/** 计划全文阅读器的底栏动作投影（所有字段来自真计划，UI 只渲染）。 */
@Immutable
data class ArReaderFooter(
    val kind: ArReaderFooterKind,
    val projectId: String,
    val planId: String,
    val sessionId: String,
    val title: String,
    val completedSubtasks: Int = 0,
    val totalSubtasks: Int = 0,
    /** 待批准时的决策 key：会话取计划自身 sessionId，请求取计划 ID。 */
    val decisionKey: ArInteractionKey? = null,
)

/** 计划状态 → 底栏种类（纯函数）。 */
fun arReaderFooterKindForStatus(status: String): ArReaderFooterKind = when (status.trim().uppercase()) {
    "PENDING_APPROVAL" -> ArReaderFooterKind.APPROVE
    "IN_PROGRESS" -> ArReaderFooterKind.PROGRESS
    "COMPLETED" -> ArReaderFooterKind.REPORT
    else -> ArReaderFooterKind.NONE
}

/**
 * 阅读请求 + 项目计划列表 → 底栏投影。
 * 只对 [ArReaderRequest.PlanDocument] 生效（验收报告/文档/行内 Markdown 一律 null）；计划列表里找不到也 null。
 */
fun readerFooterFor(request: ArReaderRequest?, projectPlans: List<ProjectPlanItem>): ArReaderFooter? {
    val doc = request as? ArReaderRequest.PlanDocument ?: return null
    val plan = projectPlans.firstOrNull { it.id == doc.planId } ?: return null
    val kind = arReaderFooterKindForStatus(plan.status)
    return ArReaderFooter(
        kind = kind,
        projectId = doc.projectId,
        planId = plan.id,
        sessionId = plan.sessionId.ifBlank { doc.sessionId },
        title = plan.title.ifBlank { doc.title },
        completedSubtasks = plan.subtasks.count {
            it.status.equals("COMPLETED", ignoreCase = true) || it.status.equals("DONE", ignoreCase = true)
        },
        totalSubtasks = plan.subtasks.size,
        decisionKey = if (kind == ArReaderFooterKind.APPROVE) {
            ArInteractionKey(conversationId = plan.sessionId, requestId = plan.id)
        } else null,
    )
}

@Immutable
data class ArSessionTimeline(val sessionId: String, val items: List<ArTimelineItem>)

/** 子代理面板数据切片（完整状态 + 主对话管线投影时间线） */
@Immutable
data class ArSubagentPanel(
    val sessionId: String,
    val agentId: String,
    val subagent: SubagentState,
    val timeline: List<ArTimelineItem>,
)

/** 会话子代理设置弹窗状态（会话版）。 */
data class ArSessionAgentDialogState(
    /** 固定捕获打开时的会话 ID：异步回读不会写入另一会话的编辑器 */
    val sessionId: String,
    /** 两角色当前生效配置；只由回读填充，加载失败不造默认值 */
    val agents: List<SubagentConfigItem> = emptyList(),
    /** 会话并发；null = 加载失败（禁止沿用旧值继续覆盖） */
    val global: SubagentGlobalSettings? = null,
    val loadingConfigs: Boolean = true,
    val loadingGlobal: Boolean = true,
    /** 正在保存的角色（同一角色三字段一次全量提交，回读前不接受下一次写） */
    val savingRole: String? = null,
    val savingGlobal: Boolean = false,
    /** 配置快照就绪标志（失败 = false，角色卡不可交互） */
    val configsReady: Boolean = false,
    val configsError: UiMessage? = null,
    val globalError: UiMessage? = null,
) {
    val rolesEnabled: Boolean get() = configsReady && !loadingConfigs && savingRole == null
    val concurrencyEnabled: Boolean get() = global != null && !loadingGlobal && !savingGlobal
}

/** 弹窗错误消息（资源键 + 参数，渲染时 stringResource(key, args)）。 */
data class UiMessage(
    val key: StringResource,
    val args: List<String> = emptyList(),
)


/** 助理模式右侧面板三 Tab：任务 / 身份 / 密码 */
enum class ArAssistantPanelTab {
    TASKS,
    IDENTITY,
    CREDENTIALS,
}

/**
 * 需求详情页人工验收的本地决定：点击「通过 / 驳回」只写入页面草稿，
 * 由单出口 `SaveRequirementChanges` 在保存时决定是否真正提交。
 */
sealed interface ArReviewDecision {
    data object Approved : ArReviewDecision
    data class Rejected(val reason: String) : ArReviewDecision
}

/**
 * Aero UI 密封意图接口（MVI Intent / Action）
 *
 * 穷举所有由 View、系统事件或计时器发出的操作意图。
 * View 层只负责分发 Intent，不直接执行业务逻辑。
 */
sealed interface ArWorkspaceIntent {
    data class BeginRollback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class EditRollbackDraft(val key: ArInteractionKey, val text: String) : ArWorkspaceIntent
    data class CancelRollback(val key: ArInteractionKey) : ArWorkspaceIntent
    /** 携带 UI 本地编辑后的最终文本（null = 沿用 state.rollbackDraft.text，兼容既有注入路径/测试） */
    data class SubmitRollback(val key: ArInteractionKey, val text: String? = null) : ArWorkspaceIntent
    data class RollbackStarted(val key: ArInteractionKey, val inputMessageId: String) : ArWorkspaceIntent
    data class RollbackFinished(val key: ArInteractionKey, val inputMessageId: String, val success: Boolean) : ArWorkspaceIntent
    data class ConversationRunReceived(val snapshot: ArSessionRun) : ArWorkspaceIntent
    data class ShowConversationDiagnostic(val key: ArInteractionKey) : ArWorkspaceIntent
    object CloseConversationDiagnostic : ArWorkspaceIntent
    data class DismissConversationFeedback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ContinueConversation(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ResumeStarted(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ResumeFinished(val key: ArInteractionKey) : ArWorkspaceIntent
    data class StopConversation(val sessionId: String) : ArWorkspaceIntent
    data class DecideExecution(val key: ArInteractionKey, val approved: Boolean) : ArWorkspaceIntent
    data class DockReceived(val workspaceId: String, val snapshot: ArDockSnapshot) : ArWorkspaceIntent
    data class DockFilesReceived(val files: List<ArDockFile>) : ArWorkspaceIntent
    object ToggleDockExplorer : ArWorkspaceIntent
    object ToggleDockBrowser : ArWorkspaceIntent
    /** BROWSER_OPENED 事件的内部投影（sessionId 供 Reducer 判定是否当前会话；面板抢不抢由它决定）。 */
    data class BrowserOpenReceived(val sessionId: String, val url: String) : ArWorkspaceIntent
    object CloseDockTool : ArWorkspaceIntent
    object ToggleDockTerminal : ArWorkspaceIntent
    data class SelectDockFile(val path: String) : ArWorkspaceIntent
    data class ShowDockChanges(val show: Boolean) : ArWorkspaceIntent
    data class OpenDockDiff(
        val paths: List<String>,
        val messageId: String? = null,
        val selectedPath: String? = paths.firstOrNull(),
    ) : ArWorkspaceIntent
    data class OpenArtifact(val artifact: ArArtifactItem) : ArWorkspaceIntent
    /** 打开项目文档卡：切 READER 并进入 loading，由 VM 按 projectId + docId 拉正文 */
    data class OpenDocument(val document: ArDocumentRef) : ArWorkspaceIntent
    /** VM 内部回写：文档正文/错误（只更新与当前 docId 匹配的 reader） */
    data class DocumentReaderLoaded(val document: ArDocumentRef, val markdown: String) : ArWorkspaceIntent
    data class DocumentReaderFailed(val document: ArDocumentRef, val message: String) : ArWorkspaceIntent
    data class SubmitDockCommand(val command: String) : ArWorkspaceIntent
    data class TimelineReceived(val timeline: ArSessionTimeline) : ArWorkspaceIntent
    data class AnswerQuestion(val key: ArInteractionKey, val answers: List<List<String>>) : ArWorkspaceIntent
    /** 待答卡点「拒绝」→ 填原因 → 提交：带原因拒绝这次提问。 */
    data class DeclineQuestion(val key: ArInteractionKey, val reason: String) : ArWorkspaceIntent
    data class DecidePlan(val key: ArInteractionKey, val approved: Boolean) : ArWorkspaceIntent
    /** 作废请求决断：approved = true 批准作废，false 保留计划。 */
    data class DecidePlanVoid(val key: ArInteractionKey, val approved: Boolean) : ArWorkspaceIntent
    /** 对话内审批卡「查看」：保留旧入口，由 VM 翻译成 [OpenReader]。 */
    data class OpenPlanDocument(
        val request: PlanApprovalRequest,
        val subtaskIndex: Int? = null,
        val isAcceptanceReport: Boolean = false,
        val displayTitle: String = request.title,
    ) : ArWorkspaceIntent

    /** 统一阅读入口与 VM 内部回写（回包按 request.key 匹配，陈旧结果由 Reducer 忽略）。 */
    data class OpenReader(val request: ArReaderRequest) : ArWorkspaceIntent
    data class ReaderLoaded(val request: ArReaderRequest, val markdown: String) : ArWorkspaceIntent
    data class ReaderFailed(
        val request: ArReaderRequest,
        val message: String,
        val missing: Boolean = false,
    ) : ArWorkspaceIntent
    object RetryReader : ArWorkspaceIntent
    object CloseReader : ArWorkspaceIntent

    /** 打开该项目该计划的全文阅读抽屉；会话与标题由 VM 从计划列表解析。 */
    data class OpenPlanDetail(val projectId: String, val planId: String) : ArWorkspaceIntent
    data class InteractionStarted(val key: ArInteractionKey) : ArWorkspaceIntent
    data class InteractionFinished(val key: ArInteractionKey, val success: Boolean, val reason: String? = null) : ArWorkspaceIntent
    /** 提问已失效：core 已无挂起提问，卡片转不可交互。 */
    data class InteractionExpired(val key: ArInteractionKey) : ArWorkspaceIntent
    data class OpenSettings(val tab: ArSettingsTab = ArSettingsTab.GENERAL) : ArWorkspaceIntent
    object CloseSettings : ArWorkspaceIntent
    data class SelectSettingsProvider(val providerId: String?) : ArWorkspaceIntent
    data class SelectSettingsSandboxProject(val projectId: String) : ArWorkspaceIntent
    data class ChangeSettings(val command: ArSettingsCommand) : ArWorkspaceIntent
    data class DismissNotification(val id: String) : ArWorkspaceIntent
    data class SettingsReceived(val data: ArSettingsData) : ArWorkspaceIntent
    object SettingsSaveFailed : ArWorkspaceIntent
    object LoadUsageStatistics : ArWorkspaceIntent
    /** 项目中心「项目消耗」：项目级用量拉取（进项目中心页 + 手动刷新共用）。 */
    data class ProjectCenterRefreshUsage(val workspaceId: String) : ArWorkspaceIntent
    /** VM 回写：workspaceId 防陈旧，切项目后旧响应丢弃。 */
    data class ProjectUsageLoaded(val workspaceId: String, val stats: UsageStatistics) : ArWorkspaceIntent
    data class ProjectUsageFailed(val workspaceId: String, val message: String) : ArWorkspaceIntent
    /** 项目中心文档行点击：VM 复用统一阅读壳拉文档中心正文并标记已读。 */
    data class BoardPaneOpenDoc(val item: ProjectDocCenterItem) : ArWorkspaceIntent
    data class SetWorkingDirectory(val path: String) : ArWorkspaceIntent

    // 1. 路由与视图导航
    data class NavigateTo(val route: ArScreenRoute) : ArWorkspaceIntent
    data class SwitchSessionListMode(val mode: ArAppMode) : ArWorkspaceIntent
    object ToggleTheme : ArWorkspaceIntent
    object ToggleLeftPane : ArWorkspaceIntent
    object ToggleRightPane : ArWorkspaceIntent

    // 2. 工作区与配置管理
    data class SelectWorkspace(val workspaceId: String) : ArWorkspaceIntent
    data class CreateWorkspace(val name: String, val directory: String) : ArWorkspaceIntent
    data class RenameWorkspace(val workspaceId: String, val name: String) : ArWorkspaceIntent
    data class DeleteWorkspace(val workspaceId: String) : ArWorkspaceIntent
    object OpenWorkspaceModal : ArWorkspaceIntent
    object CloseWorkspaceModal : ArWorkspaceIntent
    data class ChangeBranch(val branch: String) : ArWorkspaceIntent
    /** 目录守卫：项目绑定目录缺失时改绑目录（拟真：清除 directoryMissing 标志，真契约为 rebindProjectDirectory） */
    data class RebindProjectDirectory(val workspaceId: String) : ArWorkspaceIntent
    data class ChangeSandbox(val sandbox: String) : ArWorkspaceIntent
    /** 助理模式沙盒档（per-project "assistant"，与工作模式 [ChangeSandbox] 分离，不串档） */
    data class ChangeAssistantSandbox(val sandbox: String) : ArWorkspaceIntent
    data class ChangePlanApproval(val approval: String) : ArWorkspaceIntent
    data class ChangeApiKey(val apiKeyId: String?) : ArWorkspaceIntent
    data class ChangeModel(val model: String) : ArWorkspaceIntent
    /**
     * 模型 + 推理档位一起应用（合并选择器确认；单次落库，避免分两次写覆盖）。
     * [reasoning] null = 该模型没有推理档位（档位清空，发送侧按关闭处理）；
     * 非 null = 用户显式选择的档位（仍需按目标模型菜单校验，失效回落默认档）。
     */
    data class ChangeModelAndReasoning(val model: String, val reasoning: String?) : ArWorkspaceIntent
    data class UpdateComposerDraft(val text: String) : ArWorkspaceIntent
    /**
     * UI 本地草稿防抖落库 / 冲刷专用（350ms debounce / 切会话、离开屏幕 onDispose 冲刷时发）。
     * [sessionId] 显式携带输入框所属会话（防 flush 时 snapshot.currentSession 已切走的竞态）；
     * Reducer 条件写入 sessionDrafts（判等不变更则 no-op 引用不变，防无意义重组），
     * ViewModel 取消在飞防抖 Job 并立即 persistConversationSettings 落 core。
     */
    data class PersistComposerDraft(val sessionId: String, val text: String) : ArWorkspaceIntent
    /**
     * 首页输入草稿防抖落库 / 冲刷专用（350ms debounce / 离开首页 onDispose 冲刷时发）。
     * Reducer 条件写入 homeDraft（判等不变更则 no-op）；ViewModel 无副作用
     * （首页无会话落库目标，MVI 状态为草稿唯一真理源）。
     */
    data class PersistHomeDraft(val text: String) : ArWorkspaceIntent
    data class AddComposerAttachment(val attachment: FileAttachment) : ArWorkspaceIntent
    data class RemoveComposerAttachment(val index: Int) : ArWorkspaceIntent
    object ClearComposerAttachments : ArWorkspaceIntent
    /**
     * 附加剪贴板图片（真实剪贴板读取后由 UI 分发；剔除放行语义见 [ArWorkspaceUiState.pendingImages]）。
     * [bytes] 为 ByteArray，手写 equals/hashCode（contentEquals/contentHashCode）保证 data class 判等正确。
     */
    data class AttachImage(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int = 0,
        val height: Int = 0,
    ) : ArWorkspaceIntent {
        override fun equals(other: Any?): Boolean = other is AttachImage &&
            mimeType == other.mimeType && width == other.width && height == other.height &&
            bytes.contentEquals(other.bytes)

        override fun hashCode(): Int {
            var result = mimeType.hashCode()
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + bytes.contentHashCode()
            return result
        }
    }
    data class RemoveImage(val id: String) : ArWorkspaceIntent
    /** 附加剪贴板粘贴大文本（trimmed 后卡片化；空文本 no-op）。 */
    data class AttachPastedText(val text: String) : ArWorkspaceIntent
    data class RemovePastedText(val id: String) : ArWorkspaceIntent
    /** 关闭「模型不支持图片已剔除」一次性提示条。 */
    object DismissImageStrippedNotice : ArWorkspaceIntent
    /** 拼接基文本（UI 传入当前本地输入全文，防止本地未持久化文本被丢弃） */
    data class InsertSkillCommand(val skillName: String, val baseText: String = "") : ArWorkspaceIntent

    // 3. 会话管理
    data class SelectSession(val sessionId: String) : ArWorkspaceIntent
    data class CreateSession(val title: String = "新会话") : ArWorkspaceIntent
    /** 助理模式占位主聊点击：幂等确保主聊会话存在并选中（ViewModel 走 createSession(ASSISTANT_MAIN) → ensureMain） */
    object EnsureMainChat : ArWorkspaceIntent
    data class RenameSession(val sessionId: String, val title: String) : ArWorkspaceIntent
    data class DeleteSession(val sessionId: String) : ArWorkspaceIntent
    data class OpenChat(val chatId: String) : ArWorkspaceIntent

    // 4. 消息交互
    data class SendMessage(val text: String) : ArWorkspaceIntent
    data class SubmitHomePrompt(val prompt: String) : ArWorkspaceIntent
    /** VM 内部：首页新建会话首发的乐观用户气泡入栈（纯状态转换，副作用在 VM）。 */
    data class PostOptimisticUserMessage(val sessionId: String, val message: ArMessageItem) : ArWorkspaceIntent
    /** VM 内部：撤下乐观气泡（core 快照已确认同 ID，或发送失败撤回；幂等）。 */
    data class SettleOptimisticUserMessage(val sessionId: String, val messageId: String) : ArWorkspaceIntent

    // 5. 需求看板交互
    object OpenBoard : ArWorkspaceIntent
    object CloseBoard : ArWorkspaceIntent
    data class OpenRequirementDetail(val requirement: ArRequirementItem) : ArWorkspaceIntent
    /** 详情页「制定开发计划」：新建工作会话并发送 i18n 模板首条消息。 */
    data class StartRequirementPlanning(val requirementId: String, val title: String) : ArWorkspaceIntent
    object CloseRequirementDetail : ArWorkspaceIntent
    object OpenAddTaskModal : ArWorkspaceIntent
    object CloseAddTaskModal : ArWorkspaceIntent
    data class AddNewRequirement(
        val title: String,
        val type: ArRequirementType = ArRequirementType.REQUIREMENT,
        val summary: String = "",
        val detail: String = "",
        val status: ArRequirementStatus = ArRequirementStatus.BACKLOG,
    ) : ArWorkspaceIntent
    data class UpdateRequirement(val requirement: ArRequirementItem, val revisionNote: String) : ArWorkspaceIntent
    /** 详情页单出口保存：字段草稿（null=未改字段）+ 修订说明（仅字段改动时需要）+ 验收决定（null=未做验收操作）。 */
    data class SaveRequirementChanges(
        val requirementId: String,
        val staged: ArRequirementItem?,
        val revisionNote: String,
        val reviewDecision: ArReviewDecision?,
    ) : ArWorkspaceIntent
    data class DeleteRequirement(val requirementId: String) : ArWorkspaceIntent
    /** 打开需求抽屉 / 抽屉数据变更后，按需拉取全量详情（含修订记录）以渲染修订区与长文编辑 */
    data class LoadRequirementDetail(val requirementId: String) : ArWorkspaceIntent
    /** DONE 卡人工验收：通过（本地单用户 reviewer 固定 "user"）。 */
    data class ApproveRequirement(val requirementId: String) : ArWorkspaceIntent
    /** DONE 卡人工验收：驳回，[reason] 必填（UI 与 VM 双层守卫）。 */
    data class RejectRequirement(val requirementId: String, val reason: String) : ArWorkspaceIntent
    /** 卡内关联计划按需拉取（活跃 + 归档 + 作废，仅绑定本卡的计划）。 */
    data class LoadRequirementPlans(val requirementId: String) : ArWorkspaceIntent
    /** VM 内部副作用结果意图（Reducer 纯状态转换）。 */
    data class ReviewFinished(val requirementId: String, val success: Boolean) : ArWorkspaceIntent
    data class RequirementPlansLoaded(val requirementId: String, val plans: List<ProjectPlanItem>) : ArWorkspaceIntent

    // 6. 文档中心交互
    data class OpenDocDetail(val doc: ArDocumentItem) : ArWorkspaceIntent
    object CloseDocDetail : ArWorkspaceIntent
    object OpenDocCreateModal : ArWorkspaceIntent
    object CloseDocCreateModal : ArWorkspaceIntent
    data class AddDocument(val title: String, val category: ArDocCategory, val description: String, val content: String) : ArWorkspaceIntent
    data class DeleteDocument(val doc: ArDocumentItem) : ArWorkspaceIntent
    data class ReviseDocument(val docId: String, val content: String, val revisionNote: String) : ArWorkspaceIntent

    // 7. 会话概览手风琴与上下文压缩
    data class ToggleOverviewRow(val rowId: String) : ArWorkspaceIntent
    data class ChangeThresholdPercent(val percent: Int) : ArWorkspaceIntent
    object OpenCompactModal : ArWorkspaceIntent
    object CloseCompactModal : ArWorkspaceIntent
    object ConfirmCompact : ArWorkspaceIntent
    data class ToggleMcp(val index: Int) : ArWorkspaceIntent
    /** 打开 MCP 编辑弹窗（按服务名向内核取当前配置 JSON 进草稿） */
    data class OpenMcpEdit(val name: String) : ArWorkspaceIntent
    /** 关闭 MCP 编辑弹窗（清空草稿） */
    object CloseMcpEdit : ArWorkspaceIntent
    /** 添加 MCP 服务（标准 mcpServers JSON 文本） */
    data class AddMcp(val json: String) : ArWorkspaceIntent
    /** 提交 MCP 编辑（服务名 + 新配置 JSON 文本） */
    data class UpdateMcp(val name: String, val json: String) : ArWorkspaceIntent
    /** 删除 MCP 服务（界面已做二次确认） */
    data class DeleteMcp(val name: String) : ArWorkspaceIntent
    /** 重新检测 MCP 服务是否可用 */
    data class VerifyMcp(val name: String) : ArWorkspaceIntent
    /** 重新拉取 MCP 服务列表 */
    object RefreshMcps : ArWorkspaceIntent
    data class RemoveSkill(val index: Int) : ArWorkspaceIntent
    data class SetSkillEnabled(val name: String, val enabled: Boolean) : ArWorkspaceIntent
    data class InstallSkill(val url: String) : ArWorkspaceIntent
    object RefreshSkills : ArWorkspaceIntent
    data class ToggleRawMessage(val seq: Int) : ArWorkspaceIntent
    data class StopBgTask(val taskId: String) : ArWorkspaceIntent
    data class CancelAgentJob(val jobId: String) : ArWorkspaceIntent
    /** 打开子代理详情面板（本地态即时置 agentId；数据切片由 VM observeSubagent 流异步到达） */
    data class OpenSubagentPanel(val agentId: String) : ArWorkspaceIntent
    /** 关闭子代理详情面板 */
    object CloseSubagentPanel : ArWorkspaceIntent

    /** 打开会话子代理设置弹窗（概览子 Agent 行齿轮；数据由 VM 拉取回填） */
    object OpenSessionAgentDialog : ArWorkspaceIntent
    /** 关闭会话子代理设置弹窗 */
    object CloseSessionAgentDialog : ArWorkspaceIntent
    /** 会话内改并发上限（会话覆盖；usesDefault 首改即写覆盖） */
    data class SetSessionAgentConcurrency(val count: Int) : ArWorkspaceIntent
    /** 会话内恢复并发默认（null input 清除会话覆盖） */
    object RestoreSessionAgentConcurrencyDefault : ArWorkspaceIntent
    /** 会话内改角色覆盖（模型/推理/Key） */
    data class SetSessionAgentRole(val role: String, val input: UpdateSubagentConfigInput) : ArWorkspaceIntent
    /** 会话内选模型（保留合法推理档：新模型不支持当前档位时丢弃） */
    data class SetSessionAgentModel(val role: String, val modelId: String?) : ArWorkspaceIntent
    /** 会话内恢复角色默认（null input 清除覆盖） */
    data class RestoreSessionAgentRoleDefault(val role: String) : ArWorkspaceIntent
    /** 错误板重试：重读角色配置 */
    object ReloadSessionAgentConfigs : ArWorkspaceIntent
    /** 错误板重试：重读会话并发 */
    object ReloadSessionAgentGlobal : ArWorkspaceIntent


    // 8. 引导/欢迎页环境安装交互
    object OpenWelcomeModal : ArWorkspaceIntent
    object CloseWelcomeModal : ArWorkspaceIntent
    object StartInstallTools : ArWorkspaceIntent
    object CheckRuntimeEnvironment : ArWorkspaceIntent
    object SkipInstallAndProceed : ArWorkspaceIntent
    object RetryInstallTools : ArWorkspaceIntent

    // 9. 助理模式右侧面板（任务 / 身份 / 密码）
    data class SelectAssistantPanelTab(val tab: ArAssistantPanelTab) : ArWorkspaceIntent
    data class ToggleAssistantTaskDetail(val taskId: String) : ArWorkspaceIntent
    data class UpdateAssistantPersona(val name: String, val description: String) : ArWorkspaceIntent
    data class AddAssistantCredentialSite(val name: String, val remark: String) : ArWorkspaceIntent
    data class UpdateAssistantCredentialSite(val site: ArCredentialSite) : ArWorkspaceIntent
    data class DeleteAssistantCredentialSite(val siteId: String) : ArWorkspaceIntent
    data class AddAssistantCredential(
        val siteId: String,
        val username: String,
        val password: String,
        val remark: String,
    ) : ArWorkspaceIntent
    data class UpdateAssistantCredential(val credential: ArCredentialItem) : ArWorkspaceIntent
    data class DeleteAssistantCredential(val credentialId: String) : ArWorkspaceIntent

    // 10. 托管工作区（worktree）抽屉与会话归档
    object OpenWorktreeDrawer : ArWorkspaceIntent
    object CloseWorktreeDrawer : ArWorkspaceIntent
    data class SelectWorktreeTab(val tab: ArWorktreeTab) : ArWorkspaceIntent
    object RefreshWorktreeData : ArWorkspaceIntent
    data class RequestArchiveWorkspace(val workspaceId: String) : ArWorkspaceIntent
    object ConfirmArchiveWorkspace : ArWorkspaceIntent
    data class RequestRestoreWorkspace(val workspaceId: String) : ArWorkspaceIntent
    object ConfirmRestoreWorkspace : ArWorkspaceIntent
    object DismissWorktreeConfirm : ArWorkspaceIntent
    data class RequestCreateBranch(val workspaceId: String) : ArWorkspaceIntent
    data class UpdateBranchName(val name: String) : ArWorkspaceIntent
    object ConfirmCreateBranch : ArWorkspaceIntent
    object DismissCreateBranch : ArWorkspaceIntent
    data class CancelWorktreeOperation(val operationId: String) : ArWorkspaceIntent
    data class ToggleOperationLog(val operationId: String) : ArWorkspaceIntent
    data class RetryWorkspaceOperation(val operationId: String) : ArWorkspaceIntent
    data class EditEnvironmentScript(val text: String) : ArWorkspaceIntent
    object SaveEnvironment : ArWorkspaceIntent
    data class RunEnvironmentAction(val actionId: String) : ArWorkspaceIntent
    data class EditSettingsMaxManaged(val value: String) : ArWorkspaceIntent
    data class EditSettingsAutoCleanup(val enabled: Boolean) : ArWorkspaceIntent
    object SaveWorktreeSettings : ArWorkspaceIntent
    data class ToggleConversationPinned(val sessionId: String) : ArWorkspaceIntent
    data class ArchiveConversation(val sessionId: String) : ArWorkspaceIntent
    data class RestoreArchivedConversation(val sessionId: String) : ArWorkspaceIntent

    // 11. 交接与灾难恢复
    data class UpdateHandoffTarget(val kind: WorkspaceKind) : ArWorkspaceIntent
    data class UpdateHandoffBranchName(val name: String) : ArWorkspaceIntent
    object PreviewHandoff : ArWorkspaceIntent
    object ExecuteHandoff : ArWorkspaceIntent
    object ConfirmStopAffectedSessions : ArWorkspaceIntent
    object DismissHandoffPreview : ArWorkspaceIntent
    data class SelectRecoveryOperation(val operationId: String) : ArWorkspaceIntent
    data class SelectRecoveryStrategy(val strategy: RecoveryStrategy) : ArWorkspaceIntent
    object PreviewRecovery : ArWorkspaceIntent
    data class SelectRecoverySnapshot(val snapshotId: String) : ArWorkspaceIntent
    object ExecuteRecovery : ArWorkspaceIntent
    object DismissRecoveryPreview : ArWorkspaceIntent
}

/**
 * 依 id / providerModelId / name 三字段任一匹配，从供应商目录解析当前选中模型（与 ViewModel.findModelOption 同口径）。
 * 供 Reducer（图片门禁提示取名）与 ViewModel（modelSupportsImages 派生）共用，收敛唯一解析逻辑。
 */
internal fun resolveArModelOption(modelIdOrName: String, providers: List<ProviderConfig>): ModelOption? =
    providers.asSequence()
        .flatMap { it.models.asSequence() }
        .firstOrNull { it.id == modelIdOrName || it.providerModelId == modelIdOrName || it.name == modelIdOrName }

/**
 * 生效模型唯一解析纯函数（显示 / 发送 / 保存 / 水合共用同一口径）。
 * 候选集合为已连接供应商的启用模型，保持原顺序；当前模型按 id / providerModelId / name
 * 命中候选时规范化为其 id，空或未命中取首项；候选为空返回空串，不编造模型名。
 */
internal fun resolveArEffectiveModel(currentModel: String, providers: List<ProviderConfig>): String {
    val available = providers
        .filter { it.isConnected }
        .flatMap { it.models }
        .filter { it.isEnabled }
    if (available.isEmpty()) return ""
    if (currentModel.isBlank()) return available.first().id
    val matched = available.firstOrNull {
        it.id == currentModel || it.providerModelId == currentModel || it.name == currentModel
    }
    return (matched ?: available.first()).id
}

/**
 * 全部启用模型的推理档位菜单（模型 ID → [ReasoningMenu.derive] 结果）——合并选择器右列数据源。
 * 与 [resolveReasoningForModel] 同口径：供应商参数优先，未配置时用模型自身勾选（小写同名）；
 * 推导为空 = 该模型没有推理档位（选择器右列显示「不支持」，不展示假选项）。
 */
internal fun resolveArReasoningMenus(providers: List<ProviderConfig>): Map<String, List<String>> =
    buildMap {
        providers.filter { it.isConnected }.forEach { provider ->
            provider.models.filter { it.isEnabled }.forEach { model ->
                val providerLevels = provider.reasoningLevels.ifEmpty {
                    model.reasoningLevels.associateWith { it.lowercase() }
                }
                put(model.id, ReasoningMenu.derive(providerLevels, model.reasoningLevels))
            }
        }
    }

/**
 * 解析「当前模型对应的 API Key 选择」（纯函数，Reducer 切模型联动 / ViewModel hydrate / uiState 标签聚合共用唯一口径）：
 * 1) [persistedKey]（会话落库 key / 当前态 key）归属该模型的供应商 → 优先（含 [API_KEY_ROTATION_ID] 轮询哨兵）；
 * 2) 否则 [remembered] 命中该供应商（value null = 显式默认密钥）→ 用它；
 * 3) 否则回落该供应商默认 key（isDefault 优先，其次首个；无任何 key → null；回落不写记忆）。
 * 模型解析不到供应商时返回 null。
 */
internal fun resolveArApiKeySelection(
    modelIdOrName: String,
    providers: List<ProviderConfig>,
    remembered: Map<String, String?>,
    persistedKey: String? = null,
): String? {
    val provider = providers.firstOrNull { p ->
        p.models.any { it.id == modelIdOrName || it.providerModelId == modelIdOrName || it.name == modelIdOrName }
    } ?: return null
    val persisted = persistedKey?.takeIf { keyId ->
        keyId == API_KEY_ROTATION_ID || provider.apiKeys.any { it.id == keyId }
    }
    if (persisted != null) return persisted
    if (remembered.containsKey(provider.id)) return remembered[provider.id]
    return provider.apiKeys.firstOrNull { it.isDefault }?.id ?: provider.apiKeys.firstOrNull()?.id
}

/** 依 keyId 在供应商目录解析 key 显示名（解析不到返回 null，由显示层回落默认文案）。 */
internal fun resolveArApiKeyName(keyId: String?, providers: List<ProviderConfig>): String? =
    keyId?.let { id ->
        providers.firstNotNullOfOrNull { p -> p.apiKeys.firstOrNull { it.id == id }?.name }
    }

/**
 * 时间线条目是否承载指定 core 消息 ID（用户消息条目 id == message.id，且 [ArMessageItem.messageId] 同值；
 * 工具/过程条目按内部消息递归）。乐观气泡对齐与显示层去重共用本判据，保证「同 ID 只出现一次」。
 */
internal fun ArTimelineItem.hasMessageId(id: String): Boolean = when (this) {
    is ArTimelineItem.Message -> message.id == id || message.messageId == id
    is ArTimelineItem.Tools -> messages.any { it.id == id || it.messageId == id }
    is ArTimelineItem.Process -> items.any { it.hasMessageId(id) }
    is ArTimelineItem.Artifacts -> false
}

/**
 * 当前会话中已被 core 快照确认的乐观气泡消息 ID（出现即可从本地态撤下，信息零残留）。
 * 纯函数：只读 [ArWorkspaceUiState.optimisticUserMessages] 与当前会话的 core 时间线，
 * 由 ViewModel 据此下发 `SettleOptimisticUserMessage`（对齐本身无副作用）。
 */
internal fun ArWorkspaceUiState.settledOptimisticIds(): List<String> {
    val sessionId = currentSession?.id ?: return emptyList()
    val pending = optimisticUserMessages[sessionId].orEmpty()
    if (pending.isEmpty()) return emptyList()
    val coreItems = sessionTimeline?.takeIf { it.sessionId == sessionId }?.items.orEmpty()
    return pending.map { it.id }.filter { id -> coreItems.any { it.hasMessageId(id) } }
}

/**
 * Aero UI 单次副作用事件。
 */
sealed interface ArWorkspaceEffect {
    data class ShowToast(val message: String) : ArWorkspaceEffect
    /** 当前会话收到 BROWSER_OPENED 时的一次性宿主加载命令（url 非空才发）。 */
    data class OpenBrowserInHost(val sessionId: String, val url: String) : ArWorkspaceEffect
    companion object {
        const val COMPACT_DONE_KEY = "compact_done"
        const val COMPACT_SKIPPED_LOW_TOKENS_KEY = "compact_skipped_low_tokens"
        const val COMPACT_SKIPPED_TOO_FEW_KEY = "compact_skipped_too_few"
    }
}
