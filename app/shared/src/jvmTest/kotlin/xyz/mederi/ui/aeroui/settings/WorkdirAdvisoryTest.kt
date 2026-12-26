package xyz.mederi.ui.aeroui.settings

import java.io.File
import java.nio.file.Files
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_workdir_advisory_c_drive
import mederi.app.shared.generated.resources.ar_workdir_legacy_data_hint
import org.jetbrains.compose.resources.getString
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.AiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST5：工作目录警示纯函数 + 旧数据残留提示契约观测 + 提示区域截图。
 *
 * 观测写入 `app/shared/build/workdir-arui-observations.json`（UTF-8、键值全字符串），
 * 与 [xyz.mederi.ui.aeroui.data.ArWorkdirRealRepositoryTest] 同写一份。
 */
class WorkdirAdvisoryTest {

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

    @Test
    fun cDriveWarningDependsOnPlatformAndPath() {
        val observed = listOf(
            workingDirectoryAdvisory("C:\\Mederi", true),
            workingDirectoryAdvisory("~/Mederi", false),
        ).joinToString("/")

        assertEquals("WARN_C_DRIVE/NONE", observed)
        record("C_DRIVE_WARNING", observed)
    }

    @Test
    fun legacyDataDirectoryHintIsVisibleThroughContract() = runBlocking {
        val root = Files.createTempDirectory("st5-workdir-legacy-hint").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val configRoot = File(root, "config")
            File(configRoot, "data").mkdirs() // 旧单根布局残留：桥探测 configRoot 下 data/
            val core = MederiAiCore(configRoot.path)
            try {
                core.initialize().getOrThrow()
                val aiCore: AiCore = core
                val visible = aiCore.legacyDataDirectoryHint()
                val observed = if (visible) "legacy" else "none"

                assertEquals(true, visible)
                record("LEGACY_HINT_VISIBLE", observed)
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun advisoryUiShowsCDriveAndLegacyWarnings() = runComposeUiTest {
        val cDriveWarning = getString(Res.string.ar_workdir_advisory_c_drive)
        val legacyHint = getString(Res.string.ar_workdir_legacy_data_hint)
        setContent {
            ArTheme(ArThemeMode.LIGHT) {
                ArWorkingDirectoryHints(
                    path = """C:\Mederi""",
                    legacyDataDirectoryHint = true,
                    isWindows = true,
                    modifier = Modifier
                        .size(width = 520.dp, height = 180.dp)
                        .testTag("arui-workdir-hints"),
                )
            }
        }
        waitForIdle()
        onNodeWithText(cDriveWarning).assertExists()
        onNodeWithText(legacyHint).assertExists()

        val screenshot = File("build/reports/arui-workdir/workdir-advisory.png").apply { parentFile?.mkdirs() }
        ImageIO.write(
            onNodeWithTag("arui-workdir-hints").captureToImage().toAwtImage(),
            "png",
            screenshot,
        )
        assertTrue(screenshot.exists(), "提示区截图应落盘：${screenshot.absolutePath}")
    }
}
