package xyz.mederi.ui.aeroui

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.mvi.resolveArEffectiveModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ArDefaultModelContractTest {
    private fun model(
        id: String,
        provider: String,
        providerModelId: String = id,
        name: String = id,
        isEnabled: Boolean = true,
    ): ModelOption = ModelOption(
        id = id,
        name = name,
        provider = provider,
        supportsThinking = false,
        providerModelId = providerModelId,
        isEnabled = isEnabled,
    )

    private fun obs(value: String): String = if (value.isBlank()) "EMPTY" else value

    @Test
    fun contract() {
        val providers = listOf(
            ProviderConfig(
                id = "pA",
                name = "Provider A",
                type = ProviderType.Custom,
                baseUrl = null,
                isConnected = false,
                models = listOf(model("mdl_a", "pA")),
                supportsApiKey = true,
                supportsBaseUrl = true,
            ),
            ProviderConfig(
                id = "pB",
                name = "Provider B",
                type = ProviderType.Custom,
                baseUrl = null,
                isConnected = true,
                models = listOf(
                    model("mdl_b1", "pB", isEnabled = false),
                    model("mdl_b2", "pB", providerModelId = "real-1", name = "Real One"),
                    model("mdl_b3", "pB", providerModelId = "real-2", name = "Real Two"),
                ),
                supportsApiKey = true,
                supportsBaseUrl = true,
            ),
        )
        val disconnectedOnly = providers.take(1)

        // 先构造全部观测值并写出观测文件，再逐项断言
        val observations = linkedMapOf(
            "default_state_model" to obs(
                ArWorkspaceUiState(currentWorkspace = ArWorkspaceItem(id = "p", name = "p", path = "/p")).currentModel
            ),
            "workspace_item_default_model" to obs(
                ArWorkspaceItem(id = "p", name = "p", path = "/p").model
            ),
            "resolver_fake_falls_back" to obs(resolveArEffectiveModel("nex-n2.6", providers)),
            "resolver_keeps_explicit" to obs(resolveArEffectiveModel("mdl_b3", providers)),
            "resolver_matches_provider_model_id" to obs(resolveArEffectiveModel("real-2", providers)),
            "resolver_skips_disconnected" to obs(resolveArEffectiveModel("mdl_a", providers)),
            "resolver_skips_disabled" to obs(resolveArEffectiveModel("mdl_b1", providers)),
            "resolver_blank_first_enabled" to obs(resolveArEffectiveModel("", providers)),
            "resolver_none_available" to obs(resolveArEffectiveModel("nex-n2.6", disconnectedOnly)),
        )
        val outFile = File("build/arui-default-model.json")
        outFile.parentFile?.mkdirs()
        val json = Json { prettyPrint = true }
        val serializer = MapSerializer(String.serializer(), String.serializer())
        outFile.writeText(json.encodeToString(serializer, observations), Charsets.UTF_8)

        assertEquals("EMPTY", observations["default_state_model"], "default_state_model 实际值=${observations["default_state_model"]}")
        assertEquals("EMPTY", observations["workspace_item_default_model"], "workspace_item_default_model 实际值=${observations["workspace_item_default_model"]}")
        assertEquals("mdl_b2", observations["resolver_fake_falls_back"], "resolver_fake_falls_back 实际值=${observations["resolver_fake_falls_back"]}")
        assertEquals("mdl_b3", observations["resolver_keeps_explicit"], "resolver_keeps_explicit 实际值=${observations["resolver_keeps_explicit"]}")
        assertEquals("mdl_b3", observations["resolver_matches_provider_model_id"], "resolver_matches_provider_model_id 实际值=${observations["resolver_matches_provider_model_id"]}")
        assertEquals("mdl_b2", observations["resolver_skips_disconnected"], "resolver_skips_disconnected 实际值=${observations["resolver_skips_disconnected"]}")
        assertEquals("mdl_b2", observations["resolver_skips_disabled"], "resolver_skips_disabled 实际值=${observations["resolver_skips_disabled"]}")
        assertEquals("mdl_b2", observations["resolver_blank_first_enabled"], "resolver_blank_first_enabled 实际值=${observations["resolver_blank_first_enabled"]}")
        assertEquals("EMPTY", observations["resolver_none_available"], "resolver_none_available 实际值=${observations["resolver_none_available"]}")
    }
}
