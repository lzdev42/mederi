package xyz.mederi.ui.aeroui.data

import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanVoidRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.SubagentBlock
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.currentTimeMillis
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.ArUserImageAttachment
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArSubtaskOverview
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.ArAgentDispatchItem
import xyz.mederi.ui.aeroui.ArSubagentEvent
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.projectArConversationTimeline
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArPlanVoidOutcome
import xyz.mederi.ui.aeroui.settings.toArPlanApproval
import xyz.mederi.ui.common.ParsedEventMessage
import xyz.mederi.ui.common.PLAN_CREATION_TOOL_NAMES
import xyz.mederi.ui.common.parseEventMessage
import xyz.mederi.ui.common.planCallIdentity
import xyz.mederi.ui.common.toToolCallUi
import xyz.mederi.util.ArtifactParser
import xyz.mederi.util.PromptComposer
import xyz.mederi.util.TimeFormatter
import kotlin.time.Instant

/**
 * 真实 [xyz.mederi.core.contract.AiCore] 契约模型 → ArUI 展示模型的纯投影器（无状态、无副作用）。
 *
 * 投影规则与 Fake 演示语义对齐，保证 View / ViewModel 零改动：
 * - [Conversation] → [ArSessionItem]：会话列表行（标题 / 状态 / 相对时间 / 输入框回填字段）；
 * - [ChatMessage] → [List]<[ArMessageItem]>：**一个消息按 blocks 拆成多个 Ar 条目**——
 *   正文/推理/工具调用各自成条，
 *   时间线分组由 [xyz.mederi.ui.aeroui.projectArConversationTimeline] 按块 id 处理；
 * - [ConversationSnapshot] → [ArConversationRun]：运行态 + 错误反馈；
 * - [SubagentState] → [ArAgentJob]：子代理卡片。
 *
 * 诚实数据原则：core 未提供的字段不造假（无数据的装饰字段留 ArUI 数据类默认值或显示 "-"）。
 */

// ─────────────────────── 会话列表行 ───────────────────────

/**
 * [Conversation] → [ArSessionItem]。
 *
 * - updatedAt：相对时间串（"刚刚 / N 分钟前 / N 小时前 / N 天前"，由 [formatSessionRelativeTime] 派生），
 *   由 [formatSessionRelativeTime] 派生（侧栏展示文本）；
 * - statusText / isRunning：由 [ConversationStatus] 派生（Working → "运行中" / true；
 *   WaitingUser → "等待批准" / false；Error → "错误" / false；Idle → "空闲"）；
 * - tokenUsage / maxTokens / usedPercent：会话列表行不渲染 token 概览（概览面板另有真数据源），
 *   保持数据类默认（不编造用量）；
 * - modelId / thinkingLevel / apiKeyId / draftText：core 会话绑定字段直传（输入框回填用）；
 * - projectName：调用方传入的所属项目名（跨项目展示用），默认 null（单工作区视图不携带）；
 *   updatedAtMillis：[Conversation.updatedAt] epoch 毫秒直传（跨项目排序 / 相对时间派生用）；
 * - hasUnread：真值派生 = 非运行中 且 最后已读时间早于会话最后更新时间（最新消息时间口径）。
 *   运行中不依赖已读时间（有未产出结果的在途轮次，恒按活跃处理）；lastReadAt 缺省 0 = 从未读过。
 */
internal fun Conversation.toArSessionItem(
    nowMillis: Long = currentTimeMillis(),
    projectName: String? = null,
): ArSessionItem {
    return ArSessionItem(
        id = id,
        projectId = projectId ?: "",
        title = title,
        updatedAt = formatSessionRelativeTime(updatedAt, nowMillis),
        projectName = projectName,
        updatedAtMillis = updatedAt,
        statusText = when (status) {
            ConversationStatus.Working -> "运行中"
            ConversationStatus.WaitingUser -> "等待批准"
            ConversationStatus.Error -> "错误"
            // Idle 无法从契约区分「已完成/空闲」（无消息计数字段），统一显示空闲——不编造
            ConversationStatus.Idle -> "空闲"
        },
        isRunning = status == ConversationStatus.Working,
        // 未读接真：core sessions.last_read_at（DTO 默认 0 = 从未读过）与会话最后更新时间比较；
        // 运行中会话恒不算未读（在途轮次由活跃态表达，不依赖已读位）。
        hasUnread = status != ConversationStatus.Working && lastReadAt < updatedAt,
        // 互斥状态（优先级由 ConversationStatus 单值天然保证：待决定 > 报错 > 进行中 > 未读 > 空闲）
        sessionState = when (status) {
            ConversationStatus.Working -> xyz.mederi.ui.aeroui.ArSessionState.Working
            ConversationStatus.WaitingUser -> xyz.mederi.ui.aeroui.ArSessionState.WaitingUser
            ConversationStatus.Error -> xyz.mederi.ui.aeroui.ArSessionState.Error
            ConversationStatus.Idle ->
                if (lastReadAt < updatedAt) xyz.mederi.ui.aeroui.ArSessionState.Unread
                else xyz.mederi.ui.aeroui.ArSessionState.Idle
        },
        tokenUsage = "0",
        maxTokens = "-",
        usedPercent = 0,
        type = sessionType.toArSessionType(),
        // 计划审批档位：agent 存 AgentMode 名称（"APPROVAL"/"AUTONOMOUS"）→ ArUI "manual"/"auto"；
        // null/未知 → null（保持可空诚实，由会话级 ?: 工作区级兜底），杜绝 core 模式下审批选择永远回落 local
        planApprovalMode = agent.toArPlanApproval(),
        modelId = modelId,
        thinkingLevel = thinkingLevel,
        apiKeyId = apiKeyId,
        draftText = draftText ?: "",
        pinned = pinned,
        archivedAt = archivedAt,
    )
}

/**
 * core 透传的会话类型字符串 → ArUI [ArSessionType] 映射。
 *
 * "ASSISTANT_MAIN" / "ASSISTANT_SIDE" 走助理域；其余（"WORK" / null / 未知值）兜底 [ArSessionType.WORK]，
 * 不崩溃、不丢类型信息（诚实数据原则）。
 */
