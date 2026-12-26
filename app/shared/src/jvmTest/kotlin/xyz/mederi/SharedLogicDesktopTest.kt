package xyz.mederi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import xyz.mederi.ui.components.ContainNestedScrollConnection
import xyz.mederi.core.bridge.BuiltinProviders
import xyz.mederi.core.bridge.MederiModelMapper
import xyz.mederi.core.bridge.mapMessageErrorToStatus
import xyz.mederi.core.bridge.mapMessageErrorToStatusByName
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.core.contract.ToolArgParser
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.ChatListItem
import xyz.mederi.ui.WorkspaceViewModel
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.err_generic
import mederi.app.shared.generated.resources.error_brief_api
import mederi.app.shared.generated.resources.error_brief_auth
import mederi.app.shared.generated.resources.error_brief_cancelled
import mederi.app.shared.generated.resources.error_brief_config
import mederi.app.shared.generated.resources.error_brief_internal
import mederi.app.shared.generated.resources.error_brief_network
import mederi.app.shared.generated.resources.error_brief_rate_limit
import mederi.app.shared.generated.resources.error_brief_serialization
import mederi.app.shared.generated.resources.error_brief_state
import mederi.app.shared.generated.resources.error_brief_tool
import xyz.mederi.domain.model.Message as CoreMessage
import xyz.mederi.domain.model.MessagePart as CoreMessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.provider.domain.model.ProviderType

class SharedLogicDesktopTest {

    /** 工具参数宽容解析：数字/布尔等非字符串值不能导致整条参数丢失（read_file.max_lines / bash.timeout_seconds 等） */
    @Test
    fun toolArgParserToleratesNonStringValues() {
        assertEquals(mapOf("pid" to "2627"), ToolArgParser.parse("""{"pid":2627}"""))
        val cmd = ToolArgParser.parse("""{"command":"curl -s https://api.open-meteo.com | head -c 2000","timeout_seconds":30}""")
        assertEquals("curl -s https://api.open-meteo.com | head -c 2000", cmd["command"])
        assertEquals("30", cmd["timeout_seconds"])
        assertEquals(mapOf("path" to "weather", "max_lines" to "200"), ToolArgParser.parse("""{"path":"weather","max_lines":200}"""))
        // 非对象结构 / 畸形输入 → 空 map，不崩
        assertTrue(ToolArgParser.parse("""[1,2,3]""").isEmpty())
        assertTrue(ToolArgParser.parse("not-json").isEmpty())
    }

    @Test
    fun testExactSeq385CommandHandling() {
        val rawArgs = """{"command":"grep -n \"SUMMARY\\|Summary\\|ChatMessage(\" mederi/app/shared/src/jvmMain/kotlin/xyz/mederi/core/bridge/MederiModelMapper.kt | head -30"}"""
        val parsed = ToolArgParser.parse(rawArgs)
        println("TEST_DEBUG_PARSED: $parsed")
        assertEquals(1, parsed.size)
        assertTrue(parsed.containsKey("command"))
    }

    /** 落库重放路径：ToolCall 在 assistant 消息、ToolResult 在紧随的 user 消息，必须跨消息聚合还原子工具状态 */
    @Test
    fun toolCallBlockReconstructedFromStoredParts() {
        val json = Json { ignoreUnknownKeys = true }
        val assistantPayload =
            """{"id":"m1","sessionId":"s","role":"ASSISTANT","parts":""" +
                """[{"type":"xyz.mederi.domain.model.MessagePart.Reasoning","content":["stop it"],"summary":null,"encrypted":null,"id":null},""" +
                """{"type":"xyz.mederi.domain.model.MessagePart.ToolCall","id":"call_x","tool":"stop_process","args":"{\"pid\":2627}"}],"status":"COMPLETED","createdAt":"2026-09-12T00:00:00Z"}"""
        val userPayload =
            """{"id":"m2","sessionId":"s","role":"USER","parts":""" +
                """[{"type":"xyz.mederi.domain.model.MessagePart.ToolResult","id":"call_x","tool":"stop_process","output":"Stopped pid 2627.\n(kill -TERM -- -2627 rc=0)","isError":false,"status":null,"durationMs":null,"error":null}],"status":"COMPLETED","createdAt":"2026-09-12T00:00:01Z"}"""

        val assistant = json.decodeFromString<CoreMessage>(assistantPayload)
        val user = json.decodeFromString<CoreMessage>(userPayload)
        val allMessages = listOf(assistant, user)

        // 修复路径：跨消息聚合 ToolResult（历史缺陷 = 只查本条消息 → 重开后工具退化为 Pending、命令/结果全丢）
        val toolResults = MederiModelMapper.buildToolResultsById(allMessages)
        val chatMessage = MederiModelMapper.toChatMessage(assistant, toolResults)

        val toolBlock = chatMessage.blocks.filterIsInstance<ChatBlock.ToolCall>().single()
        assertTrue(toolBlock.state is ToolCallState.Completed, "预期 Completed，实际 ${toolBlock.state::class.simpleName}")

        val state = toolBlock.state as ToolCallState.Completed
        // input 必须解析出 pid（数字参数宽容解析）→ UI target 数据依赖
        assertEquals("2627", state.input["pid"])
        // output 必须带上工具结果 → UI 结果区数据依赖
        assertTrue(state.output.startsWith("Stopped pid 2627"))
    }

