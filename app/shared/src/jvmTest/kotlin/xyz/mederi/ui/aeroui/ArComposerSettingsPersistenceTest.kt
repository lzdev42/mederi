package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 输入框设置快照跨会话串档回归：草稿防抖 / 切会话冲刷延迟落库必须读 [会话快照]，
 * 不得读延迟执行时的全局 current*（core updateConversationSettings 是整列覆盖写）。
 *
 * 宿主模式与 ArOverviewAndModelFixesTest 一致：MockAiCore + override providers + FakePreferences + until 轮询。
 * 冲刷 / 防抖用例以 core 行值（apiKeyId）为断言，草稿落库仅作完成屏障，避免落库前假通过。
 */
class ArComposerSettingsPersistenceTest {

    /** 轮询等待（真实调度器）：谓词为真或 5s 超时（超时抛 TimeoutCancellationException → 测试失败）。 */
    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    /** 单供应商夹具：同一供应商下两个模型 + 两个 Key（key-a1 默认，key-b1 非默认）。 */
    private val providerA = ProviderConfig(
        id = "prov-a",
        name = "Nex",
        type = ProviderType.Builtin,
        baseUrl = null,
        isConnected = true,
        models = listOf(
            ModelOption(id = "m1", name = "Nex One", provider = "prov-a", supportsThinking = false, providerModelId = "nex-1"),
            ModelOption(id = "m2", name = "Nex Two", provider = "prov-a", supportsThinking = false, providerModelId = "nex-2"),
        ),
        supportsApiKey = true,
        supportsBaseUrl = false,
        apiKeys = listOf(
            ApiKeyOption(id = "key-a1", name = "Key A1", maskedValue = "sk-a1", isDefault = true),
            ApiKeyOption(id = "key-b1", name = "Key B1", maskedValue = "sk-b1", isDefault = false),
        ),
    )

    private class Harness(
        val mock: MockAiCore,
        val vm: ArWorkspaceViewModel,
        val projectId: String,
        val sA: String,
        val sB: String,
    ) {
        suspend fun keyOf(sessionId: String): String? =
            mock.getSnapshot(sessionId).getOrThrow().conversation.apiKeyId

        suspend fun draftOf(sessionId: String): String? =
            mock.getSnapshot(sessionId).getOrThrow().conversation.draftText

        suspend fun modelOf(sessionId: String): String? =
            mock.getSnapshot(sessionId).getOrThrow().conversation.modelId
    }

    private suspend fun newHarness(): Harness {
        val mock = MockAiCore()
        val core = object : AiCore by mock {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow(listOf(providerA)).asStateFlow()
        }
        val project = mock.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()
        val sA = mock.createConversation(project.id, null).getOrThrow()
        val sB = mock.createConversation(project.id, null).getOrThrow()
        val vm = ArWorkspaceViewModel(ArCoreRepository(core, FakePreferences()))
        until { vm.uiState.value.settingsData.providers == listOf(providerA) }
        until { vm.uiState.value.workspaces.any { it.id == project.id } }
        vm.processIntent(ArWorkspaceIntent.SelectWorkspace(project.id))
        until { vm.uiState.value.sessions.any { it.id == sA.id } && vm.uiState.value.sessions.any { it.id == sB.id } }
        return Harness(mock, vm, project.id, sA.id, sB.id)
    }

    private suspend fun select(h: Harness, sessionId: String) {
        h.vm.processIntent(ArWorkspaceIntent.SelectSession(sessionId))
        until { h.vm.uiState.value.currentSession?.id == sessionId }
    }

    /** 在指定会话落一行显式 key（先收敛模型到 m1，再选 key，等 core 行值回报）。 */
    private suspend fun setSessionKey(h: Harness, sessionId: String, keyId: String) {
        select(h, sessionId)
        if (h.vm.uiState.value.currentModel != "m1") {
            h.vm.processIntent(ArWorkspaceIntent.ChangeModel("m1"))
            until { h.vm.uiState.value.currentModel == "m1" }
        }
        h.vm.processIntent(ArWorkspaceIntent.ChangeApiKey(keyId))
        until { h.keyOf(sessionId) == keyId && h.vm.uiState.value.currentApiKeyId == keyId }
    }

