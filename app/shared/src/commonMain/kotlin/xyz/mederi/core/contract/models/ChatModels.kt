package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

enum class ConversationStatus {
    Idle,
    Working,
    WaitingUser,
    Error
}

@Serializable
data class Conversation(
    val id: String,
    val projectId: String?,
    val title: String,
    val status: ConversationStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val parentConversationId: String? = null,
    /** 会话绑定的模型 ID（来自 session.model.id）。点开会话时用于回填输入框模型选择。 */
    val modelId: String? = null,
    /** 会话绑定的供应商 ID（来自 session.model.providerID）。 */
    val modelProvider: String? = null,
    /**
     * 会话实际使用的推理档位（仅回显 core session.reasoningLevel——send 时 core 写回的诊断记录）。
     * **不是** UI 推理档位的真理源：显示与发送一律经 ReasoningMenu.resolve 推导（模型记忆 > 默认档）。
     */
    val thinkingLevel: String? = null,
    /** 会话绑定的 Agent ID（来自 session.agent）。点开会话时回填 Agent 选择。 */
    val agent: String? = null,
    /** 会话绑定的 API Key ID（来自 session.apiKeyId）。点开会话时回填输入框 key 选择；null = 用该供应商默认 key。 */
    val apiKeyId: String? = null,
    /** 会话挂载目录（来自 session.location.directory）。用于本地按项目子目录分组。 */
    val directory: String? = null,
    /** 会话草稿文本（来自 session.draftText）；切换会话时回填输入框。 */
    val draftText: String? = null,
    val workspaceId: String? = null,
    val associatedWorktreeId: String? = null,
    val archivedAt: String? = null,
    val pinned: Boolean = false,
    /** 会话类型：core SessionType.name 透传（"WORK"/"ASSISTANT_MAIN"/"ASSISTANT_SIDE"）；null = 旧版本（UI 按普通会话兜底）。 */
    val sessionType: String? = null,
    /**
     * 会话最后已读消息时间（epoch 毫秒；0 = 从未读过/旧快照无此字段）。
     * 由 core sessions.last_read_at 投影，列表 hasUnread = !isRunning && lastReadAt < updatedAt。
     * 默认值保证旧 server 负载/旧构造点向后兼容（不崩溃、不伪造已读时间）。
     */
    val lastReadAt: Long = 0L
)

enum class ChatRole { User, Assistant, System, Summary }

@Serializable
data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: ChatRole,
    val blocks: List<ChatBlock>,
    val createdAt: Long,
    val completedAt: Long?,
    val parentMessageId: String?,
    val model: String?,
    val agent: String?,
    val isStreaming: Boolean = false,
    val error: String? = null,
    /** 模型显示名（AIModel.name）——assistant 消息 footer 展示 */
    val modelName: String? = null,
    /** 供应商显示名（发出请求时的 Provider.name）——assistant 消息 footer 展示；null = 旧历史未记录 */
    val providerName: String? = null,
    /** Agent 模式（APPROVAL/AUTONOMOUS）——assistant 消息 footer 展示 */
    val agentMode: String? = null,
    /** 实际使用的推理档位（reasoningLevel 名称）——assistant 消息 footer 展示 */
    val thinkingLevel: String? = null,
    /** LLM 请求耗时毫秒（assistant 消息）——footer 展示 */
    val durationMs: Long? = null,
    /**
     * 本轮实际注入系统提示词的已激活 skill 名（按注入顺序，已按 enabled 过滤）。
     * null = 旧历史未记录；空列表 = 当轮无挂载；非空 = 挂载清单。
     */
    val activeSkills: List<String>? = null,
    /** 本轮 Turn 产生的文件变更摘要（assistant 消息底部展示） */
    val turnDiffSummary: TurnDiffSummaryUi? = null,
    /** Core 分配的工作轮次 ID；同一工作中的插话和模型响应共享此 ID。 */
    val turnId: String? = null,
    /** Core 确认的最终交付；null 仅用于兼容没有交付标记的旧历史。 */
    val isFinalAnswer: Boolean? = null,
    /** 已持久化但尚未注入模型的用户输入。 */
    val pendingSteering: Boolean = false,
    /** Core 工作墙钟端点；运行时只有起点，真正结束后固定终点。 */
    val workStartedAt: Long? = null,
    val workCompletedAt: Long? = null,
    /** 内部系统触发消息（如跨 turn 计划批准指令）：保留在历史与 AI 视图中，UI 不渲染。 */
    val hiddenFromUi: Boolean = false,
)

/**
 * 单个文件的变更统计摘要（UI 契约模型）。
 */
