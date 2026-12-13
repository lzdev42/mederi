package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.ProtocolType
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.ArCoreSettingsRepository
import xyz.mederi.ui.aeroui.data.ArRemoteControlSource
import xyz.mederi.ui.aeroui.settings.ArRemoteServerState
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArTunnelState
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [ArCoreSettingsRepository] 单元测试：验证 ArUI 设置域从 Fake 切到真实 AiCore 契约后的
 * 映射正确性、转调透传、批量模型开关循环与错误传播（不吞错、不伪装成功）。
 *
 * AiCore 侧复用现成的 [MockAiCore]（内存实现），按需覆写个别成员以构造失败场景。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArCoreSettingsRepositoryTest {

    @Test
    fun `observeSettings maps providers, presets and preferences`() = runTest {
        val providersFlow = MutableStateFlow(listOf(provider("p1")))
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> = providersFlow.asStateFlow()
            override val builtinPresets: List<String> = listOf("OpenAI", "DeepSeek")
        }
        val prefs = FakePreferences(theme = ArThemeMode.BLACK, language = "en", reducedMotion = true)
        val repository = ArCoreSettingsRepository(core, prefs)

        val snapshot = repository.observeSettings().first()

        assertEquals(listOf(provider("p1")), snapshot.providers)
        assertEquals(listOf("OpenAI", "DeepSeek"), snapshot.builtinPresets)
        assertEquals(ArThemeMode.BLACK, snapshot.theme)
        assertEquals("en", snapshot.language)
        assertTrue(snapshot.reducedMotion)
    }

    @Test
    fun `observeSettings projects subagent agents and concurrency from AiCore`() = runTest {
        val roles = listOf(
            SubagentConfigItem("EXECUTOR", "执行者 (Executor)", "执行计划子任务"),
            SubagentConfigItem("RESEARCHER", "研究员 (Researcher)", "只读调研代码库"),
            SubagentConfigItem("WORKER", "Worker", "任务级自治执行"),
            SubagentConfigItem("BROWSER_OPERATOR", "浏览器操作员 (Operator)", "浏览器物理操作与感知"),
            SubagentConfigItem("BROWSER_BRAIN", "浏览器大脑 (Brain)", "页面内容分析与判定"),
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            override suspend fun listSubagentConfigs(): Result<List<SubagentConfigItem>> = Result.success(roles)
            override suspend fun getSubagentGlobalSettings(): Result<SubagentGlobalSettings> =
                Result.success(SubagentGlobalSettings(maxConcurrentAgents = 5))
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        val snapshot = repository.observeSettings().first()

        // 订阅懒加载：五角色（含 WORKER）与并发真值投影进设置数据，不再恒空列表/恒默认 2
        assertEquals(roles, snapshot.agents)
        assertEquals(5, snapshot.agentConcurrency)
    }

    @Test
    fun `subagent writes refresh the agents and concurrency projections`() = runTest {
        var listReads = 0
        var globalReads = 0
        var concurrency = 2
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            override suspend fun listSubagentConfigs(): Result<List<SubagentConfigItem>> {
                listReads++
                return Result.success(emptyList<SubagentConfigItem>())
            }
            override suspend fun getSubagentGlobalSettings(): Result<SubagentGlobalSettings> {
                globalReads++
                return Result.success(SubagentGlobalSettings(concurrency))
            }
            override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit> {
                concurrency = input.maxConcurrentAgents
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        repository.observeSettings().first()
        assertEquals(1, listReads)
        assertEquals(1, globalReads)

        // 写成功后立即重拉投影；读失败保持旧值不伪装成功
        repository.updateSubagentGlobalSettings(UpdateSubagentGlobalSettingsInput(7)).getOrThrow()
        assertEquals(2, listReads)
        assertEquals(2, globalReads)

        assertEquals(7, repository.observeSettings().first().agentConcurrency)
    }

    @Test
    fun `observeSettings re-emits when providers change`() = runTest {
        val providersFlow = MutableStateFlow(listOf(provider("p1")))
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> = providersFlow.asStateFlow()
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())
        val collected = mutableListOf<List<ProviderConfig>>()
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.observeSettings().collect { collected += it.providers }
        }
        // 进程资源轮询流（1s delay）会让 advanceUntilIdle 永不空闲；runCurrent 只处理当前任务
        testScheduler.runCurrent()
        assertEquals(1, collected.size)

        providersFlow.value = providersFlow.value + provider("p2")
        testScheduler.runCurrent()

        job.cancel()
        assertEquals(2, collected.size)
        assertEquals(listOf(provider("p1"), provider("p2")), collected[1])
    }

    @Test
    fun `createCustomProvider passes through to AiCore`() = runTest {
        val mockCore = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSettingsRepository(mockCore, FakePreferences())
        val input = CreateCustomProviderInput(
            name = "Team Gateway", baseUrl = "https://gateway.example.com/v1", apiKey = "sk-test",
        )

        val created = repository.createCustomProvider(input).getOrThrow()

        assertEquals("Team Gateway", created.name)
        assertTrue(mockCore.providers.value.any { it.id == created.id && it.name == "Team Gateway" })
    }

    @Test
    fun `setProviderModelsEnabled toggles every model through setModelEnabled`() = runTest {
        val providerWithModels = provider("p1", models = listOf(model("m1", "p1"), model("m2", "p1")))
        val calls = mutableListOf<Triple<String, String, Boolean>>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow(listOf(providerWithModels)).asStateFlow()
            override suspend fun setModelEnabled(providerId: String, modelId: String, enabled: Boolean): Result<Unit> {
                calls += Triple(providerId, modelId, enabled)
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        repository.setProviderModelsEnabled("p1", false).getOrThrow()

        assertEquals(listOf(Triple("p1", "m1", false), Triple("p1", "m2", false)), calls)
    }

    @Test
    fun `setProviderModelsEnabled fails fast and propagates the failure`() = runTest {
        val providerWithModels = provider("p1", models = listOf(model("m1", "p1"), model("m2", "p1")))
        var toggleCount = 0
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow(listOf(providerWithModels)).asStateFlow()
            override suspend fun setModelEnabled(providerId: String, modelId: String, enabled: Boolean): Result<Unit> {
                toggleCount++
                return if (toggleCount == 2) Result.failure(IllegalStateException("model lock"))
                else Result.success(Unit)
            }
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        val result = repository.setProviderModelsEnabled("p1", true)

        assertTrue(result.isFailure)
        assertEquals("model lock", result.exceptionOrNull()?.message)
    }

    @Test
    fun `provider failures are passed through without being swallowed`() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun deleteProvider(providerId: String): Result<Unit> =
                Result.failure(IllegalStateException("provider in use"))
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        val result = repository.deleteProvider("p1")

        assertTrue(result.isFailure)
        assertEquals("provider in use", result.exceptionOrNull()?.message)
    }

    @Test
    fun `preference write failures surface as Result failures`() = runTest {
        val prefs = object : ArAppPreferencesSource {
            override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
            override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
            override val reducedMotion: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
            override val lastProjectId: StateFlow<String?> = MutableStateFlow<String?>(null).asStateFlow()
            override suspend fun setTheme(theme: ArThemeMode) = throw IllegalStateException("preferences unavailable")
            override suspend fun setLanguage(language: String) {}
            override suspend fun setReducedMotion(enabled: Boolean) {}
            override suspend fun setLastProjectId(projectId: String?) {}
        }
        val repository = ArCoreSettingsRepository(MockAiCore(UnconfinedTestDispatcher(testScheduler)), prefs)

        val result = repository.setTheme(ArThemeMode.LIGHT)

        assertTrue(result.isFailure)
        assertEquals("preferences unavailable", result.exceptionOrNull()?.message)
    }

    @Test
    fun `getSandboxStatus projects the latest status into observeSettings`() = runTest {
        val status = SandboxStatusInfo("Seatbelt", true, "/bin/zsh", "")
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> =
                Result.success(status)
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        assertTrue(repository.observeSettings().first().sandboxStatuses.isEmpty())

        repository.getSandboxStatus("proj1").getOrThrow()

        assertEquals(status, repository.observeSettings().first().sandboxStatuses.getValue("proj1"))
    }

    @Test
    fun `remote read maps host state into settings snapshot`() = runTest {
        val host = FakeRemoteControlSource(
            enabled = true,
            password = "saved-pw",
            port = 8182,
            localAddress = "192.168.1.9",
            serverState = ArRemoteServerState.Running(8182, true),
            tunnelState = ArTunnelState.Running("https://t.example.invalid"),
        )
        val repository = ArCoreSettingsRepository(
            MockAiCore(UnconfinedTestDispatcher(testScheduler)), FakePreferences(), host,
        )

        val remote = repository.observeSettings().first().remote

        assertTrue(remote.enabled)
        assertEquals("saved-pw", remote.password)
        assertTrue(remote.supported)
        assertEquals(8182, remote.port)
        assertEquals(ArRemoteServerState.Running(8182, true), remote.serverState)
        assertEquals("192.168.1.9", remote.lanAddress)
        assertEquals(ArTunnelState.Running("https://t.example.invalid"), remote.tunnel)
        assertTrue(remote.tunnelRunning)
        assertEquals("https://t.example.invalid", remote.publicUrl)
        println("remote read OK")
    }

    @Test
    fun `remote write forwards changed fields to the host`() = runTest {
        val host = FakeRemoteControlSource()
        val repository = ArCoreSettingsRepository(
            MockAiCore(UnconfinedTestDispatcher(testScheduler)), FakePreferences(), host,
        )

        val result = repository.saveRemoteSettings(
            ArRemoteSettingsData(
                enabled = true,
                password = "new-pw",
                port = 9000,
                apiToken = "api-token",
                tunnelToken = "tunnel-token",
                domain = "remote.example.invalid",
                tunnelRunning = true,
            ),
        )

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                "setEnabled:true:new-pw", "setPort:9000", "setApiToken:api-token",
                "setTunnelToken:tunnel-token", "setDomain:remote.example.invalid", "startTunnel",
            ),
            host.calls,
        )
        println("remote write OK")
    }

    @Test
    fun `remote without a host is unsupported and writes fail honestly`() = runTest {
        val repository = ArCoreSettingsRepository(
            MockAiCore(UnconfinedTestDispatcher(testScheduler)), FakePreferences(),
        )

        assertFalse(repository.observeSettings().first().remote.supported)
        val result = repository.saveRemoteSettings(ArRemoteSettingsData(enabled = true, password = "pw"))
        assertTrue(result.isFailure)
        assertEquals("Remote control not supported on this platform", result.exceptionOrNull()?.message)
        println("remote no host OK")
    }

    @Test
    fun `ArCoreRepository serves the settings domain from AiCore and keeps other domains fake`() = runTest {
        val providersFlow = MutableStateFlow(listOf(provider("p1")))
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> = providersFlow.asStateFlow()
        }
        val repository = ArCoreRepository(core, FakePreferences())

        assertEquals(listOf(provider("p1")), repository.observeSettings().first().providers)
        // 会话域已切真实 AiCore：工作区流为 core 项目流（mock 未 initialize，为空）
        assertTrue(repository.observeWorkspaces().first().isEmpty())
        // 助理域已切真：core 未覆写 observeAssistantConversations → 默认空流（宿主不支持助理会话）
        assertTrue(repository.observeAssistantSessions().first().isEmpty())
    }

    @Test
    fun assistantSandbox_defaultsToNeedsApproval() = runTest {
        // 内存版沙盒存储：getSandboxSettings 未设时回落 SandboxSettings()（默认 NEEDS_APPROVAL），不依赖具体项目
        val storage = mutableMapOf<String, SandboxSettings>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun getSandboxSettings(projectId: String): Result<SandboxSettings> =
                Result.success(storage[projectId] ?: SandboxSettings())
            override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings> =
                Result.success(settings.also { storage[projectId] = it })
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        // 默认档：NEEDS_APPROVAL（助理沙盒默认需批准）
        assertEquals(
            ExecutionPermissionMode.NEEDS_APPROVAL,
            repository.getSandboxSettings("assistant").getOrThrow().mode,
        )

        // 切到完全访问后读回
        repository.updateSandboxSettings(
            "assistant",
            SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS),
        ).getOrThrow()
        assertEquals(
            ExecutionPermissionMode.FULL_ACCESS,
            repository.getSandboxSettings("assistant").getOrThrow().mode,
        )
    }

    // ─────────────────────────── 测试夹具 ───────────────────────────

    private fun provider(id: String, models: List<ModelOption> = emptyList()) = ProviderConfig(
        id = id,
        name = "Provider $id",
        type = ProviderType.Custom,
        baseUrl = "https://$id.example.com/v1",
        isConnected = true,
        models = models,
        supportsApiKey = true,
        supportsBaseUrl = true,
        protocolType = ProtocolType.OPENAI_CHAT,
    )

    private fun model(id: String, providerId: String) = ModelOption(
        id = id,
        name = "Model $id",
        provider = providerId,
        supportsThinking = true,
        providerModelId = id,
    )

    /** 内存版遥控宿主：记录写回调序列，验证仓储差异转调，不吞错、不伪造状态。 */
    private class FakeRemoteControlSource(
        enabled: Boolean = false,
        password: String = "",
        apiToken: String = "",
        tunnelToken: String = "",
        domain: String = "",
        port: Int = 8081,
        localAddress: String? = null,
        serverState: ArRemoteServerState = ArRemoteServerState.Idle,
        tunnelState: ArTunnelState = ArTunnelState.Idle,
    ) : ArRemoteControlSource {
        val calls = mutableListOf<String>()
        override val enabled = MutableStateFlow(enabled)
        override val password = MutableStateFlow(password)
        override val apiToken = MutableStateFlow(apiToken)
        override val tunnelToken = MutableStateFlow(tunnelToken)
        override val domain = MutableStateFlow(domain)
        override val port = MutableStateFlow(port)
        override val localAddress = MutableStateFlow(localAddress)
        override val cloudflaredInstalled = MutableStateFlow(false)
        override val supported = MutableStateFlow(true)
        override val serverState = MutableStateFlow(serverState)
        override val tunnelState = MutableStateFlow(tunnelState)

        override suspend fun setEnabled(enabled: Boolean, password: String?) {
            calls += "setEnabled:$enabled:$password"
            this.enabled.value = enabled
            this.password.value = password.orEmpty()
        }

        override suspend fun setPort(port: Int) {
            calls += "setPort:$port"
            this.port.value = port
        }

        override suspend fun setApiToken(token: String) {
            calls += "setApiToken:$token"
            apiToken.value = token
        }

        override suspend fun setTunnelToken(token: String) {
            calls += "setTunnelToken:$token"
            tunnelToken.value = token
        }

        override suspend fun setDomain(domain: String) {
            calls += "setDomain:$domain"
            this.domain.value = domain
        }

        override suspend fun startTunnel() {
            calls += "startTunnel"
            tunnelState.value = ArTunnelState.Running(null)
        }

        override suspend fun stopTunnel() {
            calls += "stopTunnel"
            tunnelState.value = ArTunnelState.Idle
        }

        override suspend fun retryServer() {
            calls += "retryServer"
        }
    }

    /** 内存版设备级偏好源：读 StateFlow + 写直接落 StateFlow。 */
    private class FakePreferences(
        theme: ArThemeMode = ArThemeMode.DARK,
        language: String = "zh",
        reducedMotion: Boolean = false,
        lastProjectId: String? = null,
    ) : ArAppPreferencesSource {
        private val _theme = MutableStateFlow(theme)
        override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
        private val _language = MutableStateFlow(language)
        override val language: StateFlow<String> = _language.asStateFlow()
        private val _reducedMotion = MutableStateFlow(reducedMotion)
        override val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()
        private val _lastProjectId = MutableStateFlow(lastProjectId)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()

        override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
        override suspend fun setLanguage(language: String) { _language.value = language }
        override suspend fun setReducedMotion(enabled: Boolean) { _reducedMotion.value = enabled }
        override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
    }
}
