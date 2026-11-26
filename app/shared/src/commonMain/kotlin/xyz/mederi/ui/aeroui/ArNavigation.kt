package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.core.contract.models.TurnDiffSummaryUi
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction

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
 * 需求看板状态枚举
 */
enum class ArRequirementStatus(val label: String) {
    BACKLOG("待处理"),
    IN_PROGRESS("进行中"),
    IN_REVIEW("待验证"),
    DONE("已完成")
}

/**
 * 项目文档资产分类枚举
 */
enum class ArDocCategory(val id: String, val label: String) {
    ALL("all", "全部"),
    GUIDELINE("guideline", "规范"),
    SPEC("spec", "方案"),
    DELIVERABLE("deliverable", "交付物"),
    LOG("log", "记录")
}

/**
 * 项目文档资产模型
 */
@Immutable
data class ArDocumentItem(
    val id: String,
    val title: String,
    val category: ArDocCategory,
    val pinned: Boolean = false,
    val sessionTitle: String = "主会话",
    val time: String = "昨天",
    val author: String = "Mederi",
    val description: String = "",
    val content: String = ""
)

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
    val model: String = "nex-n2.6",
    val reasoning: String = "HIGH",
    val totalRequirements: Int = 0,
    val completedRequirements: Int = 0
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
 * 会话数据模型
 */
@Immutable
data class ArSessionItem(
    val id: String,
    val projectId: String,
    val title: String,
    val updatedAt: String,
    val statusText: String = "运行中",
    val isRunning: Boolean = false,
    val tokenUsage: String = "184.2k",
    val maxTokens: String = "1.08M",
    val usedPercent: Int = 17,
    /** 会话类型：工作会话 / 助理主聊 / 助理旁聊（详见 [ArSessionType]） */
    val type: ArSessionType = ArSessionType.WORK,
    val hasUnread: Boolean = false,
    /** 会话级输入框配置（与 Core Conversation 同构） */
    val modelId: String? = null,
    val thinkingLevel: String? = null,
    val apiKeyId: String? = null,
    val draftText: String = "",
    /** [Core需改动] 会话级计划审批策略，当前 Core Conversation 尚无该字段 */
    val planApprovalMode: String? = null,
) {
    /** 兼容旧字段：是否助理模式主聊（由 [type] 派生，禁止再单独赋值） */
    val isMainChat: Boolean
        get() = type == ArSessionType.ASSISTANT_MAIN
}

/**
 * 需求看板条目模型
 */
@Immutable
data class ArRequirementItem(
    val id: String,
    val projectId: String,
    val title: String,
    val status: ArRequirementStatus,
    val category: String = "方案",
    val sessionTitle: String = "主会话",
    val updatedAt: String = "今天 10:25",
    val description: String = ""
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
    val status: String = "in_progress",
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

/**
 * MCP 服务项模型
 */
@Immutable
data class ArMcpItem(
    val name: String,
    val enabled: Boolean,
    val toolsCount: Int,
    val summary: String
)

/**
 * Skill 技能模型
 */
@Immutable
data class ArSkillItem(
    val name: String,
    val desc: String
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
 * 对话消息展示模型
 */
@Immutable
data class ArMessageItem(
    val id: String,
    val isUser: Boolean,
    val authorName: String,
    val content: String,
    val timestamp: String = "10:24",
    val isTimelineEvent: Boolean = false,
    val interaction: ArConversationInteraction? = null,
    val subagentEvent: ArSubagentEvent? = null,
    val turnId: String? = null,
    val isFinalAnswer: Boolean? = null,
    val toolCall: ToolCallUi? = null,
    val isStreaming: Boolean = false,
    val turnDiffSummary: TurnDiffSummaryUi? = null,
)
