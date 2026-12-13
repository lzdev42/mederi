package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.question_submit
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.interaction.ArQuestionFailureOutcome
import xyz.mederi.ui.aeroui.interaction.ArQuestionFailureTriage
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.util.Locale
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

/** 提问提交失败分诊：纯函数真值表 + 失效卡不渲染提交按钮。 */
@OptIn(ExperimentalTestApi::class)
class ArQuestionFailureTriageTest {

    private var cachedSubmitButtons: Int? = null

    @Test
    fun pureTriage() {
        val expired = when (ArQuestionFailureTriage.decide(null, IllegalStateException("boom"))) {
            ArQuestionFailureOutcome.Expired -> "EXPIRED"
            else -> "UNEXPECTED"
        }
        val retainedOutcome = ArQuestionFailureTriage.decide(questionRequest(), IllegalStateException("boom"))
        val retained = when (retainedOutcome) {
            is ArQuestionFailureOutcome.Retained -> "RETAINED"
            else -> "UNEXPECTED"
        }
        val submitButtons = expiredCardSubmitButtonCount()

        assertEquals("EXPIRED", expired)
        assertEquals("boom", (retainedOutcome as? ArQuestionFailureOutcome.Retained)?.reason)
        assertEquals("RETAINED", retained)
        assertEquals(0, submitButtons)
        println(
            "MEDERI_CASES:{\"CASE_TRIAGE_EXPIRED_WHEN_NO_PENDING\":\"$expired\"," +
                "\"CASE_TRIAGE_RETAINED_WHEN_PENDING\":\"$retained\"," +
                "\"CASE_EXPIRED_CARD_HAS_NO_SUBMIT\":$submitButtons}",
        )
    }

    @Test
    fun expiredCardHasNoSubmitButton() {
        assertEquals(0, expiredCardSubmitButtonCount())
    }

    /** 两种执行顺序下都只跑一次 UI 检查，打印行由 pureTriage 统一发出。 */
    private fun expiredCardSubmitButtonCount(): Int = cachedSubmitButtons ?: run {
        val original = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        var count = -1
        try {
            runComposeUiTest {
                var submitLabel = ""
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        submitLabel = stringResource(Res.string.question_submit)
                        Box(Modifier.width(600.dp).testTag("expired-question-card")) {
                            ArQuestionCard(
                                request = questionRequest(),
                                answers = null,
                                declined = false,
                                submitting = false,
                                failed = false,
                                expired = true,
                                onSubmit = {},
                                onDecline = {},
                            )
                        }
                    }
                }
                waitForIdle()
                count = onAllNodesWithText(submitLabel).fetchSemanticsNodes().size
                val directory = File("/Users/liuzhe/Projects/mederi/temp/artifacts").apply { mkdirs() }
                ImageIO.write(
                    onNodeWithTag("expired-question-card").captureToImage().toAwtImage(),
                    "png",
                    File(directory, "ar-question-expired.png"),
                )
            }
        } finally {
            Locale.setDefault(original)
        }
        cachedSubmitButtons = count
        count
    }

    private fun questionRequest() = QuestionRequest(
        id = "q_real",
        conversationId = "s",
        questions = listOf(
            QuestionRequest.Question(id = "q1", prompt = "第一问", options = listOf("A")),
        ),
    )
}
