package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

/**
 * 用户消息图片附件展示模型（[ChatBlock.File] 投影）。
 * [url] 为 base64 data URI（剪贴板图片）或远程 URL（历史消息）；缩略图经 InkImage 渲染。
 */
@Immutable
data class ArUserImageAttachment(
    val name: String,
    val url: String,
)

/**
 * Aero UI 核心主视图
 */
enum class ArScreenRoute {
    WELCOME,
    HOME,
    WORKSPACE,
    BOARD
}

/**
 * 顶栏交互模式：对话（Chat）vs Agent 任务工程
 */
enum class ArAppMode {
    CHAT,
    AGENT
}

/**
 * 独立对话数据模型（用于首页最近对话或纯对话模式）
 */
@Immutable
data class ArChatItem(
    val id: String,
    val title: String,
    val lastMessage: String,
    val updatedAt: String = "刚刚"
)

/**
 * 运行时工具依赖安装状态
 */
enum class ArToolInstallStatus(val label: String) {
    READY("已就绪"),
    MISSING("未安装"),
    INSTALLING("安装中"),
    FAILED("安装失败")
}

/**
 * 运行时工具依赖项模型
 */
@Immutable
data class ArRuntimeToolItem(
    val id: String,
    val name: String,
    val tag: String,
    val description: String,
    val recommendedVersion: String,
    val status: ArToolInstallStatus
)

/**
 * 运行时环境引导安装阶段
 */
enum class ArInstallStage(val label: String) {
    IDLE("等待开始"),
    DOWNLOADING("正在下载安装程序..."),
    PERMISSION("等待系统管理员提权..."),
    INSTALLING("正在安装工具链组件..."),
    CHECKING("正在校验环境连通性..."),
    READY("工作环境已就绪"),
    FAILED("部分工具安装失败")
}

/**
 * 需求看板条目类型：需求（feature / 业务逻辑）vs 缺陷（bug：症状与复现步骤）
 */
enum class ArRequirementType(val label: String) {
    REQUIREMENT("需求"),
    BUG("缺陷")
}

/**
 * 需求看板状态枚举（八值，含与 core 对齐的 NONE；泳道归列由 ArBoardColumn 单独映射）
 */
enum class ArRequirementStatus(val label: String) {
    BACKLOG("待处理"),
    IN_PROGRESS("进行中"),
    IN_REVIEW("待验证"),
    BLOCKED("受阻"),
    FAILED("失败"),
    DONE("已完成"),
    VOIDED("作废"),
    NONE("无状态"),
}

/**
 * 项目文档资产分类枚举
 */
enum class ArDocCategory(val id: String, val label: String) {
    ALL("all", "全部"),
    GUIDELINE("guideline", "规范"),
    SPEC("spec", "方案"),
    DELIVERABLE("deliverable", "交付物"),
    PLAN("plan", "执行计划"),
    LOG("log", "记录")
}

/**
 * 项目文档修订记录模型
 *
 * 对应真契约的「目录即真理源」`docs/<分类>/<docId>/v*.md + meta.json` 中的单条修订记录；
 * 内存侧以 [ArDocumentItem.versions] 数组模拟（索引 0 = v1，展示倒序由 UI 自行处理）。
 * [author] 为作者字符串快照（会话名 / 「手动」/ 「Mederi」），不是会话引用：
 * 关联会话被删除后，历史记录仍可读。
 */
@Immutable
data class ArDocumentRevision(
    val version: Int,
    val time: String,
    val author: String,
    val note: String,
)

/**
 * 项目文档资产模型
 */
@Immutable
data class ArDocumentItem(
    val id: String,
    val title: String,
    val category: ArDocCategory,
    val sessionTitle: String = "主会话",
    val time: String = "昨天",
    val author: String = "Mederi",
    val description: String = "",
    val content: String = "",
    /** 人类可读 docId（磁盘目录名语义，如 "2026-11-29-hostbridge-rfc"）；跨工作区唯一，供修订/查版本定位 */
    val docId: String = "",
    /** 当前版本号（= [versions] 最后一条的 version） */
    val currentVersion: Int = 1,
    /** 修订记录（内存模拟 v*.md + meta.json；索引 0 = v1） */
    val versions: List<ArDocumentRevision> = emptyList(),
    /** 执行计划投影条目专用：SPEC 附录内容（空串 = 无附录） */
    val specAppendix: String = ""
)

