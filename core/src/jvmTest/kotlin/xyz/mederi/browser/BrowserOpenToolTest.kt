package xyz.mederi.browser

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.tools.ToolFactory
import xyz.mederi.tools.ToolName
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * browser action=OPEN 观测：http 放行发事件 / 本地路径转 file:// / 缺路径与非法 scheme 拒绝 /
 * EXECUTOR 自动化动作门禁 / 主代理与 EXECUTOR 提示词展示规则。
 *
 * 断言后写入 `core/build/browser-open-tool-observations.json`（UTF-8、键值全字符串），
 * 供采集器 scripts/browser_open_acceptance.py 按固定键采集。
 */
class BrowserOpenToolTest {

    @Test
    fun `browser open tool observations`() = runBlocking {
        val visibleSessionId = "visible_sess"

        // http：发 BROWSER_OPENED 事件到用户可见会话。
        val httpBus = MutableSharedFlow<MederiEvent>(replay = 16)
        val httpResult = BrowserTool(open = OpenBrowserTool(httpBus, visibleSessionId))
            .execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = "https://example.com"))
        val httpEvent = httpBus.replayCache.firstOrNull()
        val openHttpEmitsEvent = httpEvent?.type?.name ?: "missing"
        assertTrue(httpResult.contains("\"status\":\"OPENED\""), "OPEN 应返回 OPENED: $httpResult")
        assertEquals(visibleSessionId, httpEvent?.sessionId)
        assertEquals("https://example.com", httpEvent?.payload?.get("url"))

        // 本地绝对路径：转 file:// 绝对地址。
        val tempDir = Files.createTempDirectory("browser-open-tool").toFile()
        val openLocalFileConverted = try {
            val localFile = File(tempDir, "preview.html").apply { writeText("<html></html>", Charsets.UTF_8) }
            val fileBus = MutableSharedFlow<MederiEvent>(replay = 16)
            val fileResult = BrowserTool(open = OpenBrowserTool(fileBus, visibleSessionId))
                .execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = localFile.absolutePath))
            val resolved = fileBus.replayCache.firstOrNull()?.payload?.get("url").orEmpty()
            assertTrue(fileResult.contains("\"status\":\"OPENED\""), "本地文件 OPEN 应返回 OPENED: $fileResult")
            assertTrue(resolved.contains(localFile.name), "应解析到目标文件: $resolved")
            if (resolved.substringBefore(':') == "file") "1" else "0"
        } finally {
            tempDir.deleteRecursively()
        }

        // Windows 盘符路径：C: 不得被当作非法 scheme 拒绝，缺文件时应报 local file not found。
        val driveBus = MutableSharedFlow<MederiEvent>(replay = 16)
        val driveResult = BrowserTool(open = OpenBrowserTool(driveBus, visibleSessionId))
            .execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = "C:\\Users\\me\\missing.html"))
        val openDriveLetterNotSchemeRejected =
            if (driveResult.contains("local file not found") &&
                !driveResult.contains("only http/https URLs") &&
                driveBus.replayCache.isEmpty()
            ) "1" else "0"

        // 不存在的本地路径：返回 Error 且不发事件。
        val missingBus = MutableSharedFlow<MederiEvent>(replay = 16)
        val missingResult = BrowserTool(open = OpenBrowserTool(missingBus, visibleSessionId))
            .execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = "/nonexistent/path/definitely-missing.html"))
        val openMissingPathError =
            if (missingResult.startsWith("Error") && missingBus.replayCache.isEmpty()) "error" else "no-error"

        // 非法 scheme：拒绝且不发事件。
        val badSchemeBus = MutableSharedFlow<MederiEvent>(replay = 16)
        val badSchemeResult = BrowserTool(open = OpenBrowserTool(badSchemeBus, visibleSessionId))
            .execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = "javascript:alert(1)"))
        val openBadSchemeRejected =
            if (badSchemeResult.startsWith("Error") && badSchemeBus.replayCache.isEmpty()) "error" else "no-error"

        // EXECUTOR（allowTaskActions=false）：RUN 被门禁拒绝。
        val executorBus = MutableSharedFlow<MederiEvent>(replay = 16)
        val executorRunResult = BrowserTool(
            open = OpenBrowserTool(executorBus, visibleSessionId),
            allowTaskActions = false
        ).execute(BrowserArgs(action = BrowserTaskAction.RUN, task = "search"))
        val executorRunDenied = if (executorRunResult.startsWith("Error")) "error" else "no-error"

        // 提示词：主代理与 EXECUTOR 共用 RENDERING 展示规则。
        val promptKey = "action=OPEN, url="
        val mainPrompt = SystemPrompts.build(AgentMode.AUTONOMOUS)
        val executorPrompt = SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        val promptOpenRulePresent =
            "main=${if (mainPrompt.contains(promptKey)) "present" else "absent"}," +
                "executor=${if (executorPrompt.contains(promptKey)) "present" else "absent"}"

        val observations = buildJsonObject {
            put("open_http_emits_event", JsonPrimitive(openHttpEmitsEvent))
            put("open_local_file_converted", JsonPrimitive(openLocalFileConverted))
            put("open_drive_letter_not_scheme_rejected", JsonPrimitive(openDriveLetterNotSchemeRejected))
            put("open_missing_path_error", JsonPrimitive(openMissingPathError))
            put("open_bad_scheme_rejected", JsonPrimitive(openBadSchemeRejected))
            put("executor_run_denied", JsonPrimitive(executorRunDenied))
            put("prompt_open_rule_present", JsonPrimitive(promptOpenRulePresent))
        }
        File("build/browser-open-tool-observations.json").apply { parentFile?.mkdirs() }
            .writeText(Json.encodeToString(JsonObject.serializer(), observations), Charsets.UTF_8)

        assertEquals("BROWSER_OPENED", openHttpEmitsEvent)
        assertEquals("1", openLocalFileConverted)
        assertEquals("1", openDriveLetterNotSchemeRejected)
        assertEquals("error", openMissingPathError)
        assertEquals("error", openBadSchemeRejected)
        assertEquals("error", executorRunDenied)
        assertEquals("main=present,executor=present", promptOpenRulePresent)
    }

    /** ToolFactory 门禁与显示会话注入：EXECUTOR 仅 OPEN 且事件落在父会话；RESEARCHER/助理无 browser。 */
    @Test
    fun `toolFactory registers browser only for main and executor with display session`() = runBlocking {
        val bus = MutableSharedFlow<MederiEvent>(replay = 16)
        val service = object : BrowserTaskService {
            override fun runTask(task: String, aiModel: AIModel, reasoningLevel: ReasoningLevel, projectId: String, parentSessionId: String, browser: String?, apiKeyId: String?, recipe: BrowserRecipe?): String = "task_1"
            override fun taskStatus(taskId: String): String = "{}"
            override fun stopTask(taskId: String): String? = null
            override fun availableBrowsers(): List<String> = listOf("jcef")
            override fun defaultBrowser(): String? = "jcef"
            override suspend fun browserStatus(currentSessionId: String): String = "{}"
        }
        fun registry(role: SubagentRole?, assistant: Boolean = false, displaySessionId: String? = null) =
            ToolFactory.build(
                toolNames = ToolFactory.ALL_TOOL_NAMES,
                directories = listOf(System.getProperty("user.dir")),
                sessionId = "child_sess",
                historyStore = InMemoryHistoryStore(),
                eventBus = bus,
                modelContextWindow = null,
                newContextWindowFlag = AtomicBoolean(false),
                browserTaskService = service,
                aiModel = AIModel(id = "m", providerModelId = "m", name = "m"),
                reasoningLevel = ReasoningLevel.NONE,
                projectId = "p1",
                subagentRole = role,
                isAssistantSession = assistant,
                browserOpenDisplaySessionId = displaySessionId,
            )

        val executorRegistry = registry(SubagentRole.EXECUTOR, displaySessionId = "parent_sess")
        val executorBrowser = executorRegistry.tools.first { it.descriptor.name == ToolName.BROWSER.value } as BrowserTool
        assertTrue(executorBrowser.descriptor.description.contains("action=OPEN"))
        assertFalse(executorBrowser.descriptor.description.contains("action=RUN"))
        assertTrue(executorBrowser.execute(BrowserArgs(action = BrowserTaskAction.RUN, task = "search")).startsWith("Error"))
        executorBrowser.execute(BrowserArgs(action = BrowserTaskAction.OPEN, url = "https://example.com"))
        assertEquals("parent_sess", bus.replayCache.first().sessionId)

        assertFalse(registry(SubagentRole.RESEARCHER).tools.any { it.descriptor.name == ToolName.BROWSER.value })
        assertFalse(registry(null, assistant = true).tools.any { it.descriptor.name == ToolName.BROWSER.value })
        assertTrue(registry(null).tools.any { it.descriptor.name == ToolName.BROWSER.value })
    }
}
