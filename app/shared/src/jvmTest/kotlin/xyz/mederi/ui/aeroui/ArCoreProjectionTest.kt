package xyz.mederi.ui.aeroui

import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.dto.RawMessageDto
import xyz.mederi.core.contract.models.BackgroundTaskInfo
import xyz.mederi.core.contract.models.CacheHitSample
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.PlanSubtaskItem
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.TodoItem
import xyz.mederi.core.contract.models.TodoStatus
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.ui.aeroui.data.projectArConversationRun
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.data.projectArSessionOverview
import xyz.mederi.ui.aeroui.data.toArAgentJob
import xyz.mederi.ui.aeroui.data.toArSessionItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [xyz.mederi.ui.aeroui.data] 纯投影器单元测试（不 mock、直接构造契约模型）：
 * 验证 core 契约模型 → ArUI 展示模型的全部投影规则，重点是「诚实数据」——
 * core 未提供的字段不编造（空/默认），有的字段原样投影（含状态映射与截断口径）。
 */
class ArCoreProjectionTest {

    // ─────────────────────────── toArSessionItem ───────────────────────────

    @Test
    fun `toArSessionItem maps status isRunning and relative updated time`() {
        val working = conversation(status = ConversationStatus.Working, updatedAt = NOW - 30_000L)
        val waiting = conversation(status = ConversationStatus.WaitingUser)
        val error = conversation(status = ConversationStatus.Error)
        val idle = conversation(status = ConversationStatus.Idle, updatedAt = NOW - 2 * 3_600_000L)

        assertEquals("运行中", working.toArSessionItem(NOW).statusText)
        assertEquals("等待批准", waiting.toArSessionItem(NOW).statusText)
        assertEquals("错误", error.toArSessionItem(NOW).statusText)
        assertEquals("空闲", idle.toArSessionItem(NOW).statusText)

        assertTrue(working.toArSessionItem(NOW).isRunning)
        assertFalse(waiting.toArSessionItem(NOW).isRunning)
        assertFalse(error.toArSessionItem(NOW).isRunning)
        assertFalse(idle.toArSessionItem(NOW).isRunning)

        // 30 秒差 → 刚刚；2 小时差 → 2 小时前
        assertEquals("刚刚", working.toArSessionItem(NOW).updatedAt)
        assertEquals("2 小时前", idle.toArSessionItem(NOW).updatedAt)
    }

    @Test
    fun `toArSessionItem keeps defaults for missing data and passes backfill fields through`() {
        val item = conversation(
            status = ConversationStatus.Working,
            modelId = "mdl-1",
            thinkingLevel = "HIGH",
            apiKeyId = "key-1",
            draftText = "继续写",
        ).toArSessionItem(NOW)

        // 去掉字面数字串比对，改为零值语义断言：会话列表行不渲染 token 概览，保持不编造的默认
        assertTrue(item.tokenUsage.isNotEmpty() && item.tokenUsage.all { it == '0' })
        assertEquals("-", item.maxTokens)
        assertEquals(0, item.usedPercent)
        assertEquals(ArSessionType.WORK, item.type)

        // 输入框回填字段直传
        assertEquals("mdl-1", item.modelId)
        assertEquals("HIGH", item.thinkingLevel)
        assertEquals("key-1", item.apiKeyId)
        assertEquals("继续写", item.draftText)
        assertEquals("p1", item.projectId)

        // draftText null → 空串（不保留 null 进展示模型）
        assertEquals("", conversation(draftText = null).toArSessionItem(NOW).draftText)
    }

    @Test
    fun `toArSessionItem maps projectName and raw updatedAt millis`() {
        val item = conversation(updatedAt = NOW - 30_000L).toArSessionItem(NOW, projectName = "Alpha 项目")

        assertEquals("Alpha 项目", item.projectName)
        assertEquals(NOW - 30_000L, item.updatedAtMillis)

        // 未传 projectName → null（单工作区视图不携带）
        assertNull(conversation().toArSessionItem(NOW).projectName)
    }

    // ─────────────────────────── projectArMessages ───────────────────────────

