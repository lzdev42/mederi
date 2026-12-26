package xyz.mederi.tools.background

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.tools.background.BackgroundTaskManager.BackgroundTaskStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackgroundOutputCapTest {
    /** 契约观测值落盘：主代理验收命令直接读取该文件作为机器可比对的标量。 */
    private fun writeObservation(capturedLength: Int) {
        File("build/contract-observations-background.json")
            .writeText("""{"background_output_capped":$capturedLength}""")
    }

    @Test
    fun commandOutputIsCappedAtFourMiBAndStreamIsDrained() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val manager = BackgroundTaskManager(scope)
        val command = "yes x | head -c 5000000"
        val process = ProcessBuilder("sh", "-c", command).start()
        val terminal = CompletableDeferred<Unit>()
        try {
            val taskId = manager.trackCommand("output-cap-test", process, command, ".", 60)
            // COMPLETED 任务会从 tasks 移除，但持有的 entry 引用在 job 完成后仍可读取。
            val entry = manager.listForSession("output-cap-test").single()
            assertTrue(manager.attachTerminalHook(taskId) { terminal.complete(Unit) })
            withTimeout(60_000) { terminal.await() }

            val output = checkNotNull(entry.output)
            assertTrue(
                output.length in 4194000..4200000,
                "expected ~4 MiB captured output, got ${output.length} chars",
            )
            // 读取循环必须继续 drain 到流尾，进程才能正常退出；提前停止读取会导致管道阻塞/进程被杀。
            assertEquals(BackgroundTaskStatus.COMPLETED, entry.status)
            assertEquals(0, entry.exitCode)
            writeObservation(output.length)
        } finally {
            scope.cancel()
            process.destroyForcibly()
            process.waitFor()
        }
    }
}
