package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.measureTime

/**
 * 发送在途 isSending 粘性契约（VM + core 契约流接线）：
 *
 * - sticky-sending-until-running：sendMessage 成功后 isSending 保持到 core run 快照 isRunning 到达，
 *   期间独立撑起「工作中」，快照到达后由 isAwaitingResponse 接棒再撤下（无扫光闪断）；
 * - sticky-sending-cleared-on-error：feedback != null 的错误快照也算确认，isRunning=false 仍须撤下；
 * - sticky-sending-cleared-on-timeout：core 快照始终不来时，注入的短超时兜底撤下；
 * - 发送失败仍即时撤 isSending + 本地错误条（旧不变量不回退）。
 *
 * 构造照抄 [ArRunStatusAndWorkingUiTest]（MockAiCore + injectSnapshot）与
 * [ArSandboxAndApprovalWiringTest]（AiCore 委托包装 sendMessage）；全程内存 core，不落真实 home。
 */
class ArStickySendingTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    private class Fixture(
        val core: MockAiCore,
        val vm: ArWorkspaceViewModel,
        val conversationId: String,
        private val collectJob: Job,
    ) {
        fun run(): ArConversationRun? = vm.uiState.value.sessionRun?.run

        fun close() {
            collectJob.cancel()
            vm.viewModelScope.cancel()
        }
    }

    /** 起真 VM + 内存 core 会话，并选中该会话；sendBehavior 决定 sendMessage 何时/是否成功。 */
    private suspend fun CoroutineScope.fixture(
        sendBehavior: suspend (String, ChatPromptInput) -> Result<Unit> = { _, _ -> Result.success(Unit) },
        confirmationTimeoutMs: Long = 5_000L,
    ): Fixture {
        val mock = MockAiCore()
        val project = mock.createProject(
            CreateProjectInput(name = "P", directory = "/tmp/ar-sticky-sending"),
        ).getOrThrow()
        val conversation = mock.createConversation(project.id, null).getOrThrow()
        // 包装 AiCore：sendMessage 只记录返回，不立刻推 turnStarted 快照——模拟「core 已接纳、快照未到」窗口
        val core = object : AiCore by mock {
            override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> =
                sendBehavior(conversationId, input)
        }
        val vm = ArWorkspaceViewModel(
            ArCoreRepository(core, MemoryArPreferences()),
            runConfirmationTimeoutMs = confirmationTimeoutMs,
        )
        val collectJob = launch { vm.uiState.collect {} }
        until { vm.uiState.value.workspaces.any { it.id == project.id } }
        vm.processIntent(ArWorkspaceIntent.SelectWorkspace(project.id))
        until { vm.uiState.value.sessions.any { it.id == conversation.id } }
        vm.processIntent(ArWorkspaceIntent.SelectSession(conversation.id))
        until { vm.uiState.value.currentSession?.id == conversation.id }
        return Fixture(mock, vm, conversation.id, collectJob)
    }

    @Test
    fun sendingStaysStickyUntilRunningSnapshotArrives() = runBlocking {
        val f = fixture()
        try {
            f.vm.processIntent(ArWorkspaceIntent.SendMessage("检查文档目录"))
            until { f.run()?.isSending == true }
            val sticky = f.run()!!
            assertTrue(sticky.isSending, "sendMessage 成功后、turnStarted 快照到达前 isSending 必须保持")
            assertFalse(sticky.isRunning, "前提：core 尚未发来 Working 快照")
            assertFalse(sticky.isAwaitingResponse, "空窗期由 isSending 独自撑起工作中指示")

            val snapshot = f.core.getSnapshot(f.conversationId).getOrThrow()
            f.core.injectSnapshot(
                f.conversationId,
                snapshot.copy(
                    conversation = snapshot.conversation.copy(status = ConversationStatus.Working),
                    awaitingModelResponse = true,
                ),
            )
            until { f.run()?.isRunning == true && f.run()?.isSending == false }
            val confirmed = f.run()!!
            assertTrue(confirmed.isAwaitingResponse, "turnStarted 快照到达后由 awaitingModelResponse 接棒")
            assertFalse(confirmed.isSending, "core 快照确认后 isSending 必须撤下")
            println("ACCEPTANCE_JSON:{\"sticky-sending-until-running\":\"sticky=${sticky.isSending}|confirmed=${confirmed.isAwaitingResponse}\"}")
        } finally {
            f.close()
        }
    }

    @Test
    fun errorSnapshotClearsStickySendingWithoutRunning() = runBlocking {
        val f = fixture()
        try {
            f.vm.processIntent(ArWorkspaceIntent.SendMessage("会失败的追问"))
            until { f.run()?.isSending == true }

            val snapshot = f.core.getSnapshot(f.conversationId).getOrThrow()
            f.core.injectSnapshot(
                f.conversationId,
                snapshot.copy(
                    conversation = snapshot.conversation.copy(status = ConversationStatus.Error),
                    errorMessage = "Upstream 502",
                    errorId = "err-502",
                ),
            )
            // MESSAGE_ERROR 时 isRunning=false，但 feedback!=null 同样是确认信号
            until { f.run()?.feedback != null && f.run()?.isSending == false }
            val cleared = f.run()!!
            assertFalse(cleared.isRunning, "前提：错误快照不带 Working 态")
            assertEquals("err-502", cleared.feedback?.id)
            println("ACCEPTANCE_JSON:{\"sticky-sending-cleared-on-error\":\"feedback=${cleared.feedback?.summary}|isSending=${cleared.isSending}\"}")
        } finally {
            f.close()
        }
    }

    @Test
    fun timeoutClearsStickySendingWhenCoreNeverConfirms() = runBlocking {
        val timeoutMs = 300L
        val f = fixture(confirmationTimeoutMs = timeoutMs)
        try {
            f.vm.processIntent(ArWorkspaceIntent.SendMessage("core 静默"))
            until { f.run()?.isSending == true }
            val elapsed = measureTime {
                until { f.run()?.isSending == false }
            }
            assertTrue(elapsed.inWholeMilliseconds >= 200, "超时兜底不应提前撤下 isSending：${elapsed.inWholeMilliseconds}ms")
            assertFalse(f.run()?.isRunning == true, "前提：core 全程无 Working 快照")
            val cleared = f.run()?.isSending == false
            println("ACCEPTANCE_JSON:{\"sticky-sending-timeout\":\"cleared=${cleared}\"}")
        } finally {
            f.close()
        }
    }

    @Test
    fun sendFailureStillClearsSendingImmediately() = runBlocking {
        val f = fixture(sendBehavior = { _, _ -> Result.failure(IllegalStateException("send failed")) })
        try {
            f.vm.processIntent(ArWorkspaceIntent.SendMessage("发送失败"))
            until {
                f.vm.uiState.value.localSendFeedbacks.containsKey(f.conversationId) &&
                    f.run()?.isSending == false
            }
            assertEquals("send failed", f.vm.uiState.value.localSendFeedbacks[f.conversationId]?.summary)
            println("ACCEPTANCE_JSON:{\"sticky-sending-send-failure\":\"isSending=${f.run()?.isSending}\"}")
        } finally {
            f.close()
        }
    }
}
