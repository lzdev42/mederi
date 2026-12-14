package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.ui.aeroui.components.ArModelReasoningPicker
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.mvi.resolveArReasoningMenus
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 合并模型/推理选择器验收（2026-12-14 用户确认的双列交互）：
 *
 * 1. 输入框底部只剩一个 Chip：`供应商 · 模型 · 档位`（不再有独立「推理」Chip）。
 * 2. 打开后左列模型（按供应商分组）、右列该模型的推理档位；点模型只切换右列不关闭。
 * 3. 点档位 = 模型与档位一起应用并关闭；不支持推理的模型右列显示「不支持」、点模型直接应用。
 * 4. 数据：每模型档位菜单 = ReasoningMenu.derive（供应商参数优先 / 模型勾选回退），
 *    意图 ChangeModelAndReasoning 一次落库（含 API Key 联动；null 档位清空）。
 */
@OptIn(ExperimentalTestApi::class)
class ArModelReasoningMergeTest {

    private val providerA = ProviderConfig(
        id = "prov-a",
        name = "Nex",
        type = ProviderType.Builtin,
        baseUrl = null,
        isConnected = true,
        models = listOf(
            ModelOption(
                id = "m1", name = "Nex One", provider = "prov-a",
                supportsThinking = true, reasoningLevels = listOf("LOW", "MEDIUM", "HIGH"),
            ),
            ModelOption(
                id = "m3", name = "Nex Plain", provider = "prov-a",
                supportsThinking = false, reasoningLevels = emptyList(),
            ),
        ),
        supportsApiKey = true,
        supportsBaseUrl = false,
        apiKeys = listOf(
            ApiKeyOption(id = "ka1", name = "Key A1", maskedValue = "sk-a1", isDefault = true),
        ),
    )
    private val providerB = ProviderConfig(
        id = "prov-b",
        name = "Molten",
        type = ProviderType.Builtin,
        baseUrl = null,
        isConnected = true,
        models = listOf(
            ModelOption(
                id = "m2", name = "Molten Two", provider = "prov-b",
                supportsThinking = true, reasoningLevels = listOf("HIGH", "MAX"),
            ),
        ),
        supportsApiKey = true,
        supportsBaseUrl = false,
        apiKeys = listOf(
            ApiKeyOption(id = "kb1", name = "Key B1", maskedValue = "sk-b1", isDefault = true),
        ),
    )

    // ─── 数据层：每模型档位菜单 ───

    @Test
    fun reasoningMenusAreDerivedPerModel() {
        val menus = resolveArReasoningMenus(listOf(providerA, providerB))
        // 模型勾选 + 供应商未配置 → 回退模型勾选（小写同名，derive 取交集）
        assertEquals(listOf("NONE", "LOW", "MEDIUM", "HIGH"), menus["m1"], "m1 菜单应含关闭 + 三个勾选档")
        assertEquals(listOf("NONE", "HIGH", "MAX"), menus["m2"], "m2 各自档位，不串用 m1")
        assertEquals(emptyList(), menus["m3"], "不支持推理的模型菜单必须为空（不编造档位）")
        println("""ACCEPTANCE_JSON:{"menus":"${menus.mapValues { it.value.joinToString(",") }}"}""")
    }

    // ─── 状态层：一次应用模型 + 档位 ───

    @Test
    fun changeModelAndReasoningAppliesBothAndKeepsApiKeyLinkage() {
        val initial = ArWorkspaceUiState(
            currentWorkspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
            currentModel = "m1",
            currentReasoning = "LOW",
            currentApiKeyId = "ka1",
            settingsData = ArSettingsData(providers = listOf(providerA, providerB)),
        )
        val applied = ArWorkspaceReducer.reduce(initial, ArWorkspaceIntent.ChangeModelAndReasoning("m2", "MAX"))
        assertEquals("m2", applied.currentModel)
        assertEquals("MAX", applied.currentReasoning, "档位必须一次写入，不被切模型默认档覆盖")
        assertEquals("kb1", applied.currentApiKeyId, "切模型必须同时联动 API Key（同 ChangeModel 口径）")

        // null = 目标模型无推理档位 → 清空（发送侧解析为关闭），不沿用旧档位
        val cleared = ArWorkspaceReducer.reduce(applied, ArWorkspaceIntent.ChangeModelAndReasoning("m3", null))
        assertEquals("m3", cleared.currentModel)
        assertEquals("", cleared.currentReasoning)
        println("""ACCEPTANCE_JSON:{"applied":"${applied.currentModel}|${applied.currentReasoning}","cleared":"${cleared.currentModel}|${cleared.currentReasoning}"}""")
    }