/**
 * 计划注册表条目（项目级「计划真理源」内存表项）
 *
 * 项目内全部执行计划的登记记录（含历史/终态），是 PLAN 分类文档条目的投影源：
 * [xyz.mederi.ui.aeroui.data.ArRepository.listProjectPlans] 全量返回，
 * [ArDocumentItem] 的 PLAN 投影条目由 [toDocumentItem] 派生（合并进 observeDocuments 流）。
 *
 * [status] 取值：PENDING_APPROVAL / APPROVED / IN_PROGRESS / DONE / VOIDED
 * （非终态 = PENDING_APPROVAL / APPROVED / IN_PROGRESS，供活跃计划尾部契约使用）。
 * [updatedAt] 为相对时间展示串，[epochMillis] 为排序真理源。
 * [specAppendix] 为批准后的 SPEC 内容（未批准为空串 = 无附录），
 * 批准动作由 resolvePlanApproval 挂载并追加 [versions] 修订记录。
 */
@Immutable
data class ArPlanRegistryItem(
    /** 计划 ID（如 "plan-1"） */
    val id: String,
    /** 计划标题 */
    val title: String,
    /** 状态串：PENDING_APPROVAL / APPROVED / IN_PROGRESS / DONE / VOIDED */
    val status: String,
    /** 一句话摘要 */
    val summary: String = "",
    /** 创建会话名快照（作者展示串，非会话引用） */
    val author: String = "Mederi",
    /** 相对时间展示串 */
    val updatedAt: String = "刚刚",
    /** 投影文档 docId（人类可读 YYYY-MM-DD-短名，跨工作区唯一） */
    val docId: String = "",
    /** 计划正文（PLAN 投影条目的 content） */
    val content: String = "",
    /** 批准后的 SPEC 内容（未批准为空串 = 无附录） */
    val specAppendix: String = "",
    /** 修订记录（内存模拟 v*.md + meta.json；索引 0 = v1） */
    val versions: List<ArDocumentRevision> = emptyList(),
    /** 当前版本号（= [versions] 最后一条的 version） */
    val currentVersion: Int = 1,
    /** 排序真理源（epoch 毫秒；[updatedAt] 展示串由其派生） */
    val epochMillis: Long = 0L,
) {
    /** 派生 PLAN 分类文档投影条目（文档列表 UI 直接消费，无需单独存储） */
    fun toDocumentItem(): ArDocumentItem = ArDocumentItem(
        id = "doc-plan-$id",
        title = title,
        category = ArDocCategory.PLAN,
        sessionTitle = author,
        time = updatedAt,
        author = "Mederi",
        description = summary,
        content = content,
        docId = docId,
        currentVersion = currentVersion,
        versions = versions,
        specAppendix = specAppendix,
    )
}

/**
 * 工作区/项目数据模型
 */
@Immutable
data class ArWorkspaceItem(
    val id: String,
    val name: String,
    val path: String,
    val hint: String = "",
    val branch: String = "main",
    val branches: List<String> = listOf(branch),
    val sandboxMode: String = "full",
    val planApprovalMode: String = "auto",
    val apiKey: String = "default",
    val model: String = "",
    val reasoning: String = "HIGH",
    val totalRequirements: Int = 0,
    val completedRequirements: Int = 0,
    /** 项目绑定目录缺失标志（目录守卫）：磁盘目录不存在时为 true，UI 须显式提示而非静默降级 */
    val directoryMissing: Boolean = false
)

/**
 * 会话类型（MVI 数据模型区）
 *
 * - [WORK]：工作模式会话，挂载于具体工作区（projectId 指向工作区），面向任务工程与交付；
 * - [ASSISTANT_MAIN]：助理模式主聊，全局唯一常驻（projectId 为空串，不挂工作区），是用户与助理的默认入口；
 * - [ASSISTANT_SIDE]：助理模式旁聊，可存在多个，用于"给人看"的话题分流（projectId 为空串，不挂工作区）。
 *
 * 读取边界（单向）：助理模式可读工作模式的记录，工作模式不能读助理记录
 * （该规则当前仅作 KDoc 约定，落 core 层时实现）。
 * 跨会话记忆由 Koog 向量插件提供（AI 视角全可见），不改变会话粒度的 API 粒度。
 */
@Immutable
enum class ArSessionType {
    WORK,
    ASSISTANT_MAIN,
    ASSISTANT_SIDE
}

