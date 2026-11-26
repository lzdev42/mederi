package xyz.mederi.ui.aeroui.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArRuntimeToolItem

@Immutable
data class ArRuntimeEnvironmentState(
    val tools: List<ArRuntimeToolItem> = emptyList(),
    val installStage: ArInstallStage = ArInstallStage.IDLE,
    val terminalLogs: List<String> = emptyList(),
    val isInstalling: Boolean = false,
)

/**
 * 运行时工具链检测与引导安装仓储契约。
 *
 * [API 标注] [Core不存在-新增] 当前 `AiCore` 无运行环境检测、依赖安装与安装终端日志接口，
 * 后续需在 `AiCore` 新增或由宿主环境能力提供。
 */
interface ArRuntimeRepository {
    fun observeRuntimeEnvironment(): Flow<ArRuntimeEnvironmentState>
    suspend fun checkRuntimeEnvironment(): Result<Unit>
    suspend fun startInstallRuntimeTools(): Result<Unit>
    suspend fun retryInstallRuntimeTools(): Result<Unit>
}