    @Test
    fun `assistant message splits into text reasoning and tool items`() {
        val msg = message(
            id = "m1",
            role = ChatRole.Assistant,
            blocks = listOf(
                ChatBlock.Text("b1", "你好"),
                ChatBlock.Reasoning("b2", "思考中"),
                ChatBlock.ToolCall("b3", "read_file", ToolCallState.Running(input = mapOf("path" to "src/Foo.kt"))),
            ),
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        assertEquals(3, items.size)

        // 正文条目
        assertEquals("你好", items[0].content)
        assertFalse(items[0].isUser)
        assertNull(items[0].toolCall)

        // 推理条目：独立折叠行条目，isReasoning=true，id 带 _reasoning 后缀
        assertEquals("思考中", items[1].content)
        assertTrue(items[1].isReasoning)
        assertTrue(items[1].id.endsWith("_reasoning"))
        assertNull(items[1].toolCall)

        // 工具条目：toolCall 非空、content 空、target 含路径
        assertEquals("", items[2].content)
        val tool = assertIsNotNull(items[2].toolCall)
        assertEquals("read_file", tool.name)
        assertEquals("src/Foo.kt", tool.target)
        assertFalse(tool.isFailed)
    }

    @Test
    fun `assistant message carries provider and model display names into timeline items`() {
        val msg = message(
            id = "m-provider",
            role = ChatRole.Assistant,
            blocks = listOf(
                ChatBlock.Text("b1", "结论"),
                ChatBlock.Reasoning("b2", "推理"),
            ),
            modelName = "GPT-5.2",
            providerName = "OpenAI",
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        assertEquals(2, items.size)
        items.forEach {
            assertEquals("OpenAI", it.providerName, "供应商显示名必须随消息投影到每个时间线条目")
            assertEquals("GPT-5.2", it.authorName)
        }

        // 旧历史没有供应商名：投影保持空，渲染层只显示模型名
        val legacy = message(
            id = "m-legacy",
            role = ChatRole.Assistant,
            blocks = listOf(ChatBlock.Text("b3", "旧回复")),
            modelName = "GPT-5.2",
        )
        assertEquals("", projectArMessages(snapshot(messages = listOf(legacy))).single().providerName)
    }

    @Test
    fun `streaming reasoning as last content block is active`() {
        val msg = ChatMessage(
            id = "m-active",
            conversationId = "conv-1",
            role = ChatRole.Assistant,
            blocks = listOf(
                ChatBlock.Text("b1", "正文"),
                ChatBlock.Reasoning("b2", "正在深度思考"),
            ),
            createdAt = NOW,
            completedAt = null,
            parentMessageId = null,
            model = null,
            agent = null,
            isStreaming = true,
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        // 推理条目：折叠行、活跃（流式中且是最后一个内容块）
        val reasoning = items.single { it.isReasoning }
        assertTrue(reasoning.isReasoningActive)
        assertTrue(reasoning.isStreaming)
    }

    @Test
    fun `reasoning followed by text is not active even while streaming`() {
        val msg = ChatMessage(
            id = "m-inactive",
            conversationId = "conv-1",
            role = ChatRole.Assistant,
            blocks = listOf(
                ChatBlock.Reasoning("b1", "已完成的思考"),
                ChatBlock.Text("b2", "正文"),
            ),
            createdAt = NOW,
            completedAt = null,
            parentMessageId = null,
            model = null,
            agent = null,
            isStreaming = true,
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        // 推理条目被正文接续：即便流式中，活跃态转为「已思考」
        val reasoning = items.single { it.isReasoning }
        assertFalse(reasoning.isReasoningActive)
        assertTrue(reasoning.isStreaming)
    }

    @Test
    fun `event only user message projects as subagent event not as user message`() {
        val eventText =
            """<event_message type="SUBAGENT_COMPLETED" agentId="a1" status="COMPLETED">Role: EXECUTOR""" +
                "\nSummary: done</event_message>"
        val msg = message(
            id = "m2",
            role = ChatRole.User,
            blocks = listOf(ChatBlock.Text("b1", eventText)),
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        // ac4 断言语义：不冒充人类用户消息
        assertEquals(0, items.count { it.isUser })
        assertEquals(1, items.size)
        val event = assertIs<ArSubagentEvent.Reported>(items[0].subagentEvent)
        assertEquals("a1", event.agent.id)
        assertEquals(ArAgentStatus.SUCCESS, event.agent.status)
        assertEquals("EXECUTOR", event.agent.role)
        assertEquals("done", event.agent.resultSummary)
        assertEquals("", items[0].content)
    }

    @Test
    fun `plain user message with text and file blocks projects as single user item`() {
        val msg = message(
            id = "m3",
            role = ChatRole.User,
            blocks = listOf(
                ChatBlock.Text("b1", " 第一段 "),
                ChatBlock.Text("b2", "第二段"),
                ChatBlock.File("b3", "a.png", "https://example.com/a.png", "image/png"),
            ),
        )
        val items = projectArMessages(snapshot(messages = listOf(msg)))

        assertEquals(1, items.size)
        assertTrue(items[0].isUser)
        assertEquals("第一段\n\n第二段", items[0].content)
        assertNull(items[0].subagentEvent)
        assertNull(items[0].toolCall)
    }

    @Test
    fun artifactBlock_projectsArtifactEntry() {
        val text = "报告如下：\n<mederi artifact title=\"测试报告\" docId=\"r1\">正文内容\n多行</mederi artifact>\n以上即全部内容。"
        val items = projectArMessages(
            snapshot(
                messages = listOf(
                    message("m-art", ChatRole.Assistant, listOf(ChatBlock.Text("b1", text))),
                ),
            ),
        )
        // 导言 + artifact 卡片 + 后记 三条
        assertEquals(3, items.size)
        assertEquals("报告如下：", items[0].content)
        assertTrue(items[0].messageId == "m-art" && items[0].document == null)
        val card = items[1]
        val document = card.document
        assertTrue(document != null, "artifact entry should carry ArDocumentRef")
        assertEquals("测试报告", document.title)
        assertEquals("r1", document.docId)
        assertEquals(2, document.lineCount)
        assertEquals("正文内容\n多行".length, document.charCount)
        assertEquals("", card.content)
        assertTrue(card.messageId == "m-art" && card.isStreaming == false)
        assertEquals("以上即全部内容。", items[2].content)
        assertTrue(items[2].messageId == "m-art" && items[2].document == null)
    }

    @Test
    fun streamingArtifact_isStreamingEntry() {
        val text = "<mederi artifact title=\"草稿\" docId=\"r2\">半截正文"
        val items = projectArMessages(
            snapshot(
                messages = listOf(
                    ChatMessage(
                        id = "m-stream",
                        conversationId = "conv-1",
                        role = ChatRole.Assistant,
                        blocks = listOf(ChatBlock.Text("b1", text)),
                        createdAt = NOW,
                        completedAt = null,
                        parentMessageId = null,
                        model = null,
                        agent = null,
                        isStreaming = true,
                    ),
                ),
            ),
        )
        assertEquals(1, items.size)
        val document = items[0].document
        assertTrue(document != null, "unclosed artifact should still project as card entry")
        assertEquals("草稿", document.title)
        assertEquals(1, document.lineCount)
        assertEquals("半截正文".length, document.charCount)
        assertTrue(items[0].isStreaming)
        assertTrue(items[0].messageId == "m-stream")
    }

    @Test
    fun plainText_passesThroughNoArtifact() {
        val text = "普通段落\n\n```kotlin\nval x = 1\n```"
        val items = projectArMessages(
            snapshot(
                messages = listOf(
                    message("m-plain", ChatRole.Assistant, listOf(ChatBlock.Text("b1", text))),
                ),
            ),
        )
        assertEquals(1, items.size)
        assertNull(items[0].artifact)
        assertEquals(text, items[0].content)
        assertTrue(items[0].messageId == "m-plain")
    }

    @Test
    fun `hidden system and summary messages are skipped`() {
        val items = projectArMessages(
            snapshot(
                messages = listOf(
                    message("m-hidden", ChatRole.User, listOf(ChatBlock.Text("b", "hidden")), hiddenFromUi = true),
                    message("m-summary", ChatRole.Summary, listOf(ChatBlock.Text("b", "压缩标记"))),
                    message("m-system", ChatRole.System, listOf(ChatBlock.Text("b", "系统触发"))),
                ),
            ),
        )
        assertTrue(items.isEmpty())
    }

    @Test
    fun `pending interactions project as trailing interaction items with conversation filter`() {
        val recordedPlan = PlanApprovalRequest(
            id = "plan-1",
            conversationId = "conv-1",
            planPath = "/plans/plan.md",
            title = "记录的计划",
            subtaskCount = 2,
            status = "PENDING_APPROVAL",
            subtasks = listOf(PlanSubtaskItem(index = 0, name = "子任务 A")),
        )
        val snap = snapshot(
            messages = emptyList(),
            pendingQuestion = QuestionRequest(
                id = "q1",
                conversationId = "conv-1",
                questions = listOf(QuestionRequest.Question(id = "qq", prompt = "选哪个", options = listOf("A", "B"))),
            ),
            // 挂起计划与 planApprovals 同 id 记录并存 → 投影用记录版
            pendingPlanApproval = PlanApprovalRequest(
                id = "plan-1",
                conversationId = "conv-1",
                planPath = "/plans/plan.md",
                title = "挂起计划",
            ),
            planApprovals = listOf(recordedPlan),
            pendingExecutionApprovals = listOf(
                ExecutionApprovalRequest(
                    id = "e1",
                    conversationId = "conv-1",
                    executionSessionId = "es1",
                    toolName = "bash",
                    access = "read",
                ),
                // 其他会话的申请：必须被过滤
                ExecutionApprovalRequest(
                    id = "e2",
                    conversationId = "other-conversation",
                    executionSessionId = "es2",
                    toolName = "bash",
                    access = "read",
                ),
            ),
        )
        val items = projectArMessages(snap)

        val interactions = items.mapNotNull { it.interaction }
        assertEquals(3, interactions.size)

        assertIs<ArConversationInteraction.Question>(interactions[0]).let { q ->
            assertEquals("q1", q.request.id)
            assertEquals("question_q1", items[0].id)
        }
        // 优先 planApprovals 同 id 记录
        val plan = assertIs<ArConversationInteraction.Plan>(interactions[1])
        assertEquals("记录的计划", plan.request.title)
        assertEquals("plan_plan-1", items[1].id)
        val exec = assertIs<ArConversationInteraction.Execution>(interactions[2])
        assertEquals("e1", exec.request.id)
        assertEquals("execution_e1", items[2].id)
        // 交互条目都不是用户消息
        assertTrue(items.all { !it.isUser })
    }

    @Test
    fun `pending interactions anchor right after their tool calls`() {
        val msg = message(
            "m-tools",
            ChatRole.Assistant,
            listOf(
                ChatBlock.ToolCall("b1", "ask_user", ToolCallState.Running(input = emptyMap())),
                ChatBlock.Text("b2", "开始执行"),
                ChatBlock.ToolCall("b3", "write_plan", ToolCallState.Completed(input = mapOf("planId" to "plan-1"), output = "Plan ID: plan-1")),
                ChatBlock.ToolCall("b4", "bash", ToolCallState.Running(input = mapOf("command" to "ls"))),
            ),
        )
        val snap = snapshot(
            messages = listOf(msg),
            pendingQuestion = QuestionRequest(id = "q1", conversationId = "conv-1"),
            pendingPlanApproval = PlanApprovalRequest(
                id = "plan-1", conversationId = "conv-1", planPath = "/p.md", title = "计划", status = "PENDING_APPROVAL",
            ),
            pendingExecutionApprovals = listOf(
                ExecutionApprovalRequest(id = "e1", conversationId = "conv-1", executionSessionId = "es1", toolName = "bash", access = "read"),
            ),
        )
        val items = projectArMessages(snap)
        val ids = items.map { it.id }

        // 每张交互卡紧跟触发它的 toolCall 条目，而不是一起堆到流尾。
        assertEquals("question_q1", ids[ids.indexOf("${msg.id}_b1") + 1])
        assertEquals("plan_plan-1", ids[ids.indexOf("${msg.id}_b3") + 1])
        assertEquals("execution_e1", ids[ids.indexOf("${msg.id}_b4") + 1])
        assertTrue(
            ids.indexOf("question_q1") < ids.indexOf("${msg.id}_b2") &&
                ids.indexOf("${msg.id}_b2") < ids.indexOf("plan_plan-1"),
            "正文仍在原工具之间",
        )
    }

    // ─────────────────────────── projectArConversationRun ───────────────────────────

    @Test
    fun `conversation run projects isRunning and error feedback`() {
        val errorSnapshot = snapshot(
            conversation = conversation(status = ConversationStatus.Working),
            errorMessage = "boom",
            errorId = "e1",
            errorDiagnostic = "诊断详情",
            errorIsStreamInterrupted = true,
        )

        val run = projectArConversationRun(errorSnapshot)
        assertTrue(run.isRunning)
        val feedback = assertIsNotNull(run.feedback)
        assertEquals("e1", feedback.id)
        assertEquals("boom", feedback.summary)
        assertEquals("诊断详情", feedback.diagnostic)
        assertTrue(feedback.isStreamInterrupted)

        // dismissed 包含 errorId → 该 feedback 不再投影
        assertNull(projectArConversationRun(errorSnapshot, dismissedFeedbackIds = setOf("e1")).feedback)

        // errorId 缺失时回落会话 id + "-error"
        val noErrorId = snapshot(
            conversation = conversation(status = ConversationStatus.Error),
            errorMessage = "崩了",
        )
        val run2 = projectArConversationRun(noErrorId)
        assertFalse(run2.isRunning)
        assertEquals("conv-1-error", run2.feedback?.id)
        assertEquals("崩了", run2.feedback?.summary)

        // 无错误 → 无 feedback
        assertNull(projectArConversationRun(snapshot()).feedback)
    }

    @Test
    fun `conversation run projects awaiting response and compaction flags`() {
        // Running + 等待首个输出：扫光「工作中」点亮，压缩态不亮
        val run = projectArConversationRun(snapshot(
            conversation = conversation(status = ConversationStatus.Working),
            awaitingModelResponse = true,
        ))
        assertTrue(run.isAwaitingResponse)
        assertFalse(run.isCompacting)

        // Idle 时即使标志残留也不点亮（工作态收敛）
        assertFalse(projectArConversationRun(snapshot(
            conversation = conversation(status = ConversationStatus.Idle),
            awaitingModelResponse = true,
        )).isAwaitingResponse)

        // 压缩态直通（不依赖 Working），覆盖等待态
        val compactRun = projectArConversationRun(snapshot(
            conversation = conversation(status = ConversationStatus.Working),
            compactionRunning = true,
        ))
        assertTrue(compactRun.isCompacting)
        assertFalse(compactRun.isAwaitingResponse)
    }

    // ─────────────────────────── toArAgentJob ───────────────────────────

    @Test
    fun `subagent state maps to agent job across four statuses`() {
        val base = subagent("a1")

        // RUNNING：未结束，无耗时、无结果摘要
        val running = base.toArAgentJob()
        assertEquals(ArAgentStatus.RUNNING, running.status)
        assertEquals("", running.durationText)
        assertEquals("", running.resultSummary)
        assertEquals("", running.tokensUsed)
        assertEquals("调研代码结构", running.name)
        assertEquals("详情", running.description)

        // COMPLETED → SUCCESS：耗时 3 秒、结果摘要取 outputText 首个非空行
        val completed = base.copy(
            status = "COMPLETED",
            completedAt = "2026-01-01T00:00:03Z",
            outputText = "\n完成: 3 个文件",
        ).toArAgentJob()
        assertEquals(ArAgentStatus.SUCCESS, completed.status)
        assertEquals("3.0s", completed.durationText)
        assertEquals("完成: 3 个文件", completed.resultSummary)

        // ERROR → FAILED / STOPPED → CANCELLED：结果摘要取 errorMessage
        assertEquals(ArAgentStatus.FAILED, base.copy(status = "ERROR", errorMessage = "任务失败").toArAgentJob().status)
        assertEquals("任务失败", base.copy(status = "ERROR", errorMessage = "任务失败").toArAgentJob().resultSummary)
        assertEquals(ArAgentStatus.CANCELLED, base.copy(status = "STOPPED", errorMessage = "已停止").toArAgentJob().status)
        assertEquals("已停止", base.copy(status = "STOPPED", errorMessage = "已停止").toArAgentJob().resultSummary)

        // completedAt 解析失败 → 空串
        assertEquals("", base.copy(status = "COMPLETED", completedAt = "not-a-timestamp").toArAgentJob().durationText)
    }

    @Test
    fun `agent job name and summary are truncated to display limits`() {
        val longTask = "x".repeat(50)
        assertEquals(40, subagent("a1", task = longTask).toArAgentJob().name.length)

        val longOutput = "y".repeat(100)
        val job = subagent("a1", status = "COMPLETED", completedAt = "2026-01-01T00:00:01Z", outputText = longOutput)
            .toArAgentJob()
        assertEquals(80, job.resultSummary.length)
    }

    // ─────────────────────────── projectArSessionOverview ───────────────────────────

    @Test
    fun `session overview keeps missing data null and formats compact tokens`() {
        val overview = projectArSessionOverview(
            snapshot(
                contextUsedTokens = 52_000L,
                requestCount = 17,
                tokenUsage = TokenUsage(input = 184_200L, output = 0L),
            ),
            rawMessages = emptyList(),
            bgTasks = emptyList(),
        )

        assertEquals(52_000L, overview.usedTokens)
        assertEquals(0L, overview.maxTokens)
        assertEquals(17, overview.requestCount)
        // cacheHitSample 无数据 → 不编造百分比
        assertNull(overview.cacheHitPercent)
        assertNull(overview.cacheHitSummary)
        // input=0 不显示；>0 走简写（184.2k）
        assertEquals("184.2k", overview.inputTokensSummary)
        assertNull(overview.outputTokensSummary)
    }

    @Test
    fun `session overview cache hit sample and mega token formatting`() {
        val overview = projectArSessionOverview(
            snapshot(tokenUsage = TokenUsage(input = 1_080_000L, cacheHitSample = CacheHitSample(inputTokens = 1_000L, readTokens = 900L))),
            rawMessages = emptyList(),
            bgTasks = emptyList(),
        )
        assertEquals(90, overview.cacheHitPercent)
        assertEquals("900 (90%)", overview.cacheHitSummary)
        // M 档单一位小数（1_080_000 → 1.0M）
        assertEquals("1.0M", overview.inputTokensSummary)
    }

    @Test
    fun `session overview projects plans todos bg tasks and raw messages`() {
        val overview = projectArSessionOverview(
            snapshot(
                planApprovals = listOf(
                    PlanApprovalRequest(
                        id = "p1", conversationId = "conv-1", planPath = "/p1.md", title = "待批准",
                        status = "PENDING",
                        version = 2,
                        subtasks = listOf(PlanSubtaskItem(index = 0, name = "子任务 A", status = "IN_PROGRESS")),
                    ),
                    PlanApprovalRequest(id = "p2", conversationId = "conv-1", planPath = "/p2.md", title = "已完成", status = "COMPLETED"),
                    PlanApprovalRequest(id = "p3", conversationId = "conv-1", planPath = "/p3.md", title = "未知态", status = "WEIRD"),
                ),
                todos = listOf(
                    TodoItem(id = "t1", content = "做 A", status = TodoStatus.InProgress),
                    TodoItem(id = "t2", content = "做 B", status = TodoStatus.Completed),
                ),
            ),
            rawMessages = listOf(
                RawMessageDto(
                    seq = 7,
                    role = "assistant",
                    payload = """{"a":1}""",
                    createdAt = "2026-09-20T16:12:00Z",
                    inputTokens = 2_000L,
                    outputTokens = 300L,
                ),
            ),
            bgTasks = listOf(
                BackgroundTaskInfo(taskId = "bg-1", taskType = "command", status = "running", command = "npm test", startedAt = "2026-01-01T00:00:00Z"),
                BackgroundTaskInfo(taskId = "bg-2", taskType = "timer", status = "running", description = "每 10 分钟检查", startedAt = "2026-01-01T00:00:00Z", durationSeconds = 5),
            ),
        )

        // 数据层保留 core 原状态与版本（不压成 in_progress/completed 二态；展示层再映射文案）
        assertEquals(listOf("PENDING", "COMPLETED", "WEIRD"), overview.plans.map { it.status })
        assertEquals(2, overview.plans[0].version)
        assertEquals("in_progress", overview.plans[0].subtasks[0].status)

        // todos status 口径 = 线值（InProgress → "in_progress"，与概览圆点判断同源）
        assertEquals(listOf("in_progress", "completed"), overview.todos.map { it.status })

        assertEquals("npm test", overview.bgTasks[0].title)
        assertEquals("-", overview.bgTasks[0].pid)
        assertEquals("每 10 分钟检查", overview.bgTasks[1].title)
        assertEquals("5s", overview.bgTasks[1].duration)

        val raw = overview.rawMessages.single()
        assertEquals(7, raw.seq)
        assertEquals("assistant", raw.role)
        assertEquals("""{"a":1}""", raw.json)
        assertEquals("2k + 300", raw.tokens)
    }

    // ─────────────────────────── 构造辅助 ───────────────────────────

    private companion object {
        const val NOW = 1_700_000_000_000L
    }

    private fun conversation(
        id: String = "conv-1",
        status: ConversationStatus = ConversationStatus.Idle,
        title: String = "任务",
        updatedAt: Long = NOW,
        modelId: String? = null,
        thinkingLevel: String? = null,
        apiKeyId: String? = null,
        draftText: String? = null,
    ) = Conversation(
        id = id,
        projectId = "p1",
        title = title,
        status = status,
        createdAt = NOW - 86_400_000L,
        updatedAt = updatedAt,
        modelId = modelId,
        thinkingLevel = thinkingLevel,
        apiKeyId = apiKeyId,
        draftText = draftText,
    )

    private fun message(
        id: String,
        role: ChatRole,
        blocks: List<ChatBlock>,
        conversationId: String = "conv-1",
        createdAt: Long = NOW,
        hiddenFromUi: Boolean = false,
        modelName: String? = null,
        providerName: String? = null,
    ) = ChatMessage(
        id = id,
        conversationId = conversationId,
        role = role,
        blocks = blocks,
        createdAt = createdAt,
        completedAt = createdAt,
        parentMessageId = null,
        model = null,
        agent = null,
        hiddenFromUi = hiddenFromUi,
        modelName = modelName,
        providerName = providerName,
    )

    private fun subagent(
        agentId: String,
        status: String = "RUNNING",
        task: String = "调研代码结构",
        completedAt: String? = null,
        outputText: String? = null,
        errorMessage: String? = null,
    ) = SubagentState(
        agentId = agentId,
        parentSessionId = "conv-1",
        role = "EXECUTOR",
        modelId = "mdl-1",
        modelName = "模型",
        reasoningLevel = null,
        task = task,
        briefing = "详情",
        status = status,
        startedAt = "2026-01-01T00:00:00Z",
        completedAt = completedAt,
        outputText = outputText,
        errorMessage = errorMessage,
    )

    private fun snapshot(
        conversation: Conversation = this.conversation(),
        messages: List<ChatMessage> = emptyList(),
        subagents: List<SubagentState> = emptyList(),
        tokenUsage: TokenUsage = TokenUsage(),
        contextUsedTokens: Long = 0L,
        requestCount: Int = 0,
        pendingQuestion: QuestionRequest? = null,
        pendingPlanApproval: PlanApprovalRequest? = null,
        pendingExecutionApprovals: List<ExecutionApprovalRequest> = emptyList(),
        planApprovals: List<PlanApprovalRequest> = emptyList(),
        todos: List<TodoItem> = emptyList(),
        errorMessage: String? = null,
        errorId: String? = null,
        errorDiagnostic: String? = null,
        errorIsStreamInterrupted: Boolean = false,
        awaitingModelResponse: Boolean = false,
        compactionRunning: Boolean = false,
    ) = ConversationSnapshot(
        conversation = conversation,
        messages = messages,
        subagents = subagents,
        tokenUsage = tokenUsage,
        contextUsedTokens = contextUsedTokens,
        requestCount = requestCount,
        cost = CostSummary(),
        pendingQuestion = pendingQuestion,
        pendingPlanApproval = pendingPlanApproval,
        pendingExecutionApprovals = pendingExecutionApprovals,
        planApprovals = planApprovals,
        todos = todos,
        errorMessage = errorMessage,
        errorId = errorId,
        errorDiagnostic = errorDiagnostic,
        errorIsStreamInterrupted = errorIsStreamInterrupted,
        awaitingModelResponse = awaitingModelResponse,
        compactionRunning = compactionRunning,
    )
}

/** 断言非空并返回（kotlin.test 无内置 assertIsNotNull）。 */
private fun <T : Any> assertIsNotNull(value: T?): T {
    if (value == null) throw AssertionError("Expected non-null value")
    return value
}
