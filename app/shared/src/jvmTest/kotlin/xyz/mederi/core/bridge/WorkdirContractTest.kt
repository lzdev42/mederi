package xyz.mederi.core.bridge

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST4：AiCore 工作目录契约观测（契约 → MederiAiCore 桥）。
 *
 * 真实 MederiAiCore + 临时 user.home/configDir，断言后写入
 * `app/shared/build/workdir-contract-observations.json`（UTF-8、键值全字符串），
 * 与 [xyz.mederi.server.WorkdirRouteTest] 同写一份，供父代理按固定期望值验收。
 */
class WorkdirContractTest {

    companion object {
        // JUnit 每用例新建实例：观测表类级共享；同时合并另一测试类已落档的键。
        private val observationFile = File("build/workdir-contract-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), observationFile.readText(Charsets.UTF_8))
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
    fun observeEmitsPersistedDefault() = runBlocking {
        val root = Files.createTempDirectory("st4-workdir-contract").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val core = MederiAiCore(File(root, "config").path, disableStartupNetwork = true)
            try {
                core.initialize().getOrThrow()
                val first = basename(core.observeWorkingDirectory().first())
                assertEquals(MederiIdentity.displayName, first)
                record("OBSERVE_EMITS_PERSISTED", first)
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    @Test
    fun setThenObservePersistsAcrossRestart() = runBlocking {
        val root = Files.createTempDirectory("st4-workdir-set").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val configDir = File(root, "config")
            val target = File(root, "ws-x")

            val firstBasename: String
            val firstCore = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                firstCore.initialize().getOrThrow()
                firstCore.setWorkingDirectory(target.path).getOrThrow()
                firstBasename = basename(firstCore.observeWorkingDirectory().first())
            } finally {
                firstCore.shutdown()
            }

            // 同 configDir 重开 = 重启：当前值必须仍由 settings 键回填。
            val secondBasename: String
            val secondCore = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                secondCore.initialize().getOrThrow()
                secondBasename = basename(secondCore.observeWorkingDirectory().first())
            } finally {
                secondCore.shutdown()
            }

            assertEquals("ws-x/ws-x", "$firstBasename/$secondBasename")
            record("SET_THEN_OBSERVE", "$firstBasename/$secondBasename")
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    @Test
    fun bridgeExposesRuntimePathsWithoutContract() = runBlocking {
        val root = Files.createTempDirectory("st4-workdir-paths").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val core = MederiAiCore(File(root, "config").path, disableStartupNetwork = true)
            try {
                core.initialize().getOrThrow()
                val paths = requireNotNull(core.runtimePaths)
                assertEquals(File(home, MederiIdentity.displayName).absolutePath, paths.workingRoot.absolutePath)
                val browser = paths.browserDir.relativeTo(paths.workingRoot).path.replace(File.separatorChar, '/')
                assertEquals("browser", browser)
                record("BRIDGE_RUNTIME_PATHS", browser)
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
