package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonTransformingSerializer
import xyz.mederi.api.exception.MederiNotFoundException
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.TodoDetail
import xyz.mederi.domain.model.TodoItem
import xyz.mederi.domain.model.TodoStatus
import xyz.mederi.domain.model.encodeTodos
import xyz.mederi.infrastructure.koog.aiViewContextUsedTokens
import xyz.mederi.skills.SkillManager
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.SessionStore
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean


/**
 * Agent 自管理工具集。
 *
 * 包含轻量 todo 跟踪、上下文余量查询、开新上下文窗口、当前时间、ask_user。
 * 这些工具不涉及文件系统操作，不需要目录限制。
 *
 * @param sessionId 当前 Session ID。
 * @param historyStore 对话历史存储（get_context_remaining 读取、new_context_window 清空）。
 * @param sessionStore 会话存储（update_todo 把 todo 列表持久化到 sessions.todos 列——唯一真理源）；null 时 todo 工具不可用。
 * @param eventBus 事件总线（update_todo 发 TODO_UPDATED；ask_user 发 QUESTION_REQUESTED）。
 * @param modelContextWindow 模型上下文窗口大小（token 数），用于计算剩余量。
 * @param newContextWindowFlag 开新上下文窗口请求标志（execute 只置标志，TurnExecutor 在 agent.run 结束后消费）。
 * @param questionRequester 问题请求器（ask_user 工具需要）。
 * @param skills Skill 管理器（load_skill/unload_skill 工具需要）；null 时 load_skill/unload_skill 工具不可用。
 */
