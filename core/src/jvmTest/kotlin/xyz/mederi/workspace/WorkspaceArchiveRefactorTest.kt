package xyz.mederi.workspace

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import xyz.mederi.store.sqlite.SqliteWorkspaceStore

/**
 * 归档语义重构验收：Session 归档与 Worktree 回收分离，删除假 ARCHIVE/RESTORE 流水。
 */
class WorkspaceArchiveRefactorTest {

    private fun fixture(block: suspend (File) -> Unit): Unit = runBlocking {
        val repository = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val scratch = File(repository, "temp/workspace-archive-refactor-tests").apply { mkdirs() }
        val root = Files.createTempDirectory(scratch.toPath(), "case-").toFile().canonicalFile
        try { block(root) } finally { root.deleteRecursively() }
    }

    private fun runGit(dir: File, vararg args: String): String {
        val pb = ProcessBuilder("git", *args)
        pb.directory(dir)
        pb.environment()["GIT_AUTHOR_NAME"] = "Test User"
        pb.environment()["GIT_AUTHOR_EMAIL"] = "test@example.com"
        pb.environment()["GIT_COMMITTER_NAME"] = "Test User"
        pb.environment()["GIT_COMMITTER_EMAIL"] = "test@example.com"
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        val err = p.errorStream.bufferedReader().readText()
        val exit = p.waitFor()
        if (exit != 0) error("git ${args.joinToString(" ")} failed ($exit): $err")
        return out.trim()
    }

    private fun sampleSession(id: String, projectId: String, wsId: String? = null): Session = Session(
        id = id,
        projectId = projectId,
        title = "Archive Refactor Test",
        status = SessionStatus.IDLE,
        agentMode = AgentMode.AUTONOMOUS,
        aiModel = null,
        reasoningLevel = null,
        workspaceId = wsId,
        createdAt = Instant.now().toString(),
        updatedAt = Instant.now().toString()
    )

    /** 真 core：临时目录 SQLite driver + 真 git 仓库。 */
    private suspend fun <T> withRealCore(baseDir: File, block: suspend (ManagerFixture) -> T): T {
        val dbFile = File(baseDir, "data.db")
        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val sessionStore = SqliteSessionStore(db)
        val workspaceStore = SqliteWorkspaceStore(db)
        val historyStore = SqliteHistoryStore(db)
        val worktreesRoot = File(baseDir, "worktrees").apply { mkdirs() }.absolutePath
        val snapshotsRoot = File(baseDir, "snapshots").apply { mkdirs() }.absolutePath
        val manager = WorkspaceManager(
            workspaceStore = workspaceStore,
            sessionStore = sessionStore,
            historyStore = historyStore,
            worktreesRoot = worktreesRoot,
            snapshotsRoot = snapshotsRoot
        )
        return try {
            block(ManagerFixture(manager, workspaceStore, sessionStore))
        } finally {
            db.drainAndClose(5000)
            driver.close()
        }
    }

    private data class ManagerFixture(
        val manager: WorkspaceManager,
        val workspaceStore: SqliteWorkspaceStore,
        val sessionStore: SqliteSessionStore
    )

    private fun createGitRepo(baseDir: File): File = File(baseDir, "src-repo").apply { mkdirs() }.also { repo ->
        runGit(repo, "init")
        File(repo, "README.md").writeText("Archive Refactor Base")
        runGit(repo, "add", "README.md")
        runGit(repo, "commit", "-m", "Initial")
    }

    @Test
    fun core_archive_local_pure(): Unit = fixture { tempFolder ->
        val srcRepo = createGitRepo(tempFolder)
        withRealCore(tempFolder) { (manager, wsStore, sessStore) ->
            val projectId = "proj_local_pure"
            val localWs = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.LOCAL)
            )
            val sessA = sampleSession("sess_a", projectId, localWs.id)
            val sessB = sampleSession("sess_b", projectId, localWs.id)
            sessStore.insert(sessA)
            sessStore.insert(sessB)
            sessStore.updateWorkspaceBinding(sessA.id, localWs.id, null)
            sessStore.updateWorkspaceBinding(sessB.id, localWs.id, null)

            manager.setConversationArchived(sessA.id, true, "req-1")

