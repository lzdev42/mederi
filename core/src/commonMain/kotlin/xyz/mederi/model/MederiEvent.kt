package xyz.mederi.domain.model

import kotlinx.serialization.Serializable

/**
 * 事件类型。
 */
@Serializable
enum class EventType {
    SESSION_CREATED,
    SESSION_UPDATED,
    MESSAGE_DELTA,
    MESSAGE_COMPLETED,
    MESSAGE_ERROR,
    TOOL_CALLED,
    TOOL_RESULT,

    /** 对话模型请求账本已写入，随后发起流式请求。messageId 是请求 ID，sessionId 是所属父会话。 */
    LLM_REQUEST_STARTED,
    /** 收到供应商结束帧并补齐请求账本。缺失的用量字段省略，与聊天消息是否落库独立。 */
    LLM_REQUEST_COMPLETED,
    QUESTION_REQUESTED,
    QUESTION_RESOLVED,
    PLAN_APPROVAL_REQUESTED,
    PLAN_APPROVAL_RESOLVED,
    /** APPROVAL 模式下 void_plan 产生的待批准作废请求：payload planId / reason / awaitingApproval。 */
    PLAN_VOID_REQUESTED,
    EXECUTION_APPROVAL_REQUESTED,
    EXECUTION_APPROVAL_RESOLVED,
    SANDBOX_SETTINGS_CHANGED,
    PLAN_PROGRESS,

    /**
     * 项目需求看板数据变更（create / update / updateStatus / delete）。
     * 照 [SANDBOX_SETTINGS_CHANGED] 先例：sessionId = 当前会话或空串，
     * payload 约定：projectId。真理源 = data.db requirements 表；事件只是投影通知 UI 刷新。
     */
    REQUIREMENTS_CHANGED,

    /**
     * 会话 todo 列表更新（update_todo 工具 / Plan 子任务投影共用）。
     * payload: todos = List<TodoItem> 的 JSON（key 统一为 "todos"），可选 explanation。
     * 真理源在持久化层（sessions.todos 列 / PlanStore），本事件只是投影通知。
     */
    TODO_UPDATED,

    /**
     * 环境态状态事件（不改变 session 状态机、不落库）：限流重试、供应商抖动等
     * "正在发生但不是业务结果"的事实。payload 约定：
     * scope=provider, code=RETRYING, message, attempt, maxAttempts, delayMs（重试延迟毫秒，可选）。
     * UI 据此显示"重试中"；session status 不受影响（仍 RUNNING）。
     */
    STATUS,

    /**
     * 浏览器任务生命周期事件（异步，主代理通过 run_browser_task 工具派发）。
     * payload 约定（key 统一）：taskId, status(STARTED/RUNNING/COMPLETED/ERROR/STOPPED),
     * step?, thought?, results?, message?。UI 浏览器任务面板消费；主代理只经工具查 status。
     */
    BROWSER_TASK_STARTED,
    BROWSER_TASK_STEP,
    BROWSER_TASK_COMPLETED,
    BROWSER_TASK_ERROR,
    BROWSER_TASK_STOPPED,

    /**
     * 浏览器任务 LLM 流式增量事件（decide 阶段 reasoning/text 逐 token 推送）。
     * payload: taskId, step?, kind("reasoning"|"text"), content(增量文本)。
     * UI 浮动条据此流式渲染顶部推理框；新步（BROWSER_TASK_STEP）/终态时复位。
     */
    BROWSER_TASK_REASONING_DELTA,

    /**
     * 内置浏览器打开请求（展示用，非自动化任务）。payload 约定：url（http/https 或 file:// 绝对地址）。
     * sessionId = 用户可见会话 ID（子代理触发时 = 父会话 ID）；UI 收到后在内置浏览器容器开 tab 加载。
     * fire-and-forget：工具不等待加载结果。
     */
    BROWSER_OPENED,

