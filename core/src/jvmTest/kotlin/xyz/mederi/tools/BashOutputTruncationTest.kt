package xyz.mederi.tools

import kotlinx.coroutines.runBlocking
import java.io.File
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
        // sandbox=null 时 prepareCommand 回退到 CommandSandbox(allowedDirectories, emptyList())，
        // 默认沙箱模式下经 OS 沙箱包装执行；本命令只读 /dev/zero 并写 stdout，受限策略允许。
        val shell = ShellTools(listOf(System.getProperty("java.io.tmpdir")))
        val result = shell.runCommand("""head -c 200000 /dev/zero | tr '\0' 'x'""")
        val output = result.output

        assertTrue(
            output.length in 64000..65600,
            "expected output truncated to ~64k chars, got ${output.length}",
        )
        assertTrue(output.contains("truncated"), "expected truncation note in output tail")
        assertTrue(output.contains("chars omitted"), "expected omitted char count in note")

        writeObservation(output.length, output.contains("truncated"))
    }
}
