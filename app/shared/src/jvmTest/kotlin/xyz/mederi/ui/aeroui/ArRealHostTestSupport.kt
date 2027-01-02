package xyz.mederi.ui.aeroui

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.ArRepository
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/**
 * ST2 UI 测试宿主：真实 [MederiAiCore] + 临时 `user.home` / configDir（装配照抄 WorkdirContractTest）。
 *
 * 复活的 aeroui 测试一律跑真 core 契约，不重建演示数据层；所有落盘路径都在临时目录内，
 * 关闭时恢复系统属性与日志目录并删除临时目录。
 */
internal class ArRealHost private constructor(
    val root: File,
    val core: MederiAiCore,
    private val previousHome: String?,
    private val previousLogDirectory: File?,
) {
    companion object {
        suspend fun create(): ArRealHost {
            val root = Files.createTempDirectory("st2-arui-realhost").toFile()
            val previousHome = System.getProperty("user.home")
            val previousLogDirectory = DebugLog.logDirectory
            return try {
                val home = File(root, "home").apply { mkdirs() }
                System.setProperty("user.home", home.absolutePath)
                // 关闭内置技能同步：真实宿主测试不出网。
                val core = MederiAiCore(
                    configDir = File(root, "config").path,
                    disableStartupNetwork = true,
                )
                try {
                    core.initialize().getOrThrow()
                    // 真宿主预置工作目录（助理主聊等惰性创建依赖它），全部落在临时根内。
                    core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()
                } catch (t: Throwable) {
                    core.shutdown()
                    throw t
                }
                ArRealHost(root, core, previousHome, previousLogDirectory)
            } catch (t: Throwable) {
                restore(previousHome, previousLogDirectory)
                root.deleteRecursively()
                throw t
            }
        }

        private fun restore(home: String?, logDirectory: File?) {
            DebugLog.logDirectory = logDirectory
            if (home == null) System.clearProperty("user.home") else System.setProperty("user.home", home)
        }
    }

    /** 真 core 项目（UI 工作区），目录落在临时根内。 */
    suspend fun createProject(name: String = "P"): String {
        val directory = File(root, "project-$name").apply { mkdirs() }
        return core.createProject(CreateProjectInput(name = name, directory = directory.path)).getOrThrow().id
    }

    suspend fun createConversation(projectId: String): String = core.createConversation(projectId, null).getOrThrow().id

    fun repository(preferences: ArAppPreferencesSource = MemoryArPreferences()): ArRepository =
        ArCoreRepository(core, preferences)

    fun close() {
        try {
            core.shutdown()
        } finally {
            restore(previousHome, previousLogDirectory)
            root.deleteRecursively()
        }
    }
}

internal suspend fun <T> withArRealHost(block: suspend (ArRealHost) -> T): T {
    val host = ArRealHost.create()
    try {
        return block(host)
    } finally {
        host.close()
    }
}

/** 设备级偏好是宿主能力，不是 UI 演示数据：测试用最小内存实现。 */
internal class MemoryArPreferences : ArAppPreferencesSource {
    private val _theme = MutableStateFlow(ArThemeMode.DARK)
    private val _language = MutableStateFlow("zh")
    private val _lastProjectId = MutableStateFlow<String?>(null)
    private val _lastSessionId = MutableStateFlow<String?>(null)
    private val _leftSidebarCollapsed = MutableStateFlow(false)
    private val _rightSidebarCollapsed = MutableStateFlow(false)
    override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
    override val language: StateFlow<String> = _language.asStateFlow()
    override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
    override val lastSessionId: StateFlow<String?> = _lastSessionId.asStateFlow()
    override val leftSidebarCollapsed: StateFlow<Boolean> = _leftSidebarCollapsed.asStateFlow()
    override val rightSidebarCollapsed: StateFlow<Boolean> = _rightSidebarCollapsed.asStateFlow()
    override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
    override suspend fun setLanguage(language: String) { _language.value = language }
    override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
    override suspend fun setLastSessionId(sessionId: String?) { _lastSessionId.value = sessionId }
    override suspend fun setLeftSidebarCollapsed(collapsed: Boolean) { _leftSidebarCollapsed.value = collapsed }
    override suspend fun setRightSidebarCollapsed(collapsed: Boolean) { _rightSidebarCollapsed.value = collapsed }
}
