package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.ui.aeroui.ArDemoFixtures
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArToolInstallStatus

/**
 * 假运行时环境检查与工具安装仓储（替代 ViewModel 内硬编码 delay）。
 */
internal class ArFakeRuntimeRepository : ArRuntimeRepository {
    private val lock = Mutex()
    private val state = MutableStateFlow(
        ArRuntimeEnvironmentState(
            tools = ArDemoFixtures.sampleRuntimeTools,
            installStage = ArInstallStage.IDLE,
            terminalLogs = listOf("[env] 初始化就绪：检测到 2 项缺失工具（Node.js, uv）"),
            isInstalling = false,
        )
    )

    override fun observeRuntimeEnvironment(): Flow<ArRuntimeEnvironmentState> = state.asStateFlow()

    override suspend fun checkRuntimeEnvironment(): Result<Unit> = lock.withLock {
        runCatching {
            state.update { current ->
                val missing = current.tools.filter { it.status != ArToolInstallStatus.READY }
                val logLine = if (missing.isEmpty()) {
                    "[check] 所有运行时工具链已就绪"
                } else {
                    "[check] 缺失工具: ${missing.joinToString { it.name }}"
                }
                current.copy(
                    installStage = if (missing.isEmpty()) ArInstallStage.READY else ArInstallStage.IDLE,
                    terminalLogs = (current.terminalLogs + logLine).takeLast(60),
                )
            }
        }
    }

    override suspend fun startInstallRuntimeTools(): Result<Unit> = lock.withLock {
        runCatching {
            state.update { current ->
                current.copy(
                    isInstalling = true,
                    installStage = ArInstallStage.DOWNLOADING,
                    tools = current.tools.map { tool ->
                        if (tool.status == ArToolInstallStatus.READY) tool
                        else tool.copy(status = ArToolInstallStatus.INSTALLING)
                    },
                    terminalLogs = (current.terminalLogs + "[install] 开始下载缺失工具链安装包...").takeLast(60),
                )
            }
            delay(350)
            state.update { current ->
                current.copy(
                    installStage = ArInstallStage.INSTALLING,
                    terminalLogs = (current.terminalLogs + "[install] 正在配置 Node.js 22.11.0 与 uv 0.5.2...").takeLast(60),
                )
            }
            delay(350)
            state.update { current ->
                current.copy(
                    installStage = ArInstallStage.CHECKING,
                    terminalLogs = (current.terminalLogs + "[check] 校验 PATH 与命令行可执行性...").takeLast(60),
                )
            }
            delay(250)
            state.update { current ->
                current.copy(
                    isInstalling = false,
                    installStage = ArInstallStage.READY,
                    tools = current.tools.map { it.copy(status = ArToolInstallStatus.READY) },
                    terminalLogs = (current.terminalLogs + "[done] 所有运行时工具安装并验证完成。").takeLast(60),
                )
            }
        }
    }

    override suspend fun retryInstallRuntimeTools(): Result<Unit> = startInstallRuntimeTools()
}