internal fun String?.toArSessionType(): ArSessionType = when (this) {
    "ASSISTANT_MAIN" -> ArSessionType.ASSISTANT_MAIN
    "ASSISTANT_SIDE" -> ArSessionType.ASSISTANT_SIDE
    else -> ArSessionType.WORK
}

/** 会话/消息相对时间（中文口径）。 */
internal fun formatSessionRelativeTime(epochMillis: Long, nowMillis: Long): String {
    val minutes = (nowMillis - epochMillis).coerceAtLeast(0L) / 60_000L
    return when {
        minutes < 1L -> "刚刚"
        minutes < 60L -> "$minutes 分钟前"
        minutes < 60L * 24L -> "${minutes / 60L} 小时前"
        else -> "${minutes / 60L / 24L} 天前"
    }
}

/** 需求/文档条目相对时间（同 [formatSessionRelativeTime] 口径；真仓储看板投影使用）。 */
internal fun formatRelativeTime(epochMillis: Long, nowMillis: Long): String =
    formatSessionRelativeTime(epochMillis, nowMillis)

// ─────────────────────── 消息时间线 ───────────────────────

/**
 * 快照消息列表 → ArUI 消息条目列表（顺序展平，不分组——分组是
 * [xyz.mederi.ui.aeroui.projectArConversationTimeline] 的职责）。
 *
 * 拆分规则：
 * - 用户消息（含 File 附件文本）：正文一条（isUser=true）；
 * - 纯 `<event_message>` 用户消息（子代理唤醒事件）：解析为 [xyz.mederi.ui.aeroui.ArSubagentEvent]
 *   （Dispatched/Reported）挂到独立条目，不冒充人类用户消息；
 * - Assistant 消息按块拆分：
 *   - [ChatBlock.Reasoning] → 折叠行条目（isReasoning=true；活跃态 isReasoningActive 透传——
 *     流式中且推理块是最后一个内容块时活跃，被正文/工具接续后转「已思考」，时间线折叠为过程）；
 *   - [ChatBlock.Text] → 正文条目（非空文本才生成）；
 *   - [ChatBlock.ToolCall] → 工具条目（toolCall 非 null、content 空），
 *     经 [toToolCallUi] 填 target / isFailed；
 *   - [ChatBlock.File] → 追加到用户正文条目（图片附件）；
 *   - [ChatBlock.Document] → 独立文档卡条目（content 空，不走 ArtifactParser）；
 *   - [ChatBlock.Diff] / [ChatBlock.Unknown] → 首版不展示（core 当前不产生用户可见形态）。
 * - 挂起交互卡（pendingQuestion / pendingPlanApproval / pendingExecutionApprovals）：
 *   各自独立条目插在**对应 toolCall 条目之后**（ask_user / write_plan / 申请权限的工具），
 *   没有可匹配的工具条目时才尾部兜底；core 有 pending 才有卡。
 * - ask_user 恢复卡：无内存挂起时，**最后一条可见消息**里的无结果 ask_user 从工具入参
 *   questions JSON 恢复成答题卡（未被回答/拒绝 + 仍是最后一条内容 + 会话不在运行中）；
 *   用户在其后发过消息即视为作废，不出卡。
 * - `hiddenFromUi` 的系统触发消息跳过（core 约定 UI 不渲染）。
 * - 空角色（Summary 压缩标记）跳过。
 */
internal fun projectArMessages(snapshot: ConversationSnapshot): List<ArMessageItem> {
    val projected = buildList<ArMessageItem> {
    for (message in snapshot.messages) {
        if (message.hiddenFromUi) continue
        when (message.role) {
            ChatRole.User -> addAll(projectUserMessage(message, snapshot))
            ChatRole.Assistant -> addAll(projectAssistantMessage(message, snapshot))
            ChatRole.System, ChatRole.Summary -> {}
        }
    }
    }
    val pendingInteractions = buildList<ArMessageItem> {
    // 挂起交互卡：内存有 pending 用内存真相；没有时按历史最后一条未答 ask_user 恢复。
    val liveQuestion = snapshot.pendingQuestion ?: recoverPendingQuestion(snapshot)
    liveQuestion?.let { question ->
        add(
            ArMessageItem(
                id = "question_${question.id}",
                isUser = false,
                authorName = "Mederi",
                content = "",
                timestamp = "",
                interaction = ArConversationInteraction.Question(question),
            ),
        )
    }
    val pendingPlan = snapshot.pendingPlanApproval
    if (pendingPlan != null) {
        val recorded = snapshot.planApprovals.firstOrNull { it.id == pendingPlan.id } ?: pendingPlan
        add(
            ArMessageItem(
                id = "plan_${recorded.id}",
                isUser = false,
                authorName = "Mederi",
                content = "",
                timestamp = "",
                interaction = ArConversationInteraction.Plan(recorded),
            ),
        )
    }
    snapshot.pendingExecutionApprovals
        .filter { it.conversationId == snapshot.conversation.id }
        .distinctBy { it.id }
        .forEach { request ->
            add(
                ArMessageItem(
                    id = "execution_${request.id}",
                    isUser = false,
                    authorName = "Mederi",
                    content = "",
                    timestamp = "",
                    interaction = ArConversationInteraction.Execution(request),
                ),
            )
        }
    // 作废请求：待批与已解决都出卡（跨会话重开仍能看到「已作废 / 已保留 / 已失效」一行）；
    // 结果态在此按快照一次算定，投影后各处只读 outcome，不重复推导。
    val activeVoidPlanIds = snapshot.planApprovals
        .asSequence()
        .filter { it.status.trim().uppercase() !in TERMINAL_PLAN_STATUSES }
        .map { it.id }
        .toSet()
    snapshot.planVoidRequests
        .distinctBy { it.planId }
        .forEach { request ->
            add(
                ArMessageItem(
                    id = "plan_void_${request.planId}",
                    isUser = false,
                    authorName = "Mederi",
                    content = "",
                    timestamp = "",
                    interaction = ArConversationInteraction.PlanVoid(
                        request = request,
                        outcome = resolvePlanVoidOutcome(request, activeVoidPlanIds),
                    ),
                ),
            )
        }
    }

    // 交互卡锚到触发它的工具调用之后；只在没有匹配工具时保留尾部兜底。
    val result = projected.toMutableList()
    pendingInteractions.forEach { card ->
        val anchor = when (val interaction = card.interaction) {
            is ArConversationInteraction.Question -> projected.indexOfLast {
                it.toolCall?.name == ASK_USER_TOOL && it.toolCall.state.hasNoResult()
            }
            is ArConversationInteraction.Plan -> projected.indexOfLast {
                it.toolCall?.let { tool -> matchesPlanTool(tool, interaction.request) } == true
            }
            is ArConversationInteraction.Execution -> projected.indexOfLast {
                it.toolCall?.name == interaction.request.toolName && it.toolCall.isPendingLike()
            }
            is ArConversationInteraction.PlanVoid -> projected.indexOfLast {
                it.toolCall?.name == VOID_PLAN_TOOL &&
                    it.toolCall.state.inputOrEmpty()["planId"] == interaction.request.planId
            }
            else -> -1
        }
        if (anchor >= 0) result.add(result.indexOf(projected[anchor]) + 1, card) else result.add(card)
    }
    return result
}

