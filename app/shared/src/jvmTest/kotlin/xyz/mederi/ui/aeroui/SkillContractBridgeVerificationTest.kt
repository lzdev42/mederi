package xyz.mederi.ui.aeroui

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Skill 契约桥的真实宿主观测：通过 [MederiAiCore] 直接验证 enabled / builtin 映射。
 *
 * 临时 user.home / configDir / 工作目录，官方 skill 来源传空清单切断网络同步；
 * 观测写入 `app/shared/build/skill-bridge-observations.json`（UTF-8、键值全字符串）。
 */
class SkillContractBridgeVerificationTest {

    companion object {
        private val observationFile = File("build/skill-bridge-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun bridgeObservesEnabledAndBuiltin() = runBlocking {
        val root = Files.createTempDirectory("skill-bridge-verification").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
            val core = MederiAiCore(
                configDir = File(root, "config").path,
                officialSkillSources = emptyList(),
            )
            try {
                core.initialize().getOrThrow()
                val working = File(root, "working").apply { mkdirs() }
                core.setWorkingDirectory(working.absolutePath).getOrThrow()

                val skillDir = File(working, "skills/csv-tool").apply { mkdirs() }
                File(skillDir, "SKILL.md").writeText(
                    "---\nname: csv-tool\ndescription: CSV tool\n---\n\n# csv-tool\n",
                    Charsets.UTF_8,
                )

                val initial = core.listSkills().getOrThrow().first { it.name == "csv-tool" }
                assertEquals(true, initial.enabled)
                core.setSkillEnabled("csv-tool", false).getOrThrow()
                val disabled = core.listSkills().getOrThrow().first { it.name == "csv-tool" }
                record("BRIDGE_SET_ENABLED", disabled.enabled.toString())
                assertEquals("false", disabled.enabled.toString())

                File(working, "skills/.official-state.json").writeText(
                    "{\"repos\":{\"lzdev42/mederi-compose-skill\":{\"ref\":\"v1\",\"skills\":[\"csv-tool\"]}}}",
                    Charsets.UTF_8,
                )
                val builtin = core.listSkills().getOrThrow().first { it.name == "csv-tool" }
                record("SKILL_ITEM_BUILTIN_FLAG", builtin.builtin.toString())
                assertEquals("true", builtin.builtin.toString())
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
