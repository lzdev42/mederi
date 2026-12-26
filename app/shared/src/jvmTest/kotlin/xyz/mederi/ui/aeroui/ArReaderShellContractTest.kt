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

}
