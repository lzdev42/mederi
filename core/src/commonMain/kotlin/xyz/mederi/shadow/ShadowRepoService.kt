package xyz.mederi.shadow

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.api.exception.MederiWorkspaceException
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.workspace.GitExecutionResult
import xyz.mederi.workspace.GitWorkspaceDriver
import xyz.mederi.workspace.WorkspaceErrorCode
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * 零拷贝 git 影子仓库：用 `--git-dir=<shadow.git> --work-tree=<项目根>` 指向原工作树，
 * 不复制项目文件、不触碰项目自身的 `.git`。
 *
 * 影子仓库落在 `<shadowRoot>/<projectId>/<sha256(canonicalWorkDir) 前 16 hex>/shadow.git`。
 * 查询 API 仅传 workDir：优先使用本进程内 ensureRepo 记下的映射，冷启动时按目录 hash 扫描定位。
 */
class ShadowRepoService(
    private val shadowRoot: File,
    /** 可控时间源：防抖与 retention 判断都走它，测试可注入而不真实等待。 */
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    /** 每 N 次 turn 提交触发一次 prune；0/负数等于每次都检查。 */
    private val pruneEveryNCommits: Int = 50,
    /** 距上次 prune 超过该时长也触发，默认 24h。 */
    private val pruneIntervalMillis: Long = 24L * 60 * 60 * 1000,
    /** 观测钩子：仅测试注入，记录真正执行 prune 的次数。 */
    private val pruneObserver: () -> Unit = {},
) {

    private val git = GitWorkspaceDriver()
    private val repoLocks = ConcurrentHashMap<String, Mutex>()
    private val knownRepos = ConcurrentHashMap<String, File>()
    private val dirSizeCache = ConcurrentHashMap<String, Pair<Long, Long>>()
    /** 最近一次快照失败摘要，按仓（gitDir 绝对路径）隔离，避免多项目同 service 时串仓。 */
    private val lastErrors = ConcurrentHashMap<String, String>()
    private var commitsSincePrune = 0
    private var lastPruneMillis = nowMillis()

    /** 仓路径解析：projectId 与 canonical 工作目录唯一决定一个影子 git 数据库。 */
    fun repoDir(projectId: String, workDirCanonical: String): File {
        requireValidProjectId(projectId)
        val hash = sha256Hex(File(workDirCanonical).canonicalPath).take(16)
        return File(File(File(shadowRoot, projectId), hash), SHADOW_GIT_DIR_NAME)
    }

    /** 惰性建仓：首次调用初始化本地身份、排除 `.mederi/` 并提交基线（空工作目录也提交）。 */
    suspend fun ensureRepo(projectId: String, workDir: String): File {
        val root = File(workDir).canonicalFile
        val gitDir = repoDir(projectId, root.absolutePath)
        return lockFor(gitDir).withLock {
            if (!gitDir.exists()) {
                gitDir.parentFile.mkdirs()
                // 必须 --bare：普通 `git init <path>` 会生成 <path>/.git，使 shadow.git 本身
                // 不再是 git 数据库；bare 仓配 --work-tree 即可零拷贝读写原工作树。
                checkGit(root, listOf("init", "--bare", gitDir.absolutePath), gitDir to "ensureRepo/init")

                // 每仓本地身份：不依赖调用者的全局 git config，也不把身份写进项目工作树。
                checkGit(root, shadowArgs(gitDir, root, "config", "user.name", SHADOW_IDENTITY_NAME),
                    gitDir to "ensureRepo/config-name")
                checkGit(root, shadowArgs(gitDir, root, "config", "user.email", SHADOW_IDENTITY_EMAIL),
                    gitDir to "ensureRepo/config-email")

                val exclude = File(File(gitDir, "info"), "exclude")
                exclude.parentFile.mkdirs()
                val exclusion = MederiIdentity.projectWorkdirName + "/"
                if (!exclude.exists()) {
                    exclude.writeText("$exclusion\n", StandardCharsets.UTF_8)
                } else if (exclude.readLines(StandardCharsets.UTF_8).none { it.trim() == exclusion }) {
                    exclude.appendText("$exclusion\n", StandardCharsets.UTF_8)
                }

                // 首次 add -A 之前刷新嵌套仓排除，否则 git 会把无提交的嵌套仓当 submodule 报错。
                refreshNestedRepoExclusions(gitDir, root)

                checkGit(root, shadowArgs(gitDir, root, "add", "-A"), gitDir to "ensureRepo/add -A")
                val stagedArgs = shadowArgs(gitDir, root, "diff", "--cached", "--quiet")
                val staged = git.runGit(root.absolutePath, stagedArgs)
                if (staged.exitCode !in 0..1) {
                    recordSnapshotError(gitDir, "ensureRepo/diff-cached", staged)
                    throwGitFailure(staged, root, stagedArgs)
                }
                // 空目录也要有 HEAD，后续 turn 提交和回滚才有基线可比。
                val commitArgs = buildList {
                    addAll(shadowArgs(gitDir, root, "commit"))
                    if (staged.exitCode == 0) add("--allow-empty")
                    add("-m")
                    add(BASELINE_MESSAGE)
                }
                checkGit(root, commitArgs, gitDir to "ensureRepo/commit")
            }
            knownRepos[root.absolutePath] = gitDir
            gitDir
        }
    }

    /** 提交一次 turn 的全量变更；无暂存变更时返回 null（不产生空提交）。 */
    suspend fun commitTurn(sessionId: String, role: String?, workDir: String): String? {
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        val commit = lockFor(gitDir).withLock {
            // 每次 turn 都刷新：turn 期间也可能冒出新的嵌套仓；已知仓路径同样要扫。
            refreshNestedRepoExclusions(gitDir, root)

            checkGit(root, shadowArgs(gitDir, root, "add", "-A"), gitDir to "commitTurn/add -A")
            val quietArgs = shadowArgs(gitDir, root, "diff", "--cached", "--quiet")
            val quiet = git.runGit(root.absolutePath, quietArgs)
            when (quiet.exitCode) {
                0 -> null
                1 -> {
                    val names = checkGit(root, shadowArgs(gitDir, root, "diff", "--cached", "--name-only"),
                        gitDir to "commitTurn/diff-name-only")
                        .stdoutString.lines().filter { it.isNotBlank() }
                    val listed = names.take(10).joinToString(", ") + if (names.size > 10) ", ..." else ""
                    val message = buildString {
                        append("[turn] ").append(sessionId)
                        if (!role.isNullOrBlank()) append(' ').append(role)
                        append(' ').append(names.size).append(" files: ").append(listed)
                    }
                    checkGit(root, shadowArgs(gitDir, root, "commit", "-m", message),
                        gitDir to "commitTurn/commit")
                    checkGit(root, shadowArgs(gitDir, root, "rev-parse", "HEAD"),
                        gitDir to "commitTurn/rev-parse").stdoutString.trim()
                }
                else -> {
                    recordSnapshotError(gitDir, "commitTurn/diff-cached", quiet)
                    throwGitFailure(quiet, root, quietArgs)
                }
            }
        }
        if (commit != null) autoPruneAfterCommit(root, gitDir)
        return commit
    }

    /**
     * 滚动窗口裁剪：任一上限超限即从最旧的 turn 提交开始丢弃，根提交（基线）原样保留。
     * 只改影子 git 内的对象与 ref，不触碰项目工作树和项目自身 .git。
     * 返回裁剪后仍可达的提交数（仓不存在时为 0）。
     */
    suspend fun prune(
        projectId: String,
        workDir: String,
        retentionDays: Int = DEFAULT_RETENTION_DAYS,
        maxCommits: Int = DEFAULT_MAX_COMMITS,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): Int {
        requireValidProjectId(projectId)
        if (retentionDays <= 0 || maxCommits <= 0 || maxBytes <= 0) {
            throw MederiValidationException(
                "Invalid prune limits: retentionDays=$retentionDays, maxCommits=$maxCommits, maxBytes=$maxBytes"
            )
        }
        val root = File(workDir).canonicalFile
        val gitDir = findRepo(root) ?: return 0
        if (!gitDir.exists()) return 0
        return lockFor(gitDir).withLock {
            val history = commitHistory(root, gitDir)
            if (history.size <= 1) return@withLock 0
            // git %ct 是 epoch 秒，必须和时间源的毫秒换算到同一单位再比较。
            val cutoff = nowMillis() / 1000 - retentionDays.toLong() * SECONDS_PER_DAY
            val dropForCount = history.size - maxCommits
            val kept = history.filterIndexed { index, entry ->
                index == 0 || (index > dropForCount && entry.committedAt >= cutoff)
            }
            var current = if (kept.size == history.size) history else {
                rewriteHistory(root, gitDir, kept)
                kept
            }
            // 体积上限：重建后仍超限则继续从最旧 turn 丢，直到只剩基线或降到上限内。
            while (current.size > 1 && measuredSize(gitDir) > maxBytes) {
                current = current.drop(1)
                rewriteHistory(root, gitDir, current)
            }
            current.size
        }
    }

    /** 项目删除级联：整目录删 `<shadowRoot>/<projectId>/`，失败只记日志，不阻断项目删除。 */
    fun deleteProjectShadow(projectId: String): Boolean {
        requireValidProjectId(projectId)
        val dir = File(shadowRoot, projectId)
        if (!dir.exists()) return false
        val prefix = try {
            dir.canonicalPath + File.separator
        } catch (t: Throwable) {
            DebugLog.error("Shadow", "Cannot resolve shadow dir for project $projectId", t)
            return false
        }
        return try {
            val deleted = dir.deleteRecursively()
            knownRepos.entries.removeIf { runCatching { it.value.canonicalPath.startsWith(prefix) }.getOrDefault(false) }
            repoLocks.entries.removeIf { runCatching { it.key.startsWith(prefix) }.getOrDefault(false) }
            if (!deleted) DebugLog.error("Shadow", "Shadow dir cleanup incomplete: ${dir.absolutePath}")
            deleted
        } catch (t: Throwable) {
            DebugLog.error("Shadow", "Shadow dir cleanup failed for project $projectId: ${t.message}", t)
            false
        }
    }

    /**
     * 显式重置单个仓：只删 shadowRoot 下该仓的目录，绝不触碰工作树与项目自身 `.git`。
     * 删除成功清掉该仓的失败摘要并返回 true；仓不存在返回 false；删除失败如实抛异常。
     */
    suspend fun reset(projectId: String, workDir: String): Boolean {
        val root = File(workDir).canonicalFile
        val gitDir = repoDir(projectId, root.absolutePath) // 复用 projectId 合法性校验
        if (!gitDir.exists()) return false
        val shadowPrefix = shadowRoot.canonicalPath + File.separator
        val gitPath = gitDir.canonicalPath
        // 删除单位是仓目录 `<shadowRoot>/<projectId>/<hash>/`，而非 shadow.git 本身。
        val container = gitDir.parentFile
        val containerPath = container.canonicalPath
        // 双保险：仓与其父目录都必须仍落在 shadowRoot 之下，防符号链接/拼接逃逸误删。
        if (!gitPath.startsWith(shadowPrefix) || !containerPath.startsWith(shadowPrefix)) {
            throw MederiValidationException("Refusing to reset shadow path outside shadowRoot: $gitPath")
        }
        val deleted = try {
            container.deleteRecursively()
        } catch (t: Throwable) {
            throw MederiWorkspaceException(
                code = WorkspaceErrorCode.IO_ERROR,
                message = "Shadow reset failed for ${container.absolutePath}: ${t.message}",
            )
        }
        if (!deleted) {
            throw MederiWorkspaceException(
                code = WorkspaceErrorCode.IO_ERROR,
                message = "Shadow reset failed to delete ${container.absolutePath}",
            )
        }
        lastErrors.remove(gitDir.absolutePath)
        if (knownRepos[root.absolutePath]?.canonicalPath == gitPath) knownRepos.remove(root.absolutePath)
        return true
    }

    /** 仓存在与否、shadow.git 路径、HEAD、未提交变更文件数。 */
    suspend fun status(workDir: String): String {
        val root = File(workDir).canonicalFile
        val gitDir = findRepo(root) ?: return buildString {
            appendLine("shadow repo: not initialized")
            appendLine("shadow.git: <none>")
            appendLine("HEAD: <none>")
            appendLine("uncommitted files: 0")
        }
        val headArgs = shadowArgs(gitDir, root, "rev-parse", "--verify", "HEAD")
        val head = git.runGit(root.absolutePath, headArgs)
        val headHash = if (head.exitCode == 0) head.stdoutString.trim() else "<none>"
        val changed = checkGit(root, shadowArgs(gitDir, root, "status", "--porcelain"))
            .stdoutString.lines().count { it.isNotBlank() }
        // 只展示嵌套仓排除项，不展示产品自身的 `.mederi/`；排序保证输出稳定。
        val excluded = runCatching {
            val exclude = File(File(gitDir, "info"), "exclude")
            if (exclude.exists()) exclude.readLines(StandardCharsets.UTF_8)
                .map { it.trim() }
                .filter { it.endsWith("/") && it != MederiIdentity.projectWorkdirName + "/" }
                .sorted()
            else emptyList()
        }.getOrDefault(emptyList())
        return buildString {
            appendLine("shadow repo: initialized")
            appendLine("shadow.git: ${gitDir.absolutePath}")
            appendLine("HEAD: $headHash")
            appendLine("uncommitted files: $changed")
            if (excluded.isNotEmpty()) appendLine("excluded: ${excluded.joinToString(", ")}")
            lastErrors[gitDir.absolutePath]?.let { appendLine("last snapshot error: $it") }
        }
    }

    /** 提交历史：短 hash / 时间 / 消息 / 变更文件清单，可限定路径。 */
    suspend fun log(workDir: String, n: Int = 20, path: String? = null): String {
        if (n <= 0) throw MederiValidationException("log count must be positive: $n")
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        val args = buildList {
            addAll(shadowArgs(gitDir, root, "log", "-n", n.toString(), "--date=iso-strict",
                "--format=%h %ad %s", "--name-only"))
            if (path != null) {
                add("--")
                add(path)
            }
        }
        return checkGit(root, args).stdoutString
    }

    /** path 为空时给提交摘要，否则给该提交中指定路径的文件内容。 */
    suspend fun show(workDir: String, commit: String, path: String? = null): String {
        requireCommit(commit)
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        val args = if (path.isNullOrBlank()) {
            shadowArgs(gitDir, root, "show", "--stat", commit)
        } else {
            shadowArgs(gitDir, root, "show", "$commit:$path")
        }
        return checkGit(root, args).stdoutString
    }

    /** 工作区（含暂存区）相对 HEAD 的差异。 */
    suspend fun diff(workDir: String): String {
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        return checkGit(root, shadowArgs(gitDir, root, "diff", "HEAD")).stdoutString
    }

    /**
     * 从指定提交恢复文件；paths 为空时恢复该提交涉及的全部文件。
     * 每个目标在写回前 canonical 化并校验仍在 workDir 内，拒绝路径穿越（含符号链接逃逸）。
     */
    suspend fun restore(workDir: String, commit: String, paths: List<String>? = null): String {
        requireCommit(commit)
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        val targets = if (paths.isNullOrEmpty()) {
            checkGit(root, shadowArgs(gitDir, root, "show", "--name-only", "--format=", commit))
                .stdoutString.lines().filter { it.isNotBlank() }
        } else {
            paths
        }
        return lockFor(gitDir).withLock {
            val restored = mutableListOf<String>()
            targets.forEach { path ->
                val target = safeTarget(root, path)
                val content = checkGit(root, shadowArgs(gitDir, root, "show", "$commit:$path")).stdoutBytes
                target.parentFile?.mkdirs()
                target.writeBytes(content)
                restored += path
            }
            if (restored.isEmpty()) "No files to restore from $commit"
            else "Restored ${restored.size} file(s):\n" + restored.joinToString("\n")
        }
    }

    private fun lockFor(gitDir: File): Mutex =
        repoLocks.computeIfAbsent(gitDir.absolutePath) { Mutex() }

    /**
     * 只扫描 root 的直接子目录一层（不递归），凡含 `.git` 条目的子目录整目录排除。
     * 用户拍板理由：嵌套仓由它自己的 git 管理，影子仓若只做半恢复会留下互相矛盾的两份历史，
     * 比完全不恢复更糟，因此整目录排除而不是挑文件恢复。调用方须持仓锁，本函数不再加锁。
     */
    private fun refreshNestedRepoExclusions(gitDir: File, root: File) {
        val nested = (root.listFiles() ?: emptyArray())
            .filter { it.isDirectory && File(it, ".git").exists() }
            .map { it.name + "/" }
            .toSet()
        if (nested.isEmpty()) return
        val exclude = File(File(gitDir, "info"), "exclude")
        exclude.parentFile.mkdirs()
        val existing = if (exclude.exists()) {
            exclude.readLines(StandardCharsets.UTF_8).map { it.trim() }.toSet()
        } else emptySet()
        val additions = nested.filterNot { it in existing }
        if (additions.isEmpty()) return // 幂等：已存在的条目不再重复追加
        exclude.appendText(additions.sorted().joinToString("\n", postfix = "\n"), StandardCharsets.UTF_8)
    }

    /** 记录一次快照失败摘要，按 gitDir 隔离；只取 stderr 首行，避免整段日志污染 status 输出。 */
    private fun recordSnapshotError(gitDir: File, operation: String, result: GitExecutionResult) {
        val firstLine = result.stderr.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            ?: "<no stderr>"
        lastErrors[gitDir.absolutePath] = "${Instant.now()} $operation ${result.exitCode} $firstLine"
    }

    private suspend fun autoPruneAfterCommit(root: File, gitDir: File) {
        val now = nowMillis()
        commitsSincePrune++
        if (commitsSincePrune < pruneEveryNCommits && now - lastPruneMillis < pruneIntervalMillis) return
        commitsSincePrune = 0
        lastPruneMillis = now
        try {
            prune(projectIdOf(gitDir), root.absolutePath)
        } catch (t: Throwable) {
            DebugLog.error("Shadow", "Auto prune failed for ${gitDir.absolutePath}: ${t.message}", t)
        } finally {
            pruneObserver()
        }
    }

    private fun projectIdOf(gitDir: File): String =
        gitDir.parentFile?.parentFile?.name?.takeIf { it.isNotBlank() } ?: UNKNOWN_PROJECT_ID

    /** 从最旧到最新读 (hash, commit epoch seconds, subject)；线性历史，root 恒为第一条。 */
    private suspend fun commitHistory(root: File, gitDir: File): List<CommitEntry> {
        val out = checkGit(root, shadowArgs(
            gitDir, root, "log", "--reverse", "--format=%H%x09%ct%x09%s"
        )).stdoutString
        return out.lines().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size == 3 && parts[0].isNotBlank()) {
                CommitEntry(parts[0], parts[1].toLongOrNull() ?: 0L, parts[2])
            } else null
        }
    }

    /**
     * 用 commit-tree 复用保留提交的 tree、重建父链：根提交 hash 不变（无需 commit-tree），
     * 后续提交以新 hash 落盘。update-ref 后 reflog 过期 + gc 回收被丢弃的对象。
     */
    private suspend fun rewriteHistory(root: File, gitDir: File, kept: List<CommitEntry>) {
        var parent: String? = null
        kept.forEachIndexed { index, entry ->
            parent = if (index == 0) {
                entry.hash
            } else {
                val tree = checkGit(root, shadowArgs(gitDir, root, "rev-parse", "${entry.hash}^{tree}"))
                    .stdoutString.trim()
                val args = buildList {
                    addAll(shadowArgs(gitDir, root, "commit-tree", tree))
                    add("-p")
                    add(parent!!)
                    add("-m")
                    add(entry.subject)
                }
                checkGit(root, args).stdoutString.trim()
            }
        }
        val head = parent ?: return
        checkGit(root, shadowArgs(gitDir, root, "update-ref", "HEAD", head))
        checkGit(root, shadowArgs(gitDir, root, "reflog", "expire", "--expire=now", "--all"))
        checkGit(root, shadowArgs(gitDir, root, "gc", "--prune=now"))
        dirSizeCache.remove(gitDir.absolutePath)
    }

    /** shadow.git 松散/打包对象总量；5 秒内复用缓存，避免重复递归扫描。 */
    private fun measuredSize(gitDir: File): Long {
        val now = nowMillis()
        val cached = dirSizeCache[gitDir.absolutePath]
        if (cached != null && now - cached.first in 0..DIR_SIZE_CACHE_MILLIS) return cached.second
        val size = gitDir.walkTopDown().filter { it.isFile }.map { it.length() }.sum()
        dirSizeCache[gitDir.absolutePath] = now to size
        return size
    }

    private fun requireValidProjectId(projectId: String) {
        if (projectId.isBlank() || projectId == "." || projectId == ".." ||
            projectId.contains('/') || projectId.contains('\\')
        ) {
            throw MederiValidationException("Invalid projectId for shadow repo: $projectId")
        }
    }

    private fun findRepo(root: File): File? {
        knownRepos[root.absolutePath]?.let { return it }
        val suffix = sha256Hex(root.canonicalPath).take(16)
        val candidates = (shadowRoot.listFiles() ?: emptyArray())
            .filter { it.isDirectory }
            .map { File(File(it, suffix), SHADOW_GIT_DIR_NAME) }
            .filter { it.exists() }
            .sortedBy { it.absolutePath }
        if (candidates.size > 1) {
            throw MederiValidationException(
                "Multiple shadow repos match workDir ${root.absolutePath}: " +
                    candidates.joinToString(", ") { it.absolutePath } + "; call ensureRepo to select one"
            )
        }
        return candidates.firstOrNull()?.also { knownRepos[root.absolutePath] = it }
    }

    private fun repoFor(root: File): File = findRepo(root)
        ?: throw MederiValidationException(
            "Shadow repo is not initialized for workDir ${root.absolutePath}; call ensureRepo first"
        )

    private fun safeTarget(root: File, path: String): File {
        if (path.isBlank() || File(path).isAbsolute) {
            throw MederiValidationException("Invalid shadow restore path: $path")
        }
        val target = File(root, path).canonicalFile
        val rootPath = root.toPath()
        val targetPath = target.toPath()
        if (target == root || !targetPath.startsWith(rootPath)) {
            throw MederiValidationException("Shadow restore path escapes work tree: $path")
        }
        return target
    }

    private fun requireCommit(commit: String) {
        if (commit.isBlank() || commit.startsWith("-")) {
            throw MederiValidationException("Invalid shadow commit reference: $commit")
        }
    }

    private fun shadowArgs(gitDir: File, root: File, vararg args: String): List<String> =
        shadowArgs(gitDir, root, args.asList())

    private fun shadowArgs(gitDir: File, root: File, args: List<String>): List<String> =
        listOf("--git-dir=${gitDir.absolutePath}", "--work-tree=${root.absolutePath}") + args

    /** errCtx 非空时（ensureRepo / commitTurn 的快照路径）在抛出前记录该仓的失败摘要。 */
    private suspend fun checkGit(
        root: File,
        args: List<String>,
        errCtx: Pair<File, String>? = null,
    ): GitExecutionResult {
        val result = git.runGit(root.absolutePath, args)
        if (result.exitCode != 0) {
            if (errCtx != null) recordSnapshotError(errCtx.first, errCtx.second, result)
            throwGitFailure(result, root, args)
        }
        return result
    }

    private fun throwGitFailure(result: GitExecutionResult, root: File, args: List<String>): Nothing {
        throw MederiWorkspaceException(
            code = WorkspaceErrorCode.IO_ERROR,
            message = "Shadow git command failed in ${root.absolutePath} (exit ${result.exitCode}): " +
                "${result.stderr}\ncommand: ${args.joinToString(" ")}",
        )
    }

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val SHADOW_GIT_DIR_NAME = "shadow.git"
        val SHADOW_IDENTITY_NAME: String get() = MederiIdentity.PRODUCT_NAME + "-shadow"
        const val SHADOW_IDENTITY_EMAIL = "shadow@mederi.local"
        const val BASELINE_MESSAGE = "[baseline] initial snapshot"
        const val UNKNOWN_PROJECT_ID = "unknown"
        const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000
        const val SECONDS_PER_DAY = MILLIS_PER_DAY / 1000
        const val DIR_SIZE_CACHE_MILLIS = 5_000L
        // 默认值由用户拍板：14 天 / 2000 条 / 2GB。
        const val DEFAULT_RETENTION_DAYS = 14
        const val DEFAULT_MAX_COMMITS = 2000
        const val DEFAULT_MAX_BYTES = 2L * 1024 * 1024 * 1024
    }

    private data class CommitEntry(val hash: String, val committedAt: Long, val subject: String)
}