/**
 * 会话行状态（左栏状态圆点与扫光用，互斥单值）。
 *
 * - [Working]：正在干活（运行中 / 子代理在跑）；
 * - [WaitingUser]：在等用户（挂起提问 / 待批计划 / 待批执行批准）；
 * - [Error]：出错；
 * - [Unread]：空闲且有未读（有更新但还没看过）；
 * - [Idle]：空闲已读。
 */
@Immutable
enum class ArSessionState {
    Idle,
    Unread,
    Working,
    WaitingUser,
    Error
}

/**
 * 会话数据模型
 */
@Immutable
data class ArSessionItem(
    val id: String,
    val projectId: String,
    val title: String,
    val updatedAt: String,
    /** 所属项目名（首页「最近会话」跨项目展示「[项目名] 会话名」用；单工作区视图为 null） */
    val projectName: String? = null,
    /** updatedAt 的毫秒原始值（epoch）：跨项目排序 / 相对时间派生用（0 = 无真实时间戳） */
    val updatedAtMillis: Long = 0L,
    val statusText: String = "运行中",
    val isRunning: Boolean = false,
    val tokenUsage: String = "184.2k",
    val maxTokens: String = "1.08M",
    val usedPercent: Int = 17,
    /** 会话类型：工作会话 / 助理主聊 / 助理旁聊（详见 [ArSessionType]） */
    val type: ArSessionType = ArSessionType.WORK,
    val hasUnread: Boolean = false,
    /** 会话行状态（互斥单值，见 [ArSessionState]）：圆点颜色与行扫光按它走 */
    val sessionState: ArSessionState = ArSessionState.Idle,
    /** 会话级输入框配置（与 Core Conversation 同构） */
    val modelId: String? = null,
    val thinkingLevel: String? = null,
    val apiKeyId: String? = null,
    val draftText: String = "",
    /**
     * 会话级计划审批策略（"auto"/"manual"；null = 未设置，由会话级 ?: 工作区级兜底）。
     * Core 侧存于 [xyz.mederi.core.contract.models.Conversation.agent]（AgentMode 名称），
     * 经 [xyz.mederi.ui.aeroui.data.ArCoreProjection] 的 `toArPlanApproval()` 投影。
     */
    val planApprovalMode: String? = null,
    /** 会话是否置顶（core Conversation.pinned）；左栏置顶排序与置顶标记用 */
    val pinned: Boolean = false,
    /** 会话归档时间（core Conversation.archivedAt，ISO 串；null = 未归档） */
    val archivedAt: String? = null,
) {
    /** 兼容旧字段：是否助理模式主聊（由 [type] 派生，禁止再单独赋值） */
    val isMainChat: Boolean
        get() = type == ArSessionType.ASSISTANT_MAIN
}

/**
 * 需求看板条目模型
 *
 * 看板只记录两类产品事项：[ArRequirementType.REQUIREMENT]（需求：feature / 业务逻辑，
 * [detail] 描述功能逻辑）与 [ArRequirementType.BUG]（缺陷：[detail] 描述症状与复现步骤）。
 *
 * [summary] 为一行摘要（卡片与 open-items 提示词后缀使用）；[detail] 为长文详情
 * （不进提示词后缀，仅 [xyz.mederi.ui.aeroui.data.ArRepository.getRequirementDetail] 全量返回）。
 *
 * [createdAt] / [updatedAt] 为 epoch 毫秒（[createdAt] 创建后不变），
 * 展示串 [createdAtLabel] / [updatedAtLabel] 由数据层按相对时间策略派生。
 */
@Immutable
data class ArRequirementItem(
    val id: String,
    val projectId: String,
    val type: ArRequirementType = ArRequirementType.REQUIREMENT,
    val title: String,
    val summary: String = "",
    val detail: String = "",
    val status: ArRequirementStatus,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val createdAtLabel: String = "",
    val updatedAtLabel: String = "",
    /**
     * 修订记录（审计追踪，**只读**：AI 只提供修订说明，修订行由数据层自动 append）。
     * 观察流（observeRequirements）是概要，不携带本字段（空）；仅 getRequirementDetail 返回全量。
     */
    val revisions: List<ArRequirementRevision> = emptyList(),
    /** 人工验收结果（null = 未审批）；观察流概要与详情均携带，供看板徽标 / 抽屉操作区渲染。 */
    val review: ArRequirementReview? = null,
    /** 卡片汇报（append-only）；观察流概要不带汇报，仅 getRequirementDetail 返回全量。 */
    val reports: List<ArRequirementReport> = emptyList(),
    /** 会话处理痕迹（按 sessionId 合并）；观察流概要不带痕迹，仅 getRequirementDetail 返回全量。 */
    val sessionRecords: List<ArRequirementSessionRecord> = emptyList(),
)