class AgentTools(
    private val sessionId: String,
    private val historyStore: HistoryStore,
    private val sessionStore: SessionStore?,
    private val eventBus: MutableSharedFlow<MederiEvent>,
    private val modelContextWindow: Int?,
    private val newContextWindowFlag: AtomicBoolean,
    private val questionRequester: xyz.mederi.question.QuestionRequester? = null,
    private val skills: SkillManager? = null
) {

    // ==================== update_todo ====================

    @Serializable
    data class TodoItemArg(
        @LLMDescription("Todo title / content: one concrete, actionable step.")
        val content: String,
        @LLMDescription("Status: pending, in_progress, completed, cancelled, or failed.")
        val status: TodoStatus,
        @LLMDescription("Optional structured detail for working memory (background, requirement, approach, scope, done, notes, attempts).")
        val detail: TodoDetail? = null
    )

    @Serializable
    data class UpdateTodoArgs(
        @LLMDescription("Optional one-line explanation for this todo update.")
        val explanation: String? = null,
        @LLMDescription("The FULL todo list. One call REPLACES the entire list. An empty list clears it.")
        val todos: List<TodoItemArg>
    )

    inner class UpdateTodoTool : SimpleTool<UpdateTodoArgs>(
        argsType = typeToken<UpdateTodoArgs>(),
        name = ToolName.UPDATE_TODO.value,
        description = "Replace the current todo list (working memory, persisted with the session). " +
            "One call sets the whole list; an empty list clears it. Constraints: at most one item may be " +
            "in_progress at a time. Each item: content (title), status (pending|in_progress|completed|" +
            "cancelled|failed), and optional structured detail (background, requirement, approach, scope, " +
            "done, notes, attempts). Returns 'Todo list updated' or an error for invalid status/shape."
    ) {
        override suspend fun execute(args: UpdateTodoArgs): String {
            if (sessionStore == null) {
                return "Error: todo persistence is not available in this context."
            }
            // 聚合校验：一轮列出全部问题（逐条报错实测爬不完）
            val errors = mutableListOf<String>()
            args.todos.forEachIndexed { i, item ->
                if (item.content.isBlank()) errors.add("Todo $i: content must not be blank.")
            }
            val inProgressCount = args.todos.count { it.status == TodoStatus.IN_PROGRESS }
            if (inProgressCount > 1)
                errors.add("At most ONE todo may be in_progress (got $inProgressCount).")
            if (errors.isNotEmpty())
                return "Error: todo validation failed — fix ALL of the following, then retry once:\n" +
                    errors.mapIndexed { i, e -> "${i + 1}. $e" }.joinToString("\n")

            // 唯一真理源落库；事件与提示词挂载都只是这份持久化状态的投影
            val items = args.todos.map { TodoItem(content = it.content, status = it.status, detail = it.detail) }
            sessionStore.updateTodos(sessionId, items)

            eventBus.emit(
                MederiEvent(
                    type = EventType.TODO_UPDATED,
                    sessionId = sessionId,
                    payload = buildMap {
                        put("todos", items.encodeTodos())
                        args.explanation?.takeIf { it.isNotBlank() }?.let { put("explanation", it) }
                    },
                    timestamp = Instant.now().toString()
                )
            )

            return if (items.isEmpty()) {
                "Todo list cleared."
            } else {
                val done = items.count { it.status == TodoStatus.COMPLETED }
                "Todo list updated (${items.size} items, $done completed)."
            }
        }
    }

    // ==================== load_skill / unload_skill ====================

    @Serializable
    data class SkillNameArgs(
        @LLMDescription("Skill name (the directory name under skills root, = SkillInfo.name). Pass an empty name (or '?') to list installed skills.")
        val name: String
    )

    inner class LoadSkillTool : SimpleTool<SkillNameArgs>(
        argsType = typeToken<SkillNameArgs>(),
        name = ToolName.LOAD_SKILL.value,
        description = "Activate an installed skill. The skill's full SKILL.md workflow is mounted into " +
            "the system prompt under '# Active Skill Workflows' from your next request (not into conversation " +
            "history); it stays active for the session until unload_skill. Idempotent: activating an " +
            "already-active skill is a no-op. An empty name (or '?') lists installed skills. Returns " +
            "the activation result or the skill list."
    ) {
        override suspend fun execute(args: SkillNameArgs): String {
            if (skills == null) {
                return "Error: skill manager is not available in this context."
            }
            val name = args.name.trim()
            // 取全量（含禁用项）以区分"不存在"与"被禁用"；对外可用名单只列启用项。
            val allSkills = runCatching { skills.list() }.getOrElse {
                return "Error: failed to list skills: ${it.message}"
            }
            val enabledSkills = allSkills.filter { it.enabled }
            if (name.isEmpty() || name == "?") {
                return if (enabledSkills.isEmpty()) "No skills are installed."
                else "Available skills:\n" + enabledSkills.sortedBy { it.name }.joinToString("\n") { skill ->
                    "- **${skill.name}**: ${skill.description} (SKILL.md at `${skill.location}`)"
                }
            }
            val info = allSkills.find { it.name == name }
                ?: return "Error: skill not found: '$name'. Available: ${enabledSkills.map { it.name }.sorted()}"
            if (!info.enabled) {
                return "Error: skill '$name' is disabled. Enable it in skill management first. " +
                    "Available: ${enabledSkills.map { it.name }.sorted()}"
            }
            if (sessionStore == null) {
                return "Error: session persistence is not available in this context."
            }
            // 读当前激活列表
            val session = sessionStore.get(sessionId)
                ?: return "Error: session not found: $sessionId"
            val current = session.activeSkills.toMutableList()
            if (name in current) {
                return "Skill '$name' is already active. Active skills: $current"
            }
            current.add(name)
            sessionStore.updateActiveSkills(sessionId, current)
            eventBus.emit(
                MederiEvent(
                    type = EventType.SKILL_ACTIVATED,
                    sessionId = sessionId,
                    payload = mapOf(
                        "skillName" to name,
                        "activeSkills" to kotlinx.serialization.json.Json.encodeToString(current)
                    ),
                    timestamp = java.time.Instant.now().toString()
                )
            )
            return "Skill '${info.name}' activated. Its full workflow will be in your system prompt " +
                "under '# Active Skill Workflows' from your next request. Active skills: $current"
        }
    }

    inner class UnloadSkillTool : SimpleTool<SkillNameArgs>(
        argsType = typeToken<SkillNameArgs>(),
        name = ToolName.UNLOAD_SKILL.value,
        description = "Deactivate a previously activated skill: its workflow is removed from your " +
            "system prompt from your next request. Call it when the skill's work is fully done " +
            "(including verification) — not for pauses, since load/unload each rebuild the prompt cache. " +
            "Idempotent (unloading a non-active skill is a no-op)."
    ) {
        override suspend fun execute(args: SkillNameArgs): String {
            if (sessionStore == null) {
                return "Error: session persistence is not available in this context."
            }
            val name = args.name.trim()
            val session = sessionStore.get(sessionId)
                ?: return "Error: session not found: $sessionId"
            val current = session.activeSkills.toMutableList()
            if (name !in current) {
                return "Skill '$name' is not active. Active skills: $current"
            }
            current.remove(name)
            sessionStore.updateActiveSkills(sessionId, current)
            eventBus.emit(
                MederiEvent(
                    type = EventType.SKILL_DEACTIVATED,
                    sessionId = sessionId,
                    payload = mapOf(
                        "skillName" to name,
                        "activeSkills" to kotlinx.serialization.json.Json.encodeToString(current)
                    ),
                    timestamp = java.time.Instant.now().toString()
                )
            )
            return "Skill '$name' deactivated; its workflow leaves your system prompt from your next request. Active skills: $current"
        }
    }

    // ==================== get_context_remaining ====================

    @Serializable
    data class GetContextRemainingArgs(
        @LLMDescription("Leave empty; reserved for future use.")
        val placeholder: String = ""
    )

    inner class GetContextRemainingTool : SimpleTool<GetContextRemainingArgs>(
        argsType = typeToken<GetContextRemainingArgs>(),
        name = ToolName.GET_CONTEXT_REMAINING.value,
        description = "Get the remaining tokens in the current context window."
    ) {
        override suspend fun execute(args: GetContextRemainingArgs): String {
            // 与 AI 实际收到的视图一致（压缩判定同源唯一真理源：AI 视图窗口，
            // 压缩后走估算，否则用 API 报告的真实 inputTokens）
            val estimatedTokens = aiViewContextUsedTokens(
                historyStore,
                sessionId,
                sessionStore?.get(sessionId)?.aiModel?.supportsImages ?: true
            )
            val remaining = modelContextWindow?.let { limit ->
                (limit - estimatedTokens).coerceAtLeast(0)
            }
            return if (remaining != null) {
                "You have $remaining tokens left in this context window."
            } else {
                "You have unknown tokens left in this context window."
            }
        }
    }

    // ==================== new_context_window ====================

    @Serializable
    data class NewContextWindowArgs(
        @LLMDescription("Leave empty; reserved for future use.")
        val placeholder: String = ""
    )

    inner class NewContextWindowTool : SimpleTool<NewContextWindowArgs>(
        argsType = typeToken<NewContextWindowArgs>(),
        name = ToolName.NEW_CONTEXT.value,
        description = "Start a new context window. Does not clear, reset, or otherwise affect environment state."
    ) {
        override suspend fun execute(args: NewContextWindowArgs): String {
            // 只设置请求标志，TurnExecutor 在 agent.run() 结束后消费
            newContextWindowFlag.set(true)
            return "A new context window will start without summarizing conversation history."
        }
    }

    // ==================== ask_user ====================

    @Serializable
    data class AskUserAnswer(
        @LLMDescription("Question ID, matching an id from the ask_user call.")
        val questionId: String,
        @LLMDescription("Answers selected by the user; supports multi-select.")
        val answers: List<String>
    )

    @Serializable
    data class AskUserResult(
        @LLMDescription("All of the answers, one entry per question asked; empty when declined.") val answers: List<AskUserAnswer> = emptyList(),
        @LLMDescription("true = the user declined to answer the questions.") val declined: Boolean = false,
        @LLMDescription("The reason the user gave for declining; null when none.") val declineReason: String? = null,
    )

    @Serializable
    data class AskUserQuestionArg(
        @LLMDescription("Required. Unique identifier of this question within the call; echoed back as questionId in the result.")
        val id: String,
        @LLMDescription("Required. The question text shown to the user.")
        val prompt: String,
        @LLMDescription("Array of selectable answer strings (default empty). Each entry holds one option label together with its rationale in the same string. An empty array means the user answers with free text.")
        val options: List<String> = emptyList(),
        @LLMDescription("true = the user may select several options; false (default) = single choice.")
        val multiSelect: Boolean = false,
        @LLMDescription("Required. Detailed explanation of this question for the human reader: background, context, why the question is asked. Rendered as Markdown. Pass an empty string when there is nothing to add; omitting the field fails the call.")
        val description: String
    )

    @Serializable
    data class AskUserArgs(
        @LLMDescription("Required. JSON array of one or more question objects. Pass the array directly, not as a quoted JSON string.")
        val questions: List<AskUserQuestionArg>
    )

    inner class AskUserTool : SimpleTool<AskUserArgs>(
        argsType = typeToken<AskUserArgs>(),
        name = ToolName.ASK_USER.value,
        description = "Suspend the turn and ask the user questions; returns their answers when submitted. " +
            "Arguments: questions — required JSON array of one or more question objects, each with " +
            "id (required, unique within the call), prompt (required, the question text shown to the user), " +
            "options (array of strings, default empty; each string holds one option label and its rationale " +
            "together; an empty array means the user answers with free text), multiSelect (boolean, default " +
            "false; true = the user may select several options), description (required on every question, may " +
            "be an empty string: detailed explanation of the question for the human reader — background, " +
            "context, why it is asked; rendered as Markdown; omitting it fails the call). " +
            "Returns JSON {\"answers\":[{\"questionId\":\"...\",\"answers\":[\"...\"]}],\"declined\":false," +
            "\"declineReason\":null} — answers has one entry per question, in the same order as questions, each " +
            "entry carrying the user's selected option strings, or the typed text for a free-text question " +
            "(several entries when multiSelect). When the user declines it returns " +
            "{\"answers\":[],\"declined\":true,\"declineReason\":\"<reason>\"} (declineReason is null when no " +
            "reason was given). Suspends until the user responds; a declined or abandoned request does not " +
            "fail the turn."
    ) {
        override suspend fun execute(args: AskUserArgs): String {
            if (questionRequester == null) {
                return "Error: question requesting is not available in this context."
            }

            val questions = args.questions.map { q ->
                xyz.mederi.question.Question(
                    id = q.id,
                    prompt = q.prompt,
                    options = q.options,
                    multiSelect = q.multiSelect,
                    description = q.description
                )
            }

            val result = questionRequester.request(questions)

            val json = Json { encodeDefaults = true }
            return if (result.rejected) {
                json.encodeToString(
                    AskUserResult.serializer(),
                    AskUserResult(declined = true, declineReason = result.reason?.takeIf { it.isNotBlank() })
                )
            } else {
                val askUserResult = AskUserResult(
                    answers = result.answers.mapIndexed { i, ans ->
                        AskUserAnswer(questionId = args.questions[i].id, answers = ans)
                    }
                )
                json.encodeToString(AskUserResult.serializer(), askUserResult)
            }
        }
    }
}