private const val ASK_USER_TOOL = "ask_user"
private const val VOID_PLAN_TOOL = "void_plan"
private val TERMINAL_PLAN_STATUSES = setOf("COMPLETED", "VOIDED")

/** 作废请求最终态（唯一判定处）：PENDING 且计划仍在待批集合 → 待批；否则已失效；终态按 status 映射。 */
private fun resolvePlanVoidOutcome(
    request: PlanVoidRequest,
    activePlanIds: Set<String>,
): ArPlanVoidOutcome = when (request.status.trim().uppercase()) {
    "PENDING" -> if (request.planId in activePlanIds) ArPlanVoidOutcome.PENDING else ArPlanVoidOutcome.EXPIRED
    "APPROVED" -> ArPlanVoidOutcome.VOIDED
    "REJECTED" -> ArPlanVoidOutcome.RETAINED
    else -> ArPlanVoidOutcome.EXPIRED
}

/** ask_user 入参 questions 是 JSON 数组字符串；反解用 kotlinx.serialization，未知字段忽略。 */
private val askArgsJson = Json { ignoreUnknownKeys = true }

/** ask_user 拒绝回答时工具返回的固定原文（见 core AskUserTool）。 */
private const val ASK_DECLINED_RESULT = "User declined to answer the questions."

@Serializable
private data class AskAnswerEntry(val questionId: String, val answers: List<String> = emptyList())

@Serializable
private data class AskResultPayload(
    val answers: List<AskAnswerEntry> = emptyList(),
    val declined: Boolean = false,
    val declineReason: String? = null,
)

/**
 * 已有结果的 ask_user 工具调用 → 只读问答卡条目（已回答 / 已拒绝）。
 *
 * - 题目：反解入参 `questions` JSON（与待答恢复同一套解析）；解析失败或空 → 不出卡（不造数据，工具行照旧）。
 * - 拒绝：结果原文为旧拒绝句 [ASK_DECLINED_RESULT]，或结构化拒绝结果（`declined=true`，可带 `declineReason`）
 *   → declined 卡（不展示选项内容，透传拒绝原因）。
 * - 回答：结果 `{answers:[{questionId, answers:[…]}]}` 按 questionId 对齐题目顺序；解析失败 → 不出卡。
 * - 卡 id 由工具条目标识派生：快照重投影稳定不变；紧跟在该工具条目之后（可见卡切开过程块）。
 */
