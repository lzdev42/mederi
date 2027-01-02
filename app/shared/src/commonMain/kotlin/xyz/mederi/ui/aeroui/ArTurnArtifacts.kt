package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.currentTimeMillis
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.ui.common.PLAN_CREATION_TOOL_NAMES
import xyz.mederi.ui.aeroui.data.formatRelativeTime
import xyz.mederi.ui.common.planCallIdentity

/** 从已持久化的本轮消息派生的生成物；[key] 供同轮去重（同一卡片保留最后一次状态）。 */
@Immutable
sealed interface ArTurnArtifact {
    val key: String

    @Immutable
    data class KanbanCard(
        val requirement: ArRequirementItem,
        val missing: Boolean = false,
    ) : ArTurnArtifact {
        override val key: String = "kanban:${requirement.id}"
    }

    @Immutable
    data class Plan(
        val projectId: String,
        val planId: String,
        val title: String,
        val status: String = "",
        val version: Int = 0,
        val summary: String = "",
        val missing: Boolean = false,
    ) : ArTurnArtifact {
        override val key: String = "plan:$planId"
    }

    @Immutable
    data class Document(val ref: ArDocumentRef) : ArTurnArtifact {
        override val key: String = "doc:${ref.projectId}:${ref.docId}"
    }
}

