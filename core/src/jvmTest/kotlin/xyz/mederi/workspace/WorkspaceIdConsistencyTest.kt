package xyz.mederi.workspace

import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Project
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus

/**
 * ws_local_ ID 一致性守卫 + 真 core 集成测试。
 *
 * 生产源码只允许在 WorkspaceIds 单一分配点拼接 LOCAL 工作区 ID；
 * 截断口径与全 ID 口径并存会让同一项目产生两个 LOCAL 工作区，旧会话惰性绑定随即失配。
 */
class WorkspaceIdConsistencyTest {

    @Test
    fun wsid_single_source() {
        val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        var matches = 0
        val violations = mutableListOf<String>()
        for (relDir in listOf("core/src/commonMain", "core/src/jvmMain")) {
            val root = File(repo, relDir)
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".kt") }
                .filterNot { it.name == "WorkspaceIds.kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { index, line ->
                        if (line.contains("\"ws_local_\"")) {
                            matches++
                            violations += "${file.relativeTo(repo).path}:${index + 1}: $line"
                        }
                    }
                }
        }
        assertEquals(0, matches, "生产源码不得散拼 ws_local_ ID，须统一调用 WorkspaceIds.localId：\n" + violations.joinToString("\n"))
        val idFull = WorkspaceIds.localId("proj_9e793a1a")
        assertEquals("ws_local_proj_9e793a1a", idFull)
        println("ACCEPTANCE_JSON:{\"wsid_single_source\":\"matches=$matches|idFull=$idFull\"}")
    }

    @Test
    fun wsid_resolver_consistency(): Unit = runBlocking {
        val repo = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val parent = File(repo, "temp/wsid-consistency").apply { mkdirs() }
        val root = Files.createTempDirectory(parent.toPath(), "case-").toFile().canonicalFile
        try {
            val mederi = Mederi.create {
                configDir = File(root, "runtime").path
                workingDirectory = File(root, "work").path
            }
            try {
                val projectDir = File(root, "repo").apply { mkdirs() }
                git(projectDir, "init")
                File(projectDir, "README.md").writeText("wsid fixture")
                git(projectDir, "add", "README.md")
                git(projectDir, "commit", "-m", "init")

                val projectId = "proj_abcdefghijklmnopqrstuvwx" // 24 字符，超过旧口径的 16 字符截断点
                val now = Instant.now().toString()
                mederi.workspaceManager.projectStore!!.save(
                    Project(
                        id = projectId,
                        name = "Long ID Project",
                        directory = projectDir.absolutePath,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                val localWs = mederi.workspaceManager.createWorkspace(
                    projectId = projectId,
                    sourceRepoRoot = projectDir.absolutePath,
                    selection = WorkspaceSelection(kind = WorkspaceKind.LOCAL)
                )
                assertEquals(WorkspaceIds.localId(projectId), localWs.id)
                assertEquals(WorkspaceState.READY, localWs.state)

                val sessionStore = mederi.sessionStore!!
                sessionStore.insert(
                    Session(
                        id = "sess_wsid_legacy",
                        projectId = projectId,
                        title = "Legacy unbound session",
                        status = SessionStatus.IDLE,
                        agentMode = AgentMode.AUTONOMOUS,
                        aiModel = null,
                        reasoningLevel = null,
                        createdAt = now,
                        updatedAt = now,
                        workspaceId = null
                    )
                )

                val resolver = ExecutionWorkspaceResolver(
                    workspaceStore = mederi.workspaceManager.workspaceStore,
                    projectStore = mederi.workspaceManager.projectStore,
                    sessionStore = sessionStore
                )
                val resolved = resolver.resolve("sess_wsid_legacy")
                assertEquals(localWs.id, resolved.workspaceId, "惰性绑定必须命中既有全 ID LOCAL 工作区")
                assertEquals(
                    WorkspaceState.READY,
                    mederi.workspaceManager.workspaceStore.getWorkspace(resolved.workspaceId)?.state
                )
                println("ACCEPTANCE_JSON:{\"wsid_resolver_consistency\":\"resolved=true|state=READY\"}")
            } finally {
                mederi.sandboxManager.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private fun git(dir: File, vararg args: String) {
        val process = ProcessBuilder(listOf("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid") + args)
            .directory(dir).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { output }
    }
}
