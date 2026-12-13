package xyz.mederi.ui.aeroui.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST5：ArUI 工作目录域接真观测（ArSettingsRepository → ArCoreSettingsRepository → AiCore）。
 *
 * 注入临时 user.home/configDir 的真实 MederiAiCore，断言仓储 set 后经契约 observe 读回同一路径，
 * 观测写入 `app/shared/build/workdir-arui-observations.json`（UTF-8、键值全字符串）。
 */
class ArWorkdirRealRepositoryTest {

    companion object {
        private val observationFile = File("build/workdir-arui-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    private fun basename(path: String?): String = path?.let(::File)?.name.orEmpty()

    @Test
    fun arSettingsRepositorySetWritesCoreWorkingDirectory() = runBlocking {
        val root = Files.createTempDirectory("st5-workdir-arui-repo").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val core = MederiAiCore(File(root, "config").path)
            try {
                core.initialize().getOrThrow()
                val repository: ArSettingsRepository = ArCoreSettingsRepository(core, NoopPreferences())
                val target = File(root, "ws-arui")

                repository.setWorkingDirectory(target.path).getOrThrow()
                val observedBasename = basename(repository.observeWorkingDirectory().first())

                assertEquals("ws-arui", observedBasename)
                record("REPO_SET_WRITES_CORE", observedBasename)
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    /** 工作目录域不依赖设备偏好；用最小内存实现满足构造参数。 */
    private class NoopPreferences : ArAppPreferencesSource {
        private val _theme = MutableStateFlow(ArThemeMode.DARK)
        private val _language = MutableStateFlow("zh")
        private val _reducedMotion = MutableStateFlow(false)
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
        override val language: StateFlow<String> = _language.asStateFlow()
        override val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
        override suspend fun setLanguage(language: String) { _language.value = language }
        override suspend fun setReducedMotion(enabled: Boolean) { _reducedMotion.value = enabled }
        override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
    }
}
