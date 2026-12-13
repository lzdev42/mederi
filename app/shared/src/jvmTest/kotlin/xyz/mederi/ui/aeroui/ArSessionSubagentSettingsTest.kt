package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProtocolType
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.core.contract.models.SubagentConfigItem
import xyz.mederi.core.contract.models.SubagentGlobalSettings
import xyz.mederi.core.contract.models.UpdateSubagentConfigInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreSettingsRepository
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArSessionAgentDialogState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 会话级子代理设置链路测试：
 * ① [ArCoreSettingsRepository] 会话四方法对 AiCore 的直通透传；
 * ② Reducer 会话弹窗开合状态机（sessionId 绑定当前会话 / 关闭置 null）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArSessionSubagentSettingsTest {

    // ── ① 仓储会话四方法直通 ──

    @Test
    fun `repository passes session subagent calls through to AiCore`() = runTest {
        val recorded = mutableListOf<String>()
        val roles = listOf(SubagentConfigItem("EXECUTOR", "执行者", "执行"))
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> {
                recorded += "list:$conversationId"
                return Result.success(roles)
            }
            override suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> {
                recorded += "update:$conversationId:$role:${input?.modelId}"
                return Result.success(Unit)
            }
            override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> {
                recorded += "global:$conversationId"
                return Result.success(SubagentGlobalSettings(3, usesDefault = false))
            }
            override suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> {
                recorded += "global-update:$conversationId:${input?.maxConcurrentAgents}"
                return Result.success(Unit)
            }
        }
        val repository = ArCoreSettingsRepository(core, FakePreferences())

        assertEquals(roles, repository.listSessionSubagentConfigs("c1").getOrThrow())
        assertEquals(SubagentGlobalSettings(3, usesDefault = false), repository.getSessionSubagentGlobalSettings("c1").getOrThrow())

        repository.updateSessionSubagentConfig("c1", "EXECUTOR", UpdateSubagentConfigInput(modelId = "m1")).getOrThrow()
        repository.updateSessionSubagentConfig("c1", "RESEARCHER", null).getOrThrow()
        repository.updateSessionSubagentGlobalSettings("c1", UpdateSubagentGlobalSettingsInput(5)).getOrThrow()
        repository.updateSessionSubagentGlobalSettings("c1", null).getOrThrow()

        assertEquals(
            listOf(
                "list:c1", "global:c1",
                "update:c1:EXECUTOR:m1", "update:c1:RESEARCHER:null",
                "global-update:c1:5", "global-update:c1:null",
            ),
            recorded,
        )
    }

    @Test
    fun `ArCoreRepository routes session subagent calls to AiCore not the fake fallback`() = runTest {
        // 回归钉死：ArCoreRepository 是 by Fake 委托结构，真域方法必须显式 override 路由真 AiCore。
        // 缺 override = 生产路径静默回落 Fake（假 API），此测试必须失败。
        val recorded = mutableListOf<String>()
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            override suspend fun listSessionSubagentConfigs(conversationId: String): Result<List<SubagentConfigItem>> {
                recorded += "list:$conversationId"
                return Result.success(emptyList())
            }
            override suspend fun updateSessionSubagentConfig(conversationId: String, role: String, input: UpdateSubagentConfigInput?): Result<Unit> {
                recorded += "update:$role:${input?.modelId}"
                return Result.success(Unit)
            }
            override suspend fun getSessionSubagentGlobalSettings(conversationId: String): Result<SubagentGlobalSettings> {
                recorded += "global"
                return Result.success(SubagentGlobalSettings(2))
            }
            override suspend fun updateSessionSubagentGlobalSettings(conversationId: String, input: UpdateSubagentGlobalSettingsInput?): Result<Unit> {
                recorded += "global-update:${input?.maxConcurrentAgents}"
                return Result.success(Unit)
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        repository.listSessionSubagentConfigs("c1")
        repository.updateSessionSubagentConfig("c1", "EXECUTOR", UpdateSubagentConfigInput(modelId = "m1"))
        repository.getSessionSubagentGlobalSettings("c1")
        repository.updateSessionSubagentGlobalSettings("c1", UpdateSubagentGlobalSettingsInput(4))

        // 四调用全部到达 AiCore（任一缺失 = override 缺失 = 回落 Fake = 测试失败）
        assertEquals(
            listOf("list:c1", "update:EXECUTOR:m1", "global", "global-update:4"),
            recorded,
        )
    }

    @Test
    fun `repository default session methods fail explicitly on hosts without support`() = runTest {
        val repository = ArCoreSettingsRepository(
            object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
                override val providers: StateFlow<List<ProviderConfig>> =
                    MutableStateFlow<List<ProviderConfig>>(emptyList()).asStateFlow()
            },
            FakePreferences(),
        )
        // MockAiCore 会话方法要求会话存在：未知会话显式失败（不返回假数据）
        assertTrue(repository.listSessionSubagentConfigs("no-such-session").isFailure)
    }

    // ── ② 会话弹窗开合状态机 ──

    @Test
    fun `reducer opens session agent dialog bound to current session`() {
        val state = ArWorkspaceUiState(workspace()).let {
            it.copy(currentSession = ArSessionItem(id = "s9", projectId = "ws1", title = "会话", updatedAt = ""))
        }
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenSessionAgentDialog)
        assertEquals("s9", opened.sessionAgentDialog?.sessionId)
        // 初始骨架 = loading 态（configs/global 均未就绪，防陈旧快照被当作可交互数据）
        assertTrue(opened.sessionAgentDialog?.loadingConfigs == true)
        assertTrue(opened.sessionAgentDialog?.loadingGlobal == true)
        val closed = ArWorkspaceReducer.reduce(opened, ArWorkspaceIntent.CloseSessionAgentDialog)
        assertEquals(null, closed.sessionAgentDialog)
        // 无当前会话时打开：sessionId 空串骨架（VM 侧守卫 return true 不拉取）
        val noSession = ArWorkspaceReducer.reduce(ArWorkspaceUiState(workspace()), ArWorkspaceIntent.OpenSessionAgentDialog)
        assertEquals("", noSession.sessionAgentDialog?.sessionId)
    }

    @Test
    fun `dialog state enabled flags guard loading and saving`() {
        val base = ArSessionAgentDialogState(sessionId = "s1")
        // 初始：全 loading，不可交互
        assertTrue(!base.rolesEnabled)
        assertTrue(!base.concurrencyEnabled)
        // configs 就绪但 global 未回：角色可交互、并发不可
        val configsReady = base.copy(loadingConfigs = false, configsReady = true, agents = listOf(SubagentConfigItem("EXECUTOR", "执行者", "")))
        assertTrue(configsReady.rolesEnabled)
        assertTrue(!configsReady.concurrencyEnabled)
        // global 回填但保存中：并发不可交互
        val saving = configsReady.copy(global = SubagentGlobalSettings(4), loadingGlobal = false, savingGlobal = true)
        assertTrue(!saving.concurrencyEnabled)
        assertTrue(saving.rolesEnabled)
        // 全就绪：均可交互
        val ready = configsReady.copy(global = SubagentGlobalSettings(4), loadingGlobal = false)
        assertTrue(ready.rolesEnabled)
        assertTrue(ready.concurrencyEnabled)
        // global = null（读失败）：并发禁用，不允许沿用旧值继续覆盖
        val globalFailed = configsReady.copy(global = null, loadingGlobal = false)
        assertTrue(!globalFailed.concurrencyEnabled)
    }

    // ─────────────────────────── 测试夹具 ───────────────────────────

    private fun workspace() = ArWorkspaceItem(
        id = "ws1", name = "工作区", path = "/tmp/ws1", branch = "main",
    )

    /** 内存版设备级偏好源（与 ArCoreSettingsRepositoryTest 同构）。 */
    private class FakePreferences(
        theme: ArThemeMode = ArThemeMode.DARK,
        language: String = "zh",
        reducedMotion: Boolean = false,
        lastProjectId: String? = null,
    ) : ArAppPreferencesSource {
        private val _theme = MutableStateFlow(theme)
        private val _language = MutableStateFlow(language)
        private val _reducedMotion = MutableStateFlow(reducedMotion)
        private val _lastProjectId = MutableStateFlow(lastProjectId)
        override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
        override val language: StateFlow<String> = _language.asStateFlow()
        override val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
        override suspend fun setLanguage(language: String) { _language.value = language }
        override suspend fun setReducedMotion(enabled: Boolean) { _reducedMotion.value = enabled }
        override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
    }
}