@Serializable
data class FileDiffSummaryUi(
    val path: String,
    val status: String,
    val additions: Int,
    val deletions: Int
)

/**
 * 单次 Turn 的全部文件变更聚合摘要（UI 契约模型）。
 */
@Serializable
data class TurnDiffSummaryUi(
    val files: List<FileDiffSummaryUi> = emptyList(),
    val totalAdditions: Int = 0,
    val totalDeletions: Int = 0
)

/**
 * 消息内容块。多态序列化（kotlinx 默认 "type" 判别字段），可跨进程传输
 * （server → wasmJs 浏览器）。
 */
@Serializable
sealed class ChatBlock {
    abstract val id: String

    @Serializable
    data class Text(
        override val id: String,
        val text: String,
    ) : ChatBlock()

    @Serializable
    data class Reasoning(
        override val id: String,
        val text: String,
    ) : ChatBlock()

    @Serializable
    data class ToolCall(
        override val id: String,
        val name: String,
        val state: ToolCallState,
    ) : ChatBlock()

    @Serializable
    data class File(
        override val id: String,
        val name: String,
        val url: String,
        val mimeType: String?,
    ) : ChatBlock()

    @Serializable
    data class Diff(
        override val id: String,
        val filePath: String,
        val before: String,
        val after: String,
    ) : ChatBlock()

    /**
     * 已物化的项目文档引用：正文不在消息里，reader 必须按 [projectId] + [docId] 走项目级 API 读取。
     * [path] 仅用于桌面端展示，不作为远端读取依据。
     */
    @Serializable
    data class Document(
        override val id: String,
        val projectId: String,
        val docId: String,
        val title: String,
        val path: String,
        val mimeType: String,
        val lineCount: Int,
        val charCount: Int,
    ) : ChatBlock()

    @Serializable
    data class Unknown(
        override val id: String,
        val type: String,
    ) : ChatBlock()
}

@Serializable
sealed class ToolCallState {
    @Serializable
    data class Pending(
        val input: Map<String, String> = emptyMap(),
    ) : ToolCallState()

    @Serializable
    data class Running(
        val input: Map<String, String> = emptyMap(),
    ) : ToolCallState()

    @Serializable
    data class Completed(
        val input: Map<String, String> = emptyMap(),
        val output: String,
    ) : ToolCallState()

    @Serializable
    data class Failed(
        val input: Map<String, String> = emptyMap(),
        val error: String,
    ) : ToolCallState()
}

/**
 * 展平后的工具调用展示模型（ViewModel 预计算，View 零逻辑）。
 *
 * @param target 核心目标参数单行摘要（文件路径 / 命令等），由 ViewModel 从 input 键探测得出
 */
@Serializable
data class ToolCallUi(
    val id: String,
    val name: String,
    val state: ToolCallState,
    val target: String? = null,
    val isFailed: Boolean = false,
)

/**
 * 契约层全局事件类型。
 */
enum class CoreEventType {
    SESSION_CREATED,
    SESSION_UPDATED,
    MESSAGE_DELTA,
    MESSAGE_COMPLETED,
    MESSAGE_ERROR,
    TOOL_CALLED,
    TOOL_RESULT,

    /** 模型步骤已登记，messageId 是请求 ID，sessionId 是账本所属会话。 */
    LLM_REQUEST_STARTED,
    /** 供应商返回的用量已写入同一请求记录。 */
    LLM_REQUEST_COMPLETED,
    QUESTION_REQUESTED,
    EXECUTION_APPROVAL_REQUESTED,
    EXECUTION_APPROVAL_RESOLVED,
    SANDBOX_SETTINGS_CHANGED,
    QUESTION_RESOLVED,
    PLAN_APPROVAL_REQUESTED,
    PLAN_APPROVAL_RESOLVED,
    /** 与 core EventType.PLAN_VOID_REQUESTED 同名对齐（EnumMirrorContractTest 锁死）。 */
    PLAN_VOID_REQUESTED,
    PLAN_PROGRESS,

    /**
     * 会话 todo 列表更新（update_todo 工具 / Plan 子任务投影共用）。
     * payload: todos = List<TodoItem> 的 JSON（key 统一为 "todos"）。快照 todos 无状态整体替换。
     */
    TODO_UPDATED,

    /**
     * 环境态状态事件（不改变会话状态机、不落库）：供应商限流重试等"正在发生但不是
     * 业务结果"的事实。payload: scope/code/message/attempt/maxAttempts。
     * UI 据此在状态栏显示"重试中"；会话 status 仍为 Working，不进 Error。
     */
    STATUS,