            assertNotNull(sessStore.get(sessA.id)?.archivedAt)
            assertNull(sessStore.get(sessB.id)?.archivedAt)
            assertEquals(WorkspaceState.READY, wsStore.getWorkspace(localWs.id)?.state)
            assertEquals(0, wsStore.listOperations(projectId).count { it.kind == WorkspaceOperationKind.ARCHIVE })
            println("ACCEPTANCE_JSON: {\"core_archive_local_pure\":\"archivedAt=set|workspaceState=READY|ops=0\"}")
        }
    }

    @Test
    fun core_unarchive_no_fake_op(): Unit = fixture { tempFolder ->
        val srcRepo = createGitRepo(tempFolder)
        withRealCore(tempFolder) { (manager, wsStore, sessStore) ->
            val projectId = "proj_unarchive"
            val localWs = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.LOCAL)
            )
            val sessA = sampleSession("sess_a", projectId, localWs.id)
            sessStore.insert(sessA)
            sessStore.updateWorkspaceBinding(sessA.id, localWs.id, null)

            manager.setConversationArchived(sessA.id, true, "req-1")
            manager.setConversationArchived(sessA.id, false, "req-2")

            assertNull(sessStore.get(sessA.id)?.archivedAt)
            assertEquals(0, wsStore.listOperations(projectId).count { it.kind == WorkspaceOperationKind.ARCHIVE })
            println("ACCEPTANCE_JSON: {\"core_unarchive_no_fake_op\":\"ops=0|unarchivedAt=null\"}")
        }
    }

    @Test
    fun core_archive_managed_cascade(): Unit = fixture { tempFolder ->
        val srcRepo = createGitRepo(tempFolder)
        withRealCore(tempFolder) { (manager, wsStore, sessStore) ->
            val projectId = "proj_managed_cascade"

            val sessX = sampleSession("sess_x", projectId)
            sessStore.insert(sessX)
            val wsX = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE),
                sessionId = sessX.id
            )
            assertEquals(WorkspaceOperationState.SUCCEEDED, manager.prepareWorkspace(wsX.id, srcRepo.absolutePath, "req_prep_x").state)

            manager.setConversationArchived(sessX.id, true, "req_x")
            assertNotNull(sessStore.get(sessX.id)?.archivedAt)
            assertEquals(WorkspaceState.ARCHIVED, wsStore.getWorkspace(wsX.id)?.state)

            val wsShared = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE)
            )
            assertEquals(WorkspaceOperationState.SUCCEEDED, manager.prepareWorkspace(wsShared.id, srcRepo.absolutePath, "req_prep_shared").state)
            val sessY = sampleSession("sess_y", projectId, wsShared.id)
            val sessZ = sampleSession("sess_z", projectId, wsShared.id)
            sessStore.insert(sessY)
            sessStore.insert(sessZ)
            sessStore.updateWorkspaceBinding(sessY.id, wsShared.id, wsShared.id)
            sessStore.updateWorkspaceBinding(sessZ.id, wsShared.id, wsShared.id)

            manager.setConversationArchived(sessY.id, true, "req_y")
            assertNotNull(sessStore.get(sessY.id)?.archivedAt)
            assertNull(sessStore.get(sessZ.id)?.archivedAt)
            assertEquals(WorkspaceState.READY, wsStore.getWorkspace(wsShared.id)?.state)

            println("ACCEPTANCE_JSON: {\"core_archive_managed_cascade\":\"soloCascade=ARCHIVED|sharedKept=READY\"}")
        }
    }

    @Test
    fun core_quota_keeps_session_visible(): Unit = fixture { tempFolder ->
        val srcRepo = createGitRepo(tempFolder)
        withRealCore(tempFolder) { (manager, wsStore, sessStore) ->
            val projectId = "proj_quota_visible"
            val sessA = sampleSession("sess_q1", projectId)
            val sessB = sampleSession("sess_q2", projectId)
            sessStore.insert(sessA)
            sessStore.insert(sessB)

            val wsA = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE),
                sessionId = sessA.id
            )
            assertEquals(WorkspaceOperationState.SUCCEEDED, manager.prepareWorkspace(wsA.id, srcRepo.absolutePath, "req_prep_q1").state)
            val wsB = manager.createWorkspace(
                projectId = projectId,
                sourceRepoRoot = srcRepo.absolutePath,
                selection = WorkspaceSelection(kind = WorkspaceKind.MANAGED_WORKTREE),
                sessionId = sessB.id
            )
            assertEquals(WorkspaceOperationState.SUCCEEDED, manager.prepareWorkspace(wsB.id, srcRepo.absolutePath, "req_prep_q2").state)

            val settings = manager.getWorktreeSettings()
            manager.updateWorktreeSettings(settings.copy(maxManagedWorktrees = 1, automaticCleanup = true))
            val ops = manager.enforceQuota(projectId)
            assertEquals(1, ops.size)
            val archivedWs = wsStore.getWorkspace(ops[0].workspaceId)!!
            assertEquals(WorkspaceState.ARCHIVED, archivedWs.state)
            val boundSession = assertNotNull(archivedWs.associatedSessionId?.let { sessStore.get(it) })
            assertNull(boundSession.archivedAt, "quota 回收后绑定会话仍留在活跃列表")

            println("ACCEPTANCE_JSON: {\"core_quota_keeps_session_visible\":\"sessionArchivedAt=null|worktreeState=ARCHIVED\"}")
        }
    }
}