private fun ChatBlock.ToolCall.toArAnsweredQuestionItem(message: ChatMessage): ArMessageItem? {
    if (name != ASK_USER_TOOL) return null
    val completed = state as? ToolCallState.Completed ?: return null
    val questionsJson = completed.input["questions"]?.takeIf { it.isNotBlank() } ?: return null
    val questions = runCatching {
        askArgsJson.decodeFromString(ListSerializer(QuestionRequest.Question.serializer()), questionsJson)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    val output = completed.output.trim()
    val legacyDeclined = output == ASK_DECLINED_RESULT
    val payload = if (legacyDeclined) null else runCatching {
        askArgsJson.decodeFromString(AskResultPayload.serializer(), output)
    }.getOrNull()
    if (!legacyDeclined && payload == null) return null
    val declined = legacyDeclined || payload?.declined == true
    val declineReason = if (declined) payload?.declineReason?.takeIf { it.isNotBlank() } else null
    val answers: List<List<String>> = if (declined) {
        emptyList()
    } else {
        val entries = payload?.answers ?: return null
        questions.map { q -> entries.filter { it.questionId == q.id }.flatMap { it.answers } }
    }
    return ArMessageItem(
        id = "question_answered_$id",
        isUser = false,
        authorName = "Mederi",
        content = "",
        timestamp = TimeFormatter.formatShortTime(message.createdAt),
        messageId = message.id,
        interaction = ArConversationInteraction.Question(
            request = QuestionRequest(
                id = "q_answered_$id",
                conversationId = message.conversationId,
                questions = questions,
            ),
            answers = answers,
            declined = declined,
            declineReason = declineReason,
        ),
    )
}

/**
 * 「没有结果」= 既未被回答也未被拒绝：Completed（有结果）/ Failed（执行失败）之外的展示态
 * 都是无结果（Pending / Running，后续新增的 Interrupted 也属于这一类）。
 */
private fun ToolCallState.hasNoResult(): Boolean =
    this !is ToolCallState.Completed && this !is ToolCallState.Failed

/** 各展示态都携带工具入参；统一提取，避免 as? 链漏分支。 */
private fun ToolCallState.inputOrEmpty(): Map<String, String> = when (this) {
    is ToolCallState.Pending -> input
    is ToolCallState.Running -> input
    is ToolCallState.Completed -> input
    is ToolCallState.Failed -> input
}

/**
 * 重启/切回后的 ask_user 恢复判定（用户 2026-12-14 拍板）：
 * 1. 内存没有同一挂起提问（有内存真相时只用内存卡，防双卡）；
 * 2. 会话不在运行中（运行中由内存 requester 驱动，恢复卡派生 id 提交会失败）；
 * 3. 该 ask_user 没有结果，且它仍是会话最后一条内容——其后没有任何可见用户消息/助手内容。
 *    用户在其后发过消息 → 该提问视为作废，不出卡。
 *
 * 问题本体不新增存储：直接反解工具调用入参的 questions JSON；解析失败降级不出卡、不崩。
 */
private fun recoverPendingQuestion(snapshot: ConversationSnapshot): QuestionRequest? {
    if (snapshot.pendingQuestion != null) return null
    if (snapshot.conversation.status == ConversationStatus.Working) return null
    val visible = snapshot.messages.filterNot {
        it.hiddenFromUi || it.role == ChatRole.System || it.role == ChatRole.Summary
    }
    val last = visible.lastOrNull() ?: return null
    if (last.role != ChatRole.Assistant) return null
    val call = last.blocks.filterIsInstance<ChatBlock.ToolCall>()
        .lastOrNull { it.name == ASK_USER_TOOL && it.state.hasNoResult() } ?: return null
    val questionsJson = call.state.inputOrEmpty()["questions"]?.takeIf { it.isNotBlank() } ?: return null
    val questions = runCatching {
        askArgsJson.decodeFromString(ListSerializer(QuestionRequest.Question.serializer()), questionsJson)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    return QuestionRequest(
        // id 由工具条目标识派生：快照重投影稳定不变，提交时足以定位这张卡（core 按最新无结果调用认领）。
        id = "q_recovered_${call.id}",
        conversationId = snapshot.conversation.id,
        questions = questions,
    )
}

/** 工具仍在跑或只有历史入参（Pending）时，交互卡才锚到它；已完成工具不代表挂起请求。 */
private fun ToolCallUi.isPendingLike(): Boolean =
    state is ToolCallState.Running || state is ToolCallState.Pending

/** 优先 planId，其次 title（失败调用无身份，不参与锚定）。 */
private fun matchesPlanTool(tool: ToolCallUi, plan: PlanApprovalRequest): Boolean {
    if (tool.name !in PLAN_CREATION_TOOL_NAMES) return false
    val (id, title) = planCallIdentity(tool.state)
    if (!id.isNullOrBlank()) return id == plan.id
    return !title.isNullOrBlank() && title == plan.title
}

/** 用户消息 → Ar 条目（正文 + 图片附件 + `<event_message>` 子代理事件拆分）。 */
private fun projectUserMessage(
    message: ChatMessage,
    snapshot: ConversationSnapshot?,
): List<ArMessageItem> = buildList {
    val textBlocks = message.blocks.filterIsInstance<ChatBlock.Text>().filter { it.text.isNotBlank() }
    val eventOnly = textBlocks.isNotEmpty() && textBlocks.all { parseEventMessage(it.text) != null }
    if (eventOnly) {
        // 纯子代理唤醒事件：不冒充人类用户消息，投影为时间线事件条目
        textBlocks.forEach { block ->
            val parsed = parseEventMessage(block.text) ?: return@forEach
            add(
                ArMessageItem(
                    id = "${message.id}_${block.id}",
                    isUser = false,
                    authorName = "Mederi",
                    content = "",
                    timestamp = TimeFormatter.formatShortTime(message.createdAt),
                    turnId = message.turnId,
                    subagentEvent = parsed.toArSubagentEvent(),
                ),
            )
        }
        return@buildList
    }
    val files = message.blocks.filterIsInstance<ChatBlock.File>()
    val hasVisibleContent = textBlocks.isNotEmpty() || files.isNotEmpty()
    if (!hasVisibleContent) return@buildList
    // 图片附件投影（缩略图）：ChatBlock.File 图片块（剪贴板图片 url 为 base64 data URI，历史为远程 URL）
    val userImages = files.filter { it.mimeType?.startsWith("image/") == true }
        .map { ArUserImageAttachment(name = it.name, url = it.url) }
    // 正文剥离 <pasted_text> 标签（避免气泡显示原始 XML），粘贴大文本卡片化展示
    val joinedText = textBlocks.joinToString("\n\n") { it.text.trim() }
    val parsed = PromptComposer.parse(joinedText)
    add(
        ArMessageItem(
            id = message.id,
            isUser = true,
            authorName = "You",
            content = parsed.instruction,
            timestamp = TimeFormatter.formatShortTime(message.createdAt),
            turnId = message.turnId,
            isStreaming = message.isStreaming,
            messageId = message.id,
            userImages = userImages,
            userPastedTexts = parsed.pastedTexts,
        ),
    )
}

/** Assistant 消息 → Ar 条目（按 blocks 展平：推理 / 正文 / 工具）。 */
private fun projectAssistantMessage(
    message: ChatMessage,
    snapshot: ConversationSnapshot?,
): List<ArMessageItem> {
    val items = buildList {
    for ((blockIndex, block) in message.blocks.withIndex()) {
        when (block) {
            is ChatBlock.Text -> if (block.text.isNotBlank()) {
                // <mederi artifact> 标签解析：导言 / 文档卡 / 后记各自成条；无标签时原样单条。
                // 流式中实时统计来自解析器（正文行数/字数），落成紧凑自描述标签后统计改取属性。
                val parsed = ArtifactParser.parse(block.text, isStreaming = message.isStreaming)
                if (parsed.artifact == null) {
                    add(
                        ArMessageItem(
                            id = "${message.id}_${block.id}",
                            isUser = false,
                            authorName = message.modelName ?: "",
                            providerName = message.providerName.orEmpty(),
                            activeSkills = message.activeSkills.orEmpty(),
                            content = block.text,
                            timestamp = TimeFormatter.formatShortTime(message.createdAt),
                            turnId = message.turnId,
                            isFinalAnswer = message.isFinalAnswer,
                            isStreaming = message.isStreaming,
                            turnDiffSummary = null,
                            messageId = message.id,
                        ),
                    )
                } else {
                    val artifact = parsed.artifact
                    if (parsed.preamble.isNotBlank()) {
                        add(
                            ArMessageItem(
                                id = "${message.id}_${block.id}_pre",
                                isUser = false,
                                authorName = message.modelName ?: "",
                                providerName = message.providerName.orEmpty(),
                                activeSkills = message.activeSkills.orEmpty(),
                                content = parsed.preamble,
                                timestamp = TimeFormatter.formatShortTime(message.createdAt),
                                turnId = message.turnId,
                                isFinalAnswer = message.isFinalAnswer,
                                isStreaming = false,
                                turnDiffSummary = null,
                                messageId = message.id,
                            ),
                        )
                    }
                    add(
                        ArMessageItem(
                            id = "${message.id}_${block.id}_doc",
                            isUser = false,
                            authorName = message.modelName ?: "",
                            providerName = message.providerName.orEmpty(),
                            activeSkills = message.activeSkills.orEmpty(),
                            content = "",
                            timestamp = TimeFormatter.formatShortTime(message.createdAt),
                            turnId = message.turnId,
                            isFinalAnswer = message.isFinalAnswer,
                            isStreaming = message.isStreaming,
                            turnDiffSummary = null,
                            // 项目归属优先取标签自描述 projectId；旧标签没有时回退会话快照（子代理面板无快照留空）。
                            document = ArDocumentRef(
                                projectId = artifact.projectId?.takeIf { it.isNotBlank() }
                                    ?: snapshot?.conversation?.projectId.orEmpty(),
                                docId = artifact.docId.orEmpty(),
                                title = artifact.title,
                                path = artifact.url.orEmpty(),
                                mimeType = "text/markdown",
                                lineCount = artifact.lineCount,
                                charCount = artifact.charCount,
                            ),
                            messageId = message.id,
                        ),
                    )
                    if (parsed.postscript.isNotBlank()) {
                        add(
                            ArMessageItem(
                                id = "${message.id}_${block.id}_post",
                                isUser = false,
                                authorName = message.modelName ?: "",
                                providerName = message.providerName.orEmpty(),
                                activeSkills = message.activeSkills.orEmpty(),
                                content = parsed.postscript,
                                timestamp = TimeFormatter.formatShortTime(message.createdAt),
                                turnId = message.turnId,
                                isFinalAnswer = message.isFinalAnswer,
                                isStreaming = message.isStreaming,
                                turnDiffSummary = null,
                                messageId = message.id,
                            ),
                        )
                    }
                }
            }

            is ChatBlock.Reasoning -> if (block.text.isNotBlank()) {
                // 无推理阶段自身起终点，不伪造耗时；活跃态：
                // 流式中且推理块是最后一个内容块（Reasoning/Text/ToolCall）才活跃，
                // 被正文/工具接续后转「已思考」。
                val isReasoningActive = message.isStreaming && blockIndex == message.blocks.indexOfLast {
                    it is ChatBlock.Reasoning || it is ChatBlock.Text || it is ChatBlock.ToolCall
                }
                add(
                    ArMessageItem(
                        id = "${message.id}_${block.id}_reasoning",
                        isUser = false,
                        authorName = message.modelName ?: "",
                        providerName = message.providerName.orEmpty(),
                        activeSkills = message.activeSkills.orEmpty(),
                        content = block.text,
                        timestamp = TimeFormatter.formatShortTime(message.createdAt),
                        turnId = message.turnId,
                        isStreaming = message.isStreaming,
                        isReasoning = true,
                        isReasoningActive = isReasoningActive,
                    ),
                )
            }

            is ChatBlock.ToolCall -> {
                val toolUi = toToolCallUi(block, snapshot)
                add(
                    ArMessageItem(
                        id = "${message.id}_${block.id}",
                        isUser = false,
                        authorName = message.modelName ?: "",
                        providerName = message.providerName.orEmpty(),
                        activeSkills = message.activeSkills.orEmpty(),
                        content = "",
                        timestamp = TimeFormatter.formatShortTime(message.createdAt),
                        turnId = message.turnId,
                        isFinalAnswer = if (message.isFinalAnswer == true && block === message.blocks.lastOrNull()) message.isFinalAnswer else null,
                        toolCall = toolUi,
                        isStreaming = message.isStreaming,
                        messageId = message.id,
                    ),
                )
                // 派发卡只认已完成的 SPAWN 调用；
                // 紧跟对应工具条目就地出卡（不做跨消息聚合）。
                block.toArDispatchItem(message)?.let { add(it) }
                // 已答/已拒的 ask_user 就地补一张只读问答卡（未答的挂起卡另在 projectArMessages 里挂）。
                block.toArAnsweredQuestionItem(message)?.let { add(it) }
            }

            is ChatBlock.Document -> {
                // id 只绑 docId：流式块 → 完成态替换时块索引/消息 id 可能变化，卡不能因此丢掉重挂载。
                add(
                    ArMessageItem(
                        id = "document_${block.docId}",
                        isUser = false,
                        authorName = message.modelName ?: "",
                        providerName = message.providerName.orEmpty(),
                        activeSkills = message.activeSkills.orEmpty(),
                        content = "",
                        timestamp = TimeFormatter.formatShortTime(message.createdAt),
                        turnId = message.turnId,
                        isFinalAnswer = message.isFinalAnswer,
                        isStreaming = message.isStreaming,
                        messageId = message.id,
                        document = ArDocumentRef(
                            projectId = block.projectId,
                            docId = block.docId,
                            title = block.title,
                            path = block.path,
                            mimeType = block.mimeType,
                            lineCount = block.lineCount,
                            charCount = block.charCount,
                        ),
                    ),
                )
            }

            is ChatBlock.File, is ChatBlock.Diff, is ChatBlock.Unknown -> {}
        }
    }
    }
    // Diff 摘要挂在消息的最后一个可见条目上（文档卡 / 后记 / 正文均可承载），
    // 不再只认纯正文气泡——否则以 artifact 文档卡收尾的交付消息会把 Diff 卡整个弄丢。
    val summary = message.turnDiffSummary?.takeIf { it.files.isNotEmpty() } ?: return items
    if (items.isEmpty()) return items
    return items.dropLast(1) + items.last().copy(turnDiffSummary = summary)
    // 全空 blocks（纯中间工具结果消息）：跳过——blocks 循环天然不产生条目
}

// ─────────────────────── 运行态 / 错误反馈 ───────────────────────

/**
 * 快照 → [ArConversationRun]（isRunning + 两态扫光信号 + 错误反馈）。
 *
 * - isRunning：`conversation.status == Working`（会话状态/停止按钮口径，与扫光解耦）；
 * - 扫光两态：isAwaitingResponse = isRunning && 快照 awaitingModelResponse（等待模型首个输出），
 *   isCompacting = 快照 compactionRunning（上下文压缩；直通，不受 isRunning 约束）——
 *   压缩态覆盖等待态，共用同一个流尾标签；不再按子代理集合/时间线末项猜测；
 * - feedback：`errorMessage != null` 时生成（id 用 core `errorId`，无则用会话 id + "-error"）；
 *   `errorIsStreamInterrupted` 直传（继续按钮依据）；
 * - statusHint 是过程态（限流重试中），不进 feedback，仅 isRunning 时随 run 带上（重试横幅数据源）。
 */
internal fun projectArConversationRun(
    snapshot: ConversationSnapshot,
    dismissedFeedbackIds: Set<String> = emptySet(),
): ArConversationRun {
    val isRunning = snapshot.conversation.status == ConversationStatus.Working
    val error = snapshot.errorMessage
    val feedback = if (error != null) {
        val id = snapshot.errorId ?: "${snapshot.conversation.id}-error"
        if (id in dismissedFeedbackIds) null else {
            ArConversationFeedback(
                id = id,
                summary = error,
                diagnostic = snapshot.errorDiagnostic ?: "",
                isStreamInterrupted = snapshot.errorIsStreamInterrupted,
            )
        }
    } else null
    return ArConversationRun(
        isRunning = isRunning,
        isAwaitingResponse = isRunning && snapshot.awaitingModelResponse,
        isCompacting = snapshot.compactionRunning,
        // statusHint 仅在工作态有意义（turn 推进即被 core 清除；防御性按 isRunning 收敛，
        // 防 Idle/Error 快照残留提示串驱动横幅误显）
        statusHint = snapshot.statusHint?.takeIf { isRunning && it.isNotBlank() },
        feedback = feedback,
    )
}

// ─────────────────────── 子代理 ───────────────────────

/**
 * [SubagentState] → [ArAgentJob]。
 *
 * - status：RUNNING→RUNNING；COMPLETED→SUCCESS；ERROR→FAILED；STOPPED/其他→CANCELLED；
 * - name：无独立名称，用 role + 短 id；
 * - durationText：startedAt/completedAt（ISO）解析差值秒；解析失败空串（卡片自会隐藏）；
 * - resultSummary：COMPLETED 用任务摘要（outputText 首行截断）；FAILED/STOPPED 用 errorMessage；
 * - tokensUsed：core 无子代理独立 token 计数，空串（卡片 reportMetricOrNull 隐藏）。
 */
internal fun SubagentState.toArAgentJob(): ArAgentJob {
    val agentStatus = when (status) {
        "RUNNING" -> ArAgentStatus.RUNNING
        "COMPLETED" -> ArAgentStatus.SUCCESS
        "ERROR" -> ArAgentStatus.FAILED
        else -> ArAgentStatus.CANCELLED
    }
    return ArAgentJob(
        id = agentId,
        name = task.lineSequence().firstOrNull { it.isNotBlank() }?.take(40) ?: agentId,
        role = role,
        status = agentStatus,
        description = briefing.orEmpty(),
        durationText = formatSubagentDuration(startedAt, completedAt),
        resultSummary = when (agentStatus) {
            ArAgentStatus.SUCCESS ->
                outputText?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(80) ?: ""
            ArAgentStatus.FAILED, ArAgentStatus.CANCELLED ->
                errorMessage ?: ""
            else -> ""
        },
        tokensUsed = "",
    )
}

// ─────────────────────── 会话概览快照 ───────────────────────

/**
 * 快照 + 冷数据 → [ArSessionOverviewSnapshot]（会话概览面板）。
 *
 * - usedTokens：[ConversationSnapshot.contextUsedTokens]（与自动压缩触发同源）；
 * - maxTokens：快照无会话级模型上下文窗口（模型选择域另管），**0 = 无数据**（面板显示 "0k / 0k"——
   [Core需改动] 后续 core 带出再升级）；
 * - requestCount / cacheHitPercent：[ConversationSnapshot.requestCount] / tokenUsage.cacheHitSample；
 * - plans：[ConversationSnapshot.planApprovals]（全量计划审批记录，含历史）；
 * - todos：[ConversationSnapshot.todos]；
 * - bgTasks / rawMessages：[BackgroundTaskInfo] / [RawMessageDto] 直投影；
 * - inputTokensSummary / cacheHitSummary / outputTokensSummary：由 tokenUsage 派生
   （Fake 同款 formatCompactTokens 口径）。
 */
internal fun projectArSessionOverview(
    snapshot: ConversationSnapshot,
    rawMessages: List<RawMessageDto>,
    bgTasks: List<BackgroundTaskInfo>,
): ArSessionOverviewSnapshot {
    val usage = snapshot.tokenUsage
    val cacheSample = usage.cacheHitSample
    return ArSessionOverviewSnapshot(
        usedTokens = snapshot.contextUsedTokens,
        maxTokens = 0L,
        requestCount = snapshot.requestCount,
        cacheHitPercent = cacheSample?.percent?.toInt(),
        inputTokensSummary = if (usage.input > 0) formatCompactTokens(usage.input) else null,
        cacheHitSummary = cacheSample?.let { sample ->
            if (sample.readTokens > 0) {
                val pct = sample.percent?.toInt() ?: 0
                "${formatCompactTokens(sample.readTokens)} ($pct%)"
            } else null
        },
        outputTokensSummary = if (usage.output > 0) formatCompactTokens(usage.output) else null,
        bgTasks = bgTasks.map { it.toArBgTaskItem() },
        plans = snapshot.planApprovals.map { it.toArPlanOverviewItem() },
        todos = snapshot.todos.map { it.toArTodoItem() },
        rawMessages = rawMessages.map { it.toArRawMessageItem() },
    )
}

/** [BackgroundTaskInfo] → [ArBgTaskItem]（时间 ISO → "M/d HH:mm"；时长秒 → "Ns"）。 */
private fun BackgroundTaskInfo.toArBgTaskItem() = ArBgTaskItem(
    id = taskId,
    title = command ?: description ?: taskId,
    pid = pid?.toString() ?: "-",
    status = status,
    duration = durationSeconds?.let { "${it}s" } ?: "",
    logSnippet = "",
)

/** [PlanApprovalRequest] → [ArPlanOverviewItem]：status / version 原样保留，不在数据层压成二态。 */
private fun PlanApprovalRequest.toArPlanOverviewItem() = ArPlanOverviewItem(
    id = id,
    title = title,
    status = status,
    version = version,
    subtasks = subtasks.map { it.toArSubtaskOverview() },
)

/** [PlanSubtaskItem] → [ArSubtaskOverview]（status 小写化对齐 Fake 口径）。 */
private fun PlanSubtaskItem.toArSubtaskOverview() = ArSubtaskOverview(
    index = index,
    name = name,
    status = status.lowercase(),
    hasSpec = hasSpec,
)

/** core TodoStatus → 线值字符串（与 shared TodoStatus 的 @SerialName 一致，概览按此判断圆点颜色）。 */
private fun xyz.mederi.core.contract.models.TodoStatus.wireValue(): String = when (this) {
    xyz.mederi.core.contract.models.TodoStatus.Pending -> "pending"
    xyz.mederi.core.contract.models.TodoStatus.InProgress -> "in_progress"
    xyz.mederi.core.contract.models.TodoStatus.Completed -> "completed"
    xyz.mederi.core.contract.models.TodoStatus.Cancelled -> "cancelled"
    xyz.mederi.core.contract.models.TodoStatus.Failed -> "failed"
}

/** core TodoItem → [ArTodoItem]（status 取线值（pending / in_progress / completed / cancelled / failed），与概览圆点判定同源）。 */
private fun xyz.mederi.core.contract.models.TodoItem.toArTodoItem() = ArTodoItem(
    id = id,
    content = content,
    status = status.wireValue(),
)

/** [RawMessageDto] → [ArRawMessageItem]（原始 JSON 审计行；时间 ISO → "M/d HH:mm"）。 */
private fun RawMessageDto.toArRawMessageItem() = ArRawMessageItem(
    seq = seq.toInt(),
    role = role,
    time = TimeFormatter.formatMonthDayTime(createdAt),
    tokens = listOfNotNull(inputTokens, outputTokens)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" + ") { formatCompactTokens(it) }
        ?: "-",
    json = payload,
)

/** token 简写（1.8k / 184.2k / 1.08M）。 */
private fun formatCompactTokens(tokens: Long): String = when {
    tokens >= 1_000_000L -> "${tokens / 1_000_000L}.${(tokens % 1_000_000L) / 100_000L}M"
    tokens >= 1_000L -> {
        val whole = tokens / 1_000L
        val frac = (tokens % 1_000L) / 100L
        if (frac == 0L) "${whole}k" else "${whole}.${frac}k"
    }
    else -> "$tokens"
}

/** ISO-8601 起止 → "N.Ns"；解析失败或未结束时空串。 */
private fun formatSubagentDuration(startedAt: String, completedAt: String?): String {
    if (completedAt.isNullOrBlank()) return ""
    val start = runCatching { Instant.parse(startedAt) }.getOrNull() ?: return ""
    val end = runCatching { Instant.parse(completedAt) }.getOrNull() ?: return ""
    val seconds = (end - start).inWholeMilliseconds / 1000.0
    return "${seconds}s"
}

/** `<event_message>` 解析结果 → 时间线子代理事件（派发 / 上报）。 */
private fun ParsedEventMessage.toArSubagentEvent(): xyz.mederi.ui.aeroui.ArSubagentEvent? {
    if (agentId.isBlank()) return null
    return when {
        eventType.contains("DISPATCHED", ignoreCase = true) || status.contains("DISPATCHED", ignoreCase = true) ->
            ArSubagentEvent.Dispatched(
                listOf(ArAgentDispatchItem(agentId, summary.take(40), role)),
            )

        else -> {
            val job = ArAgentJob(
                id = agentId,
                name = subtaskInfo ?: agentId,
                role = role,
                status = when {
                    status.contains("COMPLETED", ignoreCase = true) -> ArAgentStatus.SUCCESS
                    status.contains("ERROR", ignoreCase = true) -> ArAgentStatus.FAILED
                    status.contains("STOPPED", ignoreCase = true) -> ArAgentStatus.CANCELLED
                    else -> ArAgentStatus.RUNNING
                },
                description = "",
                resultSummary = summary,
            )
            ArSubagentEvent.Reported(job)
        }
    }
}

/** SPAWN 成功输出 JSON（agentId 之外还有 status/modelName，由 ignoreUnknownKeys 忽略）。 */
@Serializable
private data class SpawnDispatchOutput(val agentId: String = "")

private val spawnDispatchJson = Json { ignoreUnknownKeys = true }
private const val SUBAGENT_TOOL = "subagent"
private val DISPATCH_ACTIONS = setOf("SPAWN", "SPAWN_RESEARCHER")

/**
 * 已完成且成功的 subagent SPAWN 工具调用 → 派发卡条目。
 *
 * 工具名 subagent、状态 Completed（Failed 不算）、
 * input.action ∈ {SPAWN, SPAWN_RESEARCHER}，并从工具输出 JSON 解析出非空 agentId。
 * core 不产出 DISPATCHED 型 event_message，这是 ArUI 派发卡唯一可靠数据源。
 * 输出解析失败（含 "Error: ..." 纯文本）或 agentId 为空即不出卡，绝不伪造 id。
 */
private fun ChatBlock.ToolCall.toArDispatchItem(message: ChatMessage): ArMessageItem? {
    if (name != SUBAGENT_TOOL) return null
    val completed = state as? ToolCallState.Completed ?: return null
    val action = completed.input["action"]?.takeIf { it in DISPATCH_ACTIONS } ?: return null
    val agentId = runCatching {
        spawnDispatchJson.decodeFromString<SpawnDispatchOutput>(completed.output).agentId
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val dispatchName = completed.input["task"]?.takeIf { it.isNotBlank() }
        ?: completed.input["briefing"]?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: agentId
    val role = completed.input["role"]?.takeIf { it.isNotBlank() }
        ?: if (action == "SPAWN_RESEARCHER") "RESEARCHER" else "EXECUTOR"
    return ArMessageItem(
        id = "${message.id}_${id}_dispatch",
        isUser = false,
        authorName = message.modelName ?: "",
        providerName = message.providerName.orEmpty(),
        activeSkills = message.activeSkills.orEmpty(),
        content = "",
        timestamp = TimeFormatter.formatShortTime(message.createdAt),
        turnId = message.turnId,
        isFinalAnswer = if (message.isFinalAnswer == true && this === message.blocks.lastOrNull()) message.isFinalAnswer else null,
        isStreaming = message.isStreaming,
        messageId = message.id,
        subagentEvent = ArSubagentEvent.Dispatched(
            listOf(ArAgentDispatchItem(agentId, dispatchName, role)),
        ),
    )
}

// ─── 子代理面板投影 ───

/**
 * [SubagentState] → 合成 [ChatMessage]（只产出契约消息——投影一律复用本文件的
 * [projectUserMessage] / [projectAssistantMessage] 与时间线分组，保证主对话与
 * 子代理面板改一处同步生效）。
 *
 * 产出消息：
 * 1. User 消息 = 主代理下发指令（task + briefing）；
 * 2. Assistant 消息 = [SubagentState.messages] 非空时逐条回填模型元数据；
 *    为空时兜底单条（扁平 blocks 映射为 ChatBlock，isStreaming 随运行态）。
 */
internal fun synthesizeSubagentChatMessages(subagent: SubagentState): List<ChatMessage> {
    val isRunning = subagent.status.equals("RUNNING", ignoreCase = true)
    val createdAt = runCatching { Instant.parse(subagent.startedAt).toEpochMilliseconds() }.getOrDefault(0L)

    val instruction = buildString {
        append(subagent.task)
        if (!subagent.briefing.isNullOrBlank()) {
            append("\n\n").append(subagent.briefing)
        }
    }
    val userMsg = ChatMessage(
        id = "sub_user_${subagent.agentId}",
        conversationId = subagent.agentId,
        role = ChatRole.User,
        blocks = listOf(ChatBlock.Text(id = "t0", text = instruction)),
        createdAt = createdAt,
        completedAt = null,
        parentMessageId = null,
        model = null,
        agent = null,
        workStartedAt = createdAt.takeIf { it > 0 },
        workCompletedAt = subagent.completedAt?.let {
            runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull()
        },
    )

    val assistantMessages = if (subagent.messages.isNotEmpty()) subagent.messages.map { message ->
        message.copy(
            model = message.model ?: subagent.modelId.ifBlank { null },
            modelName = message.modelName ?: subagent.modelName.ifBlank { null },
            thinkingLevel = message.thinkingLevel ?: subagent.reasoningLevel,
        )
    } else {
        val completedAt = subagent.completedAt?.let { value ->
            runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrNull()
        }
        listOf(
            ChatMessage(
                id = "sub_assistant_${subagent.agentId}",
                conversationId = subagent.agentId,
                role = ChatRole.Assistant,
                blocks = subagent.blocks.mapIndexed { idx, block -> block.toChatBlock(idx) },
                createdAt = createdAt,
                completedAt = completedAt,
                parentMessageId = null,
                model = subagent.modelId.ifBlank { null },
                agent = null,
                isStreaming = isRunning,
                modelName = subagent.modelName.ifBlank { null },
                thinkingLevel = subagent.reasoningLevel,
                workStartedAt = createdAt.takeIf { it > 0 },
                workCompletedAt = completedAt,
            ),
        )
    }
    return listOf(userMsg) + assistantMessages
}

/** [SubagentBlock] → [ChatBlock] 映射（SubagentBlock 无 id，用索引造 id 保证唯一）。 */
private fun SubagentBlock.toChatBlock(index: Int): ChatBlock = when (this) {
    is SubagentBlock.Reasoning -> ChatBlock.Reasoning(id = "r$index", text = text)
    is SubagentBlock.ToolCall -> ChatBlock.ToolCall(id = "tc$index", name = name, state = state)
    is SubagentBlock.Text -> ChatBlock.Text(id = "t$index", text = text)
}

/**
 * [SubagentState] → ArUI 时间线（子代理详情面板数据源）。
 *
 * 合成消息后逐条复用主对话同一投影（[projectUserMessage] / [projectAssistantMessage]，
 * snapshot 传 null）再过 [projectArConversationTimeline]
 * 分组；不新建平行投影实现。System/Summary 消息合成层不会产生，防御性跳过。
 */
internal fun projectArSubagentTimeline(subagent: SubagentState): List<ArTimelineItem> {
    val messages = synthesizeSubagentChatMessages(subagent)
    val items = messages.flatMap { message ->
        when (message.role) {
            ChatRole.User -> projectUserMessage(message, snapshot = null)
            ChatRole.Assistant -> projectAssistantMessage(message, snapshot = null)
            ChatRole.System, ChatRole.Summary -> emptyList()
        }
    }
    return projectArConversationTimeline(items)
}
