package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import xyz.mederi.ui.aeroui.workspace.ArComposerClipboard
import xyz.mederi.ui.aeroui.workspace.ComposerPasteAction
import xyz.mederi.ui.aeroui.workspace.resolvePasteAction
import xyz.mederi.util.ClipboardImage
import xyz.mederi.util.PromptComposer
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * wasm 通道接线验证：图片/文本附件按钮的平台分派、paste 桥决策与默认「先剪贴板后通道」回落顺序。
 * jvm 上平台文件选择器通道恒空，因此本测试聚焦注入替身与纯决策逻辑，保证桌面行为零变化。
 */
@OptIn(ExperimentalTestApi::class)
class ArWasmComposerChannelTest {

    private fun testWorkspace() = ArWorkspaceItem(id = "w1", name = "Demo", path = "/tmp/demo")

    private fun imageOf(tag: String) = ClipboardImage(tag.toByteArray(), "image/png")

    private fun largeText(): String = (1..60).joinToString("\n") { "line $it" }

    private class TestClipboard(
        getImageAsync: suspend () -> ClipboardImage? = { null },
        getTextAsync: suspend () -> String? = { null },
        private val pickImages: suspend () -> List<ClipboardImage> = { emptyList() },
        private val pickText: suspend () -> String? = { null },
    ) : ArComposerClipboard(getImageAsync = getImageAsync, getTextAsync = getTextAsync) {
        override suspend fun pickImageFiles(): List<ClipboardImage> = pickImages()
        override suspend fun pickTextFile(): String? = pickText()
    }

    @Composable
    private fun composerWith(
        clipboard: ArComposerClipboard,
        onAttachImage: (ClipboardImage) -> Unit,
        onAttachPastedText: (String) -> Unit,
    ) {
        ArTheme(ArThemeMode.DARK) {
            ArChatComposer(
                workspace = testWorkspace(),
                currentBranch = "main",
                currentSandbox = "full",
                currentPlanApproval = "manual",
                currentModel = "m1",
                currentReasoning = "高",
                value = "",
                onValueChange = {},
                onSend = {},
                onWorkspaceChipClick = {},
                onBranchChipClick = {},
                onSelectSandbox = {},
                onSelectApproval = {},
                onConfirmModelReasoning = { _, _ -> },
                onAttachImage = onAttachImage,
                onAttachPastedText = onAttachPastedText,
                clipboard = clipboard,
            )
        }
    }

    /** 图片按钮：pickImageFiles 返回多张图 → 逐张上抛 onAttachImage。 */
    @Test
    fun imageButtonAttachesEveryPickedImage() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val picked = listOf(imageOf("a"), imageOf("b"))
        val attached = mutableListOf<ClipboardImage>()
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    composerWith(
                        clipboard = TestClipboard(pickImages = { picked }),
                        onAttachImage = { attached.add(it) },
                        onAttachPastedText = {},
                    )
                }
                onNode(hasContentDescription("添加图片附件")).performClick()
                waitUntil(timeoutMillis = 5_000) { attached.size == 2 }
                assertEquals(picked, attached)
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** 图片按钮：取消/无可用通道返回空列表 → 零回调、无异常。 */
    @Test
    fun imageButtonNoSelectionIsSilent() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var calls = 0
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    composerWith(
                        clipboard = TestClipboard(pickImages = { emptyList() }),
                        onAttachImage = { calls++ },
                        onAttachPastedText = {},
                    )
                }
                onNode(hasContentDescription("添加图片附件")).performClick()
                runOnIdle { assertEquals(0, calls) }
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** 回形针按钮：pickTextFile 返回长文本 → 上抛 onAttachPastedText。 */
    @Test
    fun textButtonAttachesPickedText() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val text = largeText()
        val attached = mutableListOf<String>()
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    composerWith(
                        clipboard = TestClipboard(pickText = { text }),
                        onAttachImage = {},
                        onAttachPastedText = { attached.add(it) },
                    )
                }
                onNode(hasContentDescription("添加文本附件")).performClick()
                waitUntil(timeoutMillis = 5_000) { attached.size == 1 }
                assertEquals(listOf(text), attached)
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** 回形针按钮：pickTextFile 返回 null（取消）→ 无动作。 */
    @Test
    fun textButtonNoSelectionIsSilent() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var calls = 0
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    composerWith(
                        clipboard = TestClipboard(pickText = { null }),
                        onAttachImage = {},
                        onAttachPastedText = { calls++ },
                    )
                }
                onNode(hasContentDescription("添加文本附件")).performClick()
                runOnIdle { assertEquals(0, calls) }
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** wasm paste 桥决策：图片优先于文本、长文本卡片化、短文本/空文本回落原生、回滚态一律不消费。 */
    @Test
    fun resolvePasteActionPrioritiesAndFallback() {
        val images = listOf(imageOf("p1"), imageOf("p2"))
        val longText = largeText()
        assertTrue(PromptComposer.isLargeText(longText))

        assertEquals(ComposerPasteAction.AttachImages(images), resolvePasteAction(images, longText, false))
        assertEquals(ComposerPasteAction.AttachText(longText), resolvePasteAction(emptyList(), longText, false))
        assertEquals(ComposerPasteAction.Fallback, resolvePasteAction(emptyList(), "short", false))
        assertEquals(ComposerPasteAction.Fallback, resolvePasteAction(emptyList(), "", false))
        assertEquals(ComposerPasteAction.Fallback, resolvePasteAction(emptyList(), null, false))
        assertEquals(ComposerPasteAction.Fallback, resolvePasteAction(images, longText, true))
        assertEquals(ComposerPasteAction.Fallback, resolvePasteAction(emptyList(), longText, true))
    }

    /** 默认实现回落顺序：先读剪贴板，剪贴板为空再落平台通道（jvm 通道空 → 静默空结果）。 */
    @Test
    fun defaultClipboardUsesClipboardBeforePlatformChannel() = runBlocking {
        val clipImage = imageOf("from-clipboard")
        val clipText = "clipboard text"
        val clipboardFirst = ArComposerClipboard(
            getImageAsync = { clipImage },
            getTextAsync = { clipText },
        )
        assertEquals(listOf(clipImage), clipboardFirst.pickImageFiles())
        assertEquals(clipText, clipboardFirst.pickTextFile())

        val empty = ArComposerClipboard()
        assertEquals(emptyList<ClipboardImage>(), empty.pickImageFiles())
        assertEquals(null, empty.pickTextFile())
    }
}
