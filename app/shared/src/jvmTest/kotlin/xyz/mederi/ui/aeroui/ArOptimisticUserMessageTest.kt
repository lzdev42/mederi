package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.mvi.ArSessionTimeline
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.mvi.settledOptimisticIds
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 首页「新建会话首发」乐观回显契约（纯状态层，不依赖仓储）：
 *
 * - om-1-post-shows-immediately：core 时间线尚未到达（新会话无历史）时，乐观气泡即出现在时间线末尾，
 *   且骨架屏不再遮挡（isTimelineLoaded = true）；
 * - om-2-same-id-single-bubble：core 快照带回同一消息 ID 后，时间线里该 ID 只出现一次（不重复显示）；
 * - om-3-settle-clears-local：对齐撤下后本地态不再持有该消息（防止用户回滚后被"复活"）；
 * - om-4-other-session-hidden：乐观气泡只属于发出它的会话，切到其他会话不得串显。
 */
class ArOptimisticUserMessageTest {

    private val workspace = ArWorkspaceItem(id = "ws1", name = "工作区", path = "/tmp/ws1")

    private fun session(id: String) = ArSessionItem(
        id = id,
        projectId = "ws1",
        title = "新会话",
        updatedAt = "刚刚",
    )

    private fun userBubble(id: String, content: String) = ArMessageItem(
        id = id,
        isUser = true,
        authorName = "You",
        content = content,
        messageId = id,
    )

    private val base = ArWorkspaceUiState(
        currentWorkspace = workspace,
        currentSession = session("sess-1"),
    )

    /** om-1：发送瞬间（core 时间线未到达）气泡可见，且不被骨架屏遮挡。 */
    @Test
    fun optimisticBubbleShowsBeforeCoreTimelineArrives() {
        val posted = ArWorkspaceReducer.reduce(
            base,
            ArWorkspaceIntent.PostOptimisticUserMessage("sess-1", userBubble("msg_1", "第一条消息")),
        )

        assertEquals(null, posted.sessionTimeline, "本用例前提：core 时间线尚未到达")
        assertTrue(posted.isTimelineLoaded, "乐观气泡存在时不得以骨架屏盖住")
        assertEquals(1, posted.timeline.size)
        val row = posted.timeline.single() as ArTimelineItem.Message
        assertEquals("msg_1", row.message.id)
        assertEquals("第一条消息", row.message.content)
        assertTrue(row.message.isUser)
    }

    /** om-2：core 带回同一 ID 后，显示层该 ID 只出现一次。 */
    @Test
    fun coreMessageWithSameIdReplacesOptimisticBubble() {
        val posted = ArWorkspaceReducer.reduce(
            base,
            ArWorkspaceIntent.PostOptimisticUserMessage("sess-1", userBubble("msg_1", "第一条消息")),
        )
        val withCore = posted.copy(
            sessionTimeline = ArSessionTimeline(
                sessionId = "sess-1",
                items = listOf(ArTimelineItem.Message(userBubble("msg_1", "第一条消息"))),
            ),
        )

        val userRows = withCore.timeline.filterIsInstance<ArTimelineItem.Message>().filter { it.message.isUser }
        assertEquals(1, userRows.size, "同一消息 ID 不得重复显示（乐观副本与 core 版本二选一）")
        assertEquals("msg_1", userRows.single().message.id)
        assertEquals(listOf("msg_1"), withCore.settledOptimisticIds(), "core 已确认的 ID 必须可对齐撤下")
    }

    /** om-3：对齐撤下后本地态零残留（回滚删除该消息也不会被陈旧乐观态复活）。 */
    @Test
    fun settledOptimisticMessageLeavesNoResidue() {
        val posted = ArWorkspaceReducer.reduce(
            base,
            ArWorkspaceIntent.PostOptimisticUserMessage("sess-1", userBubble("msg_1", "第一条消息")),
        )
        val settled = ArWorkspaceReducer.reduce(
            posted,
            ArWorkspaceIntent.SettleOptimisticUserMessage("sess-1", "msg_1"),
        )

        assertTrue(settled.optimisticUserMessages.isEmpty(), "对齐后本地乐观态不得残留")
        assertFalse(settled.optimisticUserMessages.containsKey("sess-1"))
        assertTrue(settled.timeline.isEmpty(), "core 时间线未到达时，撤下后不应再有气泡")
    }

    /** om-4：乐观气泡不跨会话串显。 */
    @Test
    fun optimisticBubbleBelongsToItsSessionOnly() {
        val posted = ArWorkspaceReducer.reduce(
            base,
            ArWorkspaceIntent.PostOptimisticUserMessage("sess-1", userBubble("msg_1", "第一条消息")),
        )
        val otherSession = posted.copy(currentSession = session("sess-2"))

        assertTrue(otherSession.timeline.isEmpty(), "非所属会话不得显示别人的乐观气泡")
        assertFalse(otherSession.isTimelineLoaded, "其他会话的骨架屏语义不变")

        val backToOrigin = otherSession.copy(currentSession = session("sess-1"))
        assertEquals(1, backToOrigin.timeline.size, "切回所属会话气泡仍在（等待 core 对齐）")
    }
}

/**
 * 首页首发乐观气泡的真宿主接线契约（真实 MederiAiCore，无供应商配置 = 发送必失败）：
 *
 * - om-5-failed-first-send-withdraws-bubble：首发发送失败时，乐观气泡必须撤下（不得冒充已接纳），
 *   本地失败反馈照常上浮——这同时覆盖「提交 → 乐观入栈 → 发送失败 → 对齐撤下」整条接线。
 */
class ArOptimisticSendWithdrawalTest {

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(15_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun failedFirstSendWithdrawsOptimisticBubble() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                vm.processIntent(ArWorkspaceIntent.SwitchSessionListMode(ArAppMode.AGENT))
                until { vm.uiState.value.sessionListMode == ArAppMode.AGENT }

                vm.processIntent(ArWorkspaceIntent.SubmitHomePrompt("第一条消息"))
                until { vm.uiState.value.localSendFeedbacks.isNotEmpty() }

                val state = vm.uiState.value
                val userRows = state.timeline.filterIsInstance<ArTimelineItem.Message>().filter { it.message.isUser }
                assertTrue(userRows.isEmpty(), "发送失败后不得留下冒充已接纳的用户气泡")
                assertTrue(state.optimisticUserMessages.isEmpty(), "失败路径必须把乐观态撤干净")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
