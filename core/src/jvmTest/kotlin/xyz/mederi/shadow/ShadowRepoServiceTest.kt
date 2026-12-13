package xyz.mederi.shadow

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.workspace.GitWorkspaceDriver
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** ST1：影子仓库基线提交 / turn 提交 / 空提交抑制 / 恢复回环的契约观测。 */
class ShadowRepoServiceTest {

    companion object {
        private val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        private val observationFile = File(repo, "core/build/shadow-repo-service-test.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                    Charsets.UTF_8,
                )
        }
    }

    @Test
    fun shadowRepoLifecycleProducesPersistentCommitsAndRoundtripRestore() = runBlocking {
        val parent = File(repo, "temp/shadow-repo-service/fixtures").apply { mkdirs() }
        val root = Files.createTempDirectory(parent.toPath(), "case-").toFile().canonicalFile
        try {
            val workDir = File(root, "work").apply { mkdirs() }
            val original = "alpha\n".toByteArray(StandardCharsets.UTF_8)
            File(workDir, "a.txt").writeBytes(original)
            File(workDir, "b.txt").writeText("beta\n", Charsets.UTF_8)

            val service = ShadowRepoService(File(root, "shadow-root"))
            val projectId = "project-1"
            val gitDir = service.ensureRepo(projectId, workDir.absolutePath)
            val driver = GitWorkspaceDriver()

            suspend fun revCount(): String {
                val result = driver.runGit(workDir.absolutePath, listOf(
                    "--git-dir=${gitDir.absolutePath}", "--work-tree=${workDir.absolutePath}",
                    "rev-list", "--count", "HEAD",
                ))
                assertEquals(0, result.exitCode, result.stderr)
                return result.stdoutString.trim()
            }

            suspend fun headHash(): String {
                val result = driver.runGit(workDir.absolutePath, listOf(
                    "--git-dir=${gitDir.absolutePath}", "--work-tree=${workDir.absolutePath}",
                    "rev-parse", "HEAD",
                ))
                assertEquals(0, result.exitCode, result.stderr)
                return result.stdoutString.trim()
            }

            val baseline = revCount()
            val baselineHash = headHash()
            assertEquals("1", baseline)
            record("shadow_baseline_commit", baseline)


            File(workDir, "a.txt").writeText("alpha-modified\n", Charsets.UTF_8)
            File(workDir, "c.txt").writeText("gamma\n", Charsets.UTF_8)
            val turnHash = service.commitTurn("session-1", "assistant", workDir.absolutePath)
            assertNotNull(turnHash)
            assertEquals("2", revCount())
            record("shadow_turn_commit", "2")
            assertNull(service.commitTurn("session-1", "assistant", workDir.absolutePath))
            assertEquals("2", revCount())
            record("shadow_no_change_no_commit", "2")


            val restored = service.restore(workDir.absolutePath, baselineHash, listOf("a.txt"))
            assertEquals(true, restored.contains("a.txt"))
            val roundtrip = if (File(workDir, "a.txt").readBytes().contentEquals(original)) "restored_ok" else "mismatch"
            assertEquals("restored_ok", roundtrip)
            record("shadow_restore_roundtrip", roundtrip)

        } finally {
            root.deleteRecursively()
        }
    }
}
