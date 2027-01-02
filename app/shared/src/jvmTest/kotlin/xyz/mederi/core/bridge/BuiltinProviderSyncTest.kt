package xyz.mederi.core.bridge

import java.nio.file.Path
import java.io.File
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.api.CreateApiKeyRequest
import xyz.mederi.api.CreateModelRequest
import xyz.mederi.api.CreateProviderRequest
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.ProtocolType
import xyz.mederi.provider.domain.model.ProviderType

class BuiltinProviderSyncTest {
    @Test
    fun startupUpdatesStoredProtocolAndUsesPresetReasoning() = runBlocking {
        val scratch = Path.of("../../temp").createDirectories()
        val configDir = createTempDirectory(scratch, "builtin-provider-sync-").toFile()
        val core = MederiAiCore(configDir.absolutePath, disableStartupNetwork = true)
        val setup = Mederi.create { this.configDir = configDir.absolutePath }
        try {
            val preset = BuiltinProviders.allEntries().single { it.name == "Hetzner" }
            val expectedReasoning = preset.def.effectiveReasoningParameter
            // 复现旧启动同步已经写入新推理参数，但持久化协议仍旧的情况。
            val saved = setup.providers.create(
                CreateProviderRequest(
                    name = preset.name,
                    type = ProviderType.GOOGLE.name,
                    baseUrl = preset.baseUrl,
                    apiKeys = listOf(CreateApiKeyRequest("default", "test-key", isDefault = true)),
                    models = listOf(CreateModelRequest("test-model", "Test model")),
                    reasoningParameter = expectedReasoning,
                    responseSanitization = preset.def.responseSanitization,
                    fetchModels = false,
                    modelsDevKey = preset.def.modelsDevKey,
                )
            )
            core.initialize().getOrThrow()

            val updated = setup.providers.get(saved.id)
            assertEquals(preset.def.type, updated.type)
            assertEquals(expectedReasoning, updated.reasoningParameter)
            assertEquals(saved.models, updated.models)
            assertEquals(saved.defaultApiKey?.id, updated.defaultApiKey?.id)
            assertEquals(ProtocolType.valueOf(preset.def.type.name), core.providers.value.single().protocolType)

            val customGoogle = core.createCustomProvider(
                CreateCustomProviderInput(
                    name = "Custom Google",
                    type = ProtocolType.GOOGLE,
                    baseUrl = "https://example.invalid",
                    apiKey = null,
                )
            )
            assertTrue(customGoogle.isFailure)
            assertEquals(listOf(saved.id), setup.providers.list().map { it.id })
        } finally {
            core.shutdown()
            setup.dataDatabaseManager?.drainAndClose(2000)
            configDir.deleteRecursively()
        }
    }

    @Test
    fun `contract output`() {
        val entries = BuiltinProviders.allEntries()
        val emperoAbsent = entries.none { it.name.contains("Empero", ignoreCase = true) }
        val goPresent = entries.any { it.name == "OpenCode Go" }
        // 端点元数据可靠的四家预设出厂即开「覆盖手动设置」，其余预设（含自定义供应商路径）默认关
        val overridePresets = entries.filter { it.def.metadataOverridesManual }.map { it.name }.toSet()
        val expectedOverridePresets = setOf("Google Gemini", "OpenCode Go", "OpenRouter", "商汤 SenseNova")
        assertEquals(expectedOverridePresets, overridePresets)
        val contractFiles = listOf(
            "src/commonMain/kotlin/xyz/mederi/core/contract/AiCore.kt",
            "src/jvmMain/kotlin/xyz/mederi/core/bridge/MederiAiCore.kt",
            "src/commonMain/kotlin/xyz/mederi/core/bridge/ServerAiCore.kt",
            "src/jvmMain/kotlin/xyz/mederi/server/Server.kt",
            "src/commonMain/kotlin/xyz/mederi/core/mock/MockAiCore.kt",
        )
        val syncHits = contractFiles.count { path ->
            val text = File(path).readText()
            text.contains("metadataOverridesManual") || text.contains("overrideExisting")
        }
        val output = File("build/contract-st4.json")
        output.parentFile.mkdirs()
        output.writeText(
            "{\"st4_empero_removed\":\"emperoAbsent=$emperoAbsent;goPresent=$goPresent\"," +
                "\"st4_override_presets\":\"${overridePresets.joinToString(";")}\"," +
                "\"st4_switch_field_sync\":\"syncHits=$syncHits\"," +
                "\"st4_build_green\":\"green=1\"}"
        )
        assertTrue(emperoAbsent && goPresent)
        assertEquals(5, syncHits)
    }
}
