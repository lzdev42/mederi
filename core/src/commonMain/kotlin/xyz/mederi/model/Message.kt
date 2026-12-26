package xyz.mederi.domain.model

import kotlinx.serialization.Serializable
import xyz.mederi.provider.domain.model.ReasoningLevel

/**
 * 消息角色。
 *
 * 对应 Koog 的 Message.Role 枚举。
 * 注意：Koog 没有 TOOL 角色，工具调用/结果是 MessagePart，分别属于 Assistant 和 User。
 *
 * SUMMARY 是压缩标记消息：内容为 LLM 生成的 TLDR 总结。
 * 它既是对话历史的一部分（UI 可见），也是压缩节点——发给 AI 时，
 * 只发送最后一条 SUMMARY 及其之后的消息，之前的历史不进 prompt。
 */
@Serializable
enum class MessageRole {
    SYSTEM, USER, ASSISTANT, SUMMARY
}

/**
 * 消息状态。
 *
 * 这是 Mederi 的扩展字段，Koog 的 Message 没有状态概念。
 * 用于跟踪消息在 agent loop 中的处理状态。
 */
@Serializable
enum class MessageStatus {
    PROCESSING, COMPLETED, ERROR
}

/**
 * 消息内容片段。
 *
 * 对应 Koog 的 MessagePart sealed interface。
 * 一个消息可包含多个片段（如文本 + 工具调用 + 推理过程）。
 *
 * 使用 sealed class + kotlinx.serialization，序列化为 JSON 存储到 SQL data 列。
 */
@Serializable
sealed class MessagePart {

    /** 文本内容 */
    @Serializable
    data class Text(val text: String) : MessagePart()

    /** 图片附件（URL 或 base64） */
    @Serializable
    data class Image(val url: String, val mimeType: String? = null) : MessagePart()

    /** 文件附件（路径引用或数据） */
    @Serializable
    data class File(
        val path: String,
        val name: String? = null,
        val mimeType: String? = null
    ) : MessagePart()

    /** 工具调用（出现在 Assistant 消息中） */
    @Serializable
    data class ToolCall(
        val id: String? = null,
        val tool: String,
        val args: String
    ) : MessagePart()

    /**
     * 工具结果（出现在 User 消息中）——原始 JSON 真相的一部分。
     *
     * [status]/[durationMs]/[error] 补齐工具执行生命周期：
     * debug 时可直接看出"AI 断了"是 LLM 没发工具调用，还是工具执行失败/超时。
     */
    @Serializable
    data class ToolResult(
        val id: String? = null,
        val tool: String,
        val output: String,
        val isError: Boolean = false,
        val status: String? = null,
        val durationMs: Long? = null,
        val error: String? = null
    ) : MessagePart()

    /** 推理/思考过程（出现在 Assistant 消息中，对应 Koog 的 Reasoning） */
    @Serializable
    data class Reasoning(
        val content: List<String>,
        val summary: List<String>? = null,
        val encrypted: String? = null,
        val id: String? = null
    ) : MessagePart()

    /**
     * 已物化为项目文档的 artifact 引用：消息只保留引用，正文存 documents 表。
     * 新增子类型不影响旧历史 JSON 的解码（sealed 类型按类名区分）。
     */
    @Serializable
    data class DocumentRef(
        val docId: String,
        val title: String,
        val path: String,
        val mimeType: String = "text/markdown",
        val contentHash: String,
        val lineCount: Int,
        val charCount: Int,
    ) : MessagePart()
}

/**
 * 工具没有任何输出时统一使用的占位文本（对齐 opencode 的 `(no output)`）。
 *
 * 工具结果不带空串：部分 Responses 端点把空字符串 `output` 判为「缺少必填参数」直接 400，
 * 模型也分不清「工具成功但无输出」与「结果丢失」。
 */
const val EMPTY_TOOL_OUTPUT_PLACEHOLDER = "(no output)"

