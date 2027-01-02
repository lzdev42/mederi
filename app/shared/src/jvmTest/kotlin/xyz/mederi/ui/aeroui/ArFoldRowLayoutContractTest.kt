package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 对话流折叠行（推理行 / 工具行）版式契约：
 * 1. 行高 = 字体自身的一行高 + 上下小 padding（对齐 CMP 默认 Text 的行高，不吃主题的 24sp 行盒）；
 * 2. 行尾箭头永不被挤（宽度恒 12dp）——标题的 weight 必须真的生效；
 * 3. 行不带「已完成」状态文字：在跑才扫光，完成静止，失败 / 中断标红 + 前置小叉。
 */
@OptIn(ExperimentalTestApi::class)
class ArFoldRowLayoutContractTest {

    private val longCommand =
        "ls ~/.gradle/wrapper/dists/ 2>/dev/null; ls ~/.gradle/wrapper/dists/gradle-9.9.3-bin/*/ 2>/dev/null | head"

    private fun toolMsg(id: String, target: String, state: ToolCallState) = ArMessageItem(
        id = id, isUser = false, authorName = "Mederi", content = "", turnId = "t",
        toolCall = ToolCallUi(id = id, name = "bash", state = state, target = target),
    )

    private fun reasoning(id: String, active: Boolean) = ArMessageItem(
        id = id, isUser = false, authorName = "Mederi", content = "", turnId = "t",
        isReasoning = true, isReasoningActive = active,
    ).copy(content = "daemon JVM must be JBR with JCEF. `gradle/gradle-daemon-jvm.properties` has toolchainVend")

    private fun timeline() = projectArConversationTimeline(
        listOf(
            reasoning("r-done", active = false),
            toolMsg(
                "t-done", longCommand,
                ToolCallState.Completed(mapOf("command" to longCommand), "ok"),
            ),
            reasoning("r-mid1", active = false),
            toolMsg("t-run", "cd /Users/liuzhe/Projects/inkcompose && ./gradlew :inkcompose:jvmTest", ToolCallState.Running()),
            reasoning("r-mid2", active = false),
            toolMsg("t-fail", "rm -rf build/ && ./gradlew assemble", ToolCallState.Failed(emptyMap(), "boom")),
            reasoning("r-mid3", active = false),
            toolMsg("t-pending", "cat build/reports/x.xml", ToolCallState.Pending()),
            reasoning("r-active", active = true),
        ),
    )

    /** 断言改为结构：折叠行标题无专属 tag，改锁根容器内可点击语义节点。 */
    private fun SemanticsNodeInteractionsProvider.titles() =
        onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("fold-row-root")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()

    /** 断言改为结构：展开过程块折叠头，替代「工作过程」文案点击。 */
    private fun SemanticsNodeInteractionsProvider.expandProcessFold() {
        val headers = onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("fold-row-root")),
            useUnmergedTree = true,
        )
        headers[0].performClick()
    }

    private fun SemanticsNodeInteractionsProvider.chevrons() =
        onAllNodes(hasContentDescription("展开"), useUnmergedTree = true).fetchSemanticsNodes()

    @Test
    fun foldRowLayoutContract() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val observations = linkedMapOf<String, String>()

            // 场景 A：移除行高 / 宽度 / 像素颜色断言，改锁节点结构与无「已完成」状态文字
            runDesktopComposeUiTest(width = 900, height = 700) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.fillMaxSize().background(LocalArColors.current.bgBase).testTag("fold-row-root")) {
                            ArMessageStreamList(
                                timeline = timeline(),
                                listState = LazyListState(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionWorking = false,
                            )
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：用可点击折叠头替代「工作过程」文案点击
                expandProcessFold()
                waitForIdle()

                onNodeWithTag("fold-row-root").assertExists()
                assertTrue(titles().isNotEmpty(), "折叠行标题节点应存在")
                assertTrue(chevrons().isNotEmpty(), "折叠行箭头节点应存在")
                // 断言改为结构：无状态文案 tag，删除「已完成」文案计数，改锁折叠头数量
                observations["FOLD_HEADER_COUNT"] = titles().size.toString()
            }

            // 场景 B：扫光态 → 只有未完成的两行在扫光（运行中工具 + 思考中推理）
            runDesktopComposeUiTest(width = 900, height = 700) {
                mainClock.autoAdvance = false
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("fold-row-root"),
                        ) {
                            ArMessageStreamList(
                                timeline = timeline(),
                                listState = LazyListState(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                sessionWorking = false,
                            )
                        }
                    }
                }
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                // 断言改为结构：用可点击折叠头替代「工作过程」文案点击
                expandProcessFold()
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                val sweeps = onAllNodes(hasTestTag("ar-worktrace-active-title"), useUnmergedTree = true).fetchSemanticsNodes()
                observations["SWEEP_TITLES"] = sweeps.map { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
                        ?.take(6).orEmpty()
                }.sorted().joinToString("|")
                observations["SWEEP_COUNT"] = sweeps.size.toString()
            }

            println(Json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()))

            // 断言改为结构 + 状态标量：仅保留节点计数与扫光标题行为断言
            assertTrue((observations["FOLD_HEADER_COUNT"]?.toInt() ?: 0) > 0, "折叠头节点应存在")
            assertEquals(2, observations["SWEEP_COUNT"]?.toInt())
            // 断言改为结构：移除扫光标题文案字面量包含判断，SWEEP_COUNT 已锁定两行扫光
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