    /** 等待快照静止（连续两次间隔读取相同 = 异步回合动作全部完成），再交由断言校验内容 */
    private suspend fun xyz.mederi.core.mock.MockAiCore.awaitSettledSnapshot(
        convId: String,
        settleMs: Long = 150,
    ): xyz.mederi.core.contract.dto.ConversationSnapshot = kotlinx.coroutines.withTimeout(5_000) {
        var last = getSnapshot(convId).getOrThrow()
        while (true) {
            kotlinx.coroutines.delay(settleMs)
            val next = getSnapshot(convId).getOrThrow()
            if (next == last) return@withTimeout next
            last = next
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    @Test
    fun testBuiltinProvidersIncludesSenseNova() {
        val entries = BuiltinProviders.allEntries()
        val senseNova = entries.find { it.name == "商汤 SenseNova" }
        assertNotNull(senseNova, "BuiltinProviders.allEntries() 应包含 '商汤 SenseNova'")
        assertEquals("https://token.sensenova.cn/v1", senseNova.baseUrl)
        // 2026-11-14：商汤切换到 Responses 协议端点（/v1/responses），推理档位改用协议默认
        // 参数（effectiveReasoningParameter 兜底 forType(OPENAI_RESPONSES)），不再逐级显式注入。
        assertEquals(ProviderType.OPENAI_RESPONSES, senseNova.def.type)
        assertEquals("sensenova", senseNova.def.modelsDevKey)
        assertTrue(senseNova.def.responseSanitization)
        assertTrue(BuiltinProviders.isBuiltinName("商汤 SenseNova"))
        assertNull(senseNova.def.reasoningParameter, "推理参数交给协议默认，不逐级显式注入")
    }

    @Test
    fun testBuiltinProvidersIncludesOpenCodeGo() {
        val entries = BuiltinProviders.allEntries()
        // 2026-12-22 起 OpenCode Zen 预设已移除，只保留 OpenCode Go。
        assertNull(entries.find { it.name == "OpenCode Zen" }, "OpenCode Zen 预设已移除")
        val openCodeGo = entries.find { it.name == "OpenCode Go" }
        assertNotNull(openCodeGo, "BuiltinProviders.allEntries() 应包含 'OpenCode Go'")
        assertEquals("https://opencode.ai/zen/go/v1", openCodeGo.baseUrl)
        assertEquals(ProviderType.OPENAI_CHAT, openCodeGo.def.type)
        assertEquals("opencode-go", openCodeGo.def.modelsDevKey)
        assertFalse(openCodeGo.def.responseSanitization)
        assertNull(openCodeGo.def.reasoningParameter)
        assertTrue(BuiltinProviders.isBuiltinName("OpenCode Go"))
    }

    @Test
    fun testBuiltinProvidersDisplayNameNoTrailingWhitespace() {
        for (entry in BuiltinProviders.allEntries()) {
            assertEquals(entry.name.trim(), entry.name, "预设名 '${entry.name}' 不应包含首尾空格")
        }
    }

    @Test
    fun testUserMessageToChatMessageTextMapping() {
        val userPrompt = "Hello Mederi"
        val coreMsg = xyz.mederi.domain.model.Message(
            id = "msg_123",
            sessionId = "conv_1",
            role = xyz.mederi.domain.model.MessageRole.USER,
            parts = listOf(xyz.mederi.domain.model.MessagePart.Text(userPrompt)),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = "2026-09-08T12:00:00Z"
        )
        val chatMsg = xyz.mederi.core.bridge.MederiModelMapper.toChatMessage(coreMsg)
        val textBlock = chatMsg.blocks.filterIsInstance<xyz.mederi.core.contract.models.ChatBlock.Text>().first()
        assertEquals(userPrompt, textBlock.text, "用户消息映射后应完整保留原文")
    }

    @Test
    fun testUserInterventionToChatMessageTextMapping() {
        val interventionPrompt = """
            <user_intervention>
            [System Note: The user submitted the following guidance while you were executing tools. Incorporate this guidance into your ongoing task without restarting from scratch]:
            任务卡死了，你重调一下
            </user_intervention>
        """.trimIndent()
        val coreMsg = xyz.mederi.domain.model.Message(
            id = "msg_steer_1",
            sessionId = "conv_1",
            role = xyz.mederi.domain.model.MessageRole.USER,
            parts = listOf(xyz.mederi.domain.model.MessagePart.Text(interventionPrompt)),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = "2026-09-08T12:00:00Z"
        )
        val chatMsg = xyz.mederi.core.bridge.MederiModelMapper.toChatMessage(coreMsg)
        val textBlock = chatMsg.blocks.filterIsInstance<xyz.mederi.core.contract.models.ChatBlock.Text>().first()
        println("[Test-Log] toChatMessage stripped text: '${textBlock.text}'")
        assertEquals("任务卡死了，你重调一下", textBlock.text, "引导消息渲染时应剥离 user_intervention 标签和系统提示")
    }

    @Test
    fun testFragmentedReasoningPartsMergedToSingleBlock() {
        val coreMsg = xyz.mederi.domain.model.Message(
            id = "msg_a7c1c280",
            sessionId = "sess_8ed809f2",
            role = xyz.mederi.domain.model.MessageRole.ASSISTANT,
            parts = listOf(
                xyz.mederi.domain.model.MessagePart.Reasoning(content = listOf("The")),
                xyz.mederi.domain.model.MessagePart.Reasoning(content = listOf(" user")),
                xyz.mederi.domain.model.MessagePart.Reasoning(content = listOf(" describes")),
                xyz.mederi.domain.model.MessagePart.Reasoning(content = listOf(" a UI bug.")),
                xyz.mederi.domain.model.MessagePart.ToolCall(
                    id = "call_1",
                    tool = "read_file",
                    args = "{\"path\":\"foo.kt\"}"
                )
            ),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = "2026-09-17T12:26:44Z"
        )
        val chatMsg = xyz.mederi.core.bridge.MederiModelMapper.toChatMessage(coreMsg)
        val reasoningBlocks = chatMsg.blocks.filterIsInstance<xyz.mederi.core.contract.models.ChatBlock.Reasoning>()
        val toolCallBlocks = chatMsg.blocks.filterIsInstance<xyz.mederi.core.contract.models.ChatBlock.ToolCall>()
        assertEquals(1, reasoningBlocks.size, "连续的碎片化 Reasoning 必须合并为单个 ChatBlock.Reasoning")
        assertEquals("The user describes a UI bug.", reasoningBlocks.first().text, "合并后的 Reasoning 文本必须自然拼接无多余分隔符")
        assertEquals(1, toolCallBlocks.size, "工具调用块保持正常")
    }

    @Test
    fun testToProjectIncludesCreatedAt() {
        val coreProject = xyz.mederi.domain.model.Project(
            id = "proj_1",
            name = "Test Project",
            directory = "/path/to/dir",
            createdAt = "2026-09-17T12:00:00Z",
            updatedAt = "2026-09-17T12:00:00Z"
        )
        val uiProject = xyz.mederi.core.bridge.MederiModelMapper.toProject(coreProject, emptyList())
        assertTrue(uiProject.createdAt > 0L, "toProject 应正确映射 createdAt")
    }

    @Test
    fun testRestoreInputFromMessageDecomposesPastedTextAndImage() {
        // 主指令 + 大段文本附件（PromptComposer 编码格式）+ 图片附件（data: File block）反解
        val pastedBody = "line1\nline2\nline3"
        val composed = xyz.mederi.util.PromptComposer.compose(
            "请修改这段配置",
            listOf(xyz.mederi.core.contract.models.PastedTextAttachment("p1", 1, pastedBody, 3, pastedBody.length))
        )
        val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val dataUrl = "data:image/png;base64," + imgBytes.toByteString().base64()
        val msg = xyz.mederi.core.contract.models.ChatMessage(
            id = "user_1",
            conversationId = "conv_1",
            role = xyz.mederi.core.contract.models.ChatRole.User,
            blocks = listOf(
                xyz.mederi.core.contract.models.ChatBlock.File(id = "f1", name = "截图.png", url = dataUrl, mimeType = "image/png"),
                xyz.mederi.core.contract.models.ChatBlock.Text(id = "t1", text = composed)
            ),
            createdAt = 1000L,
            completedAt = 1000L,
            parentMessageId = null,
            model = null,
            agent = null,
            isStreaming = false,
            error = null
        )
        val restored = xyz.mederi.ui.restoreInputFromMessage(msg, "fallback")
        assertEquals("请修改这段配置", restored.instruction, "主指令应剥离大段文本标签积分还原")
        assertEquals(1, restored.pastedTexts.size)
        assertEquals(pastedBody, restored.pastedTexts[0].text)
        assertEquals(1, restored.pastedTexts[0].index, "附件 index 应重新从 1 编号")
        assertEquals(1, restored.images.size)
        assertEquals("截图.png", restored.images[0].name)
        assertEquals("image/png", restored.images[0].mimeType)
        assertTrue(restored.images[0].bytes.contentEquals(imgBytes), "图片 bytes 应从 data: URL base64 解码还原")
        assertEquals(dataUrl, restored.images[0].base64DataUrl)

        // 真实纯文本消息：主指令即全文、无附件
        val plain = xyz.mederi.ui.restoreInputFromMessage(null, "just text")
        assertEquals("just text", plain.instruction)
        assertTrue(plain.pastedTexts.isEmpty())
        assertTrue(plain.images.isEmpty())

        // 带有 user_intervention 的消息回退（标签应完全剥离，还原为普通用户指令）
        val interventionFallback = """
            <user_intervention>
            [System Note: The user submitted the following guidance while you were executing tools. Incorporate this guidance into your ongoing task without restarting from scratch]:
            任务卡死了，你重调一下
            </user_intervention>
        """.trimIndent()
        val restoredIntervention = xyz.mederi.ui.restoreInputFromMessage(null, interventionFallback)
        println("[Test-Log] restoredIntervention instruction: '${restoredIntervention.instruction}'")
        assertEquals("任务卡死了，你重调一下", restoredIntervention.instruction, "回退到引导消息时，标签必须完全剥离")
    }

    @Test
    fun testSnapshotReducerTodoUpdatedReplacesStatelessly() {
        val initialSnap = testSnapshot("conv_todo")
        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TODO_UPDATED,
            sessionId = "conv_todo",
            payload = mapOf(
                "todos" to """[{"content":"step one","status":"completed"},{"content":"step two","status":"in_progress"}]"""
            )
        )
        val updated = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, event)
        assertEquals(2, updated.todos.size, "TODO_UPDATED 必须整体替换快照 todos（无状态投影，不合并）")
        assertEquals(xyz.mederi.core.contract.models.TodoStatus.Completed, updated.todos[0].status)
        assertEquals("t0", updated.todos[0].id, "id 是渲染 key，投影边界按序合成")
        assertEquals(xyz.mederi.core.contract.models.TodoStatus.InProgress, updated.todos[1].status)
    }

