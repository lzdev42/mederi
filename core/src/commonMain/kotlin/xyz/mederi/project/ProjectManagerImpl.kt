package xyz.mederi.project

import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.Project
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.ProjectStore
import xyz.mederi.store.SessionStore
import xyz.mederi.store.SettingsStore
import java.time.Instant
import java.util.UUID

/**
 * ProjectManager 默认实现。
 *
 * 持有 [ProjectStore]，并直接操作 [SessionStore] 和 [HistoryStore] 实现级联删除。
 *
 * @param projectStore 项目持久化存储。
 * @param sessionStore Session 存储（用于级联删除项目下的 Session）。
 * @param historyStore 对话历史存储（用于级联删除 Session 的历史）。
 * @param settingsStore 配置存储（读软件工作目录 [WORKING_DIRECTORY_KEY]，隐藏助理项目依赖它；null = 不可用助理项目）。
 * @param shadowRepoService 影子仓服务（删除项目时级联清理 `<shadowRoot>/<projectId>/`；null = 未装配影子仓）。
 */
class ProjectManagerImpl(
    private val projectStore: ProjectStore,
    private val sessionStore: SessionStore,
    private val historyStore: HistoryStore,
    private val diffStore: xyz.mederi.store.DiffStore? = null,
    private val modelRequestStore: xyz.mederi.store.ModelRequestStore? = null,
    private val settingsStore: SettingsStore? = null,
    private val shadowRepoService: xyz.mederi.shadow.ShadowRepoService? = null,
) : ProjectManager {

    override suspend fun list(): List<Project> = projectStore.list()

    override suspend fun get(id: String): Project? = projectStore.get(id)

    override suspend fun require(id: String): Project =
        get(id) ?: throw NoSuchElementException("Project not found: $id")

    override suspend fun create(name: String, directory: String): Project {
        require(directory.isNotBlank()) {
            "Project must have a directory"
        }
        val now = Instant.now().toString()
        val project = Project(
            id = "proj_${UUID.randomUUID().toString().take(8)}",
            name = name,
            directory = directory,
            createdAt = now,
            updatedAt = now
        )
        projectStore.save(project)

        // 计划不再投影到项目仓库：只确保项目目录本身可用，不建 .mederi/ 或 .mederi/plans。
        java.io.File(directory).mkdirs()

        return project
    }

    override suspend fun delete(id: String) {
        // 级联删除项目下的所有 Session 及历史与 Diff
        sessionStore.list().filter { it.projectId == id }.forEach { session ->
            sessionStore.delete(session.id)
            historyStore.delete(session.id)
            diffStore?.delete(session.id)
            modelRequestStore?.delete(session.id)
        }
        projectStore.delete(id)
        // 影子目录只是派生缓存：清理失败只记审计日志，项目行照删，主流程不阻断。
        try {
            shadowRepoService?.deleteProjectShadow(id)
        } catch (t: Throwable) {
            DebugLog.error("Project", "Shadow cleanup failed for project $id: ${t.message}", t)
        }
    }

    override suspend fun rename(id: String, name: String): Project {
        val existing = require(id)
        val updated = existing.copy(name = name, updatedAt = Instant.now().toString())
        projectStore.save(updated)
        return updated
    }

    override suspend fun getOrCreateAssistantProject(): Project? {
        val workingDirectory = settingsStore?.get(ProjectManager.WORKING_DIRECTORY_KEY) ?: return null
        if (workingDirectory.isBlank()) return null
        val assistantDir = java.io.File(workingDirectory, ProjectManager.ASSISTANT_PROJECT_DIR_NAME).absolutePath

        val existing = projectStore.get(ProjectManager.ASSISTANT_PROJECT_ID)
        if (existing != null) {
            // 目录漂移（工作目录变更未走 rebind 的兜底）：对齐到当前工作目录
            if (existing.directory != assistantDir) {
                val updated = existing.copy(directory = assistantDir, updatedAt = Instant.now().toString())
                projectStore.save(updated)
                return updated
            }
            return existing
        }

        // 固定 ID，不走 create() 的 proj_ 随机 ID
        val now = Instant.now().toString()
        val project = Project(
            id = ProjectManager.ASSISTANT_PROJECT_ID,
            name = "助理",
            directory = assistantDir,
            createdAt = now,
            updatedAt = now
        )
        java.io.File(assistantDir).mkdirs()
        projectStore.save(project)

        return project
    }

    override suspend fun rebindAssistantProject(newWorkingDirectory: String): Project? {
        require(newWorkingDirectory.isNotBlank()) { "Working directory must not be blank" }
        val assistantDir = java.io.File(newWorkingDirectory, ProjectManager.ASSISTANT_PROJECT_DIR_NAME).absolutePath
        val existing = projectStore.get(ProjectManager.ASSISTANT_PROJECT_ID) ?: return null
        if (existing.directory == assistantDir) return existing

        // ID / 会话 projectId 不动，只更新 directory
        val updated = existing.copy(directory = assistantDir, updatedAt = Instant.now().toString())
        java.io.File(assistantDir).mkdirs()
        projectStore.save(updated)
        return updated
    }
}
