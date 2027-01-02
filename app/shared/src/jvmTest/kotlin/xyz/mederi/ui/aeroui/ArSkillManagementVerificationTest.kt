package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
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
 * 截图导入已清理，仅保留技能管理交互与真 Core 落库断言。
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
                disableStartupNetwork = true,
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
                disableStartupNetwork = true,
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
    // 概览面板顶部新增项目头 + TASKS + 项目计划区，把技能行推出了测试窗口可视高度；
    // LazyColumn 虚拟化下未组合的行连语义节点都不存在（performScrollTo 找不到目标）。
    // size() 会被测试窗口的父约束截断，必须 requiredSize 强制加高让全部行进入组合；
    // 但 requiredSize 超过窗口（768dp）的部分会溢出到窗口外，弹窗锚点也跟着出窗导致
    // 鼠标点击越界，所以只用略高于窗口的高度（760dp）：既让技能行保持在组合内、
    // 又让弹窗锚点落在窗口内可点击。
    modifier: Modifier = Modifier.requiredSize(width = 480.dp, height = 760.dp),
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
