package xyz.mederi.config

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.debug.DebugLog
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.sqlite.SqliteSettingsStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ST3：双根 bootstrap 契约观测。
 *
 * 对 `Mederi.create` 的真实装配结果取值，断言后写入 `core/build/workdir-bootstrap-observations.json`
 * （UTF-8、键值全字符串），供父代理按固定期望值验收。
 */
class WorkdirBootstrapContractTest {

    companion object {
        // JUnit 每个用例新建测试实例：观测表必须是类级共享，否则后写的用例会覆盖前面已落档的键。
        private val observationFile = File("build/workdir-bootstrap-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                    Charsets.UTF_8,
                )
        }
    }

    private fun relativeTo(file: File, root: File): String =
        file.relativeTo(root).path.replace(File.separatorChar, '/')

    private fun close(mederi: Mederi) {
        mederi.dataDatabaseManager?.driver?.close()
    }

    @Test
    fun dataDbLivesUnderWorkingRootWhileConfigDbStays() {
        val config = Files.createTempDirectory("st3-config").toFile()
        val working = Files.createTempDirectory("st3-working").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val mederi = Mederi.create {
                configDir = config.absolutePath
                workingDirectory = working.absolutePath
            }
            try {
                val paths = requireNotNull(mederi.paths)
                val dataDb = relativeTo(paths.dataDatabaseFile, working)
                val configDb = relativeTo(paths.configDatabaseFile, config)
                assertEquals("data/data.db", dataDb)
                assertEquals("config.db", configDb)
                record("DATA_DB_LOCATION", dataDb)
                record("CONFIG_DB_STAYS", configDb)

                val relocated = listOf(paths.authDir, paths.debugDir, paths.planEvidenceDir)
                    .joinToString("|") { relativeTo(it, working) }
                assertEquals("auth|debug|plan-evidence", relocated)
                record("AUTH_DEBUG_EVIDENCE_RELOCATED", relocated)
            } finally {
                close(mederi)
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
        }
    }

    @Test
    fun defaultWorkingDirectoryIsBootstrappedAndPersisted() {
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        val home = Files.createTempDirectory("st3-home").toFile()
        val config = Files.createTempDirectory("st3-default-config").toFile()
        try {
            System.setProperty("user.home", home.absolutePath)
            val mederi = Mederi.create { configDir = config.absolutePath }
            try {
                val paths = requireNotNull(mederi.paths)
                assertEquals(File(home, MederiIdentity.displayName).absolutePath, paths.workingRoot.absolutePath)
                assertTrue(paths.workingRoot.isDirectory, "默认工作目录应自动建立")
            } finally {
                close(mederi)
            }

            // 直接读真实 config.db 经 SqliteSettingsStore 往返，验证键确已持久化（不是只在内存里）。
            val driver = JdbcSqliteDriver("jdbc:sqlite:${MederiPaths.configDatabaseFile(config).absolutePath}")
            try {
                val persisted = runBlocking {
                    SqliteSettingsStore(driver).get(ProjectManager.WORKING_DIRECTORY_KEY)
                }
                val basename = persisted?.let { File(it).name }.orEmpty()
                assertEquals(MederiIdentity.displayName, basename)
                record("DEFAULT_WORKDIR_AUTO", basename)
            } finally {
                driver.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
        }
    }

    @Test
    fun memoryModeLeavesPathsAbsent() {
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val mederi = Mederi.create {}
            assertNull(mederi.paths, "纯内存模式不得构造持久化路径注册表")
            record("MEMORY_MODE_UNCHANGED", "memory")
            close(mederi)
        } finally {
            DebugLog.logDirectory = previousLogDirectory
        }
    }
}
