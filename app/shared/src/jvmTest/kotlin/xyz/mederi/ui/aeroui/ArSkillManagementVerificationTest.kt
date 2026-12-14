package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ArUI 技能管理面观测：UI 交互回调经真 [ArCoreRepository] 落到真 Core。
 *
 * 观测写入 `app/shared/build/ar-skill-management-observations.json`（UTF-8、键值全字符串），
 * 安装只访问测试进程内的 [HttpServer]，官方 skill 同步以空来源清单关闭，不触外网。
 */
@OptIn(ExperimentalTestApi::class)
class ArSkillManagementVerificationTest {

    companion object {
        private val observationFile = File("build/ar-skill-management-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private const val SKILL_MD = "---\nname: csv-tool\ndescription: CSV tool\n---\n\n# csv-tool\n"

        private fun skillZip(): ByteArray {
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("csv-tool/SKILL.md"))
                zip.write(SKILL_MD.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            return bytes.toByteArray()
        }
    }

    @Test
    fun skillManagementPreviewScreenshot() {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        skills = listOf(
                            ArSkillItem("compose-skill", "Compose Multiplatform UI workflow", enabled = true, builtin = true),
                            ArSkillItem("csv-tool", "User installed CSV helper", enabled = true, builtin = false),
                            ArSkillItem("legacy-tool", "Disabled by user", enabled = false, builtin = false),
                        ),
                        modifier = Modifier.size(width = 480.dp, height = 1000.dp).testTag("arui-skill-preview"),
                    )
                }
            }
            waitForIdle()
            onNodeWithTag("ar_skill_toggle_csv-tool").performScrollTo()
            waitForIdle()
            val dir = File("build/reports/arui-skills").apply { mkdirs() }
            val out = File(dir, "overview-skills.png")
            ImageIO.write(onNodeWithTag("arui-skill-preview").captureToImage().toAwtImage(), "png", out)
        }
    }

    @Test
    fun builtinSkillHasNoTrashEntry() {
        var trashCount = -1
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        skills = listOf(ArSkillItem("builtin-tool", "", enabled = true, builtin = true)),
                    )
                }
            }
            waitForIdle()
            trashCount = onAllNodesWithTag("ar_skill_remove_builtin-tool").fetchSemanticsNodes().size
        }
        assertEquals(0, trashCount)
        record("ARUI_BUILTIN_TRASH_COUNT", trashCount.toString())
    }

    @Test
    fun toggleCallsCore() = runBlocking {
        val root = Files.createTempDirectory("ar-skill-management-toggle").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
            val core = MederiAiCore(
                configDir = File(root, "config").path,
                officialSkillSources = emptyList(),
            )
            try {
                core.initialize().getOrThrow()
                val working = File(root, "working").apply { mkdirs() }
                core.setWorkingDirectory(working.absolutePath).getOrThrow()
                File(File(working, "skills/csv-tool").apply { mkdirs() }, "SKILL.md")
                    .writeText(SKILL_MD, Charsets.UTF_8)

                val repository = ArCoreRepository(core, MemoryArPreferences())
                val skills = repository.observeSkills().first()
                assertEquals(1, skills.size)
                val captured = AtomicReference<Pair<String, Boolean>?>(null)
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            overviewPane(
                                skills = skills,
                                onSetSkillEnabled = { name, enabled -> captured.set(name to enabled) },
                            )
                        }
                    }
                    waitForIdle()
                    onNodeWithTag("ar_skill_toggle_csv-tool").performScrollTo().performClick()
                }

                val (name, enabled) = requireNotNull(captured.get())
                assertEquals("csv-tool", name)
                repository.setSkillEnabled(name, enabled).getOrThrow()
                val observedEnabled = core.listSkills().getOrThrow().first { it.name == name }.enabled
                assertEquals(false, observedEnabled)
                record("ARUI_TOGGLE_CALLS_CORE", observedEnabled.toString())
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
    fun installCallsCore() = runBlocking {
        val root = Files.createTempDirectory("ar-skill-management-install").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        var server: HttpServer? = null
        try {
            System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
            val zip = skillZip()
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/skill.zip") { exchange ->
                    exchange.responseHeaders.add("Content-Type", "application/zip")
                    exchange.sendResponseHeaders(200, zip.size.toLong())
                    exchange.responseBody.use { it.write(zip) }
                }
                start()
            }
            val url = "http://127.0.0.1:${server.address.port}/skill.zip"

            val core = MederiAiCore(
                configDir = File(root, "config").path,
                officialSkillSources = emptyList(),
            )
            try {
                core.initialize().getOrThrow()
                val working = File(root, "working").apply { mkdirs() }
                core.setWorkingDirectory(working.absolutePath).getOrThrow()
                val repository = ArCoreRepository(core, MemoryArPreferences())

                val capturedUrl = AtomicReference<String?>(null)
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            overviewPane(
                                skills = emptyList(),
                                onInstallSkill = { capturedUrl.set(it) },
                            )
                        }
                    }
                    waitForIdle()
                    onNodeWithTag("ar_skill_install").performScrollTo().performClick()
                    onNodeWithTag("ar_skill_install_url").performTextInput(url)
                    onNodeWithTag("ar_skill_install_confirm").performClick()
                }

                val submitted = requireNotNull(capturedUrl.get())
                assertEquals(url, submitted)
                repository.installSkill(submitted).getOrThrow()
                val installed = core.listSkills().getOrThrow().any { it.name == "csv-tool" }
                assertEquals(true, installed)
                record("ARUI_INSTALL_CALLS_CORE", installed.toString())
            } finally {
                core.shutdown()
            }
        } finally {
            server?.stop(0)
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    @Test
    fun disabledToggleIsOff() {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    overviewPane(
                        skills = listOf(ArSkillItem("disabled-tool", "", enabled = false, builtin = false)),
                    )
                }
            }
            waitForIdle()
            onNodeWithTag("ar_skill_toggle_disabled-tool").performScrollTo().assertIsOff()
        }
        record("ARUI_DISABLED_SWITCH_STATE", "false")
    }
}

/** 与 ArUiStateDefaultsContractTest 同口径的裸 pane 调用，仅技能区改为展开。 */
@Composable
private fun overviewPane(
    skills: List<ArSkillItem>,
    onSetSkillEnabled: (String, Boolean) -> Unit = { _, _ -> },
    onInstallSkill: (String) -> Unit = {},
    onRefreshSkills: () -> Unit = {},
    modifier: Modifier = Modifier.size(width = 480.dp, height = 1200.dp),
) {
    ArSessionOverviewPane(
        session = null,
        agentJobs = emptyList(),
        expandedRowId = "skill",
        usedTokens = -1L,
        maxTokens = -1L,
        thresholdPercent = 70,
        bgTasks = emptyList(),
        documents = emptyList(),
        todos = emptyList(),
        mcps = emptyList(),
        skills = skills,
        rawMessages = emptyList(),
        expandedRawSeqs = emptySet(),
        onToggleRow = {},
        onChangeThreshold = {},
        onOpenCompact = {},
        onToggleMcp = {},
        onRemoveSkill = {},
        onToggleRaw = {},
        onStopBgTask = {},
        onCancelAgentJob = {},
        onSelectDoc = {},
        onCollapse = {},
        onSetSkillEnabled = onSetSkillEnabled,
        onInstallSkill = onInstallSkill,
        onRefreshSkills = onRefreshSkills,
        modifier = modifier,
    )
}
