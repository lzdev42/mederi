package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArConversationArea

/**
 * 对话流滚动热区与内容列分离验收（工作模式，真实 [ArConversationArea]）：
 * 滚动容器 `ar-scroll-area` 占满中间层全宽（列两侧留白也落在滚轮热区内），
 * 每条消息的内容列 `ar-stream-column` 仍收敛到 ChatMaxWidth - 2*SpacingXl 并水平居中。
 *
 * 观测写 `app/shared/build/arui-scroll-observations.json`（UTF-8、键值全字符串）：
 * scroll_area_full_width / content_column_centered。
 */
@OptIn(ExperimentalTestApi::class)
class ArScrollAreaTest {

    private companion object {
        const val WINDOW_WIDTH_DP = 1280
        const val WINDOW_HEIGHT_DP = 800
        val observationFile = File("build/arui-scroll-observations.json")
        val json = Json { ignoreUnknownKeys = true }

        fun record(key: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val payload = buildJsonObject {
                existing.forEach { (name, value) -> put(name, value) }
                put(key, observed)
            }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-scroll-area",
        name = "Scroll Area",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-scroll-area",
        projectId = sampleWorkspace.id,
        title = "Scroll area session",
        updatedAt = "10:24",
        type = ArSessionType.WORK,
    )

    /** 确定性多轮时间线（用户提问 + 助理回复交替），走真实消息气泡渲染。 */
    private val sampleTimeline = projectArConversationTimeline(
        listOf(
            ArMessageItem(
                id = "msg-scroll-1",
                isUser = true,
                authorName = "You",
                content = "请核对对话流的滚轮热区是否覆盖两侧留白。",
                timestamp = "10:20",
            ),
            ArMessageItem(
                id = "msg-scroll-2",
                isUser = false,
                authorName = "Assistant",
                content = "滚动容器应占满中间层全宽，消息内容列仍保持居中与既有最大宽度。",
                timestamp = "10:20",
            ),
            ArMessageItem(
                id = "msg-scroll-3",
                isUser = true,
                authorName = "You",
                content = "底部输入区与 dock 栏是否保持原列宽？",
                timestamp = "10:22",
            ),
            ArMessageItem(
                id = "msg-scroll-4",
                isUser = false,
                authorName = "Assistant",
                content = "保持原列宽不变；只有消息滚动区与内容列解耦。",
                timestamp = "10:22",
            ),
            ArMessageItem(
                id = "msg-scroll-5",
                isUser = true,
                authorName = "You",
                content = "确认最后一条消息仍在居中列内。",
                timestamp = "10:24",
            ),
        )
    )

    private fun ComposeUiTest.showConversation() {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.fillMaxSize()) {
                    ArConversationArea(
                        workspace = sampleWorkspace,
                        session = sampleSession,
                        timeline = sampleTimeline,
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                        currentBranch = sampleWorkspace.branch,
                        currentSandbox = sampleWorkspace.sandboxMode,
                        currentPlanApproval = sampleWorkspace.planApprovalMode,
                        currentModel = sampleWorkspace.model,
                        currentReasoning = sampleWorkspace.reasoning,
                        onSendMessage = {},
                        onWorkspaceChipClick = {},
                        onSelectBranch = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onConfirmModelReasoning = { _, _ -> },
                        reducedMotion = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    /** 语义节点 boundsInRoot 为 px；按测试 Density 换算回 dp 后与布局常量比对。 */
    private fun ComposeUiTest.dpPerPx(): Float = 1f / density.density

    @Test
    fun scrollAreaFullWidth() = runDesktopComposeUiTest(width = WINDOW_WIDTH_DP, height = WINDOW_HEIGHT_DP) {
        showConversation()
        waitForIdle()
        val scrollWidthDp = onNodeWithTag("ar-scroll-area", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.width * dpPerPx()
        val observed = if (kotlin.math.abs(scrollWidthDp - WINDOW_WIDTH_DP) <= 0.5f) {
            "full"
        } else {
            "narrow:${scrollWidthDp.roundToInt()}"
        }
        record("scroll_area_full_width", observed)
        assertEquals("full", observed, "滚动容器应占满中间层全宽，实测 ${scrollWidthDp.roundToInt()}dp")
    }

    @Test
    fun contentColumnCentered() = runDesktopComposeUiTest(width = WINDOW_WIDTH_DP, height = WINDOW_HEIGHT_DP) {
        showConversation()
        waitForIdle()
        val nodes = onAllNodesWithTag("ar-stream-column", useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(nodes.isNotEmpty(), "所有时间线条目都应包在 ar-stream-column 内")
        val dpPerPx = dpPerPx()
        val expectedWidthDp = (ArDimens.ChatMaxWidth - ArDimens.SpacingXl * 2).value
        val expectedCenterDp = WINDOW_WIDTH_DP / 2f
        // 每个已组合条目（含底部锚点 Spacer 与消息行）都必须收敛到同一居中列
        val measured = nodes.map { node ->
            val bounds = node.boundsInRoot
            (bounds.width * dpPerPx) to ((bounds.left + bounds.right) / 2f * dpPerPx)
        }
        val (widthDp, centerXDp) = measured.first()
        val centered = measured.all { (w, centerX) ->
            kotlin.math.abs(w - expectedWidthDp) <= 0.5f &&
                kotlin.math.abs(centerX - expectedCenterDp) <= 0.5f
        }
        val observed = if (centered) {
            "centered"
        } else {
            "width=${widthDp.roundToInt()}|center_x=${centerXDp.roundToInt()}"
        }
        record("content_column_centered", observed)
        assertEquals("centered", observed, "内容列应为 ${expectedWidthDp.roundToInt()}dp 且中心 x=$expectedCenterDp")
    }
}
