package xyz.mederi.ui.aeroui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.components.ArAssistantBubble
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * assistant 消息 footer 元数据行验收：
 * - 新消息：供应商名 · 模型名 · 时间（供应商名来自 ChatMessage.providerName）；
 * - 旧历史没有供应商名：退回模型名 · 时间，不出现空分隔。
 */
@OptIn(ExperimentalTestApi::class)
class ArAssistantBubbleMetaTest {

    @Test
    fun metaLineShowsProviderThenModelAndFallsBackForLegacyMessages() = withChineseLocale {
        runDesktopComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArAssistantBubble(
                        msg = ArMessageItem(
                            id = "a1",
                            isUser = false,
                            authorName = "GPT-5.2",
                            providerName = "OpenAI",
                            content = "结论正文",
                            timestamp = "10:24",
                        )
                    )
                }
            }
            onNodeWithText("OpenAI · GPT-5.2 · 10:24").assertExists()
            capture("assistant-meta-with-provider.png")
        }

        runDesktopComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArAssistantBubble(
                        msg = ArMessageItem(
                            id = "a2",
                            isUser = false,
                            authorName = "GPT-5.2",
                            content = "旧回复",
                            timestamp = "10:24",
                        )
                    )
                }
            }
            onNodeWithText("GPT-5.2 · 10:24").assertExists()
        }
    }

    private inline fun withChineseLocale(block: () -> Unit) {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(locale)
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        val dir = File("build/reports/arui-assistant-meta").apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "PNG", File(dir, name))
    }
}
