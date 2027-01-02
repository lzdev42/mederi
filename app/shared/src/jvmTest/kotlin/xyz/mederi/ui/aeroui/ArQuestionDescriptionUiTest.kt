package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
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
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/** ArUI 提问卡「详细说明」折叠栏的 UI 观测测试；每个用例输出一行 ACCEPTANCE_JSON。 */
@OptIn(ExperimentalTestApi::class)
class ArQuestionDescriptionUiTest {

    private val q1 = QuestionRequest.Question(
        id = "q-1-a",
        prompt = "p1",
        description = "# AlphaHeading\n\nBeta **boldword**",
        options = listOf("A", "B"),
    )
    private val q2 = QuestionRequest.Question(
        id = "q-1-b",
        prompt = "p2",
        description = "### GammaHeading\n\nsecond",
        options = listOf("A", "B"),
    )
    private val request = QuestionRequest(
        id = "q-1",
        conversationId = "conv-1",
        questions = listOf(q1, q2),
    )

    private fun SemanticsNodeInteractionsProvider.countTag(tag: String): Int =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    /** 断言改为结构：详细说明正文内 Markdown 渲染出的文本节点数，替代标题/原文文案断言。 */
    private fun SemanticsNodeInteractionsProvider.bodyTextCount(): Int =
        onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnyAncestor(hasTestTag("ar-question-desc-body")),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().size

    private fun emit(caseId: String, value: String) {
        println("ACCEPTANCE_JSON:{\"$caseId\":\"$value\"}")
    }

    private fun observe(
        request: QuestionRequest,
        answers: List<List<String>>? = null,
        block: ComposeUiTest.() -> String,
    ): String {
        var observation = ""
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
                            modifier = Modifier.testTag("ar-question-card"),
                        )
                    }
                }
            }
            waitForIdle()
            observation = block(this)
        }
        return observation
    }

    @Test
    fun ui_pending_default_collapsed() {
        val observation = observe(request) {
            "header=${countTag("ar-question-desc-header")}|body=${countTag("ar-question-desc-body")}"
        }
        emit("ui_pending_default_collapsed", observation)
        assertEquals("header=1|body=0", observation)
    }

    @Test
    fun ui_pending_expand_rendered() {
        val observation = observe(request) {
            onNodeWithTag("ar-question-desc-header").performClick()
            runCatching {
                waitUntil(timeoutMillis = 10_000) {
                    // 断言改为结构：等待正文节点与多个 Markdown 文本节点出现，替代标题文案断言
                    countTag("ar-question-desc-body") == 1 && bodyTextCount() >= 2
                }
            }
            waitForIdle()
            // 断言改为结构：正文节点在场且 Markdown 拆出两个文本块（标题+正文），不以原始字面量定位
            "body=${countTag("ar-question-desc-body")}|markdownRendered=${if (bodyTextCount() >= 2) 1 else 0}"
        }
        emit("ui_pending_expand_rendered", observation)
        assertEquals("body=1|markdownRendered=1", observation)
    }

    @Test
    fun ui_pending_collapse_again() {
        val observation = observe(request) {
            onNodeWithTag("ar-question-desc-header").performClick()
            waitForIdle()
            onNodeWithTag("ar-question-desc-header").performClick()
            waitForIdle()
            "body=${countTag("ar-question-desc-body")}"
        }
        emit("ui_pending_collapse_again", observation)
        assertEquals("body=0", observation)
    }

    @Test
    fun ui_pending_blank_hidden() {
        val blankRequest = QuestionRequest(
            id = "q-blank",
            conversationId = "conv-1",
            questions = listOf(
                q1.copy(id = "q-blank-a", prompt = "p1", description = ""),
                q1.copy(id = "q-blank-b", prompt = "p2", description = "   "),
            ),
        )
        val observation = observe(blankRequest) {
            "header=${countTag("ar-question-desc-header")}"
        }
        emit("ui_pending_blank_hidden", observation)
        assertEquals("header=0", observation)
    }

    @Test
    fun ui_page_change_resets_collapse() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val observation = observe(request) {
                onNodeWithTag("ar-question-desc-header").performClick()
                waitForIdle()
                onNodeWithTag("ar-question-option-0").performClick()
                waitForIdle()
                // 断言改为结构：卡体最后一个可点击节点即翻页按钮，替代「下一步」文案点击
                val bodyButtons = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )
                bodyButtons[bodyButtons.fetchSemanticsNodes().size - 1].performClick()
                waitForIdle()
                "header=${countTag("ar-question-desc-header")}|body=${countTag("ar-question-desc-body")}"
            }
            emit("ui_page_change_resets_collapse", observation)
            assertEquals("header=1|body=0", observation)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun ui_answered_fold() {
        val observation = observe(request, answers = listOf(listOf("A"), listOf("A"))) {
            val collapsedHeader = countTag("ar-question-desc-header")
            val collapsedBody = countTag("ar-question-desc-body")
            onNodeWithTag("ar-question-desc-header").performClick()
            runCatching {
                waitUntil(timeoutMillis = 10_000) {
                    onAllNodesWithTag("ar-question-desc-body", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            }
            waitForIdle()
            val expandedBody = countTag("ar-question-desc-body")
            "collapsedHeader=$collapsedHeader|collapsedBody=$collapsedBody|expandedBody=$expandedBody"
        }
        emit("ui_answered_fold", observation)
        assertEquals("collapsedHeader=1|collapsedBody=0|expandedBody=1", observation)
    }
}