/** 人工验收投影：[status] 用 core 原值 APPROVED / REJECTED，未知值由 UI 按未审批处理。 */
@Immutable
data class ArRequirementReview(
    val status: String,
    val reviewer: String,
    val reviewedAt: String,
    val rejectionReason: String? = null,
)

/** 卡片汇报条目（直接改动无计划也留下结果）；[createdAt] 为 core 原文 ISO-8601 时间串。 */
@Immutable
data class ArRequirementReport(
    val title: String,
    val content: String,
    val createdAt: String,
    val sessionId: String? = null,
)

/** 会话处理痕迹条目：[roles] 为 core `SessionRole` 枚举名列表（MAINTAINED_INFO / PROCESSED_TASK）。 */
@Immutable
data class ArRequirementSessionRecord(
    val sessionId: String,
    val title: String,
    val roles: List<String>,
    val updatedAt: Long,
)

/**
 * 看板条目的单次修订记录（[ArRequirementItem.revisions] 元素，照 [ArDocumentRevision] 门禁范式）。
 *
 * [createdAt] 为 epoch 毫秒唯一真理源，[createdAtLabel] 为展示期派生的相对时间串；
 * [changedFields] 为数据层比对旧/新自动派生的变更字段名（title/summary/detail/status/type 子集）。
 */
@Immutable
data class ArRequirementRevision(
    val revisionNote: String,
    val createdAt: Long,
    val createdAtLabel: String,
    val changedFields: List<String> = emptyList(),
)

/**
 * Agent 运行状态枚举
 */
enum class ArAgentStatus {
    RUNNING,
    SUCCESS,
    FAILED,
    CANCELLED
}

/**
 * Agent 运行模型
 */
@Immutable
data class ArAgentJob(
    val id: String,
    val name: String,
    val role: String,
    val status: ArAgentStatus = ArAgentStatus.RUNNING,
    val description: String = "",
    val durationText: String = "",
    val resultSummary: String = "",
    val tokensUsed: String = ""
)

@Immutable
data class ArAgentDispatchItem(val id: String, val name: String, val role: String)

sealed interface ArSubagentEvent {
    @Immutable
    data class Dispatched(val agents: List<ArAgentDispatchItem>) : ArSubagentEvent

    @Immutable
    data class Reported(val agent: ArAgentJob) : ArSubagentEvent
}

/**
 * 后台运行任务模型
 */
@Immutable
data class ArBgTaskItem(
    val id: String,
    val title: String,
    val pid: String,
    val status: String = "running",
    val duration: String = "12s",
    val logSnippet: String = ""
)

/**
 * 计划子步骤模型
 */
@Immutable
data class ArSubtaskOverview(
    val index: Int,
    val name: String,
    val status: String = "pending",
    val hasSpec: Boolean = false
)

/**
 * 计划概览模型
 */
@Immutable
data class ArPlanOverviewItem(
    val id: String,
    val title: String,
    /** core 原状态字符串（PENDING / APPROVED / IN_PROGRESS / COMPLETED / VOIDED 等），展示层再映射文案 */
    val status: String = "PENDING",
    /** 同 ID 内容修订版本，1 = 首次生成 */
    val version: Int,
    val subtasks: List<ArSubtaskOverview> = emptyList(),
    val createdAt: Long? = null,
)

/**
 * 待办事项模型
 */
@Immutable
data class ArTodoItem(
    val id: String,
    val content: String,
    val status: String = "pending" // completed, in_progress, pending, failed
)

/** MCP 服务最近一次可用性检测结果（UNCHECKED = 从未检测）。 */
enum class ArMcpStatus { UNCHECKED, OK, FAILED }

/**
 * MCP 服务项模型
 *
 * [toolsCount] 为 null 表示从未检测出工具数——渲染层不得补 0 伪装成「0 个工具」。
 * [status] 只反映最近一次检测；[lastError] 仅在失败时有值。
 */
