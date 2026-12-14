package xyz.mederi.skills

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.config.MederiPaths
import xyz.mederi.debug.DebugLog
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

/** 官方 skill 同步契约观测：结果写入 `core/build/official-sync-observations.json`（键值全字符串）。 */
class OfficialSkillSyncVerificationTest {

    companion object {
        private val SOURCE = OfficialSkillSource("fake", "compose")
        private val observationFile = File("build/official-sync-observations.json")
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

        private fun tagUrl(ref: String) =
            "https://github.com/${SOURCE.owner}/${SOURCE.repo}/archive/refs/tags/$ref.zip"

        /** 内存构造 zip：`<name>/SKILL.md`，frontmatter 含 name/description。 */
        private fun archive(vararg skills: Pair<String, String>): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                skills.forEach { (name, description) ->
                    zip.putNextEntry(ZipEntry("$name/SKILL.md"))
                    zip.write(
                        "---\nname: $name\ndescription: $description\n---\n\n# $name\n"
                            .toByteArray(Charsets.UTF_8),
                    )
                    zip.closeEntry()
                }
            }
            return bytes.toByteArray()
        }

        private fun skillFile(root: File, name: String): File =
            File(root, "${MederiPaths.SKILLS_DIR_NAME}/$name/SKILL.md")

        private fun descriptionOf(file: File): String = file.readLines()
            .first { it.startsWith("description:") }
            .removePrefix("description:")
            .trim()
    }

    private class FakeRefResolver : OfficialSkillRefResolver {
        val refs = linkedMapOf<String, OfficialSkillRef>()
        var throwOnResolve = false

        override suspend fun resolveLatest(source: OfficialSkillSource): OfficialSkillRef? {
            if (throwOnResolve) throw IllegalStateException("resolver unavailable")
            return refs[source.slug]
        }
    }

    private class FakeDownloader : OfficialSkillArchiveDownloader {
        val archives = linkedMapOf<String, ByteArray>()
        var calls = 0
            private set

        override suspend fun download(url: String): ByteArray {
            calls++
            return archives[url] ?: throw IllegalStateException("no archive for $url")
        }
    }

    private fun newSync(
        root: File,
        resolver: FakeRefResolver,
        downloader: FakeDownloader,
    ): OfficialSkillSync = OfficialSkillSync(
        skillsRoot = SkillsRoot(
            InMemorySettingsStore(),
            File(root, MederiPaths.SKILLS_DIR_NAME).absolutePath,
        ),
        sources = listOf(SOURCE),
        refResolver = resolver,
        downloader = downloader,
    )

    @Test
    fun firstInstall() = runBlocking {
        val root = Files.createTempDirectory("official-sync-first").toFile()
        val resolver = FakeRefResolver().apply {
            refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
        }
        val downloader = FakeDownloader().apply {
            archives[tagUrl("v1")] = archive("compose" to "v1 description")
        }
        val outcomes = newSync(root, resolver, downloader).sync().map { it.outcome }
        assertEquals(listOf(OfficialSyncOutcome.INSTALLED), outcomes)
        val file = skillFile(root, "compose")
        val observed = if (file.isFile) "compose" else ""
        assertEquals("compose", observed)
        record("SYNC_FIRST_INSTALL", observed)
    }

    @Test
    fun noopDownloadsOnSameRef() = runBlocking {
        val root = Files.createTempDirectory("official-sync-noop").toFile()
        val resolver = FakeRefResolver().apply {
            refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
        }
        val downloader = FakeDownloader().apply {
            archives[tagUrl("v1")] = archive("compose" to "v1 description")
        }
        val sync = newSync(root, resolver, downloader)
        assertEquals(OfficialSyncOutcome.INSTALLED, sync.sync().single().outcome)
        assertEquals(OfficialSyncOutcome.SKIPPED, sync.sync().single().outcome)
        val observed = downloader.calls.toString()
        assertEquals("1", observed)
        record("SYNC_NOOP_DOWNLOADS", observed)
    }

    @Test
    fun updateReplacesDescription() = runBlocking {
        val root = Files.createTempDirectory("official-sync-update").toFile()
        val resolver = FakeRefResolver().apply {
            refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
        }
        val downloader = FakeDownloader().apply {
            archives[tagUrl("v1")] = archive("compose" to "v1 description")
            archives[tagUrl("v2")] = archive("compose" to "v2 description")
        }
        val sync = newSync(root, resolver, downloader)
        sync.sync()
        resolver.refs[SOURCE.slug] = OfficialSkillRef("v2", OfficialRefKind.TAG)
        assertEquals(OfficialSyncOutcome.UPDATED, sync.sync().single().outcome)
        val observed = descriptionOf(skillFile(root, "compose"))
        assertEquals("v2 description", observed)
        record("SYNC_UPDATE_DESC", observed)
    }

    @Test
    fun failureKeepsInstalledSkill() = runBlocking {
        val root = Files.createTempDirectory("official-sync-failure").toFile()
        val resolver = FakeRefResolver().apply {
            refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
        }
        val downloader = FakeDownloader().apply {
            archives[tagUrl("v1")] = archive("compose" to "v1 description")
        }
        val sync = newSync(root, resolver, downloader)
        sync.sync()
        resolver.throwOnResolve = true
        assertEquals(OfficialSyncOutcome.FAILED, sync.sync().single().outcome)
        val observed = File(root, MederiPaths.SKILLS_DIR_NAME).resolve("compose").isDirectory.toString()
        assertTrue(observed.toBoolean())
        record("SYNC_FAILURE_KEEPS", observed)
    }

    @Test
    fun removedSkillIsDeleted() = runBlocking {
        val root = Files.createTempDirectory("official-sync-removed").toFile()
        val resolver = FakeRefResolver().apply {
            refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
        }
        val downloader = FakeDownloader().apply {
            archives[tagUrl("v1")] = archive("compose" to "v1 description", "old" to "old description")
            archives[tagUrl("v2")] = archive("compose" to "v2 description")
        }
        val sync = newSync(root, resolver, downloader)
        sync.sync()
        assertTrue(File(root, "${MederiPaths.SKILLS_DIR_NAME}/old").isDirectory)
        resolver.refs[SOURCE.slug] = OfficialSkillRef("v2", OfficialRefKind.TAG)
        sync.sync()
        val observed = File(root, "${MederiPaths.SKILLS_DIR_NAME}/old").exists().toString()
        assertFalse(observed.toBoolean())
        record("SYNC_REMOVED_DELETED", observed)
    }

    @Test
    fun startupWiringUsesInjectedFakes() {
        val config = Files.createTempDirectory("official-sync-config").toFile()
        val working = Files.createTempDirectory("official-sync-working").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val resolver = FakeRefResolver().apply {
                refs[SOURCE.slug] = OfficialSkillRef("v1", OfficialRefKind.TAG)
            }
            val downloader = FakeDownloader().apply {
                archives[tagUrl("v1")] = archive("compose" to "v1 description")
            }
            val mederi = Mederi.create {
                configDir = config.absolutePath
                workingDirectory = working.absolutePath
                officialSkillSources = listOf(SOURCE)
                officialSkillRefResolver = resolver
                officialSkillArchiveDownloader = downloader
            }
            try {
                runBlocking { mederi.syncOfficialSkills() }
                val observed = File(working, MederiPaths.SKILLS_DIR_NAME)
                    .listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith(".") }
                    ?.map { it.name }
                    ?.sorted()
                    ?.joinToString(",")
                    .orEmpty()
                assertEquals("compose", observed)
                record("SYNC_STARTUP_WIRING", observed)
            } finally {
                mederi.dataDatabaseManager?.driver?.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
        }
    }
}
