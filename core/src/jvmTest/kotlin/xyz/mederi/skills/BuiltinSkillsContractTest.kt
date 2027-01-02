package xyz.mederi.skills

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiPaths
import xyz.mederi.store.InMemorySettingsStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 内置技能派生契约观测（2027-01：代码清单退役，builtin = 官方同步状态派生）：
 * 写 `core/build/builtin-skills-observations.json`（键值全字符串）。
 */
class BuiltinSkillsContractTest {

    companion object {
        private val observationFile = File("build/builtin-skills-observations.json")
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

        /** 预置官方状态文件（模拟任一官方同步通道记录的技能名单）。 */
        private fun writeOfficialState(root: File, skills: List<String>) {
            val entries = skills.joinToString(",") { "\"$it\"" }
            File(root, ".official-state.json").writeText(
                """{"repos":{"lzdev42/mederi-skills":{"ref":"main","skills":[$entries]}}}""",
                Charsets.UTF_8,
            )
        }

        private fun skillZip(name: String): ByteArray {
            val bos = ByteArrayOutputStream()
            ZipOutputStream(bos).use { zip ->
                zip.putNextEntry(ZipEntry("$name/SKILL.md"))
                zip.write("---\nname: $name\ndescription: Description of $name\n---\n\n# $name\n".toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            return bos.toByteArray()
        }
    }

    private fun manager(
        root: File,
        settings: InMemorySettingsStore,
        downloader: suspend (String) -> ByteArray = { error("不应下载") },
    ) = SkillManagerImpl(
        settingsStore = settings,
        defaultSkillsRoot = root.absolutePath,
        downloader = downloader,
    )

    @Test
    fun builtinSkillsContractObservations() = runBlocking {
        val settings = InMemorySettingsStore()

        // 1. builtin_from_official_state：官方同步状态里记录的技能即内置（代码清单已退役）
        val root1 = skillsRoot("builtin-from-state")
        writeSkill(root1, "prd-writing")
        writeSkill(root1, "web-security-discipline")
        writeOfficialState(root1, listOf("prd-writing", "web-security-discipline", "plan-writing"))
        val builtinFromState = manager(root1, settings).list()
            .single { it.name == "prd-writing" }.builtin.toString()
        record("builtin_from_official_state", builtinFromState)
        assertTrue(builtinFromState.toBoolean())

        // 2. non_official_not_builtin：不在官方状态里的技能不是内置
        val root2 = skillsRoot("builtin-non-official")
        writeSkill(root2, "prd-writing")
        writeSkill(root2, "csv-tool")
        writeOfficialState(root2, listOf("prd-writing"))
        val nonOfficial = manager(root2, settings).list().single { it.name == "csv-tool" }.builtin.toString()
        record("non_official_not_builtin", nonOfficial)
        assertFalse(nonOfficial.toBoolean())

        // 3. no_state_file_no_builtin：无状态文件（从未同步过）时没有任何内置
        val root3 = skillsRoot("builtin-no-state")
        writeSkill(root3, "verification")
        val noState = manager(root3, settings).list().single { it.name == "verification" }.builtin.toString()
        record("no_state_file_no_builtin", noState)
        assertFalse(noState.toBoolean())

        // 4. uninstall_official_rejected / 5. official_dir_kept / 6. uninstall_user_allowed
        val root4 = skillsRoot("builtin-uninstall")
        writeSkill(root4, "plan-writing")
        writeSkill(root4, "user-tool")
        writeOfficialState(root4, listOf("plan-writing"))
        val manager4 = manager(root4, settings)
        val uninstallOfficialError = runCatching { manager4.uninstall("plan-writing") }
            .exceptionOrNull()?.let { it::class.simpleName }.orEmpty()
        record("uninstall_official_rejected", uninstallOfficialError)
        assertEquals("MederiValidationException", uninstallOfficialError)

        val officialDirKept = File(root4, "plan-writing").exists().toString()
        record("official_dir_kept", officialDirKept)
        assertTrue(officialDirKept.toBoolean())

        manager4.uninstall("user-tool")
        val uninstallUserAllowed = (!File(root4, "user-tool").exists()).toString()
        record("uninstall_user_allowed", uninstallUserAllowed)
        assertTrue(uninstallUserAllowed.toBoolean())

        // 7. install_conflict_official：手动安装与官方技能同名的技能被拒绝
        val root5 = skillsRoot("builtin-install-conflict")
        writeOfficialState(root5, listOf("verification"))
        val manager5 = manager(root5, settings, downloader = { skillZip("verification") })
        val installConflict = runCatching { manager5.install("https://example.test/skill.zip") }
            .fold(onSuccess = { "accepted" }, onFailure = { "rejected" })
        record("install_conflict_official", installConflict)
        assertEquals("rejected", installConflict)
    }
}