@Immutable
data class ArMcpItem(
    val name: String,
    val enabled: Boolean,
    val toolsCount: Int? = null,
    val summary: String,
    val status: ArMcpStatus = ArMcpStatus.UNCHECKED,
    val lastError: String? = null,
    /** 服务停用（连接失败自动停用，全局生效；仅手动重新检测恢复）。渲染层据此显示红色「无法使用」。 */
    val unavailable: Boolean = false,
)

/** MCP 编辑草稿：打开编辑弹窗时由 ViewModel 取回该服务当前配置 JSON 后写入。 */
@Immutable
data class ArMcpEditDraft(
    val name: String,
    val json: String,
)

/**
 * Skill 技能模型
 */
@Immutable
data class ArSkillItem(
    val name: String,
    val desc: String,
    /** 禁用项仍在列表展示（可恢复），仅样式弱化；提示词目录按 false 过滤。 */
    val enabled: Boolean = true,
    /** 官方同步安装的技能：禁止卸载，仅可禁用。 */
    val builtin: Boolean = false,
)

/**
 * 原始消息审计模型
 */
@Immutable
data class ArRawMessageItem(
    val seq: Int,
    val role: String,
    val time: String,
    val tokens: String,
    val json: String
)

/**
 * 文档产物展示模型（[xyz.mederi.util.ParsedArtifact] 直映）
 *
 * 流式态由外层 [ArMessageItem.isStreaming] 承载（未闭合 + 流式中 = 未完成，由 isCompleted 表达），不重复存。
 */
@Immutable
data class ArArtifactItem(
    val identifier: String,
    val title: String,
    val type: String,
    val content: String,
    val isCompleted: Boolean,
    val lineCount: Int,
    val charCount: Int,
)

/**
 * 已物化项目文档的卡面引用：正文不随消息下发，reader 按 [projectId] + [docId] 读取。
 * [path] 只用于桌面展示，不作为远端读取依据。
 */
@Immutable
data class ArDocumentRef(
    val projectId: String,
    val docId: String,
    val title: String,
    val path: String,
    val mimeType: String,
    val lineCount: Int,
    val charCount: Int,
)

/**
 * 对话消息展示模型
 */
@Immutable
data class ArMessageItem(
    val id: String,
    val isUser: Boolean,
    val authorName: String,
    /** 供应商显示名（来自 ChatMessage.providerName）；空 = 旧历史未记录，footer 只显示模型名 */
    val providerName: String = "",
    /** 本轮注入系统提示词的 skill 名（来自 ChatMessage.activeSkills；空 = 无挂载/旧历史，footer 不显示 skill 段） */
    val activeSkills: List<String> = emptyList(),
    val content: String,
    val timestamp: String = "10:24",
    val isTimelineEvent: Boolean = false,
    val interaction: ArConversationInteraction? = null,
    val subagentEvent: ArSubagentEvent? = null,
    val turnId: String? = null,
    val isFinalAnswer: Boolean? = null,
    val toolCall: ToolCallUi? = null,
    val isStreaming: Boolean = false,
    /** 推理条目标记（ChatBlock.Reasoning 投影；渲染走 ArReasoningRow 折叠行而非普通气泡） */
    val isReasoning: Boolean = false,
    /** 推理活跃中（流式中且推理块是消息最后一个内容块）；驱动「深度思考中...」文案与高亮 */
    val isReasoningActive: Boolean = false,
    val turnDiffSummary: TurnDiffSummaryUi? = null,
    /** 独立文档产物（[xyz.mederi.util.ArtifactParser] 解析自 assistant 文本；非 null 时 content 留空、渲染走 ArArtifactCard） */
    val artifact: ArArtifactItem? = null,
    /** 已物化项目文档卡（来自 ChatBlock.Document；非 null 时 content 留空、渲染走 ArDocumentCard） */
    val document: ArDocumentRef? = null,
    /** 所属 core 消息 id（[id] 形如 "${messageId}_${blockId}" 无法拆解，直存供意图链路使用） */
    val messageId: String? = null,
    /** 用户消息图片附件（[ChatBlock.File] 图片块投影；缩略图渲染，默认空 = 无图片） */
    val userImages: List<ArUserImageAttachment> = emptyList(),
    /** 用户消息粘贴大文本卡（自 [content] 的 `<pasted_text>` 标签解析；content 已剥离标签，卡片化展示） */
    val userPastedTexts: List<PastedTextAttachment> = emptyList(),
)
