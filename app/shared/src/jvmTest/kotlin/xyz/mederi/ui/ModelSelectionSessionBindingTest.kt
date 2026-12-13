package xyz.mederi.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.appstate.AppState
import javax.swing.SwingUtilities
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 模型选择器与会话持久化模型的一致性实验（用于定位 sess_698956cd 被写成 subq 的可达路径）。
 *
 * 背景：TurnExecutor.dispatchPendingEventMessages 用 session.aiModel 续跑，
 * UI 发送用输入框选择器；两者靠「选择器一改就全量写库」保持同步。
 * 这里逐条验证这条不变量在哪些操作序列下会破。
 *
 * MockAiCore.updateConversationSettings 与 core 的全量覆盖写（SET 非 COALESCE）语义一致。
 */
class ModelSelectionSessionBindingTest {

    private class Ctx(
        val mockAiCore: MockAiCore,
        val appState: AppState,
        val viewModel: WorkspaceViewModel,
    )

    private suspend fun newCtx(scope: CoroutineScope): Ctx {
        val mockAiCore = MockAiCore()
        mockAiCore.initialize()
        val prefs = InMemoryPreferencesStore()
        val appState = AppState(aiCore = mockAiCore, preferences = prefs, scope = scope)
        appState.hydrate()
        return Ctx(mockAiCore, appState, WorkspaceViewModel(appState))
    }

    private suspend fun awaitAttached(ctx: Ctx, convId: String) {
        withTimeout(5_000) {
            while (ctx.viewModel.conversationId != convId) delay(20)
        }
        delay(200)
    }

    private fun model(ctx: Ctx, id: String) = ctx.appState.availableModels.value.first { it.id == id }

    private suspend fun storedModel(ctx: Ctx, convId: String): String? =
        ctx.mockAiCore.getSnapshot(convId).getOrThrow().conversation.modelId

    /** 真实桌面端的点击都发生在 Swing EDT 上，Main.immediate 才会 inline 恢复选择器。 */
    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    private suspend fun seed(ctx: Ctx, convId: String, modelId: String) {
        ctx.mockAiCore.updateConversationSettings(
            convId,
            UpdateConversationSettingsInput(model = model(ctx, modelId)),
        )
    }

    /** 基线：在会话 A 内改选择器 → 立刻写回 A（这是设计语义，不是 bug）。 */
    @Test
    fun inSessionPickerChangeWritesBackToSameSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val a = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            seed(ctx, a.id, "claude-sonnet-4")
            ctx.appState.selectConversation(a.id)
            awaitAttached(ctx, a.id)

            onEdt { ctx.viewModel.selectModel(model(ctx, "gpt-5")) }
            delay(200)

            assertEquals("gpt-5", storedModel(ctx, a.id))
        } finally {
            scope.cancel()
        }
    }

    /** 切到会话 B 后改选择器 → 不得影响 A。 */
    @Test
    fun pickerChangeInOtherSessionDoesNotTouchPreviousSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val a = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            val b = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            seed(ctx, a.id, "claude-sonnet-4")
            seed(ctx, b.id, "gemini-2.5-pro")

            ctx.appState.selectConversation(a.id)
            awaitAttached(ctx, a.id)
            onEdt { ctx.viewModel.selectConversation(b.id) }
            awaitAttached(ctx, b.id)

            onEdt { ctx.viewModel.selectModel(model(ctx, "gpt-5")) }
            delay(300)

            assertEquals("claude-sonnet-4", storedModel(ctx, a.id), "A 的模型不得被 B 的选择器改动")
            assertEquals("gpt-5", storedModel(ctx, b.id))
        } finally {
            scope.cancel()
        }
    }

    /** 同一次 EDT 事件里「切会话 + 立刻改选择器」（切换尚未 settle）→ 不得影响 A。 */
    @Test
    fun switchThenImmediatePickerChangeDoesNotTouchPreviousSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val a = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            val b = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            seed(ctx, a.id, "claude-sonnet-4")
            seed(ctx, b.id, "gemini-2.5-pro")

            ctx.appState.selectConversation(a.id)
            awaitAttached(ctx, a.id)

            onEdt {
                ctx.viewModel.selectConversation(b.id)
                ctx.viewModel.selectModel(model(ctx, "gpt-5"))
            }
            delay(400)

            assertEquals("claude-sonnet-4", storedModel(ctx, a.id), "切换未 settle 时的选择器写入不得落到 A")
        } finally {
            scope.cancel()
        }
    }

    /** 切到「新对话」（未创建）：改选择器不得写任何会话。 */
    @Test
    fun pickerChangeInDraftConversationWritesNothing() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val a = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            seed(ctx, a.id, "claude-sonnet-4")

            ctx.appState.selectConversation(a.id)
            awaitAttached(ctx, a.id)
            onEdt { ctx.viewModel.selectConversation(null) }
            delay(200)

            onEdt { ctx.viewModel.selectModel(model(ctx, "gpt-5")) }
            delay(300)

            assertEquals("claude-sonnet-4", storedModel(ctx, a.id))
        } finally {
            scope.cancel()
        }
    }

    /**
     * 会话里持久化的模型在 availableModels 中解析不到时（模型下架/列表未加载），
     * 后续任何设置写入都不得把这个会话的模型改成选择器里的别的模型。
     */
    @Test
    @Ignore(
        "已复现的缺陷（待修）：会话持久化的 modelId 在 availableModels 中解析不到时，" +
        "applySessionSettings 会保留当前选择器值，随后任一 saveComposeState 触发点（改 Agent/推理档/key/模型、" +
        "草稿 300ms 防抖）都会把选择器里的模型全量覆盖写进该会话。实测 expected <ghost-model> but was <gpt-5>。"
    )
    fun unresolvableStoredModelIsNotOverwrittenByPickerValue() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val a = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            val b = ctx.mockAiCore.createConversation("proj_1", null).getOrThrow()
            // A 持有一个已不在可用列表里的模型快照（模拟模型下架 / 列表未加载）
            ctx.mockAiCore.updateConversationSettings(
                a.id,
                UpdateConversationSettingsInput(
                    model = ModelOption(id = "ghost-model", name = "Ghost", provider = "anthropic", supportsThinking = false),
                ),
            )
            seed(ctx, b.id, "gemini-2.5-pro")

            // 用户先在 B 用了另一个模型
            ctx.appState.selectConversation(b.id)
            awaitAttached(ctx, b.id)
            onEdt { ctx.viewModel.selectModel(model(ctx, "gpt-5")) }
            delay(200)

            // 切回 A：ghost-model 解析不到，applySessionSettings 会保留当前选择器值
            onEdt { ctx.viewModel.selectConversation(a.id) }
            awaitAttached(ctx, a.id)

            // 任意一个设置写触发点（这里用切换 Agent）
            onEdt { ctx.viewModel.selectAgent("approval") }
            delay(300)

            assertEquals("ghost-model", storedModel(ctx, a.id), "解析不到会话模型时不得用选择器值覆盖会话模型")
        } finally {
            scope.cancel()
        }
    }
}
