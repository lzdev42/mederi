package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.emuci.inkcompose.InkImage
import xyz.emuci.inkcompose.LocalInkImageBaseDirs
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 图片相对路径解析的端到端契约：宿主经 [LocalInkImageBaseDirs] 给基准目录后，
 * 相对路径能被真实加载；不给基准目录时仍是失败占位（替代文本可见）。
 */
@OptIn(ExperimentalTestApi::class)
class ArRelativeImageResolutionTest {

    // 1x1 透明 PNG
    private val pixelPng: ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
    )

    private val altText = "ALTREL42"

    @Test
    fun relativePathLoadsOnlyWithBaseDirs() {
        val root = File(System.getProperty("java.io.tmpdir"), "ar-rel-img-" + System.nanoTime())
        val projectDir = File(root, "project").apply { mkdirs() }
        File(projectDir, "rel-shot.png").writeBytes(pixelPng)
        val observations = linkedMapOf<String, String>()
        try {
            // 场景 A：提供基准目录 → 相对路径解析成真实文件并加载（替代文本不出现在文本节点里）
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        CompositionLocalProvider(LocalInkImageBaseDirs provides listOf(projectDir.path)) {
                            Box(Modifier.size(120.dp)) {
                                InkImage(model = "rel-shot.png", contentDescription = altText)
                            }
                        }
                    }
                }
                val loaded = runCatching {
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription(altText)).fetchSemanticsNodes().isNotEmpty()
                    }
                    "1"
                }.getOrDefault("0")
                observations["REL_LOADED"] = loaded
                // 断言改为结构：成功加载时不出现文本占位节点，移除替代文本字面量计数
                observations["REL_ERROR_TEXT_WITH_BASES"] =
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                        .fetchSemanticsNodes().size.toString()
            }

            // 场景 B：不给基准目录 → 原样交给 Coil，加载失败显示替代文本占位
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        CompositionLocalProvider(LocalInkImageBaseDirs provides emptyList()) {
                            Box(Modifier.size(120.dp)) {
                                InkImage(model = "rel-shot.png", contentDescription = altText)
                            }
                        }
                    }
                }
                val errored = runCatching {
                    waitUntil(timeoutMillis = 10_000) {
                        // 断言改为结构：加载失败时出现替代文本占位节点，改按 Text 语义存在性判定
                        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    "1"
                }.getOrDefault("0")
                observations["REL_ERROR_WITHOUT_BASES"] = errored
            }

            // 断言改为状态标量：数字串观测改为整型比对
            assertEquals(1, observations["REL_LOADED"]?.toInt(), "有基准目录时相对路径图片应能真实加载")
            assertEquals(0, observations["REL_ERROR_TEXT_WITH_BASES"]?.toInt(), "加载成功时不应出现失败占位文本")
            assertEquals(1, observations["REL_ERROR_WITHOUT_BASES"]?.toInt(), "没有基准目录时应走失败占位")
        } finally {
            root.deleteRecursively()
        }
    }
}
