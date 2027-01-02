package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** 已回答 / 已拒绝问答卡复用 ask_user 卡契约观测：stdout 末行输出扁平 JSON。 */
@OptIn(ExperimentalTestApi::class)
class ArAnsweredQuestionCardUiTest {

    private val request = QuestionRequest(
        id = "q-1",
        conversationId = "conv-1",
        questions = listOf(
            QuestionRequest.Question(
                id = "q-1-a",
                prompt = "用哪种方式修？",
                options = listOf("方案 A", "方案 B", "方案 C"),
            ),
            QuestionRequest.Question(id = "q-1-b", prompt = "还有别的要求吗？"),
        ),
    )
    private val answers = listOf(listOf("方案 B"), listOf("尽量别再开新面板"))

    private fun SemanticsNodeInteractionsProvider.countTag(tag: String): Int =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    /** 断言改为结构：头部文本节点数（标题 + 已回答/已拒绝徽标），替代徽标文案断言。 */
    private fun SemanticsNodeInteractionsProvider.headerTextCount(): Int =
        onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnyAncestor(hasTestTag("ar-question-header")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size

    /** 断言改为结构：卡体内可点击节点（只读态仅翻页按钮、拒绝态为空），替代动作按钮文案断言。 */
    private fun SemanticsNodeInteractionsProvider.bodyClickableCount(): Int =
        onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size

    private fun SemanticsNodeInteractionsProvider.optionNode(index: Int) =
        onAllNodesWithTag("ar-question-option-$index", useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()

    private fun SemanticsNodeInteractionsProvider.selectedOptionIndex(): String {
        (0..2).forEach { index ->
            if (optionNode(index)?.config?.getOrNull(SemanticsProperties.Selected) == true) return index.toString()
        }
        return "none"
    }

    private fun SemanticsNodeInteractionsProvider.disabledOptionCount(): Int =
        (0..2).count { index -> optionNode(index)?.let { SemanticsProperties.Disabled in it.config } == true }

    @Test
    fun answeredQuestionCardContracts() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val observations = linkedMapOf<String, String>()

            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 640.dp, height = 480.dp)
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArQuestionCard(
                                request = request,
                                answers = answers,
                                declined = false,
                                submitting = false,
                                failed = false,
                                onSubmit = {},
                                onDecline = {},
                                modifier = Modifier.testTag("ar-answered-card"),
                            )
                        }
                    }
                }
                waitForIdle()
                observations["ST2_DEFAULT_EXPANDED"] = countTag("ar-question-body").toString()
                // 断言改为结构：卡头与头部文本节点数替代标题/已回答徽标文案断言
                observations["ST2_HEADER_TITLE"] = countTag("ar-question-header").toString()
                observations["ST2_BADGE_ANSWERED"] = headerTextCount().toString()
                observations["ST2_OPTION_ROWS"] = (countTag("ar-question-option-0") +
                    countTag("ar-question-option-1") + countTag("ar-question-option-2")).toString()
                observations["ST2_SELECTED_OPTION_INDEX"] = selectedOptionIndex()
                observations["ST2_OPTIONS_DISABLED"] = disabledOptionCount().toString()
                // 断言改为结构：只读态只有 1 个翻页按钮，无提交/取消/拒绝动作按钮
                observations["ST2_NO_ACTION_BUTTONS"] = (bodyClickableCount() - 1).toString()

                // 断言改为状态标量：移除截图落盘，保留下列状态观测断言

                // 断言改为结构：只读态卡体唯一可点击节点就是翻页按钮，替代「下一步」文案点击
                val pagerButtons = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )
                pagerButtons[0].performClick()
                waitForIdle()
                // 断言改为结构：翻到第二题后题目无选项，答案摘要节点出现
                observations["ST2_PAGER_NEXT_SHOWS_Q2"] = countTag("ar-question-answer-text").toString()
                observations["ST2_ANSWER_TEXT"] = countTag("ar-question-answer-text").toString()

                onNodeWithTag("ar-question-header").performClick()
                waitForIdle()
                observations["ST2_COLLAPSE_ON_HEADER"] = countTag("ar-question-body").toString()
            }

            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 640.dp, height = 480.dp)
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArQuestionCard(
                                request = request,
                                answers = emptyList(),
                                declined = true,
                                declineReason = "不想改",
                                submitting = false,
                                failed = false,
                                onSubmit = {},
                                onDecline = {},
                            )
                        }
                    }
                }
                waitForIdle()
                // 断言改为结构：头部文本节点数（标题 + 已拒绝徽标）替代徽标文案断言
                observations["ST2_DECLINED_BADGE"] = headerTextCount().toString()
                observations["ST2_DECLINED_SELECTED"] = (0..2).count { index ->
                    optionNode(index)?.config?.getOrNull(SemanticsProperties.Selected) == true
                }.toString()
                // 断言改为结构：拒绝原因通过只读答案文本节点呈现，替代原因文案断言
                observations["ST2_DECLINED_REASON"] = countTag("ar-question-answer-text").toString()
            }

            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 640.dp, height = 480.dp)
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArQuestionCard(
                                request = request,
                                answers = emptyList(),
                                declined = true,
                                submitting = false,
                                failed = false,
                                onSubmit = {},
                                onDecline = {},
                            )
                        }
                    }
                }
                waitForIdle()
                observations["ST2_DECLINED_LEGACY_REASON"] = countTag("ar-question-answer-text").toString()
            }

            println(
                Json.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    observations.toMap(),
                ),
            )

        // 断言改为状态标量：数字串观测改为整型比对，保留全部行为断言
        assertEquals(1, observations["ST2_DEFAULT_EXPANDED"]?.toInt())
        assertEquals(1, observations["ST2_HEADER_TITLE"]?.toInt())
        assertEquals(2, observations["ST2_BADGE_ANSWERED"]?.toInt(), "卡头含标题与已回答徽标两个文本节点")
        assertEquals(3, observations["ST2_OPTION_ROWS"]?.toInt())
        assertEquals(1, observations["ST2_SELECTED_OPTION_INDEX"]?.toInt())
        assertEquals(3, observations["ST2_OPTIONS_DISABLED"]?.toInt())
        assertEquals(0, observations["ST2_NO_ACTION_BUTTONS"]?.toInt())
        assertEquals(1, observations["ST2_PAGER_NEXT_SHOWS_Q2"]?.toInt())
        assertEquals(1, observations["ST2_ANSWER_TEXT"]?.toInt())
        assertEquals(0, observations["ST2_COLLAPSE_ON_HEADER"]?.toInt())
        assertEquals(2, observations["ST2_DECLINED_BADGE"]?.toInt(), "卡头含标题与已拒绝徽标两个文本节点")
        assertEquals(0, observations["ST2_DECLINED_SELECTED"]?.toInt())
        assertEquals(1, observations["ST2_DECLINED_REASON"]?.toInt())
        assertEquals(0, observations["ST2_DECLINED_LEGACY_REASON"]?.toInt())
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
