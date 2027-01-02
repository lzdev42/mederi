package xyz.mederi.tools

import kotlinx.coroutines.runBlocking
import xyz.mederi.tools.sandbox.CommandSandbox
import xyz.mederi.tools.sandbox.ExecutionPermissionMode
import xyz.mederi.tools.sandbox.ExecutionPermissions
import xyz.mederi.tools.sandbox.SandboxManager
import xyz.mederi.tools.sandbox.SandboxSettings
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue

class BashOutputTruncationTest {
    /** 契约观测值落盘：主代理验收命令直接读取该文件作为机器可比对的标量。 */
    private fun writeObservation(bashTruncatesOversized: Int, bashTruncationNote: Boolean) {
        File("build/contract-observations-bash.json")
            .writeText("""{"bash_truncates_oversized":$bashTruncatesOversized,"bash_truncation_note":$bashTruncationNote}""")
    }

    @Test
    fun oversizedForegroundOutputIsTruncatedForContext() = runBlocking {
        val dir = createTempDirectory().toFile()
        try {
            // Windows 无受限命令沙箱：仅 FULL_ACCESS 授权可裸跑真实 shell；Unix 仍走默认 OS 沙箱。
            val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
            val permissions = if (isWindows) SandboxManager().apply {
                updateSettings("project", SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
            } else null
            val shell = ShellTools(
                listOf(dir.absolutePath),
                executionPermissions = permissions?.let {
                    ExecutionPermissions(it, listOf(dir.absolutePath), "session", projectId = "project")
                },
            )
            // 大输出由 JVM 写临时文件，再经当前平台 shell 回显，避免 Unix-only 管道。
            File(dir, "large-output.txt").writeText("x".repeat(200_000), Charsets.UTF_8)
            val command = if (isWindows && CommandSandbox(listOf(dir.absolutePath)).shell == "cmd") {
                "type large-output.txt"
            } else {
                "cat large-output.txt"
            }
            val result = shell.runCommand(command, cwd = dir.absolutePath)
            val output = result.output

            assertTrue(
                output.length in 64000..65600,
                "expected output truncated to ~64k chars, got ${output.length}",
            )
            assertTrue(output.contains("truncated"), "expected truncation note in output tail")
            assertTrue(output.contains("chars omitted"), "expected omitted char count in note")

            writeObservation(output.length, output.contains("truncated"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
