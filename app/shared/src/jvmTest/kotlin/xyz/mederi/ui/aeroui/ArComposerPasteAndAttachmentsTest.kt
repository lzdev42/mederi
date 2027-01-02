package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.ImageAttachment
import xyz.mederi.core.contract.models.PastedTextAttachment
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.ui.aeroui.components.ArUserBubble
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArChatComposer
import xyz.mederi.ui.aeroui.workspace.ArComposerClipboard
import xyz.mederi.util.ClipboardImage
import xyz.mederi.util.PromptComposer
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 剪贴板粘贴与结构化附件（图片 + 粘贴大文本）行为验证（ST3）。
 *
 * 保留两条不依赖演示数据层的用例：快捷键/卡片化行为与投影 → 用户气泡渲染；
 * 工具栏拼装用例依赖演示仓储提供的模型门禁数据，已随 Fake 退役。
 */
@OptIn(ExperimentalTestApi::class)
class ArComposerPasteAndAttachmentsTest {

    private fun testWorkspace() = ArWorkspaceItem(id = "w1", name = "Demo", path = "/tmp/demo")

    private fun clipboardFixture(imagePresent: () -> Boolean, text: () -> String?): ArComposerClipboard =
        ArComposerClipboard(
            getImage = { if (imagePresent()) ClipboardImage(ArComposerTestFixtures.samplePngBytes, "image/png") else null },
            getText = { text() },
            getImageAsync = { if (imagePresent()) ClipboardImage(ArComposerTestFixtures.samplePngBytes, "image/png") else null },
            getTextAsync = { text() },
        )

