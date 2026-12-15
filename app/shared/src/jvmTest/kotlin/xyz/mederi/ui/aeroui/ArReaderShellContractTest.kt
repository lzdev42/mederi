package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.ui.aeroui.components.ArReaderDialog
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderShell
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test

/**
 * 阅读外壳契约：模态正文 / 抽屉覆盖页面 / 计划全文 / 行内汇报 / 关闭 / 重试 / 双壳截图。
 * 观测写 app/shared/build/arui-reader-shells-observations.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderShellContractTest {

    private companion object {
        const val REPORT_MD = "# 验收报告\n\n- 用例 A"
        const val PLAN_MD = "# 计划全文\n\n- 子任务 1"
        const val INLINE_MD = "# 卡片汇报"
        const val SHOT_MD = "# 验收报告\n\n- 用例 A\n- 用例 B"

        val observationFile = File("build/arui-reader-shells-observations.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            val payload = buildJsonObject { observations.forEach { (name, value) -> put(name, value) } }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }

        fun reportRequest() = ArReaderRequest.PlanReport(
            projectId = "ws1",
            planId = "plan-1",
            sessionId = "sess-1",
            title = "验收报告",
        )

        fun reader(
            request: ArReaderRequest,
            shell: ArReaderShell = ArReaderShell.MODAL,
            markdown: String,
            error: String? = null,
            missing: Boolean = false,
        ) = ArReaderUiState(
            request = request,
            shell = shell,
            loading = false,
            markdown = markdown,
            error = error,
            missing = missing,
        )

        fun ComposeUiTest.hasText(text: String): Boolean =
            onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

        fun ComposeUiTest.waitForText(text: String): Boolean = runCatching {
            waitUntil(timeoutMillis = 10_000) { hasText(text) }
        }.isSuccess
    }

    @Test
    fun modalRendersReportTitleAndBody() {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderDialog(reader(reportRequest(), markdown = REPORT_MD), {}, {})
                    }
                }
            }
            val rendered = runCatching {
                waitForText("验收报告") && hasText("用例 A")
            }.getOrDefault(false)
            record("MODAL_RENDERS", if (rendered) "1" else "0")
        }
    }

    @Test
    fun drawerRendersOverExistingPage() {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(900.dp, 700.dp).background(LocalArColors.current.bgBase)) {
                        Box(Modifier.fillMaxSize().testTag("fake-page")) { Text("背景页面") }
                        ArReaderDrawer(
                            reader = reader(reportRequest(), ArReaderShell.DRAWER, REPORT_MD),
                            onClose = {},
                            onRetry = {},
                        )
                    }
                }
            }
            val bothPresent = runCatching {
                waitForText("用例 A")
                onNodeWithTag("ar-reader-drawer").fetchSemanticsNode()
                onNodeWithTag("fake-page").fetchSemanticsNode()
                onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodesWithTag("fake-page").fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
            record("DRAWER_OVER_PAGE", if (bothPresent) "1" else "0")
        }
    }

    @Test
    fun planDocumentFullMarkdownRenders() {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderDialog(
                            reader = reader(
                                ArReaderRequest.PlanDocument(
                                    projectId = "ws1",
                                    planId = "plan-1",
                                    sessionId = "sess-1",
                                    title = "计划全文",
                                ),
                                markdown = PLAN_MD,
                            ),
                            onClose = {},
                            onRetry = {},
                        )
                    }
                }
            }
            val rendered = runCatching {
                waitForText("计划全文") && hasText("子任务 1")
            }.getOrDefault(false)
            record("PLAN_FULL_MD", if (rendered) "1" else "0")
        }
    }

    @Test
    fun inlineReportMarkdownRenders() {
        val state = ArWorkspaceReducer.reduce(
            ArWorkspaceUiState(currentWorkspace = ArWorkspaceItem(id = "ws1", name = "项目", path = "/tmp/ws1")),
            ArWorkspaceIntent.OpenReader(
                ArReaderRequest.Inline(id = "card-1", title = "卡片汇报", markdown = INLINE_MD),
                ArReaderShell.MODAL,
            ),
        ).reader
        check(state?.loading == false && state?.markdown == INLINE_MD)
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderDialog(state, {}, {})
                    }
                }
            }
            record("INLINE_REPORT_MD", if (runCatching { waitForText("卡片汇报") }.getOrDefault(false)) "1" else "0")
        }
    }

    @Test
    fun closeReaderClearsShellNodes() {
        val current = mutableStateOf<ArReaderUiState?>(reader(reportRequest(), markdown = REPORT_MD))
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        current.value?.let { ArReaderDialog(it, { current.value = null }, {}) }
                    }
                }
            }
            onNodeWithTag("ar-reader-dialog").fetchSemanticsNode()
            runOnIdle { current.value = null }
            waitForIdle()
            val remaining = onAllNodesWithTag("ar-reader-dialog").fetchSemanticsNodes().size +
                onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().size +
                onAllNodesWithTag("ar-reader-content").fetchSemanticsNodes().size
            record("CLOSE_CLEARS", remaining.toString())
        }
    }

    @Test
    fun retryReaderFiresCallbackAndReducerClearsError() {
        val request = reportRequest()
        val base = ArWorkspaceUiState(
            currentWorkspace = ArWorkspaceItem(id = "ws1", name = "项目", path = "/tmp/ws1"),
        )
        val failed = ArWorkspaceReducer.reduce(base, ArWorkspaceIntent.OpenReader(request, ArReaderShell.MODAL))
            .let { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ReaderFailed(request, "boom")) }
        check(failed.reader?.error == "boom")
        val retried = ArWorkspaceReducer.reduce(failed, ArWorkspaceIntent.RetryReader)
        check(retried.reader?.loading == true && retried.reader?.error == null)
        // 陈旧回包（别的 key）不得覆盖当前阅读态
        val stale = ArWorkspaceReducer.reduce(
            retried,
            ArWorkspaceIntent.ReaderLoaded(
                ArReaderRequest.Inline(id = "other", title = "陈旧", markdown = "wrong"),
                "wrong",
            ),
        )
        check(stale.reader?.markdown == null)

        var retries = 0
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderDialog(failed.reader, {}, { retries++ })
                    }
                }
            }
            val clicked = runCatching {
                onNodeWithTag("ar-reader-retry").performClick()
                waitForIdle()
            }.isSuccess
            record("RETRY_REFETCH", if (clicked) retries.toString() else "0")
        }
    }

    @Test
    fun captureBothShellScreenshots() {
        val modalShot = runCatching {
            var saved = false
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(900.dp, 700.dp)) {
                            ArReaderDialog(reader(reportRequest(), markdown = SHOT_MD), {}, {})
                        }
                    }
                }
                waitForText("用例 A")
                val shot = File("build/reports/arui-reader", "shell-modal.png")
                    .apply { parentFile?.mkdirs() }
                ImageIO.write(
                    onNodeWithTag("ar-reader-dialog").captureToImage().toAwtImage(),
                    "png",
                    shot,
                )
                saved = shot.exists()
            }
            saved
        }.getOrDefault(false)

        val drawerShot = runCatching {
            var saved = false
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(900.dp, 700.dp)) {
                            ArReaderDrawer(
                                reader = reader(reportRequest(), ArReaderShell.DRAWER, SHOT_MD),
                                onClose = {},
                                onRetry = {},
                            )
                        }
                    }
                }
                waitForText("用例 A")
                val shot = File("build/reports/arui-reader", "shell-drawer.png")
                    .apply { parentFile?.mkdirs() }
                ImageIO.write(
                    onNodeWithTag("ar-reader-drawer").captureToImage().toAwtImage(),
                    "png",
                    shot,
                )
                saved = shot.exists()
            }
            saved
        }.getOrDefault(false)

        record("SHELL_SHOT", if (modalShot && drawerShot) "1" else "0")
    }
}