    /**
     * 子代理生命周期事件（异步，spawn_agent / spawn_researcher 派发）。
     * 与 BROWSER_TASK_* 同模式：UI 子代理面板消费，父代理只经 agent_status 查状态。
     * sessionId = 父会话 ID；payload 约定（key 统一 camelCase）：
     * - STARTED: agentId, role(EXECUTOR/RESEARCHER), modelId, modelName, reasoningLevel,
     *   task(主代理派发的命令), briefing?(可选)
     * - PROGRESS（子代理流式动态）: agentId, role, activity(THINKING/TOOL_CALL/OUTPUT，取值见
     *   SubagentActivity 词表，契约层有镜像 + 契约测试锁死), tool?(工具名，工具活动时),
     *   delta?(文本增量，流式视窗用), isMessage?(是否正文帧)
     * - COMPLETED / ERROR / STOPPED: agentId, role, status, reportPath?, result?, planId?, subtaskIndex?, completedAt?
     */
    SUBAGENT_STARTED,
    SUBAGENT_PROGRESS,
    SUBAGENT_COMPLETED,
    SUBAGENT_ERROR,
    SUBAGENT_STOPPED,

    /**
     * 子代理无感丢弃事件（对话回退时，目标消息之后创立的子代理被关闭且无感丢弃）。
     * payload: agentId。UI 从缓存列表中移除，主会话不转化 event_message、不通知 AI。
     */
    SUBAGENT_DISCARDED,

    /**
     * 后台任务生命周期事件（BackgroundTaskManager 管理 Command / Timer 两种后台任务）。
     * 与 SUBAGENT_* / BROWSER_TASK_* 同模式：UI 后台任务面板消费，父代理只经工具查状态。
     * 语义：STARTED = 后台命令/定时器已启动；COMPLETED = 正常完成；
     * ERROR = 失败/超时；STOPPED = 被用户/AI 主动停止。
     * sessionId = 发起会话 ID；payload 约定（key 统一 camelCase）：
     * - STARTED: taskId, taskType(command|timer), status(running), command?/description?,
     *   durationSeconds?(timer 型), startedAt(ISO 8601)
     * - COMPLETED / ERROR / STOPPED: taskId, taskType, status(completed|error|stopped),
     *   command?/description?, pid?, exitCode?(command 型), output?(command 型，截断 ~4000 字符),
     *   startedAt, completedAt(ISO 8601)
     */
    BACKGROUND_TASK_STARTED,
    BACKGROUND_TASK_COMPLETED,
    BACKGROUND_TASK_ERROR,
    BACKGROUND_TASK_STOPPED,

    /**
     * 会话 skill 激活（load_skill 工具 / SessionApi 维护）。
     * payload: skillName, activeSkills（最新列表的 JSON 数组字符串）。
     * 真理源 = sessions.active_skills 列；事件只是投影通知 UI 刷新激活列表。
     */
    SKILL_ACTIVATED,

    /**
     * 会话 skill 卸载（unload_skill 工具 / SessionApi 维护）。
     * payload: skillName, activeSkills（最新列表的 JSON 数组字符串）。
     */
    SKILL_DEACTIVATED,

    // ==========================================
    // Worktree 工作区与会话元数据事件 (D05)
    // ==========================================
    WORKSPACE_CHANGED,
    WORKSPACE_OPERATION_UPDATED,
    CONVERSATION_ARCHIVE_CHANGED,
    CONVERSATION_PIN_CHANGED,

    /**
     * MCP 域变更：添加 / 编辑 / 删除 / 项目级开关 / 自动停用 / 手动恢复 / 体检结果变化。
     * payload 约定：serverName（变更对象，体检批量变化时为逗号分隔或省略）、
     * change（install|update|delete|toggle|unavailable|restored|health）。
     * UI 收到即重拉列表，不依赖 payload 细分（列表是单源重拉语义）。
     */
    MCP_CHANGED
}

/**
 * Mederi 事件。
 *
 * 先最小化，只包含必要字段。
 *
 * @param type 事件类型。
 * @param sessionId Session ID。
 * @param messageId 消息 ID（可选）。
 * @param payload 附加数据。
 * @param timestamp ISO 8601 时间戳。
 */
@Serializable
data class MederiEvent(
    val type: EventType,
    val sessionId: String,
    val messageId: String? = null,
    val payload: Map<String, String> = emptyMap(),
    val timestamp: String
)
