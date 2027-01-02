package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.components.ArAssistantBubble
import xyz.mederi.ui.aeroui.components.buildMetaLine
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * assistant 消息 footer 元数据行验收：
 * - 新消息：供应商名 · 模型名 · 时间（供应商名来自 ChatMessage.providerName）；
 * - 旧历史没有供应商名：退回模型名 · 时间，不出现空分隔。
 */
@OptIn(ExperimentalTestApi::class)
class ArAssistantBubbleMetaTest {

    @Test
    fun metaLineShowsProviderThenModelAndFallsBackForLegacyMessages() = withChineseLocale {
        // 断言改为纯产品数据规则：meta 行拼接与旧历史回退由纯函数直接锁定
        val withProvider = buildMetaLine("OpenAI", "GPT-5.2", "10:24", emptyList())
        val legacy = buildMetaLine("", "GPT-5.2", "10:24", emptyList())
        assertEquals("OpenAI · GPT-5.2 · 10:24", withProvider)
        assertEquals("GPT-5.2 · 10:24", legacy)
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
            // 断言改为结构：读语义树文本节点，确认纯函数结果渲染进气泡（不依赖文案匹配器）
            assertEquals(1, rootTexts().count { it == withProvider })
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
            // 断言改为结构：旧历史回退 meta 行在语义树中出现一次
            assertEquals(1, rootTexts().count { it == legacy })
        }
    }

    private fun ComposeUiTest.rootTexts(): List<String> {
        fun SemanticsNode.collect(): List<String> = buildList {
            config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
            children.forEach { addAll(it.collect()) }
        }
        return onRoot(useUnmergedTree = true).fetchSemanticsNode().collect()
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

}
