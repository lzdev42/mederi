package xyz.mederi.ui

import androidx.compose.runtime.Composable
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.theme.MederiColors
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.browser.UiBrowserHost
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * BROWSER_OPENED UI 接线观测：loadUrl 透传、当前会话本地切 BROWSER 面板、
 * 外会话事件不抢面板。观测写 build/browser-open-ui-observations.json。
 */
class BrowserOpenPanelUiTest {

    private companion object {
        val observationFile = File("build/browser-open-ui-observations.json")
        val json = Json { ignoreUnknownKeys = true }
        const val URL = "https://example.com"
        const val FOREIGN_URL = "https://other.example.com"

        fun record(key: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val payload = buildJsonObject {
                existing.forEach { (name, value) -> put(name, value) }
                put(key, observed)
            }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

    /** 可控事件流替身：其余 AiCore 契约全部委托 MockAiCore。 */
    private class EventAiCore(
        delegate: AiCore,
        private val eventFlow: MutableSharedFlow<CoreEvent>,
    ) : AiCore by delegate {
        override fun events(): Flow<CoreEvent> = eventFlow
    }

    /** 记录 loadUrl 调用的宿主替身；不渲染真实网页。 */
    private class RecordingUiBrowserHost : UiBrowserHost {
        override val isAvailable: Boolean = true
        val calls = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())

        @Composable
        override fun BrowserContent(sessionId: String, colors: MederiColors) = Unit

        override fun loadHtml(sessionId: String, title: String, html: String) = Unit

        override fun loadUrl(sessionId: String, url: String) {
            calls.add(sessionId to url)
        }

        override fun closeSession(sessionId: String) = Unit

        override fun shutdown() = Unit
    }

    private class Ctx(
        val core: EventAiCore,
        val events: MutableSharedFlow<CoreEvent>,
        val appState: AppState,
        val viewModel: WorkspaceViewModel,
        val host: RecordingUiBrowserHost,
    )

    private suspend fun newCtx(scope: CoroutineScope): Ctx {
        val events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 64)
        val mockAiCore = MockAiCore()
        mockAiCore.initialize()
        val core = EventAiCore(mockAiCore, events)
        val appState = AppState(
            aiCore = core,
            preferences = InMemoryPreferencesStore(),
            scope = scope,
        )
        appState.hydrate()
        val host = RecordingUiBrowserHost()
        appState.uiBrowserHost = host
        val viewModel = WorkspaceViewModel(appState)
        // 等待 VM init 中的事件收集器真正订阅，避免首条事件被漏掉
        withTimeout(5_000) { events.subscriptionCount.first { it > 0 } }
        return Ctx(core, events, appState, viewModel, host)
    }

    /** 创建会话并 attach，等待首帧快照落到 sessionCache。 */
    private suspend fun attachConversation(ctx: Ctx): String {
        val conv = ctx.core.createConversation("proj_1", null).getOrThrow()
        ctx.appState.selectConversation(conv.id)
        withTimeout(5_000) {
            while (ctx.viewModel.conversationState?.conversation?.id != conv.id) delay(20)
        }
        return conv.id
    }

    private fun openEvent(sessionId: String, url: String) = CoreEvent(
        type = CoreEventType.BROWSER_OPENED,
        sessionId = sessionId,
        payload = mapOf("url" to url),
    )

    @Test
    fun vmLoadurlCalled() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val sessionId = attachConversation(ctx)
            ctx.events.emit(openEvent(sessionId, URL))

            val observed = withTimeout(5_000) {
                while (ctx.host.calls.none { it.second == URL }) delay(20)
                ctx.host.calls.first { it.second == URL }.second
            }
            assertEquals(URL, observed)
            assertEquals(sessionId, ctx.host.calls.first { it.second == URL }.first)
            record("vm_loadurl_called", observed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun vmPanelSwitched() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val sessionId = attachConversation(ctx)
            ctx.events.emit(openEvent(sessionId, URL))

            withTimeout(5_000) {
                while (ctx.viewModel.activeDockPanel != RightDockPanel.BROWSER) delay(20)
            }
            val observed = ctx.viewModel.activeDockPanel?.name ?: "null"
            assertEquals("BROWSER", observed)
            record("vm_panel_switched", observed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun vmForeignSessionNoSwitch() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            attachConversation(ctx)
            ctx.viewModel.openDockPanel(RightDockPanel.FILES)
            assertEquals(RightDockPanel.FILES, ctx.viewModel.activeDockPanel)

            ctx.events.emit(openEvent("sess-other", FOREIGN_URL))
            withTimeout(5_000) {
                while (ctx.host.calls.none { it == "sess-other" to FOREIGN_URL }) delay(20)
            }
            delay(100)
            val loaded = ctx.host.calls.contains("sess-other" to FOREIGN_URL)
            val switched = ctx.viewModel.activeDockPanel != RightDockPanel.FILES
            val observed = (if (switched) "switched" else "unchanged") + "+" + (if (loaded) "loaded" else "dropped")
            assertEquals("unchanged+loaded", observed)
            record("vm_foreign_session_no_switch", observed)
        } finally {
            scope.cancel()
        }
    }

    /** 防重断言（不进观测键）：二次 attach 后事件收集器仍只绑定一次，一条事件只开一个 tab。 */
    @Test
    fun collectorBoundOnceAcrossReattach() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val ctx = newCtx(scope)
            val sessionId = attachConversation(ctx)
            ctx.viewModel.attach(null)
            ctx.viewModel.attach(sessionId)

            ctx.events.emit(openEvent(sessionId, URL))
            withTimeout(5_000) {
                while (ctx.host.calls.none { it.second == URL }) delay(20)
            }
            delay(100)
            assertEquals(1, ctx.host.calls.count { it.second == URL })
        } finally {
            scope.cancel()
        }
    }
}