    private fun keyLabel(keyId: String?): String = when (keyId) {
        "key-a1" -> "A1"
        "key-b1" -> "B1"
        else -> keyId ?: "null"
    }

    // ─────────────────────── cs_roundtrip_key_restore：切走再切回恢复本会话 key ───────────────────────

    @Test
    fun cs_roundtrip_key_restore() = runBlocking {
        val h = newHarness()
        try {
            setSessionKey(h, h.sA, "key-b1")
            setSessionKey(h, h.sA, "key-a1")
            val a1 = h.keyOf(h.sA).also { assertEquals("key-a1", it) }

            setSessionKey(h, h.sB, "key-b1")
            val b1 = h.keyOf(h.sB).also { assertEquals("key-b1", it) }

            select(h, h.sA)
            until { h.vm.uiState.value.currentApiKeyId == "key-a1" }
            val restored = h.vm.uiState.value.currentApiKeyId
            val observed = listOf(a1, b1, restored).joinToString("|") { keyLabel(it) }
            assertEquals("A1|B1|A1", observed)
            println("""ACCEPTANCE_JSON:{"cs_roundtrip_key_restore":"$observed"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── cs_flush_no_cross_write：切会话后冲刷旧会话草稿不串 key ───────────────────────

    @Test
    fun cs_flush_no_cross_write() = runBlocking {
        val h = newHarness()
        try {
            setSessionKey(h, h.sA, "key-b1")
            setSessionKey(h, h.sA, "key-a1")
            // 冲刷时全局 currentSession 已是 B、currentApiKeyId = key-b1；intent 显式携带旧 sessionId
            setSessionKey(h, h.sB, "key-b1")
            h.vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(h.sA, "typing..."))
            // 以草稿落库为完成屏障（否则立即断言行值会在冲刷执行前假通过）
            until { h.draftOf(h.sA) == "typing..." }
            val finalKey = h.keyOf(h.sA)
            assertEquals("key-a1", finalKey, "冲刷应写 A 会话快照的 key-a1，而非全局 key-b1")
            println("""ACCEPTANCE_JSON:{"cs_flush_no_cross_write":"${keyLabel(finalKey)}"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── cs_debounce_no_cross_write：350ms 防抖跨会话不串 key ───────────────────────

    @Test
    fun cs_debounce_no_cross_write() = runBlocking {
        val h = newHarness()
        try {
            setSessionKey(h, h.sA, "key-b1")
            setSessionKey(h, h.sA, "key-a1")
            setSessionKey(h, h.sB, "key-b1")
            select(h, h.sA)
            // 防抖协程真正执行时 currentSession 已切到 B（key-b1）
            h.vm.processIntent(ArWorkspaceIntent.UpdateComposerDraft("text"))
            select(h, h.sB)
            delay(800)
            val finalKey = h.keyOf(h.sA)
            assertEquals("text", h.draftOf(h.sA), "防抖草稿应已落到 A 会话")
            assertEquals("key-a1", finalKey, "防抖落库应写 A 会话快照的 key-a1，而非全局 key-b1")
            println("""ACCEPTANCE_JSON:{"cs_debounce_no_cross_write":"${keyLabel(finalKey)}"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── cs_new_session_last_model：新会话沿用最后选定模型 ───────────────────────

    @Test
    fun cs_new_session_last_model() = runBlocking {
        val h = newHarness()
        try {
            select(h, h.sB)
            h.vm.processIntent(ArWorkspaceIntent.ChangeModel("m2"))
            until { h.vm.uiState.value.currentModel == "m2" }
            val c = h.mock.createConversation(h.projectId, null).getOrThrow()
            until { h.vm.uiState.value.sessions.any { it.id == c.id } }
            select(h, c.id)
            val model = h.vm.uiState.value.currentModel
            assertEquals("m2", model, "新建会话应沿用上次选定的模型 m2")
            println("""ACCEPTANCE_JSON:{"cs_new_session_last_model":"$model"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    /** 内存版设备级偏好源（ArCoreRepository 构造需要；lastProjectId 读写落内存 StateFlow）。 */
    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        override val reducedMotion: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setReducedMotion(enabled: Boolean) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }
}
