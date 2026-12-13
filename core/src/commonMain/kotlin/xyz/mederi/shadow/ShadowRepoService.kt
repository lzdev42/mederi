package xyz.mederi.shadow

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.api.exception.MederiWorkspaceException
import xyz.mederi.config.MederiIdentity
import xyz.mederi.workspace.GitExecutionResult
import xyz.mederi.workspace.GitWorkspaceDriver
import xyz.mederi.workspace.WorkspaceErrorCode
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 零拷贝 git 影子仓库：用 `--git-dir=<shadow.git> --work-tree=<项目根>` 指向原工作树，
 * 不复制项目文件、不触碰项目自身的 `.git`。
 *
 * 影子仓库落在 `<shadowRoot>/<projectId>/<sha256(canonicalWorkDir) 前 16 hex>/shadow.git`。
 * 查询 API 仅传 workDir：优先使用本进程内 ensureRepo 记下的映射，冷启动时按目录 hash 扫描定位。
 */
class ShadowRepoService(private val shadowRoot: File) {

    private val git = GitWorkspaceDriver()
    private val repoLocks = ConcurrentHashMap<String, Mutex>()
    private val knownRepos = ConcurrentHashMap<String, File>()

    /** 仓路径解析：projectId 与 canonical 工作目录唯一决定一个影子 git 数据库。 */
    fun repoDir(projectId: String, workDirCanonical: String): File {
        if (projectId.isBlank() || projectId == "." || projectId == ".." ||
            projectId.contains('/') || projectId.contains('\\')
        ) {
            throw MederiValidationException("Invalid projectId for shadow repo: $projectId")
        }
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
                checkGit(root, listOf("init", "--bare", gitDir.absolutePath))

                // 每仓本地身份：不依赖调用者的全局 git config，也不把身份写进项目工作树。
                checkGit(root, shadowArgs(gitDir, root, "config", "user.name", SHADOW_IDENTITY_NAME))
                checkGit(root, shadowArgs(gitDir, root, "config", "user.email", SHADOW_IDENTITY_EMAIL))

                val exclude = File(File(gitDir, "info"), "exclude")
                exclude.parentFile.mkdirs()
                val exclusion = MederiIdentity.projectWorkdirName + "/"
                if (!exclude.exists()) {
                    exclude.writeText("$exclusion\n", StandardCharsets.UTF_8)
                } else if (exclude.readLines(StandardCharsets.UTF_8).none { it.trim() == exclusion }) {
                    exclude.appendText("$exclusion\n", StandardCharsets.UTF_8)
                }

                checkGit(root, shadowArgs(gitDir, root, "add", "-A"))
                val stagedArgs = shadowArgs(gitDir, root, "diff", "--cached", "--quiet")
                val staged = git.runGit(root.absolutePath, stagedArgs)
                if (staged.exitCode !in 0..1) throwGitFailure(staged, root, stagedArgs)
                // 空目录也要有 HEAD，后续 turn 提交和回滚才有基线可比。
                val commitArgs = buildList {
                    addAll(shadowArgs(gitDir, root, "commit"))
                    if (staged.exitCode == 0) add("--allow-empty")
                    add("-m")
                    add(BASELINE_MESSAGE)
                }
                checkGit(root, commitArgs)
            }
            knownRepos[root.absolutePath] = gitDir
            gitDir
        }
    }

    /** 提交一次 turn 的全量变更；无暂存变更时返回 null（不产生空提交）。 */
    suspend fun commitTurn(sessionId: String, role: String?, workDir: String): String? {
        val root = File(workDir).canonicalFile
        val gitDir = repoFor(root)
        return lockFor(gitDir).withLock {
            checkGit(root, shadowArgs(gitDir, root, "add", "-A"))
            val quietArgs = shadowArgs(gitDir, root, "diff", "--cached", "--quiet")
            val quiet = git.runGit(root.absolutePath, quietArgs)
            when (quiet.exitCode) {
                0 -> null
                1 -> {
                    val names = checkGit(root, shadowArgs(gitDir, root, "diff", "--cached", "--name-only"))
                        .stdoutString.lines().filter { it.isNotBlank() }
                    val listed = names.take(10).joinToString(", ") + if (names.size > 10) ", ..." else ""
                    val message = buildString {
                        append("[turn] ").append(sessionId)
                        if (!role.isNullOrBlank()) append(' ').append(role)
                        append(' ').append(names.size).append(" files: ").append(listed)
                    }
                    checkGit(root, shadowArgs(gitDir, root, "commit", "-m", message))
                    checkGit(root, shadowArgs(gitDir, root, "rev-parse", "HEAD")).stdoutString.trim()
                }
                else -> throwGitFailure(quiet, root, quietArgs)
            }
        }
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
        return buildString {
            appendLine("shadow repo: initialized")
            appendLine("shadow.git: ${gitDir.absolutePath}")
            appendLine("HEAD: $headHash")
            appendLine("uncommitted files: $changed")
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

    private suspend fun checkGit(root: File, args: List<String>): GitExecutionResult {
        val result = git.runGit(root.absolutePath, args)
        if (result.exitCode != 0) throwGitFailure(result, root, args)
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
    }
}
