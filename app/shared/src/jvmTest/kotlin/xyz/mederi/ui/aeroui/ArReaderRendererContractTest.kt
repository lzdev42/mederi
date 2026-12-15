package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import javax.imageio.ImageIO
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.ui.aeroui.components.ArReaderContent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test

/**
 * 唯一阅读渲染件契约：正文/加载/错误重试/长文档/截图五个观测键。
 * 观测写 app/shared/build/arui-reader-renderer-observations.json（Gradle Test 的 cwd 是 app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderRendererContractTest {

    private companion object {
        const val ROOT_TAG = "ar-reader-content"
        const val SAMPLE_MARKDOWN = "# 验收报告\n\n- 用例 A\n- 用例 B\n\n```\ncheck\n```"
        val observationFile = File("build/arui-reader-renderer-observations.json")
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
    }

    private fun renderTest(markdown: String?, block: androidx.compose.ui.test.ComposeUiTest.() -> Unit) {
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderContent(markdown = markdown, contentKey = "renderer", modifier = Modifier.fillMaxSize())
                    }
                }
            }
            waitForIdle()
            block()
        }
    }

    /** 标题与列表块都进入语义树（Markdown 解析在后台完成，需等待）。 */
    @Test
    fun renderMarkdownHeadingAndList() {
        renderTest(SAMPLE_MARKDOWN) {
            val rendered = runCatching {
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("验收报告", substring = true).fetchSemanticsNodes().isNotEmpty() &&
                        onAllNodesWithText("用例 A", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                true
            }.getOrDefault(false)
            record("RENDER_MD_HEADING", if (rendered) "1" else "0")
        }
    }

    /** 加载态节点计数。 */
    @Test
    fun renderLoadingState() {
        renderTest(null) {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderContent(markdown = null, loading = true, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            waitForIdle()
            val count = runCatching {
                onAllNodesWithTag("ar-reader-loading").fetchSemanticsNodes().size
            }.getOrDefault(0)
            record("RENDER_LOADING", count.toString())
        }
    }

    /** 失败态点击重试确实回调一次。 */
    @Test
    fun renderErrorRetryClick() {
        var retries = 0
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(640.dp, 480.dp)) {
                        ArReaderContent(
                            markdown = null,
                            error = "boom",
                            onRetry = { retries++ },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            waitForIdle()
            val clicked = runCatching {
                onNodeWithTag("ar-reader-retry").performClick()
                waitForIdle()
            }.isSuccess
            record("RENDER_ERROR_RETRY", if (clicked) retries.toString() else "0")
        }
    }

    /** 300 行长文档：首标题先可见，滚动到底后末标题也能从语义树定位（虚拟化下不要求同时可见）。 */
    @Test
    fun renderLongDocumentHeadings() {
        val longMarkdown = buildString {
            append("# 开始\n")
            repeat(298) { append("第 ${it + 1} 行正文内容\n") }
            append("# 结束")
        }
        renderTest(longMarkdown) {
            val rendered = runCatching {
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("开始", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                val startFound = onAllNodesWithText("开始", substring = true).fetchSemanticsNodes().isNotEmpty()
                repeat(40) {
                    onNodeWithTag(ROOT_TAG).performTouchInput {
                        swipe(center + Offset(0f, 180f), center - Offset(0f, 180f))
                    }
                    waitForIdle()
                }
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("结束", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                startFound && onAllNodesWithText("结束", substring = true).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
            record("RENDER_LONG_DOC", if (rendered) "1" else "0")
        }
    }

    /** 正文截图：标题 / 列表 / 代码块同屏。 */
    @Test
    fun captureRendererScreenshot() {
        renderTest(SAMPLE_MARKDOWN) {
            val shot = runCatching {
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithText("验收报告", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                val screenshot = File("build/reports/arui-reader", "renderer.png")
                    .apply { parentFile?.mkdirs() }
                ImageIO.write(
                    onNodeWithTag(ROOT_TAG).captureToImage().toAwtImage(),
                    "png",
                    screenshot,
                )
                if (screenshot.exists()) "1" else "0"
            }.getOrDefault("0")
            record("RENDER_SHOT", shot)
        }
    }
}
