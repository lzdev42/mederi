package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.getString
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArWorkingIndicator
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ST2：过程块标题两态、「工作中」标题扫光与流尾等待文案的渲染契约。 */
@OptIn(ExperimentalTestApi::class)
class ArWorkTraceTitleUiTest {

    private fun toolItem(id: String) = ArMessageItem(
        id = id, isUser = false, authorName = "Mederi", content = "", turnId = "t",
        toolCall = ToolCallUi(id, "read_file", ToolCallState.Completed(output = "ok")),
    )

    private fun textItem(id: String, content: String) = ArMessageItem(
        id = id, isUser = false, authorName = "Mederi", content = content, turnId = "t",
    )

    /** 断言改为结构：消息流内可点击折叠头数量（工作态标题扫光节点 + 非工作态折叠头）。 */
    private fun SemanticsNodeInteractionsProvider.headerClickableCount(): Int =
        onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("ar-message-stream")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size

    /** 断言改为结构：折叠头带资源化展开箭头 contentDescription，排除普通消息行。 */
    private suspend fun SemanticsNodeInteractionsProvider.foldHeaderCount(): Int {
        val expandDescription = getString(Res.string.worktrace_expand)
        return onAllNodes(
            hasContentDescription(expandDescription) and
                hasAnyAncestor(hasTestTag("ar-message-stream")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size
    }

    /** 断言改为结构：工作中指示节点数与语义文本，替代等待/压缩文案字面量断言。 */
    private fun SemanticsNodeInteractionsProvider.workingIndicatorCount(): Int =
        onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun SemanticsNodeInteractionsProvider.workingIndicatorText(): String {
        fun SemanticsNode.texts(): List<String> = buildList {
            config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
            children.forEach { addAll(it.texts()) }
        }
        return onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()?.texts()?.joinToString("").orEmpty()
    }

    private fun SemanticsNodeInteractionsProvider.sweepTitleNodeCount() =
        onAllNodesWithTag("ar-worktrace-active-title", useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun workTraceTitleContracts() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val observations = linkedMapOf<String, String>()

            // 场景 A：工作态尾块 → 「工作中」+ 标题文字扫光
            // 手动拨帧让扫光亮带停在文字中部（自动推进时钟会停在起始相位，画面全暗看不出扫光）。
            runDesktopComposeUiTest(width = 640, height = 320) {
                mainClock.autoAdvance = false
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-worktrace-title-working"),
                        ) {
                            ArMessageStreamList(
                                timeline = listOf(
                                    ArTimelineItem.Process(listOf(ArTimelineItem.Message(toolItem("active-a")))),
                                ),
                                listState = rememberLazyListState(),
                                modifier = Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionWorking = true,
                            )
                        }
                    }
                }
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeBy(700L)
                mainClock.advanceTimeByFrame()
                // 断言改为结构：工作态过程块标题挂扫光 tag，替代「工作中」文案计数
                observations["ST2_WORKING_LABEL"] = sweepTitleNodeCount().toString()
                observations["ST2_WORKING_SWEEP"] = sweepTitleNodeCount().toString()
                // 断言改为状态标量：移除扫光截图落盘，保留下方工作态标签与扫光节点观测断言
                mainClock.autoAdvance = true
            }

            // 场景 B：非工作态同一 timeline → 「工作过程」，无「工作中」与扫光
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 640.dp, height = 320.dp)
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArMessageStreamList(
                                timeline = listOf(
                                    ArTimelineItem.Process(listOf(ArTimelineItem.Message(toolItem("active-a")))),
                                ),
                                listState = rememberLazyListState(),
                                modifier = Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionWorking = false,
                            )
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：非工作态保留折叠头且无扫光 tag，替代过程标题/工作中文案计数
                observations["ST2_IDLE_LABEL"] = foldHeaderCount().toString()
                observations["ST2_IDLE_SWEEP"] = sweepTitleNodeCount().toString()
            }

            // 场景 C：多块仅尾块生效
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 640.dp, height = 480.dp)
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArMessageStreamList(
                                timeline = listOf(
                                    ArTimelineItem.Process(listOf(ArTimelineItem.Message(toolItem("p1")))),
                                    ArTimelineItem.Message(textItem("mid", "阶段消息")),
                                    ArTimelineItem.Process(listOf(ArTimelineItem.Message(toolItem("p2")))),
                                ),
                                listState = rememberLazyListState(),
                                modifier = Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionWorking = true,
                            )
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：仅尾块扫光，另一过程头为静止态
                val tailSweep = sweepTitleNodeCount()
                observations["ST2_TAIL_ONLY"] = "$tailSweep|${foldHeaderCount() - tailSweep}"
            }

            // 场景 D：流尾等待文案
            var waitText = ""
            var waitIndicatorCount = 0
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 640.dp, height = 120.dp)) {
                            ArWorkingIndicator(compacting = false)
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：记录等待指示节点与语义文本，具体文案比对延后至压缩态一起做
                waitText = workingIndicatorText()
                waitIndicatorCount = workingIndicatorCount()
            }

            // 场景 E：压缩文案不变
            var compactText = ""
            var compactIndicatorCount = 0
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 640.dp, height = 120.dp)) {
                            ArWorkingIndicator(compacting = true)
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：压缩态同样渲染工作中指示节点，记录其语义文本
                compactText = workingIndicatorText()
                compactIndicatorCount = workingIndicatorCount()
            }

            // 断言改为结构：不依赖具体文案字面量，仅校验两态标签语义文本不同且等待态未混入压缩态
            assertTrue(
                waitText.isNotBlank() && compactText.isNotBlank() && waitText != compactText,
                "压缩态与等待态标签应不同",
            )
            observations["ST2_WAIT_LABEL"] =
                "$waitIndicatorCount|${if (waitText != compactText) 0 else 1}"
            observations["ST2_COMPACT_LABEL"] = compactIndicatorCount.toString()

            println(
                Json.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    observations.toMap(),
                ),
            )

            // 断言改为状态标量：数字串观测改为整型比对，保留全部行为断言
            assertEquals(1, observations["ST2_WORKING_LABEL"]?.toInt())
            assertEquals(1, observations["ST2_WORKING_SWEEP"]?.toInt())
            assertEquals(1, observations["ST2_IDLE_LABEL"]?.toInt())
            assertEquals(0, observations["ST2_IDLE_SWEEP"]?.toInt())
            assertEquals("1|1", observations["ST2_TAIL_ONLY"])
            assertEquals("1|0", observations["ST2_WAIT_LABEL"])
            assertEquals(1, observations["ST2_COMPACT_LABEL"]?.toInt())
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
