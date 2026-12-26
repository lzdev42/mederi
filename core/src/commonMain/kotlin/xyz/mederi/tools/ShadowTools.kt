package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import xyz.mederi.api.exception.MederiException
import xyz.mederi.api.exception.MederiWorkspaceException
import xyz.mederi.shadow.ShadowRepoService

/**
 * 影子仓库工具面：查询历史 / 差异 + 按提交恢复 + 重置影子仓历史，接在 ToolFactory 的角色裁剪之后。
 *
 * projectId 与 directories 由 ToolFactory 从当前会话隐式注入，不向模型暴露；工具自身不接受
 * workDir 参数——所有 service 调用都落在注入的项目目录上。多目录时逐目录执行，输出按目录分段。
 *
 * 错误处理照 KanbanTools 惯例：service 抛的 MederiException（校验/工作区错误）原文转成
 * "Error: ..." 返回给模型自行纠正，绝不把失败伪装成成功。
 */
class ShadowTools(
    private val service: ShadowRepoService,
    private val projectId: String,
    private val directories: List<String>,
) {

    @Serializable
    class StatusArgs

    inner class StatusTool : SimpleTool<StatusArgs>(
        argsType = typeToken<StatusArgs>(),
        name = ToolName.SHADOW_STATUS.value,
        description = "Read-only. Show the shadow git repo status of the current project for each project directory: whether it is initialized, the shadow.git path, the HEAD commit and the number of uncommitted files.",
    ) {
        override suspend fun execute(args: StatusArgs): String =
            forEachDirectory { dir -> service.status(dir) }
    }

    @Serializable
    class LogArgs(
        val n: Int = 20,
        val path: String? = null,
    )

    inner class LogTool : SimpleTool<LogArgs>(
        argsType = typeToken<LogArgs>(),
        name = ToolName.SHADOW_LOG.value,
        description = "Read-only. List recent commits in the project's shadow repo, one per line with short hash, ISO timestamp, message and changed file names. Optional n (default 20) limits the count and path filters commits touching a file. Use this to pick a commit for shadow_show or shadow_restore.",
    ) {
        override suspend fun execute(args: LogArgs): String =
            forEachDirectory { dir -> service.log(dir, args.n, args.path) }
    }

    @Serializable
    class ShowArgs(
        val commit: String,
        val path: String? = null,
    )

    inner class ShowTool : SimpleTool<ShowArgs>(
        argsType = typeToken<ShowArgs>(),
        name = ToolName.SHADOW_SHOW.value,
        description = "Read-only. Inspect a shadow repo commit: with no path it shows the commit summary with file statistics; with path it shows that file's content at the commit. The owning project directory is detected automatically — do not pass a work directory. Use shadow_log to find valid commit references.",
    ) {
        override suspend fun execute(args: ShowArgs): String {
            val commit = args.commit.trim()
            if (commit.isBlank()) return "Error: commit is required. Use shadow_log to find one."
            return forCommitOwner(commit) { dir -> service.show(dir, commit, args.path) }
        }
    }

    @Serializable
    class DiffArgs

    inner class DiffTool : SimpleTool<DiffArgs>(
        argsType = typeToken<DiffArgs>(),
        name = ToolName.SHADOW_DIFF.value,
        description = "Read-only. Show the project's uncommitted working-tree changes against HEAD in the shadow repo (unified diff, including staged changes).",
    ) {
        override suspend fun execute(args: DiffArgs): String =
            forEachDirectory { dir -> service.diff(dir) }
    }

    @Serializable
    class RestoreArgs(
        val commit: String,
        val paths: List<String>? = null,
    )

    inner class RestoreTool : SimpleTool<RestoreArgs>(
        argsType = typeToken<RestoreArgs>(),
        name = ToolName.SHADOW_RESTORE.value,
        description = "WRITE OPERATION — overwrites working-tree files. Restore files from a shadow commit into the current project, replacing their current contents; use shadow_diff first to preserve work you want to keep. commit is required; paths is an optional relative-path list (default: every file in the commit). The commit's owning directory is detected automatically; restore is rejected for invalid references, paths outside the work tree or uninitialized shadow repos.",
    ) {
        override suspend fun execute(args: RestoreArgs): String {
            val commit = args.commit.trim()
            if (commit.isBlank()) return "Error: commit is required. Use shadow_log to find one."
            return forCommitOwner(commit) { dir -> service.restore(dir, commit, args.paths) }
        }
    }

    @Serializable
    class ResetArgs

    inner class ResetTool : SimpleTool<ResetArgs>(
        argsType = typeToken<ResetArgs>(),
        name = ToolName.SHADOW_RESET.value,
        description = "WRITE OPERATION (shadow data only — never touches project files or the project's own .git). " +
            "Delete the shadow repo history for the current project directory. " +
            "Use when the history must be discarded (e.g. sensitive content was committed to the shadow repo). " +
            "After reset, a fresh baseline is created automatically at the start of the next turn. " +
            "Returns an honest not-initialized message when no shadow repo exists.",
    ) {
        override suspend fun execute(args: ResetArgs): String =
            forEachDirectory { dir ->
                if (service.reset(projectId, dir)) {
                    "deleted shadow repo for $dir"
                } else {
                    "no shadow repo initialized for $dir"
                }
            }
    }

    private suspend fun forEachDirectory(block: suspend (String) -> String): String {
        if (directories.isEmpty()) return noDirectoriesMessage()
        return sections(directories) { dir ->
            try {
                block(dir)
            } catch (e: MederiException) {
                "Error: ${e.message.orEmpty()}"
            }
        }
    }

    /**
     * commit 归属探测：service 未暴露 hasCommit，此处复用其只读 show(dir, commit) 作探测——
     * commit 不属于该仓时 git show 失败并抛 MederiWorkspaceException，记作"非归属目录"；
     * 只有探测通过的目录才执行 show/restore 本体，避免 restore 误写其它项目目录。
     * 全部未命中时把所有原始失败文案回给模型，不伪装成功。
     */
    private suspend fun forCommitOwner(commit: String, block: suspend (String) -> String): String {
        if (directories.isEmpty()) return noDirectoriesMessage()
        val owners = mutableListOf<String>()
        val misses = mutableListOf<String>()
        directories.forEach { dir ->
            try {
                service.show(dir, commit)
                owners += dir
            } catch (e: MederiWorkspaceException) {
                misses += "$dir: ${e.message.orEmpty()}"
            } catch (e: MederiException) {
                return "Error: ${e.message.orEmpty()}"
            }
        }
        if (owners.isEmpty()) {
            return "Error: shadow commit $commit was not found in any project directory. " +
                misses.joinToString("; ").ifBlank { "no shadow repo available" }
        }
        return sections(owners) { dir ->
            try {
                block(dir)
            } catch (e: MederiException) {
                "Error: ${e.message.orEmpty()}"
            }
        }
    }

    private suspend fun sections(dirs: List<String>, block: suspend (String) -> String): String =
        buildString {
            dirs.forEachIndexed { index, dir ->
                if (index > 0) appendLine()
                if (dirs.size > 1) appendLine("[directory: $dir]")
                append(block(dir).trimEnd())
            }
        }

    private fun noDirectoriesMessage(): String =
        "No project directories are configured for project $projectId; shadow repo tools have nothing to inspect."
}
