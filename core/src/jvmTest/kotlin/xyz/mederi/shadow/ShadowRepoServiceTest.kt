package xyz.mederi.shadow

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.api.exception.MederiWorkspaceException
import xyz.mederi.api.impl.ProjectApiImpl
import xyz.mederi.project.ProjectManagerImpl
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.workspace.GitWorkspaceDriver
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ST1：影子仓库基线提交 / turn 提交 / 空提交抑制 / 恢复回环的契约观测。 */
class ShadowRepoServiceTest {

    companion object {
        private val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "gradlew").exists() }
        private val observationFile = File(repo, "core/build/shadow-repo-service-test.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
        private val pruneObservationFile = File(repo, "core/build/shadow-prune-test.json")
        private val pruneObservations = linkedMapOf<String, String>()
        private val pruneSerializer = MapSerializer(String.serializer(), String.serializer())
        private val trioObservationFile = File(repo, "core/build/shadow-trio-test.json")
        private val trioObservations = linkedMapOf<String, String>()
        private val serializer = MapSerializer(String.serializer(), String.serializer())

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                    Charsets.UTF_8,
                )
        }

        /** C1/C2 观测值单独落盘，取证命令从该文件读取，禁止固定值。 */
        @Synchronized
        private fun recordPrune(caseId: String, observed: String) {
            pruneObservations[caseId] = observed
            val text = json.encodeToString(pruneSerializer, pruneObservations.toMap())
            pruneObservationFile.apply { parentFile?.mkdirs() }.writeText(text, Charsets.UTF_8)
            println("SHADOW_PRUNE_JSON=$text")
        }

        /** 子任务 0（A1-A5）观测值：写前读合并，避免并行用例互相覆盖；照抄 ShadowWiringTest 的落盘模式。 */
        @Synchronized
        private fun recordTrio(caseId: String, observed: String) {
            if (trioObservationFile.exists()) {
                runCatching {
                    json.decodeFromString(serializer, trioObservationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { trioObservations.putAll(it) }
            }
            trioObservations[caseId] = observed
            val text = json.encodeToString(serializer, trioObservations.toMap())
            trioObservationFile.apply { parentFile?.mkdirs() }.writeText(text, Charsets.UTF_8)
            println("SHADOW_TRIO_JSON=$text")
        }

        /** 原始 git（不走 GitWorkspaceDriver），仅用于在夹具里造嵌套仓 / 项目自身仓。 */
        private fun rawGit(dir: File, vararg args: String) {
            val p = ProcessBuilder(listOf("git", "-C", dir.absolutePath) + args)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "git ${args.joinToString(" ")} failed: $out" }
        }
    }

    private val driver = GitWorkspaceDriver()

    private suspend fun git(gitDir: File, workDir: File, vararg args: String): String {
        val result = driver.runGit(workDir.absolutePath, listOf(
            "--git-dir=${gitDir.absolutePath}", "--work-tree=${workDir.absolutePath}",
        ) + args)
        assertEquals(0, result.exitCode, result.stderr)
        return result.stdoutString.trim()
    }

    private suspend fun revCount(gitDir: File, workDir: File): Int =
        git(gitDir, workDir, "rev-list", "--count", "HEAD").toInt()

    private fun sha(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fixture(name: String): Pair<File, File> {
        val parent = File(repo, "temp/shadow-repo-service/fixtures").apply { mkdirs() }
        val root = Files.createTempDirectory(parent.toPath(), name).toFile().canonicalFile
        return root to File(root, "work").apply { mkdirs() }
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

    /** C1：5 条 turn 提交 prune(maxCommits=3) 后收敛到 2..4，根提交保留且基线可恢复。 */
    @Test
    fun pruneConvergesCommitCountAndKeepsBaseline() = runBlocking {
        val (root, workDir) = fixture("prune-c1-")
        try {
            File(workDir, "seed.txt").writeText("seed\n", Charsets.UTF_8)
            val service = ShadowRepoService(File(root, "shadow-root"))
            val projectId = "prune-c1"
            val gitDir = service.ensureRepo(projectId, workDir.absolutePath)
            val baseline = git(gitDir, workDir, "rev-parse", "HEAD")

            repeat(5) { index ->
                File(workDir, "turn-$index.txt").writeText("v$index\n", Charsets.UTF_8)
                assertNotNull(service.commitTurn("session-$index", null, workDir.absolutePath))
            }
            assertEquals(6, revCount(gitDir, workDir))

            val reported = service.prune(projectId, workDir.absolutePath, maxCommits = 3)
            val observed = revCount(gitDir, workDir)
            assertTrue(observed in 2..4, "pruned commit count out of range: $observed")
            assertEquals(observed, reported)
            assertEquals(baseline, git(gitDir, workDir, "rev-list", "--max-parents=0", "HEAD"))

            File(workDir, "seed.txt").writeText("changed\n", Charsets.UTF_8)
            service.restore(workDir.absolutePath, baseline, listOf("seed.txt"))
            assertEquals("seed\n", File(workDir, "seed.txt").readText(Charsets.UTF_8))
            recordPrune("C1", observed.toString())
        } finally {
            root.deleteRecursively()
        }
    }

    /** C2：真实项目删除 API 走 Manager 级联清理，影子项目目录消失，项目工作树保留。 */
    @Test
    fun projectApiDeleteCascadesShadowCleanup() = runBlocking {
        val (root, workDir) = fixture("prune-c2-")
        try {
            val shadowRoot = File(root, "shadow-root")
            val service = ShadowRepoService(shadowRoot)
            val projectId = "prune-c2"
            service.ensureRepo(projectId, workDir.absolutePath)
            File(workDir, "keep.txt").writeText("project file\n", Charsets.UTF_8)
            assertTrue(File(shadowRoot, projectId).exists())

            val projectStore = InMemoryProjectStore()
            projectStore.save(xyz.mederi.domain.model.Project(
                projectId, "Prune C2", workDir.absolutePath, "now", "now",
            ))
            val manager = ProjectManagerImpl(
                projectStore, InMemorySessionStore(), InMemoryHistoryStore(), shadowRepoService = service,
            )
            ProjectApiImpl(manager).delete(projectId)

            val observed = if (File(shadowRoot, projectId).exists()) "present" else "absent"
            assertEquals("absent", observed)
            assertNull(projectStore.get(projectId))
            assertEquals("project file\n", File(workDir, "keep.txt").readText(Charsets.UTF_8))
            recordPrune("C2", observed)
        } finally {
            root.deleteRecursively()
        }
    }

    /** 防抖：注入低阈值与固定时钟，验证阈值内不重复 prune，且无需真实等待 24h。 */
    @Test
    fun autoPruneIsDebouncedByInjectedCounter() = runBlocking {
        val (root, workDir) = fixture("prune-debounce-")
        try {
            val clock = AtomicLong(System.currentTimeMillis())
            val pruneCalls = AtomicInteger()
            val service = ShadowRepoService(
                File(root, "shadow-root"),
                nowMillis = { clock.get() },
                pruneEveryNCommits = 3,
                pruneIntervalMillis = Long.MAX_VALUE,
                pruneObserver = { pruneCalls.incrementAndGet() },
            )
            service.ensureRepo("prune-debounce", workDir.absolutePath)
            repeat(2) { index ->
                File(workDir, "d$index.txt").writeText("$index\n", Charsets.UTF_8)
                assertNotNull(service.commitTurn("debounce-$index", null, workDir.absolutePath))
            }
            assertEquals(0, pruneCalls.get())
            File(workDir, "d2.txt").writeText("2\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("debounce-2", null, workDir.absolutePath))
            assertEquals(1, pruneCalls.get())
            repeat(2) { index ->
                File(workDir, "later$index.txt").writeText("$index\n", Charsets.UTF_8)
                assertNotNull(service.commitTurn("later-$index", null, workDir.absolutePath))
            }
            assertEquals(1, pruneCalls.get())
        } finally {
            root.deleteRecursively()
        }
    }

    /** 时间窗口：注入可控时钟，超出 retentionDays 的 turn 提交被截断，基线仍在。 */
    @Test
    fun retentionWindowDropsOldTurnCommits() = runBlocking {
        val (root, workDir) = fixture("prune-retention-")
        try {
            val clock = AtomicLong(System.currentTimeMillis())
            val service = ShadowRepoService(File(root, "shadow-root"), nowMillis = { clock.get() })
            val projectId = "prune-retention"
            val gitDir = service.ensureRepo(projectId, workDir.absolutePath)
            val baseline = git(gitDir, workDir, "rev-parse", "HEAD")
            repeat(2) { index ->
                File(workDir, "r$index.txt").writeText("$index\n", Charsets.UTF_8)
                assertNotNull(service.commitTurn("retention-$index", null, workDir.absolutePath))
            }
            assertEquals(3, revCount(gitDir, workDir))

            clock.addAndGet(3L * 24 * 60 * 60 * 1000)
            assertEquals(1, service.prune(projectId, workDir.absolutePath, retentionDays = 1))
            assertEquals(1, revCount(gitDir, workDir))
            assertEquals(baseline, git(gitDir, workDir, "rev-list", "--max-parents=0", "HEAD"))
            assertEquals("0\n", File(workDir, "r0.txt").readText(Charsets.UTF_8))
        } finally {
            root.deleteRecursively()
        }
    }

    /** A1：无提交的直接子嵌套仓在 ensureRepo / commitTurn 的 add -A 前被整目录排除。 */
    @Test
    fun nestedRepoIsExcludedOnBaselineAndTurn() = runBlocking {
        val (root, workDir) = fixture("trio-a1-")
        try {
            File(workDir, "top.txt").writeText("top\n", Charsets.UTF_8)
            val nested = File(workDir, "nested-a1").apply { mkdirs() }
            rawGit(nested, "init", "-q") // 故意不留提交，复现 'does not have a commit checked out'
            File(nested, "inner.txt").writeText("inner\n", Charsets.UTF_8)

            val service = ShadowRepoService(File(root, "shadow-root"))
            val gitDir = service.ensureRepo("trio-a1", workDir.absolutePath)
            File(workDir, "turn.txt").writeText("turn\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("turn-a1", "assistant", workDir.absolutePath))

            val count = revCount(gitDir, workDir)
            assertEquals(2, count)
            val messages = git(gitDir, workDir, "log", "--format=%s")
            assertTrue(!messages.contains("nested-a1"), messages)
            val exclude = File(File(gitDir, "info"), "exclude").readText(Charsets.UTF_8)
            assertTrue(exclude.lines().any { it.trim() == "nested-a1/" }, exclude)
            val status = service.status(workDir.absolutePath)
            assertTrue(status.contains("excluded: nested-a1/"), status)
            assertTrue(!status.contains("last snapshot error"), status)
            recordTrio("A1", count.toString())
        } finally {
            root.deleteRecursively()
        }
    }

    /** A2：turn 期间新冒出的第二个嵌套仓同样被下一次 commitTurn 捕获排除。 */
    @Test
    fun newNestedRepoIsExcludedOnLaterTurn() = runBlocking {
        val (root, workDir) = fixture("trio-a2-")
        try {
            File(workDir, "top.txt").writeText("top\n", Charsets.UTF_8)
            val first = File(workDir, "nested-first").apply { mkdirs() }
            rawGit(first, "init", "-q")
            File(first, "inner.txt").writeText("inner\n", Charsets.UTF_8)

            val service = ShadowRepoService(File(root, "shadow-root"))
            val gitDir = service.ensureRepo("trio-a2", workDir.absolutePath)
            File(workDir, "top.txt").writeText("top-v2\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("turn-1", null, workDir.absolutePath))

            // 已知仓路径：turn 之间才出现第二个嵌套仓，提交刷新排除表。
            val second = File(workDir, "nested-second").apply { mkdirs() }
            rawGit(second, "init", "-q")
            File(second, "inner.txt").writeText("inner\n", Charsets.UTF_8)
            File(workDir, "other.txt").writeText("other\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("turn-2", null, workDir.absolutePath))

            val count = revCount(gitDir, workDir)
            assertEquals(3, count)
            val names = git(gitDir, workDir, "log", "--name-only", "--format=")
            assertTrue(!names.contains("nested-first"), names)
            assertTrue(!names.contains("nested-second"), names)
            val exclude = File(File(gitDir, "info"), "exclude").readText(Charsets.UTF_8)
            assertTrue(exclude.contains("nested-first/") && exclude.contains("nested-second/"), exclude)
            recordTrio("A2", count.toString())
        } finally {
            root.deleteRecursively()
        }
    }

    /** A3：reset 只删影子仓目录，工作树内容与项目自身 .git 原样保留，可重新建仓。 */
    @Test
    fun resetRemovesShadowOnlyThenRebuilds() = runBlocking {
        val (root, workDir) = fixture("trio-a3-")
        try {
            rawGit(workDir, "init", "-q") // 项目自身是 git 仓，reset 绝不能碰它的 .git
            val keep = File(workDir, "keep.txt")
            keep.writeText("keep-v1\n", Charsets.UTF_8)
            val service = ShadowRepoService(File(root, "shadow-root"))
            val projectId = "trio-a3"
            val gitDir = service.ensureRepo(projectId, workDir.absolutePath)
            File(workDir, "turn.txt").writeText("turn\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("turn-a3", null, workDir.absolutePath))
            assertTrue(revCount(gitDir, workDir) >= 2)

            val before = sha(keep.readBytes())
            val container = gitDir.parentFile
            assertTrue(container.exists())

            assertTrue(service.reset(projectId, workDir.absolutePath))
            assertTrue(!container.exists(), "shadow repo container survived reset")
            assertEquals(before, sha(keep.readBytes()), "work tree file was touched by reset")
            assertEquals("keep-v1\n", keep.readText(Charsets.UTF_8))
            assertTrue(File(workDir, ".git").exists(), "project .git was touched by reset")

            val rebuilt = service.ensureRepo(projectId, workDir.absolutePath)
            assertTrue(revCount(rebuilt, workDir) >= 1)
            recordTrio("A3", "reset-then-rebuild-ok")
        } finally {
            root.deleteRecursively()
        }
    }

    /** A4：同一 shadowRoot 下不同 projectId 的兄弟仓互不影响。 */
    @Test
    fun resetLeavesSiblingProjectShadowIntact() = runBlocking {
        val (root, workDir) = fixture("trio-a4-")
        try {
            val workA = File(workDir, "project-a").apply { mkdirs() }
            val workB = File(workDir, "project-b").apply { mkdirs() }
            File(workA, "a.txt").writeText("a\n", Charsets.UTF_8)
            File(workB, "b.txt").writeText("b\n", Charsets.UTF_8)
            val service = ShadowRepoService(File(root, "shadow-root"))
            val gitA = service.ensureRepo("trio-a4-a", workA.absolutePath)
            val gitB = service.ensureRepo("trio-a4-b", workB.absolutePath)
            File(workB, "b2.txt").writeText("b2\n", Charsets.UTF_8)
            assertNotNull(service.commitTurn("turn-b", null, workB.absolutePath))
            val countB = revCount(gitB, workB)
            assertTrue(countB >= 2)

            assertTrue(service.reset("trio-a4-a", workA.absolutePath))
            assertTrue(!gitA.parentFile.exists(), "reset shadow container still present")
            assertEquals(countB, revCount(gitB, workB), "sibling project shadow changed")
            recordTrio("A4", "siblings-intact")
        } finally {
            root.deleteRecursively()
        }
    }

    /** A5：注入 add -A 失败后，status 必须把按仓隔离的失败摘要展示出来。 */
    @Test
    fun snapshotFailureIsVisibleInStatus() = runBlocking {
        // Windows 上 File.setWritable(false, false) 对目录不产生只读效果，无法注入 add -A 失败。
        assumeTrue(
            "read-only gitDir injection requires POSIX directory permissions",
            !System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
        )
        val (root, workDir) = fixture("trio-a5-")
        var injectedDir: File? = null
        try {
            File(workDir, "top.txt").writeText("top\n", Charsets.UTF_8)
            val service = ShadowRepoService(File(root, "shadow-root"))
            val gitDir = service.ensureRepo("trio-a5", workDir.absolutePath)
            injectedDir = gitDir

            // shadow.git 置为只读 → add -A 写 index.lock 失败（exit 128）；
            // 仅限制影子仓而不是整个工作树，status/rev-parse 仍可只读执行。
            assertTrue(gitDir.setWritable(false, false))
            File(workDir, "second.txt").writeText("second\n", Charsets.UTF_8)
            val failed = runCatching { service.commitTurn("turn-a5", null, workDir.absolutePath) }
            assertTrue(failed.isFailure, "expected commitTurn to fail on read-only shadow.git")
            assertTrue(failed.exceptionOrNull() is MederiWorkspaceException, failed.toString())

            val status = service.status(workDir.absolutePath)
            assertTrue(status.contains("last snapshot error"), status)
            assertTrue(status.contains("commitTurn/add -A"), status)
            recordTrio("A5", "error-visible")
        } finally {
            // 恢复权限防止夹具泄漏，保证临时目录可删除。
            injectedDir?.setWritable(true, true)
            root.deleteRecursively()
        }
    }
}
