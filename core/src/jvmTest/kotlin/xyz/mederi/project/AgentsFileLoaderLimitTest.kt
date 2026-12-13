package xyz.mederi.project

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * AGENTS.md 无上限全文加载的契约观测。
 *
 * 写 `core/build/agents-file-limit-observations.json` 的固定键：
 * AG1_full_load_over_limit / AG2_no_truncation_marker。
 */
class AgentsFileLoaderLimitTest {

    companion object {
        private val observationFile = File("build/agents-file-limit-observations.json")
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
    fun `超旧 32KB 上限的 AGENTS_md 全文加载且无截断标记`() {
        val project = Files.createTempDirectory("agents-limit").toFile()
        try {
            val content = "a".repeat(40_000)
            File(project, AgentsFileLoader.FILE_NAME).writeText(content, Charsets.UTF_8)

            val loaded = AgentsFileLoader().loadInstructionChain(project.absolutePath).single()

            assertEquals(40_000, loaded.content.length)
            assertFalse(loaded.content.contains("(truncated"), loaded.content.takeLast(80))
            record("AG1_full_load_over_limit", loaded.content.length.toString())
            record("AG2_no_truncation_marker", loaded.content.contains("(truncated").toString())
        } finally {
            project.deleteRecursively()
        }
    }

    @Test
    fun `中文多字节 AGENTS_md 超过旧上限时全文读取不丢字`() {
        val project = Files.createTempDirectory("agents-limit-utf8").toFile()
        try {
            val content = "汉".repeat(20_000) // 20,000 字符 / 60,000 字节，超过旧 32KB 上限
            File(project, AgentsFileLoader.FILE_NAME).writeText(content, Charsets.UTF_8)

            val loaded = AgentsFileLoader().loadInstructionChain(project.absolutePath).single()

            assertEquals(content, loaded.content)
            assertFalse(loaded.content.contains("(truncated"))
        } finally {
            project.deleteRecursively()
        }
    }
}