@Serializable
private data class KanbanCardOutput(
    val id: String = "",
    val projectId: String = "",
    val type: String = "REQUIREMENT",
    val title: String = "",
    val status: String = "NONE",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

private val kanbanCardJson = Json { ignoreUnknownKeys = true }
private val kanbanCardOperations = setOf("add", "update")

/** 首条用户消息之前（事件唤醒 / 助理模式自启工作）产生的生成物所属的轮次键。 */
internal const val LEAD_TURN_KEY = "lead"

/**
 * 单条消息能派生的生成物（无去重）：看板卡 / 计划 / 文档。
 *
 * 只有助手侧条目能派生（用户气泡的 [ArMessageItem.toolCall] / [ArMessageItem.document] 恒空）。
 */
private fun ArMessageItem.toTurnArtifacts(): List<ArTurnArtifact> {
    if (isUser) return emptyList()
    val artifacts = mutableListOf<ArTurnArtifact>()

    val toolCall = toolCall
    if (toolCall != null) {
        val state = toolCall.state
        if (toolCall.name == "kanban_tool" && state is ToolCallState.Completed &&
            !state.output.startsWith("Error")
        ) {
            val operation = state.input["operation"]?.trim()?.lowercase().orEmpty()
            if (operation in kanbanCardOperations) {
                val decoded = runCatching {
                    kanbanCardJson.decodeFromString<KanbanCardOutput>(state.output)
                }.getOrNull()
                if (decoded != null && decoded.id.isNotBlank()) {
                    val type = runCatching { ArRequirementType.valueOf(decoded.type) }
                        .getOrDefault(ArRequirementType.REQUIREMENT)
                    val status = runCatching { ArRequirementStatus.valueOf(decoded.status) }
                        .getOrDefault(ArRequirementStatus.NONE)
                    val now = currentTimeMillis()
                    artifacts += ArTurnArtifact.KanbanCard(
                        requirement = ArRequirementItem(
                            id = decoded.id,
                            projectId = decoded.projectId,
                            type = type,
                            title = decoded.title,
                            status = status,
                            createdAt = decoded.createdAt,
                            updatedAt = decoded.updatedAt,
                            createdAtLabel = formatRelativeTime(decoded.createdAt, now),
                            updatedAtLabel = formatRelativeTime(decoded.updatedAt, now),
                        ),
                    )
                }
            }
        }

        if (toolCall.name in PLAN_CREATION_TOOL_NAMES && state is ToolCallState.Completed &&
            !state.output.startsWith("Error")
        ) {
            val (planId, title) = planCallIdentity(state)
            if (!planId.isNullOrBlank()) {
                artifacts += ArTurnArtifact.Plan(projectId = "", planId = planId, title = title.orEmpty())
            }
        }
    }

    document?.let { artifacts += ArTurnArtifact.Document(it) }
    return artifacts
}

/**
 * 消息列表 → 按「对话轮次」分组的生成物（组内按 artifact.key 去重，保留最后一次出现的值）。
 *
 * 轮次 = 一条用户消息开始、到下一条用户消息之前为止（用户可见的「这一轮」）。
 * 模型工作轮次（turnId）可能横跨整场会话——插话、子代理/后台任务唤醒都留在同一工作轮次里——
 * 若按它分组，整场会话的产出会汇成一组并永远落在对话最末尾；按用户消息切分才能保证
 * 新消息一到，上一轮的生成物就被顶上去。首条用户消息之前的工作归入 [LEAD_TURN_KEY]。
 */
internal fun collectTurnArtifacts(messages: List<ArMessageItem>): Map<String, List<ArTurnArtifact>> {
    val grouped = LinkedHashMap<String, LinkedHashMap<String, ArTurnArtifact>>()
    var turnKey = LEAD_TURN_KEY

    messages.forEach { message ->
        val hasTurn = !message.turnId.isNullOrEmpty()
        if (message.isUser) {
            turnKey = message.id
            return@forEach
        }
        // 与改造前一致：没有模型工作轮次标记的消息不参与派生（旧历史/合成消息不凭空多出卡片）。
        if (!hasTurn) return@forEach
        message.toTurnArtifacts().forEach { artifact ->
            grouped.getOrPut(turnKey) { LinkedHashMap() }[artifact.key] = artifact
        }
    }

    return LinkedHashMap<String, List<ArTurnArtifact>>().apply {
        grouped.forEach { (key, artifacts) ->
            if (artifacts.isNotEmpty()) put(key, artifacts.values.toList())
        }
    }
}

/**
 * 把生成物卡片与当前工作区的观察流（[requirements] / [plans]）对齐为当前真值（纯函数、无副作用）。
 *
 * 首帧观察流为空表表示「尚未到达」而非「已删除」：看板卡保留创建快照且不标 missing；
 * 非空表查无此 ID 才诚实标记已删除（仍保留原快照标题/状态供展示）。计划表首帧同样可能为空，
 * 且计划详情读取失败已有 Toast 兜底，故未命中一律不标 missing；只回填 projectId 供点击路由。
 */
internal fun List<ArTimelineItem>.resolveTurnArtifacts(
    requirements: List<ArRequirementItem>,
    plans: List<ProjectPlanItem>,
    projectId: String,
): List<ArTimelineItem> {
    // 常见路径（绝大多数会话无生成物）零分配直通。
    if (none { it is ArTimelineItem.Artifacts }) return this
    val requirementsById = requirements.associateBy { it.id }
    val plansById = plans.associateBy { it.id }
    return map { item ->
        when (item) {
            is ArTimelineItem.Artifacts -> item.copy(
                artifacts = item.artifacts.map { artifact ->
                    when (artifact) {
                        is ArTurnArtifact.KanbanCard -> {
                            val hit = requirementsById[artifact.requirement.id]
                            when {
                                hit != null -> artifact.copy(requirement = hit, missing = false)
                                requirements.isEmpty() -> artifact
                                else -> artifact.copy(missing = true)
                            }
                        }

                        is ArTurnArtifact.Plan -> {
                            val hit = plansById[artifact.planId]
                            val resolvedProjectId = if (projectId.isBlank()) artifact.projectId else projectId
                            if (hit != null) {
                                artifact.copy(
                                    projectId = resolvedProjectId,
                                    title = hit.title,
                                    status = hit.status,
                                    version = hit.version,
                                    summary = hit.summary,
                                    missing = false,
                                )
                            } else {
                                artifact.copy(projectId = resolvedProjectId)
                            }
                        }

                        is ArTurnArtifact.Document -> artifact
                    }
                },
            )

            else -> item
        }
    }
}