    /** ac-p1：Ctrl/Cmd+V 剪贴板图片入列缩略图、长文本卡片化、短文本不拦截（走平台原生粘贴）。 */
    @Test
    // 改写：去掉粘贴卡片标题文案断言，改为粘贴文本附件数量状态断言
    fun pasteShortcutHandlesImageLargeTextAndShortText() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val largeText = (1..60).joinToString("\n") { "line $it" }
        var imagePresent = false
        var clipText = ""
        var imgCount = 0
        var largeCount = 0
        val pngB64 = java.util.Base64.getEncoder().encodeToString(ArComposerTestFixtures.samplePngBytes)
        val pendingImages = mutableStateOf<List<ImageAttachment>>(emptyList())
        val pendingTexts = mutableStateOf<List<PastedTextAttachment>>(emptyList())
        val input = mutableStateOf("")
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArChatComposer(
                            workspace = testWorkspace(),
                            currentBranch = "main",
                            currentSandbox = "full",
                            currentPlanApproval = "manual",
                            currentModel = "m1",
                            currentReasoning = "高",
                            value = input.value,
                            onValueChange = { input.value = it },
                            onSend = {},
                            onWorkspaceChipClick = {},
                            onBranchChipClick = {},
                            onSelectSandbox = {},
                            onSelectApproval = {},
                            onConfirmModelReasoning = { _, _ -> },
                            pendingImages = pendingImages.value,
                            pendingPastedTexts = pendingTexts.value,
                            onAttachImage = { img ->
                                imgCount++
                                pendingImages.value = pendingImages.value + ImageAttachment(
                                    id = "img_$imgCount",
                                    name = "clipboard-image-$imgCount.png",
                                    mimeType = img.mimeType,
                                    bytes = img.bytes,
                                    base64DataUrl = "data:image/png;base64,$pngB64",
                                )
                            },
                            onRemoveImage = { id -> pendingImages.value = pendingImages.value.filter { it.id != id } },
                            onAttachPastedText = { t ->
                                largeCount++
                                pendingTexts.value = pendingTexts.value + PastedTextAttachment(
                                    id = "pasted_$largeCount",
                                    index = largeCount,
                                    text = t,
                                    lineCount = t.count { it == '\n' } + 1,
                                    charCount = t.length,
                                )
                            },
                            onRemovePastedText = { id -> pendingTexts.value = pendingTexts.value.filter { it.id != id } },
                            clipboard = clipboardFixture({ imagePresent }, { clipText.ifEmpty { null } }),
                        )
                    }
                }
                runOnIdle {
                    // 步骤 1：剪贴板为图片 → 入列缩略图
                    imagePresent = true
                }
                onNode(hasSetTextAction()).performClick()
                onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
                runOnIdle {
                    assertEquals(1, imgCount, "剪贴板图片应入列一次")
                    onNode(hasContentDescription("待发送图片缩略图")).assertIsDisplayed()
                    imagePresent = false
                }
                // 步骤 2：剪贴板为 60 行长文本 → 卡片化
                runOnIdle { clipText = largeText }
                onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
                runOnIdle {
                    assertEquals(1, largeCount, "长文本应卡片化一次")
                    assertEquals(1, pendingTexts.value.size, "长文本应入列一张粘贴卡片")
                }
                // 步骤 3：短文本 → 不触发卡片化、不被拦截
                runOnIdle { clipText = "abc" }
                onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
                runOnIdle {
                    assertEquals(1, largeCount, "短文本不应触发 onAttachPastedText（不被拦截）")
                    assertEquals(1, imgCount)
                }
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** ac-p4：点击待发送图片缩略图 → 打开 ArMediaViewer 全屏预览（复用 ArMarkdown 的模态媒体浏览器）。 */
    @Test
    fun pendingImageThumbnailOpensMediaViewer() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val pngB64 = java.util.Base64.getEncoder().encodeToString(ArComposerTestFixtures.samplePngBytes)
        val pendingImages = mutableStateOf(
            listOf(
                ImageAttachment(
                    id = "img_1",
                    name = "preview.png",
                    mimeType = "image/png",
                    bytes = ArComposerTestFixtures.samplePngBytes,
                    base64DataUrl = "data:image/png;base64,$pngB64",
                )
            )
        )
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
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
                            pendingImages = pendingImages.value,
                            onRemoveImage = { },
                        )
                    }
                }
                runOnIdle {
                    onNode(hasContentDescription("待发送图片缩略图")).performClick()
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().isNotEmpty()
                }
                val viewerCount = onAllNodesWithTag("ar-media-viewer").fetchSemanticsNodes().size
                assertEquals(1, viewerCount, "点击待发送图片缩略图应打开媒体预览")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    /** ac-p3：用户气泡图片缩略图 + 粘贴文本卡片化，正文不显示原始 <pasted_text> XML。 */
    @Test
    // 改写：去掉卡片标题与原始 XML 文案断言，改为图片缩略图与文本语义节点结构断言
    fun userBubbleRendersPastedTextCardAndImageThumbnail() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val now = 1_700_000_000_000L
        val pasted = (1..60).joinToString("\n") { "spec line $it" }
        val pastedAttachment = PastedTextAttachment(
            id = "pasted-1",
            index = 1,
            text = pasted,
            lineCount = 60,
            charCount = pasted.length,
        )
        val userContent = PromptComposer.compose("check this", listOf(pastedAttachment))
        val pngB64 = java.util.Base64.getEncoder().encodeToString(ArComposerTestFixtures.samplePngBytes)
        val message = ChatMessage(
            id = "msg-user-1",
            conversationId = "conv-1",
            role = ChatRole.User,
            blocks = listOf(
                ChatBlock.Text(id = "b1", text = userContent),
                ChatBlock.File(
                    id = "b2",
                    name = "pic.png",
                    url = "data:image/png;base64,$pngB64",
                    mimeType = "image/png",
                ),
            ),
            createdAt = now,
            completedAt = now,
            parentMessageId = null,
            model = null,
            agent = null,
        )
        val snapshot = ConversationSnapshot(
            conversation = Conversation(
                id = "conv-1",
                projectId = "p1",
                title = "任务",
                status = ConversationStatus.Idle,
                createdAt = now - 86_400_000L,
                updatedAt = now,
            ),
            messages = listOf(message),
            tokenUsage = TokenUsage(),
            cost = CostSummary(),
        )
        val projected = projectArMessages(snapshot)
        val user = projected.first { it.isUser }
        val images = user.userImages.size
        assertEquals(1, images, "图片块应投影为用户缩略图")
        assertEquals(1, user.userPastedTexts.size, "粘贴大文本应卡片化")
        assertEquals("check this", user.content, "正文应剥离 <pasted_text> 标签仅剩指令")
        try {
            runDesktopComposeUiTest(width = 900, height = 500) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArUserBubble(msg = user)
                    }
                }
                runOnIdle {
                    onNode(hasContentDescription("待发送图片缩略图")).assertIsDisplayed()
                }
                val textNodes = onAllNodes(
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
                ).fetchSemanticsNodes().size
                assertTrue(textNodes >= 3, "粘贴卡片应渲染标题与元信息文本节点")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
