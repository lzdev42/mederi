package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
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
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.theme.MederiColors
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockBrowserHost
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.appstate.LocalAppState
import xyz.mederi.ui.browser.UiBrowserHost
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ArUI 浏览器 dock 落真观测：BROWSER_OPENED → 当前会话切 BROWSER 面板 / 宿主加载 Effect /
 * 事件流接线契约 / KBrowser 宿主渲染。观测写入 build/arui-browser-open-observations.json。
 */
class ArBrowserOpenWiringTest {

    private companion object {
        val observationFile = File("build/arui-browser-open-observations.json")
        val json = Json { ignoreUnknownKeys = true }
        const val URL = "https://example.com"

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

    private suspend fun until(predicate: () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    /** 真 core 宿主 + 选好当前工作区与会话的 VM；调用方负责取消 stateJob 与 vm.viewModelScope。 */
    private suspend fun <T> withSelectedRealVm(
        block: suspend (ArWorkspaceViewModel) -> T,
    ): T = coroutineScope {
        withArRealHost { host ->
        val projectId = host.createProject("P")
        val sessionId = host.createConversation(projectId)
        val vm = ArWorkspaceViewModel(host.repository())
        val stateJob = launch { vm.uiState.collect {} }
        try {
            until { vm.uiState.value.workspaces.any { it.id == projectId } }
            vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
            until { vm.uiState.value.currentWorkspace.id == projectId }
            until { vm.uiState.value.allWorkSessions.any { it.id == sessionId } }
            vm.processIntent(ArWorkspaceIntent.SelectSession(sessionId))
            until { vm.uiState.value.currentSession?.id == sessionId }
            block(vm)
        } finally {
            stateJob.cancel()
            vm.viewModelScope.cancel()
        }
        }
    }

    @Test
    fun arOpenSwitchesBrowserTool() = runBlocking {
        val observed = withSelectedRealVm { vm ->
            vm.processIntent(ArWorkspaceIntent.BrowserOpenReceived(vm.uiState.value.currentSession!!.id, URL))
            until { vm.uiState.value.dock.tool == ArDockTool.BROWSER }
            val current = vm.uiState.value.dock.tool?.name.orEmpty()

            // 关掉面板后再投一个非当前会话事件：面板必须保持 null（后台会话不抢）
            vm.processIntent(ArWorkspaceIntent.CloseDockTool)
            until { vm.uiState.value.dock.tool == null }
            vm.processIntent(ArWorkspaceIntent.BrowserOpenReceived("foreign-session", URL))
            delay(50)
            val foreign = vm.uiState.value.dock.tool?.name ?: "null"
            "$current|$foreign"
        }
        record("ar_open_switches_browser_tool", observed)
        assertEquals("BROWSER|null", observed)
    }

    @Test
    fun arOpenEmitsHostEffect() = runBlocking {
        val observed = withSelectedRealVm { vm ->
            val effects = Collections.synchronizedList(mutableListOf<ArWorkspaceEffect>())
            val effectJob = launch { vm.effects.collect { effects.add(it) } }
            try {
                vm.processIntent(ArWorkspaceIntent.BrowserOpenReceived(vm.uiState.value.currentSession!!.id, URL))
                until { effects.any { it is ArWorkspaceEffect.OpenBrowserInHost } }
                effects.filterIsInstance<ArWorkspaceEffect.OpenBrowserInHost>().first().url
            } finally {
                effectJob.cancel()
            }
        }
        record("ar_open_emits_host_effect", observed)
        assertEquals(URL, observed)
    }

    /**
     * 事件接线契约用例（守卫契约例外）：真 core 无法在不发整轮 AI 请求的前提下确定性发出
     * BROWSER_OPENED，故仅在 events() 侧注入受控 MutableSharedFlow<CoreEvent> 充当确定性事件发生器；
     * VM 数据面仍为真实 MederiAiCore（经 ArCoreRepository → ArCoreSessionRepository.observeBrowserOpenRequests）。
     */
    @Test
    fun arOpenWiringContract() = runBlocking {
        val injected = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 16)
        val observed = withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionId = host.createConversation(projectId)
            val core = object : AiCore by host.core {
                override fun events(): Flow<CoreEvent> = merge(host.core.events(), injected)
            }
            val vm = ArWorkspaceViewModel(ArCoreRepository(core, MemoryArPreferences()))
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }
                until { vm.uiState.value.allWorkSessions.any { it.id == sessionId } }
                vm.processIntent(ArWorkspaceIntent.SelectSession(sessionId))
                until { vm.uiState.value.currentSession?.id == sessionId }
                // 会话绑定后 VM 才订阅该会话事件流；等待事件收集器真正订阅（避免首条事件被漏掉）
                withTimeout(5_000) { injected.subscriptionCount.first { it > 0 } }

                injected.emit(
                    CoreEvent(
                        type = CoreEventType.BROWSER_OPENED,
                        sessionId = sessionId,
                        payload = mapOf("url" to URL),
                    ),
                )
                val dispatched = runCatching { until { vm.uiState.value.dock.tool == ArDockTool.BROWSER } }.isSuccess
                if (dispatched) "dispatched" else "dropped"
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        record("ar_open_wiring_contract", observed)
        assertEquals("dispatched", observed)
    }

    /** 记录型宿主替身：验证 ArDockToolPane 的 BROWSER 分支把当前 sessionId 交给 KBrowser 宿主。 */
    private class RecordingUiBrowserHost : UiBrowserHost {
        override val isAvailable: Boolean = true
        var recordedSessionId: String? = null

        @Composable
        override fun BrowserContent(sessionId: String, colors: MederiColors) {
            recordedSessionId = sessionId
            Box(Modifier.fillMaxSize())
        }

        override fun loadHtml(sessionId: String, title: String, html: String) = Unit
        override fun loadUrl(sessionId: String, url: String) = Unit
        override fun closeSession(sessionId: String) = Unit
        override fun shutdown() = Unit
    }

    @OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun arBrowserPaneHostsKbrowser() = runDesktopComposeUiTest {
        val scope = CoroutineScope(SupervisorJob())
        val appState = AppState(MockAiCore(), InMemoryPreferencesStore(), scope)
        val host = RecordingUiBrowserHost()
        try {
            appState.uiBrowserHost = host
            setContent {
                CompositionLocalProvider(LocalAppState provides appState) {
                    ArTheme(ArThemeMode.DARK) {
                        ArDockBrowserHost("sess-b", Modifier.fillMaxSize())
                    }
                }
            }
            waitUntil(timeoutMillis = 5_000) { host.recordedSessionId == "sess-b" }
            val renderedSession = host.recordedSessionId.orEmpty()

            // 宿主不可用（遥控端 / wasm）：渲染诚实占位且不崩
            appState.uiBrowserHost = null
            waitForIdle()
            onNodeWithTag("ar-dock-browser-unavailable").assertExists()
            val observed = "$renderedSession|unavailable-ok"
            record("ar_browser_pane_hosts_kbrowser", observed)
            assertEquals("sess-b|unavailable-ok", observed)
        } finally {
            appState.uiBrowserHost = null
            scope.cancel()
        }
    }
}
