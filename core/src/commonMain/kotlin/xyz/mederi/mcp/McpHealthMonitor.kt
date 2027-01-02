package xyz.mederi.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mederi.debug.DebugLog
import xyz.mederi.mcp.servers.McpServerManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * MCP 定时体检：周期内全量 verifyAll，结果与上轮不同才广播（steady-state 不吵）。
 * 新会话落库与调用连接失败两处调用 [resetAndRunNow]：立即全量体检并重置倒计时。
 * 周期可注入（测试用 200ms 级短周期；生产默认 10 分钟）。
 *
 * 体检只刷新 manager 状态缓存与广播结果变化，绝不调 clearUnavailable
 * （恢复只能手动重新检测）。
 */
class McpHealthMonitor(
    private val manager: McpServerManager,
    private val onEvent: suspend (serverName: String, change: String) -> Unit,
    private val period: Duration = 10.minutes,
    private val scope: CoroutineScope,
    /** 每轮体检开始时的钩子（契约测试计数用）。 */
    private val onCheck: () -> Unit = {},
) {
    private data class Snapshot(val ok: Boolean, val toolCount: Int?, val error: String?)

    /** CONFLATED 唤醒信号 + 单飞标志：体检期间多次 resetAndRunNow 合并为一次立即体检。 */
    private val wakeups = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    @Volatile
    private var resetRequested = false
    private var loopJob: Job? = null
    private var lastSnapshot: Map<String, Snapshot> = emptyMap()

    /** 启动周期循环；重复调用幂等。 */
    fun start() = synchronized(lock) { startLocked() }

    private fun startLocked() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                // 进入本轮前清掉遗留唤醒；本轮体检与触发它的 reset 对齐
                synchronized(lock) {
                    resetRequested = false
                    wakeups.tryReceive()
                }
                runCheck()
                // 体检期间到达的多次 reset 视为同一次触发，合并掉，避免重复全量体检
                synchronized(lock) {
                    if (resetRequested) {
                        resetRequested = false
                        wakeups.tryReceive()
                    }
                }
                // 等到下个周期，或被 resetAndRunNow 唤醒（唤醒后重置倒计时并立即进入下一轮）
                withTimeoutOrNull(period) { wakeups.receive() }
            }
        }
    }

    /** 取消当前 delay、立即全量体检并重置倒计时；并发触发合并。 */
    fun resetAndRunNow() = synchronized(lock) {
        resetRequested = true
        wakeups.trySend(Unit)
        if (loopJob?.isActive != true) startLocked()
    }

    /** 停止循环。 */
    fun stop() = synchronized(lock) {
        loopJob?.cancel()
        loopJob = null
        resetRequested = false
        wakeups.tryReceive()
    }

    /**
     * 单轮体检：verifyAll 自身已把结果写回 manager 状态缓存；
     * 仅当状态/工具数/错误与上轮不同时对变化的服务逐个广播 health。
     */
    suspend fun runCheck() {
        onCheck()
        val results = try {
            manager.verifyAll()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLog.error("McpHealthMonitor", "体检失败: ${e.message}", e)
            return
        }
        val current = results.mapValues { (_, result) ->
            Snapshot(result.ok, result.toolCount, result.error)
        }
        val changed = (current.keys + lastSnapshot.keys)
            .filter { current[it] != lastSnapshot[it] }
            .sorted()
        lastSnapshot = current
        for (name in changed) {
            onEvent(name, "health")
        }
    }
}