    // ─── UI 层：合并 Chip + 双列交互 ───

    @Test
    fun mergedChipOpensTwoColumnPickerAndAppliesModelWithReasoning() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val confirmed = mutableStateOf<Pair<String, String?>?>(null)
        try {
            runDesktopComposeUiTest(width = 900, height = 640) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArChatComposer(
                            workspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
                            currentBranch = "main",
                            currentSandbox = "full",
                            currentPlanApproval = "manual",
                            currentModel = "m1",
                            currentReasoning = "LOW",
                            value = "",
                            onValueChange = {},
                            onSend = {},
                            onWorkspaceChipClick = {},
                            onSelectBranch = {},
                            onSelectSandbox = {},
                            onSelectApproval = {},
                            onConfirmModelReasoning = { model, reasoning -> confirmed.value = model to reasoning },
                            models = providerA.models + providerB.models,
                            providerNames = mapOf("prov-a" to "Nex", "prov-b" to "Molten"),
                            reasoningMenus = resolveArReasoningMenus(listOf(providerA, providerB)),
                            attachments = emptyList<FileAttachment>(),
                        )
                    }
                }
                // 1) 合并 Chip 文案：供应商 · 模型 · 档位（档位经 i18n 显示「低」）
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("Nex · Nex One · 低").fetchSemanticsNodes().isNotEmpty()
                }
                capture("composer-merged-chip-closed.png")
                onNodeWithText("Nex · Nex One · 低").performClick()

                // 2) 双列弹层：左列模型 + 右列当前模型档位
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("Molten Two").fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue(onAllNodesWithText("推理档位").fetchSemanticsNodes().isNotEmpty())

                // 3) 点另一个模型：右列切换为该模型档位（不关闭、尚未确认）
                onNodeWithText("Molten Two").performClick()
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("最大").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(null, confirmed.value, "点模型行不得直接确认/关闭")
                capture("composer-picker-two-columns.png", rootIndex = 1)

                // 4) 点档位：模型 + 档位一起确认
                onNodeWithText("最大").performClick()
                assertEquals("m2" to "MAX", confirmed.value, "确认必须是所选模型与该模型档位")
                println("""ACCEPTANCE_JSON:{"confirmed":"${confirmed.value?.first}|${confirmed.value?.second}"}""")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    private fun ComposeUiTest.capture(name: String, rootIndex: Int = 0) {
        val dir = File("build/reports/arui-model-reasoning").apply { mkdirs() }
        val root = onAllNodes(isRoot())[rootIndex]
        ImageIO.write(root.captureToImage().toAwtImage(), "PNG", File(dir, name))
    }

    @Test
    fun modelWithoutReasoningAppliesDirectlyWithNullLevel() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val confirmed = mutableStateOf<Pair<String, String?>?>(null)
        try {
            runDesktopComposeUiTest(width = 560, height = 520) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box {
                            ArModelReasoningPicker(
                                isOpen = true,
                                currentModel = "m1",
                                currentReasoning = "LOW",
                                models = providerA.models,
                                providerNames = mapOf("prov-a" to "Nex"),
                                reasoningMenus = resolveArReasoningMenus(listOf(providerA)),
                                onConfirm = { model, reasoning -> confirmed.value = model to reasoning },
                                onClose = {},
                            )
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("Nex Plain").fetchSemanticsNodes().isNotEmpty()
                }
                // 点不支持推理的模型 → 右列提示 + 直接应用（reasoning = null）
                onNodeWithText("Nex Plain").performClick()
                assertEquals("m3" to null, confirmed.value, "无推理模型应直接应用且档位为 null")
                println("""ACCEPTANCE_JSON:{"noReasoning":"${confirmed.value?.first}"}""")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
