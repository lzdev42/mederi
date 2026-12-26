package xyz.mederi.skills

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.store.InMemorySettingsStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** CDN 逐文件条件 GET 同步契约观测：每个用例把观测值打成一行 JSON 输出到测试日志。 */
class CdnSkillSyncTest {

    companion object {
        private val json = Json
        private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        private val observationFile = java.io.File("build/cdn-skill-sync-observations.json")

        private fun emit(caseId: String, vararg observed: Pair<String, String>) {
            val line = linkedMapOf("case" to caseId) + observed.toMap()
            // 观测写独立文件（不依赖 test-results XML——会被并行测试运行清掉）；
            // 同一 JVM 内多 case 累积写，与 PromptSkeletonContractTest 模式一致。
            val merged = runCatching {
                json.decodeFromString(mapSerializer, observationFile.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf())
            val value = observed.firstNotNullOfOrNull { it.second }
            merged[caseId] = value ?: ""
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
            println(json.encodeToString(mapSerializer, line))
        }

        private fun body(name: String, description: String): ByteArray =
            "---\nname: $name\ndescription: $description\n---\n\n# $name\n"
                .toByteArray(Charsets.UTF_8)

        /** 预置本地技能（旧正文 + 旧 ETag），返回 (skill 目录, SKILL.md, .etag)。 */
        private fun seed(root: File, skill: String, text: String, etag: String): List<File> {
            val dir = File(root, skill).apply { mkdirs() }
            val skillFile = File(dir, "SKILL.md").apply { writeText(text, Charsets.UTF_8) }
            val etagFile = File(dir, ".etag").apply { writeText(etag, Charsets.UTF_8) }
            return listOf(dir, skillFile, etagFile)
        }
    }

    private class FakeFetcher : ConditionalFileFetcher {
        val responses = linkedMapOf<String, (String?) -> FetchedFile?>()
        val seenEtag = linkedMapOf<String, String?>()
        val urls = linkedMapOf<String, String>()

        override suspend fun fetch(url: String, ifNoneMatch: String?): FetchedFile? {
            val skill = url.substringBeforeLast('/').substringAfterLast('/')
            urls[skill] = url
            seenEtag[skill] = ifNoneMatch
            return responses[skill]?.invoke(ifNoneMatch)
        }
    }

    private fun newSync(root: File, fetcher: ConditionalFileFetcher, names: List<String>) = CdnSkillFileSync(
        skillsRoot = SkillsRoot(InMemorySettingsStore(), root.absolutePath),
        skillNames = names,
        fetcher = fetcher,
    )

    @Test
    fun cdn01NotModifiedSkipsAndKeepsLocalFile() = runBlocking {
        val root = Files.createTempDirectory("cdn-sync-304").toFile()
        val (_, skillFile, _) = seed(root, "prd-writing", "old body", "etag-old")
        val before = Files.getLastModifiedTime(skillFile.toPath()).toMillis()
        val fetcher = FakeFetcher().apply { responses["prd-writing"] = { null } }

        val result = newSync(root, fetcher, listOf("prd-writing")).sync().single()

        assertEquals(CdnSyncOutcome.SKIPPED, result.outcome)
        assertEquals("old body", skillFile.readText())
        assertEquals(before, Files.getLastModifiedTime(skillFile.toPath()).toMillis())
        assertEquals("etag-old", fetcher.seenEtag["prd-writing"])
        emit("CDN-01", "outcome" to result.outcome.name, "content" to skillFile.readText(), "mtimeUnchanged" to "true")
    }

    @Test
    fun cdn02ValidBodyUpdatesContentAndEtag() = runBlocking {
        val root = Files.createTempDirectory("cdn-sync-200").toFile()
        val (_, skillFile, etagFile) = seed(root, "plan-writing", "old body", "etag-old")
        val fresh = body("plan-writing", "new description")
        val fetcher = FakeFetcher().apply {
            responses["plan-writing"] = { FetchedFile(fresh, "etag-new") }
        }

        val result = newSync(root, fetcher, listOf("plan-writing")).sync().single()

        assertEquals(CdnSyncOutcome.UPDATED, result.outcome)
        assertTrue(fresh.contentEquals(skillFile.readBytes()))
        assertEquals("etag-new", etagFile.readText())
        emit(
            "CDN-02",
            "outcome" to result.outcome.name,
            "content" to skillFile.readText().replace("\n", "\\n"),
            "etag" to etagFile.readText(),
        )
    }

    @Test
    fun cdn03InvalidFrontmatterFailsAndKeepsLocalFile() = runBlocking {
        val root = Files.createTempDirectory("cdn-sync-invalid").toFile()
        val (_, skillFile, etagFile) = seed(root, "spec-writing", "old body", "etag-old")
        val fetcher = FakeFetcher().apply {
            responses["spec-writing"] = { FetchedFile("not frontmatter at all".toByteArray(), "etag-bad") }
        }

        val result = newSync(root, fetcher, listOf("spec-writing")).sync().single()

        assertEquals(CdnSyncOutcome.FAILED, result.outcome)
        assertEquals("old body", skillFile.readText())
        assertEquals("etag-old", etagFile.readText())
        emit("CDN-03", "outcome" to result.outcome.name, "content" to skillFile.readText(), "detail" to result.detail.orEmpty())
    }

    @Test
    fun cdn04FetcherExceptionFailsAndKeepsLocalDirectory() = runBlocking {
        val root = Files.createTempDirectory("cdn-sync-exception").toFile()
        val (dir, skillFile, _) = seed(root, "test-engineering", "old body", "etag-old")
        val fetcher = FakeFetcher().apply {
            responses["test-engineering"] = { throw IllegalStateException("network down") }
        }

        val result = newSync(root, fetcher, listOf("test-engineering")).sync().single()

        assertEquals(CdnSyncOutcome.FAILED, result.outcome)
        assertTrue(dir.isDirectory)
        assertEquals("old body", skillFile.readText())
        emit("CDN-04", "outcome" to result.outcome.name, "dirKept" to dir.isDirectory.toString())
    }

    @Test
    fun cdn05FiveSkillsMixedOutcomesAreIndependent() = runBlocking {
        val root = Files.createTempDirectory("cdn-sync-mixed").toFile()
        val names = CdnSkillFileSync.DEFAULT_SKILL_NAMES
        assertEquals(5, names.size)
        names.forEach { seed(root, it, "old $it", "etag-$it") }
        val fetcher = FakeFetcher().apply {
            responses["prd-writing"] = { null } // SKIPPED (304)
            responses["plan-writing"] = { FetchedFile(body("plan-writing", "fresh"), "etag-fresh") } // UPDATED
            responses["spec-writing"] = { FetchedFile("garbage".toByteArray(), "etag-bad") } // FAILED
            responses["test-engineering"] = { throw IllegalStateException("offline") } // FAILED
            responses["verification"] = { null } // SKIPPED (304)
        }

        val results = newSync(root, fetcher, names).sync()

        assertEquals(5, results.size)
        assertEquals(names, results.map { it.skill })
        assertEquals(
            listOf(
                CdnSyncOutcome.SKIPPED,
                CdnSyncOutcome.UPDATED,
                CdnSyncOutcome.FAILED,
                CdnSyncOutcome.FAILED,
                CdnSyncOutcome.SKIPPED,
            ),
            results.map { it.outcome },
        )
        assertEquals("fresh", File(root, "plan-writing/SKILL.md").readText().lines()[2].removePrefix("description:").trim())
        assertEquals("old spec-writing", File(root, "spec-writing/SKILL.md").readText())
        assertEquals(
            "https://cdn.jsdelivr.net/gh/lzdev42/mederi-skills@main/prd-writing/SKILL.md",
            fetcher.urls["prd-writing"],
        )
        emit("CDN-05", "count" to results.size.toString(), "outcomes" to results.map { it.outcome.name }.joinToString(","))
    }
}
