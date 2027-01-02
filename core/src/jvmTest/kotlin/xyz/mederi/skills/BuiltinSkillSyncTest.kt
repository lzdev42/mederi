package xyz.mederi.skills

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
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
 * 内置技能同步（单通道：清单比对 + 整包替换）契约观测。
 * 观测写 `core/build/builtin-skill-sync-observations.json`（键值全字符串）。
 */
class BuiltinSkillSyncTest {

    companion object {
        private val json = Json
        private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        private val observationFile = File("build/builtin-skill-sync-observations.json")

        private fun emit(caseId: String, vararg observed: Pair<String, String>) {
            val merged = runCatching {
                json.decodeFromString(mapSerializer, observationFile.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf())
            val value = observed.firstNotNullOfOrNull { it.second }
            merged[caseId] = value ?: ""
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
        }

        private fun manifest(version: String, skills: List<String>): ByteArray =
            """{"version":"$version","skills":[${skills.joinToString(",") { "\"$it\"" }}]}"""
                .toByteArray(Charsets.UTF_8)

        /** 内存构造仓库 zip：codeload 结构 = `<repo>-<branch>/<skill>/...`，含 references 多文件。 */
        private fun repoArchive(vararg skills: Pair<String, Int>): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                val prefix = "mederi-skills-main"
                skills.forEach { (name, extraFiles) ->
                    zip.putNextEntry(ZipEntry("$prefix/$name/SKILL.md"))
                    zip.write(
                        "---\nname: $name\ndescription: Description of $name\n---\n\n# $name\n"
                            .toByteArray(Charsets.UTF_8),
                    )
                    zip.closeEntry()
                    // 多文件技能：references/ 下额外文件，验证整目录同步
                    repeat(extraFiles) { i ->
                        zip.putNextEntry(ZipEntry("$prefix/$name/references/topic-$i.md"))
                        zip.write("reference $i content".toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                }
            }
            return bytes.toByteArray()
        }

        private class FakeFetcher(initialManifest: ByteArray? = null) : ConditionalFileFetcher {
            val responses = linkedMapOf<String, ByteArray?>(initialManifest?.let { "manifest" to it } ?: ("manifest" to null))
            var etag = "etag-1"
            var calls = 0
                private set

            override suspend fun fetch(url: String, ifNoneMatch: String?): FetchedFile? {
                calls++
                if (url.endsWith("/skills.json")) {
                    val body = responses["manifest"] ?: return null // null = 304
                    return FetchedFile(body, etag)
                }
                error("unexpected url: $url")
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

        private fun newSync(root: File, fetcher: ConditionalFileFetcher, downloader: OfficialSkillArchiveDownloader) =
            BuiltinSkillSync(
                skillsRoot = SkillsRoot(InMemorySettingsStore(), root.absolutePath),
                fetcher = fetcher,
                downloader = downloader,
            )
    }

    @Test
    fun multiFileSkillFullDirectoryIsSynced() = runBlocking {
        val root = Files.createTempDirectory("builtin-multi").toFile()
        val fetcher = FakeFetcher(manifest("v1", listOf("mederi-compose-skill")))
        val downloader = FakeDownloader().apply {
            archives["https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"] =
                repoArchive("mederi-compose-skill" to 3)
        }

        val result = newSync(root, fetcher, downloader).sync()

        assertEquals(BuiltinSyncOutcome.INSTALLED, result.outcome)
        val skillDir = File(root, "mederi-compose-skill")
        assertTrue(File(skillDir, "SKILL.md").isFile)
        repeat(3) { i -> assertTrue(File(skillDir, "references/topic-$i.md").isFile, "references/topic-$i.md 应同步") }
        emit("MULTI_FILE_SYNCED", "value" to File(skillDir, "references").listFiles()?.size.toString())
    }

    @Test
    fun unchangedVersionSkipsDownload() = runBlocking {
        val root = Files.createTempDirectory("builtin-skip").toFile()
        val fetcher = FakeFetcher(manifest("v1", listOf("prd-writing")))
        val downloader = FakeDownloader().apply {
            archives["https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"] =
                repoArchive("prd-writing" to 0)
        }
        val sync = newSync(root, fetcher, downloader)

        assertEquals(BuiltinSyncOutcome.INSTALLED, sync.sync().outcome)
        val result2 = sync.sync()

        assertEquals(BuiltinSyncOutcome.SKIPPED, result2.outcome)
        assertEquals(1, downloader.calls)
        emit("UNCHANGED_VERSION_NO_DOWNLOAD", "value" to downloader.calls.toString())
    }

    @Test
    fun manifest304KeepsLocal() = runBlocking {
        val root = Files.createTempDirectory("builtin-304").toFile()
        // 先装 v1
        val fetcher = FakeFetcher(manifest("v1", listOf("prd-writing")))
        val downloader = FakeDownloader().apply {
            archives["https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"] =
                repoArchive("prd-writing" to 0)
        }
        val sync = newSync(root, fetcher, downloader)
        sync.sync()
        // 之后清单 304（manifest 响应为 null）
        fetcher.responses["manifest"] = null
        val result = sync.sync()

        assertEquals(BuiltinSyncOutcome.SKIPPED, result.outcome)
        assertTrue(File(root, "prd-writing/SKILL.md").isFile)
        emit("MANIFEST_304_KEEPS_LOCAL", "value" to File(root, "prd-writing/SKILL.md").isFile.toString())
    }

    @Test
    fun versionBumpReplacesContentAndRemovesDeleted() = runBlocking {
        val root = Files.createTempDirectory("builtin-bump").toFile()
        val fetcher = FakeFetcher(manifest("v1", listOf("a-skill", "b-skill")))
        val url = "https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"
        val downloader = FakeDownloader().apply { archives[url] = repoArchive("a-skill" to 0, "b-skill" to 0) }
        val sync = newSync(root, fetcher, downloader)
        sync.sync()
        assertTrue(File(root, "b-skill").isDirectory)

        // v2：b-skill 从名单移除，a-skill 长出 references
        fetcher.responses["manifest"] = manifest("v2", listOf("a-skill"))
        downloader.archives[url] = repoArchive("a-skill" to 2)

        val result = sync.sync()

        assertEquals(BuiltinSyncOutcome.UPDATED, result.outcome)
        assertFalse(File(root, "b-skill").exists(), "名单外旧官方技能目录应被删除")
        assertTrue(File(root, "a-skill/references/topic-0.md").isFile)
        emit("VERSION_BUMP_REPLACES", "value" to "${File(root, "b-skill").exists()}|${File(root, "a-skill/references/topic-0.md").isFile}")
    }

    @Test
    fun userSkillsNeverTouched() = runBlocking {
        val root = Files.createTempDirectory("builtin-user").toFile()
        File(root, "user-tool/SKILL.md").apply { parentFile.mkdirs() }.writeText("user skill", Charsets.UTF_8)
        val fetcher = FakeFetcher(manifest("v1", listOf("prd-writing")))
        val url = "https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"
        val downloader = FakeDownloader().apply { archives[url] = repoArchive("prd-writing" to 0) }

        newSync(root, fetcher, downloader).sync()

        assertTrue(File(root, "user-tool/SKILL.md").isFile, "用户自装技能绝不受影响")
        emit("USER_SKILL_KEPT", "value" to File(root, "user-tool/SKILL.md").isFile.toString())
    }

    @Test
    fun zipFailureKeepsLocal() = runBlocking {
        val root = Files.createTempDirectory("builtin-zipfail").toFile()
        val fetcher = FakeFetcher(manifest("v1", listOf("prd-writing")))
        val downloader = FakeDownloader() // 空 archives → 下载必抛
        val sync = newSync(root, fetcher, downloader)

        val result = sync.sync()

        assertEquals(BuiltinSyncOutcome.FAILED, result.outcome)
        emit("ZIP_FAILURE_KEEPS_LOCAL", "value" to result.outcome.name)
    }

    @Test
    fun missingSkillInArchiveFails() = runBlocking {
        val root = Files.createTempDirectory("builtin-missing").toFile()
        // 清单声明两个，包里只有一个
        val fetcher = FakeFetcher(manifest("v1", listOf("prd-writing", "ghost-skill")))
        val url = "https://codeload.github.com/lzdev42/mederi-skills/zip/refs/heads/main"
        val downloader = FakeDownloader().apply { archives[url] = repoArchive("prd-writing" to 0) }

        val result = newSync(root, fetcher, downloader).sync()

        assertEquals(BuiltinSyncOutcome.FAILED, result.outcome)
        assertFalse(File(root, "prd-writing").exists(), "校验失败时不得部分安装")
        emit("MISSING_SKILL_FAILS", "value" to result.outcome.name)
    }
}
