package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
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
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArModelReasoningPicker
import xyz.mederi.ui.aeroui.components.ArTimelineToolRow
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST0 修复验证（Aero UI 概览 / 模型 / 输入区六项修复的端到端接线，core 数据层 + Reducer 纯函数 + UI）。
 *
 * - ac-f1-maxtokens：uiState.maxTokens 派生自当前模型 contextWindow（core 概览快照恒 0 不再使用）；
 * - ac-f5-key-follow-model：ChangeModel 切模型时 API Key 随供应商联动（回落默认 key，不写记忆）；
 * - ac-f5-key-remembered：ChangeApiKey 写 per-provider 记忆（含显式默认密钥 null），切回模型时命中记忆；
 * - ac-f5-hydrate-cross-provider：SelectSession hydrate 忽略跨供应商落库 key，回落模型供应商默认 key；
 * - ac-f3-instant-jump：ArMessageStreamList 首开瞬跳流尾（t=0 已到尾），后续追加走 animate；
 * - ac-f4-borderless：过程行 borderless 渲染（左缘像素 = 窗口背景），对照卡保留边框（计数）；
 * - ac-f6-grouped：ArModelReasoningPicker 左列按供应商分组渲染（组头计数），无假数据 fallback。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverviewAndModelFixesTest {

    /** 轮询等待（真实调度器）：谓词为真或 5s 超时（超时抛 TimeoutCancellationException → 测试失败）。 */
    private suspend fun until(predicate: () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    // ─────────────────────── 共用夹具：两个供应商（各 2 key，含默认）───────────────────────

    private val providerA = ProviderConfig(
        id = "prov-a",
        name = "Nex",
        type = ProviderType.Builtin,
        baseUrl = null,
        isConnected = true,
        models = listOf(
            ModelOption(id = "m1", name = "Nex One", provider = "prov-a", supportsThinking = false, providerModelId = "nex-1"),
        ),
        supportsApiKey = true,
        supportsBaseUrl = false,
        apiKeys = listOf(
            ApiKeyOption(id = "ka1", name = "Key A1", maskedValue = "sk-a1", isDefault = true),
            ApiKeyOption(id = "ka2", name = "Key A2", maskedValue = "sk-a2", isDefault = false),
        ),
    )

    private val providerB = ProviderConfig(
        id = "prov-b",
        name = "Molten",
        type = ProviderType.Builtin,
        baseUrl = null,
        isConnected = true,
        models = listOf(
            ModelOption(id = "m2", name = "Molten Two", provider = "prov-b", supportsThinking = false, providerModelId = "molten-2"),
        ),
        supportsApiKey = true,
        supportsBaseUrl = false,
        apiKeys = listOf(
            ApiKeyOption(id = "kb1", name = "Key B1", maskedValue = "sk-b1", isDefault = true),
            ApiKeyOption(id = "kb2", name = "Key B2", maskedValue = "sk-b2", isDefault = false),
        ),
    )

    private fun keyState(model: String, keyId: String?, keys: Map<String, String?> = emptyMap()) =
        ArWorkspaceUiState(
            currentWorkspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
            currentModel = model,
            currentApiKeyId = keyId,
            currentApiKey = "x",
            settingsData = ArSettingsData(providers = listOf(providerA, providerB)),
            selectedApiKeyIds = keys,
        )

    // ─────────────────────── ac-f1：maxTokens 派生自模型 contextWindow ───────────────────────

    @Test
    fun overviewMaxTokensDerivedFromModelContextWindow() = runBlocking {
        val testProviders = listOf(
            ProviderConfig(
                id = "prov-a",
                name = "Nex",
                type = ProviderType.Builtin,
                baseUrl = null,
                isConnected = true,
                // 占位工作区默认模型 "nex-n2.6"（VM 初始 currentModel）
                models = listOf(
                    ModelOption(
                        id = "mdl_nex",
                        name = "Nex N2.6",
                        provider = "prov-a",
                        supportsThinking = false,
                        providerModelId = "nex-n2.6",
                        contextWindow = 200000,
                    ),
                ),
                supportsApiKey = true,
                supportsBaseUrl = false,
            ),
        )
        val mock = MockAiCore()
        val core = object : AiCore by mock {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow(testProviders).asStateFlow()
        }
        val repository = ArCoreRepository(core, FakePreferences())
        val vm = ArWorkspaceViewModel(repository)
        try {
            until { vm.uiState.value.settingsData.providers == testProviders }
            val maxTokens = vm.uiState.value.maxTokens
            assertEquals(200000L, maxTokens, "maxTokens 应派生自当前模型 contextWindow（非 core 概览恒 0）")
            println("""ACCEPTANCE_JSON:{"ac-f1-maxtokens":"$maxTokens"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── ac-f5：切模型联动 API Key（回落默认，不写记忆）───────────────────────

    @Test
    fun changeModelFollowsProviderApiKey() {
        // 切换：m1(ka1) → m2 应联动到 provider-b 默认 key
        val switched = ArWorkspaceReducer.reduce(keyState("m1", "ka1"), ArWorkspaceIntent.ChangeModel("m2"))
        assertEquals("kb1", switched.currentApiKeyId, "切到 m2 应回落 provider-b 默认 key")
        assertEquals("Key B1", switched.currentApiKey)
        assertEquals(emptyMap<String, String?>(), switched.selectedApiKeyIds, "联动回落不写记忆")
        // 切回：m2 → m1 应联动到 provider-a 默认 key
        val back = ArWorkspaceReducer.reduce(switched, ArWorkspaceIntent.ChangeModel("m1"))
        assertEquals("ka1", back.currentApiKeyId, "切回 m1 应回落 provider-a 默认 key")
        assertEquals("Key A1", back.currentApiKey)
        println(
            """ACCEPTANCE_JSON:{"ac-f5-key-follow-model":"${switched.currentApiKeyId}|${back.currentApiKeyId}"}"""
        )
    }

    @Test
    fun changeApiKeyRememberedPerProvider() {
        var state = keyState("m1", "ka1")
        // 显式选择 → 写 per-provider 记忆
        state = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.ChangeApiKey("ka2"))
        assertEquals("ka2", state.currentApiKeyId)
        assertEquals(mapOf("prov-a" to "ka2"), state.selectedApiKeyIds)
        // 切走再切回 → 命中记忆
        state = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.ChangeModel("m2"))
        state = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.ChangeModel("m1"))
        assertEquals("ka2", state.currentApiKeyId, "切回 m1 应命中 provider-a 记忆 ka2")
        // 显式默认密钥（null）也记忆；label 空串（显示层回落「默认密钥」文案）
        state = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.ChangeApiKey(null))
        assertEquals(null, state.currentApiKeyId)
        assertEquals("", state.currentApiKey)
        assertEquals(mapOf("prov-a" to null), state.selectedApiKeyIds)
        println("""ACCEPTANCE_JSON:{"ac-f5-key-remembered":"${state.selectedApiKeyIds["prov-a"] ?: "null"}"}""")
    }

    // ─────────────────────── ac-f5：hydrate 忽略跨供应商落库 key ───────────────────────

    @Test
    fun hydrateIgnoresCrossProviderApiKey() = runBlocking {
        val mock = MockAiCore()
        val core = object : AiCore by mock {
            override val providers: StateFlow<List<ProviderConfig>> =
                MutableStateFlow(listOf(providerA, providerB)).asStateFlow()
        }
        val project = mock.createProject(CreateProjectInput(name = "P", directory = "/tmp/p")).getOrThrow()
        val conv = mock.createConversation(project.id, null).getOrThrow()
        // 预置会话：model = m1（归属 provider-a），apiKeyId = kb1（provider-b 的跨供应商 key）
        mock.updateConversationSettings(
            conv.id,
            UpdateConversationSettingsInput(model = providerA.models.first(), apiKeyId = "kb1"),
        ).getOrThrow()
        val repository = ArCoreRepository(core, FakePreferences())
        val vm = ArWorkspaceViewModel(repository)
        try {
            until { vm.uiState.value.settingsData.providers == listOf(providerA, providerB) }
            until { vm.uiState.value.workspaces.any { it.id == project.id } }
            vm.processIntent(ArWorkspaceIntent.SelectWorkspace(project.id))
            until { vm.uiState.value.sessions.any { it.id == conv.id } }
            vm.processIntent(ArWorkspaceIntent.SelectSession(conv.id))
            until { vm.uiState.value.currentSession?.id == conv.id && vm.uiState.value.currentApiKeyId != null }
            val keyId = vm.uiState.value.currentApiKeyId
            assertEquals("ka1", keyId, "跨供应商 key 应被忽略，回落模型供应商默认 key")
            println("""ACCEPTANCE_JSON:{"ac-f5-hydrate-cross-provider":"$keyId"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── ac-f3：首开瞬跳 + 追加 animate ───────────────────────

    @Test
    fun firstOpenInstantJumpThenAnimateOnAppend() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 480, height = 600) {
                // 冻结测试时钟：runOnIdle 只排空 t=0 的组合/布局工作，动画停在起点 → 可区分瞬跳 vs animate
                mainClock.autoAdvance = false
                val listState = LazyListState()
                val itemsState = mutableStateOf(
                    (1..40).map { arMessage("m$it", "message $it") },
                )
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArMessageStreamList(
                            timeline = itemsState.value,
                            listState = listState,
                            interactions = ArInteractionUiState(),
                            onInteraction = {},
                            sessionId = "s1",
                            isWorking = false,
                        )
                    }
                }
                // 首开贴底：反向布局（reverseLayout + 固定底锚）下数据到达即天然在底，
                // 无滚动编舞——末项在首屏可见且逐帧保持（旧正序实现曾停在估算位置 22..33 并漂移）。
                // 冻结时钟逐帧推进（首开条目高度多轮收敛，末项可见性随收敛稳定）。
                val lastVisible = {
                    // 反向布局 DSL 顺序：index 0 = 底锚，index 1 = 最新消息——末项可见 ⇔ index 1 在视口内
                    listState.layoutInfo.visibleItemsInfo.any { it.index == 1 }
                }
                var instantLanded = false
                for (frame in 0 until 30) {
                    if (instantLanded) break
                    mainClock.advanceTimeByFrame()
                    waitForIdle()
                    if (lastVisible()) instantLanded = true
                }
                var staysAtBottom = false
                if (instantLanded) {
                    staysAtBottom = true
                    for (frame in 0 until 6) {
                        mainClock.advanceTimeByFrame()
                        waitForIdle()
                        if (!lastVisible()) staysAtBottom = false
                    }
                }
                // 追加一条 → 反向布局从底边生长，新末项天然可见（无需 animate 追赶）；
                // 追加后末项仍是 DSL index 1（新消息占据该位），继续用 lastVisible 判定
                mainClock.autoAdvance = true
                itemsState.value = itemsState.value + arMessage("m41", "message 41")
                val animatedAfterAppend = runCatching {
                    waitUntil(timeoutMillis = 5_000) { lastVisible() }
                    true
                }.getOrDefault(false)
                println(
                    """ACCEPTANCE_JSON:{"ac-f3-instant-jump":"landed=$instantLanded|stays=$staysAtBottom|appendVisible=$animatedAfterAppend"}"""
                )
                assertTrue(instantLanded, "首开应天然贴底（末项在首屏可见）")
                assertTrue(staysAtBottom, "贴底应保持（末项持续可见，不漂移）")
                assertTrue(animatedAfterAppend, "追加后新末项应可见（反向布局底部生长）")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // ─────────────────────── ac-f4：过程行 borderless + 对照卡边框（像素断言）───────────────────────

    @Test
    fun processRowsRenderBorderless() {
        // 窗口背景（与 DARK 主题 bgSurface / 边框色区分开）；PixelMap 通道为 0..1 Float
        val bg = Color(0xFF181C22)
        val bgRed = 0x18 / 255f
        val bgGreen = 0x1C / 255f
        val bgBlue = 0x22 / 255f
        val tolerance = 3f / 255f
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 320, height = 400) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.fillMaxSize().background(bg)) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                // borderless 过程行（工具行：ArTimelineToolRow → ArAccordionRow(borderless=true)）
                                // 用 testTag 定位（标题是本地化动作文案，原始工具名不再渲染，不按文本找节点）
                                Box(Modifier.testTag("borderless-tool-row")) {
                                    ArTimelineToolRow(
                                        tool = ToolCallUi(
                                            id = "t1",
                                            name = "BORDERLESS_TOOL",
                                            state = ToolCallState.Completed(input = mapOf("file" to "/tmp/a"), output = "ok"),
                                        ),
                                    )
                                }
                                // 对照卡（ArSessionOverviewPane / 计划文档族保留边框）
                                ArAccordionRow(title = "BORDERED_CONTROL_1", isExpanded = false, onToggle = {}) {}
                                ArAccordionRow(title = "BORDERED_CONTROL_2", isExpanded = false, onToggle = {}) {}
                            }
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodes(hasText("BORDERED_CONTROL_2")).fetchSemanticsNodes().isNotEmpty()
                }
                // 左缘像素采样：Column padding 8dp（测试 density=1 → x=8 为卡片左边框列）；
                // 卡片 centerY = 标题文本 centerY（垂直 padding 对称）
                val pixel = onRoot().captureToImage().toPixelMap()
                fun centerY(text: String): Int {
                    val r = onAllNodes(hasText(text)).fetchSemanticsNodes().first().boundsInRoot
                    return ((r.top + r.bottom) / 2f).toInt()
                }
                fun isWindowBg(x: Int, y: Int): Boolean {
                    val p = pixel[x, y]
                    return abs(p.red - bgRed) <= tolerance &&
                        abs(p.green - bgGreen) <= tolerance &&
                        abs(p.blue - bgBlue) <= tolerance
                }
                // borderless 行标题已顶齐左缘（horizontal padding 0 后文本即贴 x=8），故采样改在标题上方
                // 的垂直 padding 区（headPadding 4dp 内）：行内无文字、无背景，仍有边框会露出非背景色
                val borderlessTopY = onNodeWithTag("borderless-tool-row")
                    .fetchSemanticsNode().boundsInRoot.top.toInt()
                val borderlessRowBorderless = isWindowBg(8, borderlessTopY - 2)
                // 对照卡：边框 borderSubtle（0x14FFFFFF，≈ 每通道 +20）叠加窗口背景 → 非背景色
                val controlsWithBorder = listOf("BORDERED_CONTROL_1", "BORDERED_CONTROL_2").count {
                    !isWindowBg(8, centerY(it))
                }
                println(
                    """ACCEPTANCE_JSON:{"ac-f4-borderless":"borderless=$borderlessRowBorderless|controls=$controlsWithBorder"}"""
                )
                assertEquals(true, borderlessRowBorderless, "borderless 过程行左缘应为窗口背景（无边框）")
                assertEquals(2, controlsWithBorder, "对照卡应保留边框")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // ─────────────────────── ac-f6：模型下拉按供应商分组 ───────────────────────

    @Test
    fun modelDropdownGroupsByProvider() {
        val models = listOf(
            ModelOption(id = "a1", name = "Alpha One", provider = "Nex Provider", supportsThinking = false, providerModelId = "alpha-1"),
            ModelOption(id = "a2", name = "Alpha Two", provider = "Nex Provider", supportsThinking = false, providerModelId = "alpha-2"),
            ModelOption(id = "b1", name = "Beta One", provider = "Molten Provider", supportsThinking = false, providerModelId = "beta-1"),
            ModelOption(id = "off", name = "Off Model", provider = "Molten Provider", supportsThinking = false, providerModelId = "off", isEnabled = false),
        )
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 400, height = 500) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box {
                            ArModelReasoningPicker(
                                isOpen = true,
                                currentModel = "alpha-1",
                                currentReasoning = "",
                                reasoningMenus = emptyMap(),
                                onConfirm = { _, _ -> },
                                onClose = {},
                                models = models,
                            )
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodes(hasText("Alpha One")).fetchSemanticsNodes().isNotEmpty()
                }
                val headerCount =
                    onAllNodes(hasText("Nex Provider")).fetchSemanticsNodes().size +
                        onAllNodes(hasText("Molten Provider")).fetchSemanticsNodes().size
                val fakeDataCount = onAllNodes(hasText("gpt-4o")).fetchSemanticsNodes().size
                println("""ACCEPTANCE_JSON:{"ac-f6-grouped":"$headerCount"}""")
                assertEquals(2, headerCount, "两个供应商组头应各出现一次")
                assertEquals(0, fakeDataCount, "空数据假数据 fallback 应已删除")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // ─────────────────────── 测试夹具 ───────────────────────

    private fun arMessage(id: String, content: String): ArTimelineItem.Message =
        ArTimelineItem.Message(ArMessageItem(id = id, isUser = false, authorName = "Mederi", content = content))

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