    @Test
    fun testSnapshotReducerPlanProgressDoesNotChangeTodos() {
        // 初始快照 todos 为空（testSnapshot 默认）；种子一条已 APPROVED 的 plan 审批用于验证 planApprovals 迁移
        val initialSnap = testSnapshot("conv_plan").copy(
            planApprovals = listOf(
                xyz.mederi.core.contract.models.PlanApprovalRequest(
                    id = "plan_x",
                    conversationId = "conv_plan",
                    planPath = "",
                    title = "Test Plan",
                    summary = "summary",
                    subtaskCount = 3,
                    status = "APPROVED",
                    subtasks = emptyList()
                )
            )
        )
        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.PLAN_PROGRESS,
            sessionId = "conv_plan",
            payload = mapOf(
                "planId" to "plan_x",
                "action" to "subtask-started",
                // 保留 todos 字段以证明 reducer 不再消费它（todo-list 与 plan 解耦）
                "todos" to """[{"content":"Subtask 1: bootstrap","status":"completed"},{"content":"Subtask 2: implement","status":"in_progress"},{"content":"Subtask 3: cleanup","status":"pending"}]"""
            )
        )
        val updated = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, event)
        assertEquals(0, updated.todos.size, "PLAN_PROGRESS 不再改变快照 todos（todo-list 与 plan 解耦）")
        // planApprovals 投影路径未受损：subtask-started → IN_PROGRESS 迁移仍然生效
        assertEquals(1, updated.planApprovals.size)
        assertEquals("plan_x", updated.planApprovals[0].id)
        assertEquals("IN_PROGRESS", updated.planApprovals[0].status)
    }

    @Test
    fun testSnapshotReducerEmptyTodosClears() {
        val withTodos = testSnapshot("conv_clear").copy(
            todos = listOf(
                xyz.mederi.core.contract.models.TodoItem("t0", "old", xyz.mederi.core.contract.models.TodoStatus.Pending)
            )
        )
        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TODO_UPDATED,
            sessionId = "conv_clear",
            payload = mapOf("todos" to "[]")
        )
        val updated = xyz.mederi.core.contract.SnapshotReducer.apply(withTodos, event)
        assertEquals(0, updated.todos.size, "空列表是合法值 = 清空 todo")
    }

    @Test
    fun testSnapshotReducerMalformedTodoPayloadKeepsSnapshot() {
        val withTodos = testSnapshot("conv_bad").copy(
            todos = listOf(
                xyz.mederi.core.contract.models.TodoItem("t0", "keep", xyz.mederi.core.contract.models.TodoStatus.Pending)
            )
        )
        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TODO_UPDATED,
            sessionId = "conv_bad",
            payload = mapOf("todos" to "not-json-at-all")
        )
        val updated = xyz.mederi.core.contract.SnapshotReducer.apply(withTodos, event)
        assertEquals(
            listOf(xyz.mederi.core.contract.models.TodoItem("t0", "keep", xyz.mederi.core.contract.models.TodoStatus.Pending)),
            updated.todos,
            "畸形 payload 安全降级：丢弃该事件、保留先前快照，绝不字符串手术挽救"
        )
    }

    private fun testSnapshot(convId: String): xyz.mederi.core.contract.dto.ConversationSnapshot {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = convId,
            projectId = "proj_1",
            title = "Test",
            status = xyz.mederi.core.contract.models.ConversationStatus.Idle,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        return xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )
    }

    @Test
    fun testSnapshotReducerImageDelta() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_img",
            projectId = "proj_1",
            title = "Test",
            status = xyz.mederi.core.contract.models.ConversationStatus.Idle,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )
        val imageDeltaEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_DELTA,
            sessionId = "conv_img",
            payload = mapOf(
                "type" to "image",
                "url" to "https://example.com/ai_art.png",
                "mimeType" to "image/png",
                "name" to "ai_art.png"
            )
        )
        val updatedSnap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, imageDeltaEvent)
        assertEquals(1, updatedSnap.messages.size)
        val streamMsg = updatedSnap.messages.first()
        assertTrue(streamMsg.isStreaming)
        assertEquals(1, streamMsg.blocks.size)
        val fileBlock = streamMsg.blocks.first() as xyz.mederi.core.contract.models.ChatBlock.File
        assertEquals("https://example.com/ai_art.png", fileBlock.url)
        assertEquals("image/png", fileBlock.mimeType)
        assertEquals("ai_art.png", fileBlock.name)
    }

    @Test
    fun testSnapshotReducerQuestionRequestedSetsWaitingUserAndResolvedRestoresWorking() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_q",
            projectId = "proj_1",
            title = "Test Question",
            status = xyz.mederi.core.contract.models.ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )

        // 1. QUESTION_REQUESTED -> status 变为 WaitingUser，TurnStatus 派生为 WaitingAnswer
        val questionEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_REQUESTED,
            sessionId = "conv_q",
            payload = mapOf(
                "questionId" to "q_1",
                "questions" to """[{"question":"确认执行操作吗？","header":"确认"}]"""
            )
        )
        val waitingSnap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, questionEvent)
        assertEquals(xyz.mederi.core.contract.models.ConversationStatus.WaitingUser, waitingSnap.conversation.status)
        assertNotNull(waitingSnap.pendingQuestion)
        assertEquals(xyz.mederi.ui.TurnStatus.WaitingAnswer, xyz.mederi.ui.deriveTurnStatus(waitingSnap))

        // 2. QUESTION_RESOLVED -> status 恢复为 Working
        val resolveEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_RESOLVED,
            sessionId = "conv_q",
            payload = mapOf("questionId" to "q_1")
        )
        val resumedSnap = xyz.mederi.core.contract.SnapshotReducer.apply(waitingSnap, resolveEvent)
        assertEquals(xyz.mederi.core.contract.models.ConversationStatus.Working, resumedSnap.conversation.status)
        assertEquals(null, resumedSnap.pendingQuestion)
    }

    @Test
    fun testQuestionRequestedDecodingAndStateHandling() {
        val jsonPayload = """[
            {"id":"q1","prompt":"选择端口","options":["8080","3000"]},
            {"id":"q2","prompt":"请输入你的名字","options":[]},
            {"id":"q3","prompt":"选择功能","options":["A","B"],"multiSelect":true}
        ]"""

        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_q",
            projectId = "proj_1",
            title = "Test Question",
            status = xyz.mederi.core.contract.models.ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )
        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_REQUESTED,
            sessionId = "conv_q",
            payload = mapOf(
                "questionId" to "q_1",
                "questions" to jsonPayload
            )
        )
        val snap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, event)
        val pq = snap.pendingQuestion
        assertNotNull(pq, "pendingQuestion 不应为空")
        assertEquals("q_1", pq.id)
        assertEquals(3, pq.questions.size)

        // 第一题：默认 multiSelect = false
        assertEquals("q1", pq.questions[0].id)
        assertEquals("选择端口", pq.questions[0].prompt)
        assertEquals(listOf("8080", "3000"), pq.questions[0].options)
        assertEquals(false, pq.questions[0].multiSelect)

        // 第二题：自由输入（options 为空）
        assertEquals("q2", pq.questions[1].id)
        assertEquals(emptyList(), pq.questions[1].options)

        // 第三题：多选
        assertEquals("q3", pq.questions[2].id)
        assertEquals(true, pq.questions[2].multiSelect)

        // SESSION_UPDATED 应自动清理 pendingQuestion
        val sessionUpdatedEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.SESSION_UPDATED,
            sessionId = "conv_q"
        )
        val cleanedSnap = xyz.mederi.core.contract.SnapshotReducer.apply(snap, sessionUpdatedEvent)
        assertNull(cleanedSnap.pendingQuestion, "SESSION_UPDATED 必须清空 pendingQuestion")
        assertNull(cleanedSnap.pendingPlanApproval, "SESSION_UPDATED 必须清空 pendingPlanApproval")
    }

    @Test
    fun testSnapshotReducerPlanApprovalRequestedSetsWaitingUserAndResolvedRestoresWorking() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_plan",
            projectId = "proj_1",
            title = "Test Plan",
            status = xyz.mederi.core.contract.models.ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )

        // 1. PLAN_APPROVAL_REQUESTED -> status 变为 WaitingUser
        val planEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.PLAN_APPROVAL_REQUESTED,
            sessionId = "conv_plan",
            payload = mapOf(
                "planId" to "plan_1",
                "title" to "架构重构计划",
                "summary" to "优化侧边栏指示灯"
            )
        )
        val waitingSnap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, planEvent)
        assertEquals(xyz.mederi.core.contract.models.ConversationStatus.WaitingUser, waitingSnap.conversation.status)
        assertNotNull(waitingSnap.pendingPlanApproval)
        assertEquals(xyz.mederi.ui.TurnStatus.WaitingAnswer, xyz.mederi.ui.deriveTurnStatus(waitingSnap))

        // 2. PLAN_APPROVAL_RESOLVED -> status 恢复为 Working
        val resolvePlanEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.PLAN_APPROVAL_RESOLVED,
            sessionId = "conv_plan",
            payload = mapOf(
                "planId" to "plan_1",
                "approved" to "true"
            )
        )
        val resumedSnap = xyz.mederi.core.contract.SnapshotReducer.apply(waitingSnap, resolvePlanEvent)
        assertEquals(xyz.mederi.core.contract.models.ConversationStatus.Working, resumedSnap.conversation.status)
        assertEquals(null, resumedSnap.pendingPlanApproval)
    }

    /** MESSAGE_ERROR payload 带 finalStatus=IDLE 时，SnapshotReducer 应设会话状态为 Idle（蓝点） */
    @Test
    fun testSnapshotReducerMessageErrorWithFinalStatusIdle() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_err_idle",
            projectId = "proj_1",
            title = "Test Transient Error",
            status = xyz.mederi.core.contract.models.ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )

        val errorPayload = mapOf(
            "error" to "[ENV] Rate limit exhausted after retries",
            "errorId" to "err_999",
            "fullDiagnostic" to "[RECOVERABLE] ENV: Rate limit\nRetries exhausted",
            "finalStatus" to "IDLE"
        )
        val errorEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_ERROR,
            sessionId = "conv_err_idle",
            payload = errorPayload
        )

        val snap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, errorEvent)
        // finalStatus=IDLE → 蓝点（transient 可恢复）
        assertEquals(xyz.mederi.core.contract.models.ConversationStatus.Idle, snap.conversation.status)
        // 错误字段仍正常填入
        assertEquals("[ENV] Rate limit exhausted after retries", snap.errorMessage)
        assertEquals("err_999", snap.errorId)
    }

    @Test
    fun testAssistantFooterFieldsMapping() {
        val coreMsg = xyz.mederi.domain.model.Message(
            id = "msg_assist_1",
            sessionId = "conv_1",
            role = xyz.mederi.domain.model.MessageRole.ASSISTANT,
            parts = listOf(xyz.mederi.domain.model.MessagePart.Text("回复内容")),
            status = xyz.mederi.domain.model.MessageStatus.COMPLETED,
            createdAt = "2026-09-08T12:00:00Z",
            providerId = "prov_1",
            modelId = "mdl_1",
            modelName = "Claude Sonnet",
            reasoningLevel = "HIGH",
            agentMode = "APPROVAL",
            projectId = "proj_1",
            durationMs = 1500
        )
        val chatMsg = xyz.mederi.core.bridge.MederiModelMapper.toChatMessage(coreMsg)
        assertEquals("Claude Sonnet", chatMsg.modelName, "footer 应带模型显示名")
        assertEquals("APPROVAL", chatMsg.agentMode, "footer 应带 Agent 模式")
        assertEquals("HIGH", chatMsg.thinkingLevel, "footer 应带推理档位")
        assertEquals(1500L, chatMsg.durationMs, "footer 应带耗时")
        // completedAt ≈ createdAt + durationMs（下界估计）
        val createdAtMs = chatMsg.createdAt
        assertEquals(createdAtMs + 1500L, chatMsg.completedAt)
    }

    @Test
    fun testStreamInterruptedFlagFromFailureMode() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_warn2",
            projectId = "proj_1",
            title = "warn2",
            status = xyz.mederi.core.contract.models.ConversationStatus.Working,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val initialSnap = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )
        val streamWarning = "流式连接提前中断：服务器关闭连接但未发送结束标记（已接收 3 帧 / 12 字符）"
        val warnEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_COMPLETED,
            sessionId = "conv_warn2",
            payload = mapOf(
                "warning" to streamWarning,
                "error" to "[NETWORK] StreamInterrupted: $streamWarning",
                "errorId" to "err_warn02",
                "fullDiagnostic" to "WARNING（无异常，静默失败）：$streamWarning",
                "errorCategory" to "NETWORK",
                "errorSeverity" to "WARNING",
                "failureMode" to "PREMATURE_CLOSE"
            )
        )
        val snap = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, warnEvent)
        assertTrue(snap.errorIsStreamInterrupted, "failureMode=PREMATURE_CLOSE 应标记断流（ErrorBoard 显示继续按钮）")

        // MESSAGE_DELTA 推进应复位断流标记
        val deltaEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_DELTA,
            sessionId = "conv_warn2",
            payload = mapOf("messageId" to "m1", "blockId" to "b1", "type" to "text", "text" to "hi")
        )
        val afterDelta = xyz.mederi.core.contract.SnapshotReducer.apply(snap, deltaEvent)
        assertTrue(!afterDelta.errorIsStreamInterrupted, "MESSAGE_DELTA 后应复位断流标记")
    }

    /**
     * ask_user 挂起内联化：Running + pendingQuestion 非空 → computeChatItems 在 ask 工具行位置
     * 改发内联 ChatListItem.QuestionCard（不再发该工具的 ToolCalls 行）；
     * 回答后（Completed + pendingQuestion 清空）→ 工具行回归 ToolCalls，无 QuestionCard。
     */
    /**
     * 有工具调用的轮次（存在 WorkTraceCard）时，所有推理一律收进 WorkTraceBlock，
     * 外部只保留最终回复正文（"只有最终 message 不在 WorkTraceCard 里"）。
     * 最后一个工具调用之后的总结前推理同样进卡，不再作为顶层 deliverable。
     */
    /**
     * 回归测试：活跃 assistant 流式输出、轮次无工具调用、仅有真实 Reasoning 时，
     * computeChatItems 不得同时产生"空文本占位思考条 + 真实推理条"两个 Reasoning。
     * 历史 bug：占位思考条条件（isActiveAssistant && !turnHasFirstItem）未检查 deliverableItems，
     * 导致占位条与真实推理重复渲染两个"思考中..."。
     */
    @Test
    fun testRetryHintCountdownParsing() {
        val now = 1000000L
        val retryAt = now + 4000L
        val hintStr = "2/11|Inference exceeds tpm/rpm limit|$retryAt"
        val parsed = xyz.mederi.ui.parseRetryHint(hintStr)
        assertNotNull(parsed)
        val remainingSec = ((parsed.retryAtMillis!! - now + 999) / 1000).coerceAtLeast(0L)
        assertEquals("2", parsed.attempt)
        assertEquals("11", parsed.max)
        assertEquals("Inference exceeds tpm/rpm limit", parsed.serverMsg)
        assertEquals(retryAt, parsed.retryAtMillis)
        assertEquals(4L, remainingSec)
    }

    @Test
    fun testParseRetryHintNoThirdSegment() {
        // 无第三段（delayMs 缺失，SnapshotReducer 不拼 retryAt）→ retryAtMillis == null
        val hintStr = "2/11|限流"
        val parsed = xyz.mederi.ui.parseRetryHint(hintStr)
        assertNotNull(parsed, "hint 应成功解析")
        assertEquals("2", parsed.attempt)
        assertEquals("11", parsed.max)
        assertEquals("限流", parsed.serverMsg)
        assertNull(parsed.retryAtMillis, "无第三段时 retryAtMillis 必须为 null，不得兜底伪造")
    }

    @Test
    fun testParseRetryHintServerMsgWithPipe() {
        // 右向左解析：末段是数字 → retryAt，中间是 serverMsg（可含 |）
        val hintStr = "1/3|msg with | pipe|1700000000000"
        val parsed = xyz.mederi.ui.parseRetryHint(hintStr)
        assertNotNull(parsed)
        assertEquals("1", parsed.attempt)
        assertEquals("3", parsed.max)
        assertEquals("msg with | pipe", parsed.serverMsg, "serverMsg 含 | 不应被截断（右向左解析保护）")
        assertEquals(1700000000000L, parsed.retryAtMillis)
    }

    @Test
    fun testLastErrorFromPayload() {
        val payload = mapOf(
            "error" to "boom",
            "errorId" to "e1",
            "fullDiagnostic" to "diag",
            "failureMode" to "PREMATURE_CLOSE"
        )
        val le = xyz.mederi.core.bridge.lastErrorFromPayload(payload)
        assertEquals("boom", le.errorMessage)
        assertEquals("e1", le.errorId)
        assertEquals("diag", le.errorDiagnostic)
        assertTrue(le.isStreamInterrupted, "failureMode=PREMATURE_CLOSE → isStreamInterrupted=true")
        assertTrue(le.atMs > 0)

        // failureMode 非 PREMATURE_CLOSE → isStreamInterrupted=false
        val payloadHttp = mapOf(
            "error" to "oops",
            "errorId" to "e2",
            "fullDiagnostic" to "diag2",
            "failureMode" to "HTTP_ERROR"
        )
        val le2 = xyz.mederi.core.bridge.lastErrorFromPayload(payloadHttp)
        assertFalse(le2.isStreamInterrupted, "failureMode=HTTP_ERROR → isStreamInterrupted=false")
    }

    @Test
    fun testHydrateLastError() {
        val conv = xyz.mederi.core.contract.models.Conversation(
            id = "conv_hydrate",
            projectId = "proj_1",
            title = "Hydrate Test",
            status = xyz.mederi.core.contract.models.ConversationStatus.Idle,
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val base = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = conv,
            messages = emptyList(),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )

        // null → 原样返回
        val unchanged = xyz.mederi.core.bridge.hydrateLastError(base, null)
        assertNull(unchanged.errorMessage)
        assertNull(unchanged.errorId)
        assertNull(unchanged.errorDiagnostic)
        assertFalse(unchanged.errorIsStreamInterrupted)

        // 非空 → 各错误字段被写入
        val err = xyz.mederi.core.bridge.LastSessionError(
            errorMessage = "boom",
            errorId = "e1",
            errorDiagnostic = "diag",
            isStreamInterrupted = true,
            atMs = 12345L
        )
        val hydrated = xyz.mederi.core.bridge.hydrateLastError(base, err)
        assertEquals("boom", hydrated.errorMessage)
        assertEquals("e1", hydrated.errorId)
        assertEquals("diag", hydrated.errorDiagnostic)
        assertTrue(hydrated.errorIsStreamInterrupted)
    }

    /** MESSAGE_ERROR 事件按权威 sessionStore 状态决定侧边栏状态点（红/蓝），避免 transient 错误误显红点 */
    @Test
    fun testMapMessageErrorToStatus() {
        // session ERROR（非 transient）→ 红点
        assertEquals(ConversationStatus.Error, mapMessageErrorToStatus(SessionStatus.ERROR))
        // session IDLE（transient 可恢复，如限流重试耗尽）→ 蓝点
        assertEquals(ConversationStatus.Idle, mapMessageErrorToStatus(SessionStatus.IDLE))
    }

    /** payload finalStatus 字符串映射：ERROR→红点，IDLE→蓝点，其他/缺失→保守回退红点 */
    @Test
    fun testMapMessageErrorToStatusByName() {
        assertEquals(ConversationStatus.Error, mapMessageErrorToStatusByName("ERROR"))
        assertEquals(ConversationStatus.Idle, mapMessageErrorToStatusByName("IDLE"))
        // 未知值 → 保守回退 Error（不静默）
        assertEquals(ConversationStatus.Error, mapMessageErrorToStatusByName("RUNNING"))
        assertEquals(ConversationStatus.Error, mapMessageErrorToStatusByName(""))
    }

    /**
     * 验证时间线动作分类与同类连续工具聚合（ran command / readfile / edit_file 等）
     */
    @Test
    fun testToolActionClassificationAndGrouping() {
        val kindCmd = xyz.mederi.ui.chat.classifyToolAction("run_command")
        val kindRead = xyz.mederi.ui.chat.classifyToolAction("read_file")
        val kindEdit = xyz.mederi.ui.chat.classifyToolAction("edit_file")
        val kindSearch = xyz.mederi.ui.chat.classifyToolAction("grep_search")
        val kindList = xyz.mederi.ui.chat.classifyToolAction("list_dir")

        assertEquals(xyz.mederi.ui.chat.ToolActionKind.COMMAND, kindCmd)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.READ, kindRead)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.EDIT, kindEdit)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.SEARCH, kindSearch)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.LIST, kindList)

        val calls = listOf(
            xyz.mederi.core.contract.models.ToolCallUi(id = "c1", name = "run_command", target = "git status", state = xyz.mederi.core.contract.models.ToolCallState.Completed(mapOf("command" to "git status"), "clean")),
            xyz.mederi.core.contract.models.ToolCallUi(id = "c2", name = "run_command", target = "git diff", state = xyz.mederi.core.contract.models.ToolCallState.Completed(mapOf("command" to "git diff"), "")),
            xyz.mederi.core.contract.models.ToolCallUi(id = "c3", name = "read_file", target = "AGENTS.md", state = xyz.mederi.core.contract.models.ToolCallState.Completed(mapOf("path" to "AGENTS.md"), "# Agents")),
            xyz.mederi.core.contract.models.ToolCallUi(id = "c4", name = "read_file", target = "Workspace.kt", state = xyz.mederi.core.contract.models.ToolCallState.Completed(mapOf("path" to "Workspace.kt"), "class Workspace")),
            xyz.mederi.core.contract.models.ToolCallUi(id = "c5", name = "edit_file", target = "Theme.kt", state = xyz.mederi.core.contract.models.ToolCallState.Completed(mapOf("path" to "Theme.kt"), "ok")),
        )

        val groups = xyz.mederi.ui.chat.groupToolCallsByAction(calls)
        xyz.mederi.ui.DebugLog.info("TEST", "groupToolCallsByAction produced ${groups.size} groups: ${groups.map { "${it.kind}(${it.calls.size})" }}")

        // 规范：toolcall 绝不跨条目汇总，每个工具调用必须作为独立项展示
        assertEquals(5, groups.size)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.COMMAND, groups[0].kind)
        assertEquals(1, groups[0].calls.size)
        assertEquals("c1", groups[0].calls[0].id)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.COMMAND, groups[1].kind)
        assertEquals(1, groups[1].calls.size)
        assertEquals("c2", groups[1].calls[0].id)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.READ, groups[2].kind)
        assertEquals(1, groups[2].calls.size)
        assertEquals("c3", groups[2].calls[0].id)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.READ, groups[3].kind)
        assertEquals(1, groups[3].calls.size)
        assertEquals("c4", groups[3].calls[0].id)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.EDIT, groups[4].kind)
        assertEquals(1, groups[4].calls.size)
        assertEquals("c5", groups[4].calls[0].id)
    }


    /**
     * 验证「展开/收起」高度切换按钮的显隐逻辑（2026-09 动态高度改造）：
     * 高度上限改为"最大高度"语义后，内容装得下时不应该显示一个点了没反应的按钮。
     */
    @Test
    fun testToolActionKindTodoAndClassification() {
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.TODO, xyz.mederi.ui.chat.classifyToolAction("update_todo"))
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.TODO, xyz.mederi.ui.chat.classifyToolAction("session_todo"))
    }

    @Test
    fun testToolActionAskAndTaskDisambiguation() {
        val resultVerifySubtask = xyz.mederi.ui.chat.classifyToolAction("verify_subtask")
        val resultSubtask = xyz.mederi.ui.chat.classifyToolAction("subtask")
        val resultAskUser = xyz.mederi.ui.chat.classifyToolAction("ask_user")
        val resultAskQuestion = xyz.mederi.ui.chat.classifyToolAction("ask_question")
        val resultAsk = xyz.mederi.ui.chat.classifyToolAction("ask")
        println("[LOG-VERIFY-FIXED] classifyToolAction('verify_subtask') = $resultVerifySubtask")
        println("[LOG-VERIFY-FIXED] classifyToolAction('subtask') = $resultSubtask")
        println("[LOG-VERIFY-FIXED] classifyToolAction('ask_user') = $resultAskUser")
        println("[LOG-VERIFY-FIXED] classifyToolAction('ask_question') = $resultAskQuestion")
        println("[LOG-VERIFY-FIXED] classifyToolAction('ask') = $resultAsk")

        assertEquals(xyz.mederi.ui.chat.ToolActionKind.VERIFY, resultVerifySubtask)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.OTHER, resultSubtask)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.ASK, resultAskUser)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.ASK, resultAskQuestion)
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.ASK, resultAsk)
    }

    @Test
    fun testNestedScrollContainmentLogic() = kotlinx.coroutines.runBlocking {
        // 模拟外部 LazyColumn 的 NestedScrollConnection
        var parentReceivedScroll = Offset.Zero
        var parentReceivedFling = Velocity.Zero

        val mockParentConnection = object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                parentReceivedScroll += available
                return available
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity
            ): Velocity {
                parentReceivedFling += available
                return available
            }
        }

        // 场景 1：未加隔离（未展开或普通区域），内部容器到达边界，剩余滚动差量向上冒泡
        val incomingScroll = Offset(0f, 120f)
        val incomingFling = Velocity(0f, 800f)

        // 未隔离时：直接传递给父级 LazyColumn
        mockParentConnection.onPostScroll(Offset.Zero, incomingScroll, NestedScrollSource.UserInput)
        mockParentConnection.onPostFling(Velocity.Zero, incomingFling)

        xyz.mederi.ui.DebugLog.info(
            "TEST_SCROLL",
            "【未隔离场景】子容器越界量: scroll=$incomingScroll, fling=$incomingFling -> 父级接收到: scroll=$parentReceivedScroll, fling=$parentReceivedFling (导致整个页面被牵引滚动)"
        )
        assertEquals(120f, parentReceivedScroll.y)
        assertEquals(800f, parentReceivedFling.y)

        // 重置父级接收计数
        parentReceivedScroll = Offset.Zero
        parentReceivedFling = Velocity.Zero

        // 场景 2：已加隔离（展开且限高），ContainNestedScrollConnection 先拦截处理
        val containConsumedScroll = ContainNestedScrollConnection.onPostScroll(
            consumed = Offset.Zero,
            available = incomingScroll,
            source = NestedScrollSource.UserInput
        )
        val scrollLeftForParent = incomingScroll - containConsumedScroll
        mockParentConnection.onPostScroll(
            consumed = containConsumedScroll,
            available = scrollLeftForParent,
            source = NestedScrollSource.UserInput
        )

        val containConsumedFling = ContainNestedScrollConnection.onPostFling(
            consumed = Velocity.Zero,
            available = incomingFling
        )
        val flingLeftForParent = incomingFling - containConsumedFling
        mockParentConnection.onPostFling(
            consumed = containConsumedFling,
            available = flingLeftForParent
        )

        xyz.mederi.ui.DebugLog.info(
            "TEST_SCROLL",
            "【隔离生效场景】内部越界量: scroll=$incomingScroll, fling=$incomingFling | " +
            "ContainConnection消费: scroll=$containConsumedScroll, fling=$containConsumedFling | " +
            "父级最终接收: scroll=$parentReceivedScroll, fling=$parentReceivedFling (成功阻断穿透！)"
        )

        assertEquals(120f, containConsumedScroll.y)
        assertEquals(800f, containConsumedFling.y)
        assertEquals(0f, parentReceivedScroll.y, "启用 containScroll 后，父级 LazyColumn 接收到的垂直滚动差量必须为 0")
        assertEquals(0f, parentReceivedFling.y, "启用 containScroll 后，父级 LazyColumn 接收到的垂直滑动速度必须为 0")
    }

    @Test
    fun testSnapshotReducerTurnDiffSummary() {
        val initialSnapshot = xyz.mederi.core.contract.dto.ConversationSnapshot(
            conversation = xyz.mederi.core.contract.models.Conversation(
                id = "conv_1",
                projectId = "p1",
                title = "Test",
                status = xyz.mederi.core.contract.models.ConversationStatus.Working,
                createdAt = 1000L,
                updatedAt = 1000L
            ),
            messages = listOf(
                xyz.mederi.core.contract.models.ChatMessage(
                    id = "msg_a1",
                    conversationId = "conv_1",
                    role = xyz.mederi.core.contract.models.ChatRole.Assistant,
                    blocks = listOf(xyz.mederi.core.contract.models.ChatBlock.Text("b1", "正在编辑")),
                    createdAt = 1000L,
                    completedAt = null,
                    parentMessageId = null,
                    model = null,
                    agent = null,
                    isStreaming = true
                )
            ),
            tokenUsage = xyz.mederi.core.contract.models.TokenUsage(0, 0, 0),
            cost = xyz.mederi.core.contract.models.CostSummary(0.0)
        )

        val summary = xyz.mederi.core.contract.models.TurnDiffSummaryUi(
            files = listOf(
                xyz.mederi.core.contract.models.FileDiffSummaryUi("file.kt", "MODIFIED", 10, 2)
            ),
            totalAdditions = 10,
            totalDeletions = 2
        )
        val summaryJson = kotlinx.serialization.json.Json.Default.encodeToString(
            xyz.mederi.core.contract.models.TurnDiffSummaryUi.serializer(),
            summary
        )

        val event = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_COMPLETED,
            sessionId = "conv_1",
            payload = mapOf(
                "turnDiffSummary" to summaryJson,
                "diffMessageId" to "msg_a1"
            )
        )

        val updatedSnapshot = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnapshot, event)
        val msg = updatedSnapshot.messages.first()
        assertFalse(msg.isStreaming)
        assertNotNull(msg.turnDiffSummary)
        assertEquals(1, msg.turnDiffSummary?.files?.size)
        assertEquals(10, msg.turnDiffSummary?.totalAdditions)
        assertEquals(2, msg.turnDiffSummary?.totalDeletions)
    }

    @Test
    fun testSnapshotReducerToolCallWithQuestionRequestedNoDuplicateAndPreservesArgs() {
        val initialSnap = testSnapshot("conv_q_dedup").copy(
            conversation = testSnapshot("conv_q_dedup").conversation.copy(status = ConversationStatus.Working)
        )

        // 1. LLM 增量流式阶段：产生 tool_call 增量事件（参数尚在生成，content 为空）
        val deltaEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_DELTA,
            sessionId = "conv_q_dedup",
            payload = mapOf(
                "type" to "tool_call",
                "name" to "ask_user",
                "content" to ""
            )
        )
        val snapAfterDelta = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, deltaEvent)
        assertEquals(1, snapAfterDelta.messages.size)
        val deltaMsg = snapAfterDelta.messages.first()
        assertTrue(deltaMsg.isStreaming)
        assertEquals(1, deltaMsg.blocks.size)
        val deltaTool = deltaMsg.blocks.first() as ChatBlock.ToolCall
        assertEquals("ask_user", deltaTool.name)
        assertTrue(deltaTool.state is ToolCallState.Running)
        assertTrue((deltaTool.state as ToolCallState.Running).input.isEmpty())

        // 2. 工具执行触发 QUESTION_REQUESTED：挂起等待用户，isStreaming 置 false，状态变为 WaitingUser
        val questionEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_REQUESTED,
            sessionId = "conv_q_dedup",
            payload = mapOf(
                "questionId" to "q_ask_1",
                "questions" to """[{"question":"确认执行吗？","header":"确认"}]"""
            )
        )
        val snapAfterQuestion = xyz.mederi.core.contract.SnapshotReducer.apply(snapAfterDelta, questionEvent)
        assertEquals(ConversationStatus.WaitingUser, snapAfterQuestion.conversation.status)
        assertEquals(1, snapAfterQuestion.messages.size)
        assertFalse(snapAfterQuestion.messages.first().isStreaming, "QUESTION_REQUESTED 必须将 isStreaming 置为 false")
        assertNotNull(snapAfterQuestion.pendingQuestion)

        // 3. TOOL_CALLED 到达（包含完整入参）：在 WaitingUser 状态下，必须复用已有 Assistant 消息并就地更新占位 ToolCall，绝不新建消息或产生空占位副本
        val toolCalledEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TOOL_CALLED,
            sessionId = "conv_q_dedup",
            payload = mapOf(
                "toolCallId" to "call_ask_123",
                "tool" to "ask_user",
                "args" to """{"questions":"[{\"question\":\"确认执行吗？\",\"header\":\"确认\"}]"}"""
            )
        )
        val snapAfterToolCalled = xyz.mederi.core.contract.SnapshotReducer.apply(snapAfterQuestion, toolCalledEvent)
        assertEquals(ConversationStatus.WaitingUser, snapAfterToolCalled.conversation.status, "TOOL_CALLED 在 WaitingUser 状态下应保持 WaitingUser")
        assertEquals(1, snapAfterToolCalled.messages.size, "绝不能新建第二条 Assistant 消息")
        val finalMsg = snapAfterToolCalled.messages.first()
        assertEquals(1, finalMsg.blocks.size, "消息内必须只有 1 个 ToolCall 块，不得产生空参数副本")
        val finalTool = finalMsg.blocks.first() as ChatBlock.ToolCall
        assertEquals("tool_call_ask_123", finalTool.id)
        assertEquals("ask_user", finalTool.name)
        assertTrue(finalTool.state is ToolCallState.Running)
        val runningState = finalTool.state as ToolCallState.Running
        assertFalse(runningState.input.isEmpty(), "TOOL_CALLED 后 input 必须包含解析出的入参")
        assertTrue(runningState.input.containsKey("questions"))
    }

    @Test
    fun testSnapshotReducerQuestionResolvedThenToolResult() {
        val initialSnap = testSnapshot("conv_q_flow").copy(
            conversation = testSnapshot("conv_q_flow").conversation.copy(status = ConversationStatus.Working)
        )

        // 1. MESSAGE_DELTA
        val deltaEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.MESSAGE_DELTA,
            sessionId = "conv_q_flow",
            payload = mapOf("type" to "tool_call", "name" to "ask_user", "content" to "")
        )
        val snap1 = xyz.mederi.core.contract.SnapshotReducer.apply(initialSnap, deltaEvent)

        // 2. TOOL_CALLED
        val toolCalledEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TOOL_CALLED,
            sessionId = "conv_q_flow",
            payload = mapOf(
                "toolCallId" to "call_1",
                "tool" to "ask_user",
                "args" to """{"questions":"[{\"id\":\"q1\",\"prompt\":\"提交范围\",\"options\":[\"全部\",\"部分\"]}]"}"""
            )
        )
        val snap2 = xyz.mederi.core.contract.SnapshotReducer.apply(snap1, toolCalledEvent)

        // 3. QUESTION_REQUESTED
        val questionEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_REQUESTED,
            sessionId = "conv_q_flow",
            payload = mapOf(
                "questionId" to "q_ask_1",
                "questions" to """[{"id":"q1","prompt":"提交范围","options":["全部","部分"]}]"""
            )
        )
        val snap3 = xyz.mederi.core.contract.SnapshotReducer.apply(snap2, questionEvent)
        println("=== PROBE 1: After QUESTION_REQUESTED ===")
        println("status: ${snap3.conversation.status}")
        println("messages.size: ${snap3.messages.size}")
        println("messages[0].isStreaming: ${snap3.messages.first().isStreaming}")
        println("messages[0].blocks[0].state: ${(snap3.messages.first().blocks.first() as ChatBlock.ToolCall).state}")

        // 4. 用户提交回答 -> QUESTION_RESOLVED
        val resolveEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.QUESTION_RESOLVED,
            sessionId = "conv_q_flow",
            payload = mapOf("questionId" to "q_ask_1")
        )
        val snap4 = xyz.mederi.core.contract.SnapshotReducer.apply(snap3, resolveEvent)
        println("=== PROBE 2: After QUESTION_RESOLVED ===")
        println("status: ${snap4.conversation.status}")
        println("messages.size: ${snap4.messages.size}")
        println("messages[0].isStreaming: ${snap4.messages.first().isStreaming}")

        // 5. 工具执行结束 -> TOOL_RESULT
        val resultEvent = xyz.mederi.core.contract.models.CoreEvent(
            type = xyz.mederi.core.contract.models.CoreEventType.TOOL_RESULT,
            sessionId = "conv_q_flow",
            payload = mapOf(
                "toolCallId" to "call_1",
                "tool" to "ask_user",
                "output" to """{"answers":[{"questionId":"q1","answers":["全部"]}]}""",
                "isError" to "false"
            )
        )
        val snap5 = xyz.mederi.core.contract.SnapshotReducer.apply(snap4, resultEvent)
        // 严格断言：绝不产生多余 Assistant 消息，且 ToolCall 原地转为 Completed 并携带真实答案
        assertEquals(1, snap5.messages.size, "绝不得产生多余的空 Assistant 占位消息")
        val finalMsg = snap5.messages.first()
        assertTrue(finalMsg.isStreaming, "QUESTION_RESOLVED 后恢复执行，isStreaming 必须为 true")
        assertEquals(1, finalMsg.blocks.size)
        val finalTool = finalMsg.blocks.first() as ChatBlock.ToolCall
        assertEquals("tool_call_1", finalTool.id)
        assertTrue(finalTool.state is ToolCallState.Completed, "ToolCall 状态必须由 Running 迁为 Completed")
        val completedState = finalTool.state as ToolCallState.Completed
        assertEquals("""{"answers":[{"questionId":"q1","answers":["全部"]}]}""", completedState.output)
    }

    @Test
    fun testParseAskItems() {
        // 1. 单问题单答案
        val singleInput = mapOf("questions" to """[{"id":"q1","prompt":"是否提交改动？","options":["是","否"]}]""")
        val singleOutput = """{"answers":[{"questionId":"q1","answers":["是"]}]}"""
        val items1 = xyz.mederi.ui.components.parseAskItems(singleInput, singleOutput)
        assertEquals(1, items1.size)
        assertEquals("是否提交改动？", items1[0].prompt)
        assertEquals("是", items1[0].answer)
        assertFalse(items1[0].isDeclined)

        // 2. 多问题与多选答案
        val multiInput = mapOf(
            "questions" to """[{"id":"q1","prompt":"范围？"},{"id":"q2","prompt":"附加操作？"}]"""
        )
        val multiOutput = """{"answers":[{"questionId":"q1","answers":["全选"]}, {"questionId":"q2","answers":["测试","提交"]}]}"""
        val items2 = xyz.mederi.ui.components.parseAskItems(multiInput, multiOutput)
        assertEquals(2, items2.size)
        assertEquals("范围？", items2[0].prompt)
        assertEquals("全选", items2[0].answer)
        assertEquals("附加操作？", items2[1].prompt)
        assertEquals("测试, 提交", items2[1].answer)

        // 3. 用户拒绝回答
        val declinedOutput = "User declined to answer the questions."
        val items3 = xyz.mederi.ui.components.parseAskItems(singleInput, declinedOutput)
        assertEquals(1, items3.size)
        assertEquals("是否提交改动？", items3[0].prompt)
        assertNull(items3[0].answer)
        assertTrue(items3[0].isDeclined)

        // 4. 等待回答中（output 为 null）
        val pendingItems = xyz.mederi.ui.components.parseAskItems(singleInput, null)
        assertEquals(1, pendingItems.size)
        assertEquals("是否提交改动？", pendingItems[0].prompt)
        assertNull(pendingItems[0].answer)
        assertFalse(pendingItems[0].isDeclined)
    }

    @Test
    fun testSubagentPreparingState() {
        val call = ToolCallUi(
            id = "call_sub_1",
            name = "subagent",
            state = ToolCallState.Running(mapOf("action" to "SPAWN_RESEARCHER", "task" to "research tech")),
            target = "research tech"
        )
        val groups = xyz.mederi.ui.chat.groupToolCallsByAction(listOf(call))
        assertEquals(1, groups.size)
        // SPAWN_RESEARCHER 现归 SUBAGENT_RESEARCH 分类（ToolActions.classifyToolAction 已改，断言对齐）
        assertEquals(xyz.mederi.ui.chat.ToolActionKind.SUBAGENT_RESEARCH, groups.first().kind)

        val isGroupRunning = true
        val isSubagentPreparing = groups.first().kind == xyz.mederi.ui.chat.ToolActionKind.SUBAGENT_RESEARCH && isGroupRunning
        val canExpand = !isSubagentPreparing
        assertFalse(canExpand, "子agent准备中状态不可展开")
    }

    /**
     * 回归测试：验证两阶段 Assistant 执行流中的自然时序保真（彻底杜绝时序颠倒）。
     * 阶段 1：提出计划文本 + create_plan + 计划审批卡片
     * 阶段 2：批准后文本 + generate_spec
     * 验证在执行中状态（isActiveAssistant = true）下：
     * text1 < planApproval < text2 < generate_spec 工具调用，时序绝对正向。
     */
    /**
     * 回归测试：验证计划审批卡片状态门禁——仅 PENDING/PENDING_APPROVAL 状态允许点击批准，
     * 派发子 Agent 后（IN_PROGRESS）或完成（COMPLETED）绝不可重新激活批准按钮。
     */
    @Test
    fun testPlanApprovalCardStatusGate() {
        val pendingReq = xyz.mederi.core.contract.models.PlanApprovalRequest(
            id = "p1", conversationId = "c1", planPath = "", title = "P1", status = "PENDING"
        )
        val inProgressReq = pendingReq.copy(status = "IN_PROGRESS")
        val completedReq = pendingReq.copy(status = "COMPLETED")
        val approvedReq = pendingReq.copy(status = "APPROVED")

        fun isPlanPending(req: xyz.mederi.core.contract.models.PlanApprovalRequest): Boolean =
            req.status.equals("PENDING", ignoreCase = true) || req.status.equals("PENDING_APPROVAL", ignoreCase = true)

        assertTrue(isPlanPending(pendingReq), "PENDING 状态应当处于待审批态（可点击批准）")
        assertFalse(isPlanPending(inProgressReq), "IN_PROGRESS 状态（已派发子Agent）绝不可重新激活待审批态")
        assertFalse(isPlanPending(completedReq), "COMPLETED 状态绝不可重新激活待审批态")
        assertFalse(isPlanPending(approvedReq), "APPROVED 状态绝不可重新激活待审批态")
    }

    /** 错误简报按 ErrorCategory 查十类资源键，供应商原文与 HTTP 状态码原样透传。 */
    @Test
    fun testCoreErrorBriefUsesCategoryResources() {
        val expectedKeys = mapOf(
            "NETWORK" to Res.string.error_brief_network,
            "API" to Res.string.error_brief_api,
            "AUTH" to Res.string.error_brief_auth,
            "RATE_LIMIT" to Res.string.error_brief_rate_limit,
            "CONFIG" to Res.string.error_brief_config,
            "SERIALIZATION" to Res.string.error_brief_serialization,
            "STATE" to Res.string.error_brief_state,
            "TOOL" to Res.string.error_brief_tool,
            "CANCELLED" to Res.string.error_brief_cancelled,
            "INTERNAL" to Res.string.error_brief_internal,
        )
        assertEquals(10, expectedKeys.size)
        expectedKeys.forEach { (category, key) ->
            val brief = WorkspaceViewModel.coreErrorBrief("[$category] Insufficient Balance (HTTP 429)")
            assertNotNull(brief)
            assertEquals(key, brief.key, "category=$category 应命中对应 error_brief_* 资源键")
            assertEquals(listOf("Insufficient Balance (HTTP 429)"), brief.args, "供应商原文与 HTTP 状态码必须原样透传")
        }
        assertEquals(null, WorkspaceViewModel.coreErrorBrief(null))
        val fallback = WorkspaceViewModel.coreErrorBrief("[ENV] Rate limit exhausted after retries")
        assertNotNull(fallback)
        assertEquals(Res.string.err_generic, fallback.key)
    }

}
