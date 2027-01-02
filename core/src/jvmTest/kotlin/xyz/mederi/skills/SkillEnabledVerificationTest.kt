package xyz.mederi.skills

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiPaths
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.infrastructure.koog.enabledActiveSkills
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.tools.AgentTools
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** core 启用/禁用与内置保护契约观测：写 `core/build/skill-enabled-observations.json`（键值全字符串）。 */
class SkillEnabledVerificationTest {

    companion object {
        private val observationFile = File("build/skill-enabled-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observations.toMap(),
                    ),
                    Charsets.UTF_8,
                )
        }

        private fun skillsRoot(prefix: String): File =
            File(Files.createTempDirectory(prefix).toFile(), MederiPaths.SKILLS_DIR_NAME).apply { mkdirs() }

        private fun writeSkill(root: File, name: String) {
            val dir = File(root, name).apply { mkdirs() }
            File(dir, "SKILL.md").writeText(
                "---\nname: $name\ndescription: Description of $name\n---\n\n# $name\n",
                Charsets.UTF_8,
            )
        }
    }

    private fun manager(root: File, settings: InMemorySettingsStore) = SkillManagerImpl(
        settingsStore = settings,
        defaultSkillsRoot = root.absolutePath,
        downloader = { error("不应下载") },
    )

    @Test
    fun enabledBuiltinAndUninstallObservations() = runBlocking {
        val settings = InMemorySettingsStore()
        val root = skillsRoot("skill-enabled")
        listOf("csv-tool", "other", "plan-writing", "user-tool").forEach { writeSkill(root, it) }
        // 内置身份由官方同步状态派生：预置 plan-writing 为官方技能。
        File(root, ".official-state.json").writeText(
            """{"repos":{"lzdev42/mederi-skills":{"ref":"main","skills":["plan-writing"]}}}""",
            Charsets.UTF_8,
        )
        val manager = manager(root, settings)
        assertTrue(manager.list().single { it.name == "plan-writing" }.builtin)

        manager.setEnabled("csv-tool", false)

        val inCatalog = manager.list(onlyEnabled = true).any { it.name == "csv-tool" }
        record("DISABLED_ABSENT_FROM_CATALOG", inCatalog.toString())
        assertFalse(inCatalog)

        val loadResult = AgentTools(
            sessionId = "sess-skill-enabled",
            historyStore = InMemoryHistoryStore(),
            sessionStore = null, // 禁用分支先于会话检查
            eventBus = MutableSharedFlow<MederiEvent>(replay = 1),
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            skills = manager,
        ).LoadSkillTool().execute(AgentTools.SkillNameArgs("csv-tool"))
        val loadDisabled = loadResult.contains("disabled")
        record("DISABLED_LOAD_REJECTED", loadDisabled.toString())
        assertTrue(loadDisabled, "实际: $loadResult")

        val stillActive = enabledActiveSkills(
            listOf("csv-tool", "other"),
            setOf("other"),
        ).contains("csv-tool")
        record("DISABLED_ACTIVE_NOT_INJECTED", stillActive.toString())
        assertFalse(stillActive)

        val builtinError = runCatching { manager.uninstall("plan-writing") }.exceptionOrNull()
        val builtinErrorName = builtinError?.let { it::class.simpleName }.orEmpty()
        record("UNINSTALL_BUILTIN_REJECTED", builtinErrorName)
        assertEquals("MederiValidationException", builtinErrorName)

        manager.uninstall("user-tool")
        val userDirExists = File(root, "user-tool").exists()
        record("UNINSTALL_USER_OK", userDirExists.toString())
        assertFalse(userDirExists)

        // 禁用集合来自设备级 settings：换一个同样含 csv-tool 的 skills 根仍禁用。
        val otherRoot = skillsRoot("skill-enabled-other")
        writeSkill(otherRoot, "csv-tool")
        val otherManager = manager(otherRoot, settings)
        val disabledOnOtherRoot = otherManager.list(onlyEnabled = true).any { it.name == "csv-tool" }
        // 观测量 = "禁用状态是否跨实例生效"（true = 仍被禁用、未出现在启用列表里）
        record("DISABLED_SURVIVES_NEW_INSTANCE", (!disabledOnOtherRoot).toString())
        assertFalse(disabledOnOtherRoot)
    }
}