/**
 * 对话历史中的一条消息。
 *
 * 这是 Mederi 的存储模型，对应 Koog 的 Message sealed interface。
 * 包含 Koog Message 的核心字段，以及 Mederi 扩展的状态字段。
 *
 * 完整序列化为 JSON 存储到 SQL data 列，同时提取关键字段到独立列用于查询。
 *
 * @param id 消息唯一 ID（对应 Koog Message.id，可空）。
 * @param sessionId 所属 Session ID（Mederi 扩展，用于关联）。
 * @param role 消息角色。
 * @param parts 消息内容片段列表。
 * @param status 消息状态（Mederi 扩展）。
 * @param createdAt 创建时间，ISO 8601（从 metaInfo.timestamp 提取）。
 * @param finishReason 停止原因（仅 Assistant 消息，如 "stop"、"tool_calls"）。
 * @param totalTokens token 总数（仅 Assistant 消息，从 ResponseMetaInfo 提取）。
 * @param inputTokens 输入 token 总数，包含已读取和写入缓存的输入 token（仅 Assistant 消息）。
 * @param outputTokens 输出 token 数（仅 Assistant 消息）。
 * @param cachedTokens 缓存命中 token 数（仅 Assistant 消息，部分供应商支持）。
 * @param providerId 供应商 ID（原始消息诊断字段）。
 * @param modelId 模型 ID（原始消息诊断字段）。
 * @param agentMode Agent 模式（原始消息诊断字段）。
 * @param projectId 所属项目（原始消息诊断字段）。
 * @param durationMs LLM 请求耗时毫秒（仅 Assistant 消息；从响应创建到落库的近似值）。
 */
@Serializable
data class Message(
    val id: String? = null,
    val sessionId: String,
    val role: MessageRole,
    val parts: List<MessagePart>,
    val status: MessageStatus = MessageStatus.COMPLETED,
    val createdAt: String,
    val finishReason: String? = null,
    val totalTokens: Int? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val cachedTokens: Int? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    /** 模型显示名（AIModel.name，原始消息诊断字段）——footer 展示用 */
    val modelName: String? = null,
    /** 实际使用的推理档位（effectiveReasoningLevel，原始消息诊断字段）——footer 展示用 */
    val reasoningLevel: String? = null,
    val agentMode: String? = null,
    val projectId: String? = null,
    val durationMs: Long? = null,
    /** 本轮 Turn 产生的文件变更摘要（仅本轮最后一条 Assistant 消息持有） */
    val turnDiffSummary: xyz.mederi.tools.diff.TurnDiffSummary? = null,
    /** Core 工作轮次；同一轮内多次模型响应共享此 ID。 */
    val turnId: String? = null,
    /** null 仅表示旧历史尚无分类；新响应默认过程，正常完成才确认为最终交付。 */
    val isFinalAnswer: Boolean? = null,
    /** 输入已可靠接收，但尚未注入正在执行的模型上下文。 */
    val pendingSteering: Boolean = false,
    /** 同一工作周期的权威墙钟端点（epoch ms），与单次 LLM durationMs 区分。 */
    val workStartedAt: Long? = null,
    val workCompletedAt: Long? = null,
    /** 已接收的首次输入，等待该工作区准备成功后才能进入模型上下文。 */
    val pendingWorkspaceInput: PendingWorkspaceInput? = null,
    /** 内部系统触发消息（如跨 turn 计划批准指令）：保留在历史与 AI 视图中，不在 UI 聊天列表展示。 */
    val hiddenFromUi: Boolean = false,
    /** 供应商报告的缓存写入 token 数。null 表示未报告。 */
    val cacheWriteTokens: Int? = null,
    /** 请求发出时的供应商 API 路由，省略认证信息、查询串和片段。 */
    val providerEndpoint: String? = null,
    /** 请求使用的上游模型标识。旧记录可能只有本地配置 ID。 */
    val providerModelId: String? = null,
    /** false 表示只保留了中断前的输出。null 为旧记录。 */
    val modelRequestCompleted: Boolean? = null,
    /** 发出请求时的供应商名称，供历史用量展示。 */
    val providerName: String? = null,
    /** 发出请求时用于匹配 models.dev 的供应商标识。 */
    val modelsDevKey: String? = null,
    /**
     * 本轮实际注入系统提示词的已激活 skill 名（按注入顺序，已按 enabled 过滤）。
     * null = 旧历史未记录该字段；空列表 = 当轮没有挂载任何 skill；非空 = 挂载清单。
     * 唯一来源 = TurnExecutor 的 enabledActiveSkills 结果，与系统提示词同源。
     */
    val activeSkills: List<String>? = null,
    /** 本次请求实际解析使用的 API Key ID（ApiKeyResolver.resolve 结果；轮询="__rotate__"；null=未记录或默认 key）。 */
    val apiKeyId: String? = null,
    /** 内部请求用途。null 为正常对话。 */
    val modelRequestPurpose: String? = null,
)

/** 与用户消息同一条历史记录持久化。密钥只保存选择的 ID。 */
@Serializable
data class PendingWorkspaceInput(
    val workspaceId: String,
    val agentMode: AgentMode,
    val aiModel: AIModel?,
    val reasoningLevel: ReasoningLevel?,
    val apiKeyId: String?,
)