    /**
     * 浏览器任务事件。payload: taskId / status / browser（后端名称）/ step / thought / message。
     * UI 据此展开浏览器面板（browser=="jcef" 时自动展开 JCEF 窗口）。
     */
    BROWSER_TASK_STARTED,
    BROWSER_TASK_STEP,
    BROWSER_TASK_COMPLETED,
    BROWSER_TASK_ERROR,
    BROWSER_TASK_STOPPED,

    /**
     * 浏览器任务 LLM 流式增量事件（与 core EventType.BROWSER_TASK_REASONING_DELTA 同名对齐，
     * EnumMirrorContractTest 锁死两侧枚举名集合相等，必须两侧同时加）。
     * payload: taskId / step? / kind("reasoning"|"text") / content(增量文本)。
     */
    BROWSER_TASK_REASONING_DELTA,

    /**
     * 内置浏览器打开请求（展示用，非自动化）。payload: url；sessionId = 用户可见会话。
     * reducer no-op（dock 切换是 UI 本地副作用，经 ViewModel 事件收集器处理）。
     */
    BROWSER_OPENED,

    /**
     * 子代理生命周期事件（与 core EventType 同名对齐）。sessionId = 父会话 ID。
     * payload：STARTED = agentId/role/modelId/modelName/reasoningLevel/task/briefing?；
     * COMPLETED/ERROR/STOPPED = agentId。UI 子代理面板消费。
     */
    SUBAGENT_STARTED,
    SUBAGENT_PROGRESS,
    SUBAGENT_COMPLETED,
    SUBAGENT_ERROR,
    SUBAGENT_STOPPED,
    SUBAGENT_DISCARDED,

    /**
     * 后台任务生命周期事件（与 core EventType.BACKGROUND_TASK_* 同名对齐，EnumMirrorContractTest
     * 锁死两侧枚举名集合相等，必须两侧同时加）。语义：STARTED = 后台命令/定时器已启动；
     * COMPLETED = 正常完成；ERROR = 失败/超时；STOPPED = 被用户/AI 主动停止。
     * payload: taskId/taskType(command|timer)/status(command|timer)/command?/description?/
     * pid?/exitCode?/output?(截断 ~4000 字符)/startedAt/completedAt?。UI 后台任务面板消费。
     */
    BACKGROUND_TASK_STARTED,
    BACKGROUND_TASK_COMPLETED,
    BACKGROUND_TASK_ERROR,
    BACKGROUND_TASK_STOPPED,

    /**
     * 会话 skill 激活（与 core EventType.SKILL_ACTIVATED 同名对齐，EnumMirrorContractTest
     * 锁死两侧枚举名集合相等，必须两侧同时加）。payload: skillName / activeSkills（最新列表的 JSON）。
     * UI 据此刷新会话激活 skill 列表。
     */
    SKILL_ACTIVATED,

    /**
     * 会话 skill 卸载（与 core EventType.SKILL_DEACTIVATED 同名对齐）。
     * payload: skillName / activeSkills（最新列表的 JSON）。
     */
    SKILL_DEACTIVATED,

    // ==========================================
    // Worktree 工作区与会话元数据事件 (D05)
    // ==========================================
    WORKSPACE_CHANGED,
    WORKSPACE_OPERATION_UPDATED,
    CONVERSATION_ARCHIVE_CHANGED,
    CONVERSATION_PIN_CHANGED,
    // D06：需求看板变更（core 侧 EventType.REQUIREMENTS_CHANGED 镜像，枚举名须一致——MederiModelMapper
    // 按 valueOf(event.type.name) 映射；payload = { projectId }，sessionId = 发起会话或空串）
    REQUIREMENTS_CHANGED,
    /** MCP 域变更（core 侧 EventType.MCP_CHANGED 镜像，payload = serverName / change）。 */
    MCP_CHANGED
}

/**
 * 契约层会话/系统事件。
 */
@Serializable
data class CoreEvent(
    val type: CoreEventType,
    val sessionId: String,
    val messageId: String? = null,
    val payload: Map<String, String> = emptyMap(),
    val timestamp: String = ""
)

/**
 * 用户粘贴的大段文本项。
 */
@Serializable
data class PastedTextAttachment(
    val id: String,
    val index: Int,
    val text: String,
    val lineCount: Int,
    val charCount: Int
)

/**
 * 待发送图片项。
 */
@Serializable
data class ImageAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val bytes: ByteArray,
    val base64DataUrl: String,
    val width: Int = 0,
    val height: Int = 0
) {
    override fun equals(other: Any?): Boolean = other is ImageAttachment &&
        id == other.id && name == other.name && mimeType == other.mimeType && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * id.hashCode() + bytes.contentHashCode()
}
