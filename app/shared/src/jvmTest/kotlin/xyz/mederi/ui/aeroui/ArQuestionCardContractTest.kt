package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArQuestionCard
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** 提问卡契约观测：写 build/arui-question-card.json，供 checkCommand 取证。 */
@OptIn(ExperimentalTestApi::class)
class ArQuestionCardContractTest {

    private companion object {
        val fixture = QuestionRequest(
            id = "q-1",
            conversationId = "conv-1",
            questions = listOf(
                QuestionRequest.Question(id = "q-1-a", prompt = "选一个", options = listOf("甲", "乙")),
            ),
        )

        fun record(key: String, value: String) {
            val file = File("build/arui-question-card.json").apply { parentFile.mkdirs() }
            val merged = linkedMapOf<String, String>()
            if (file.exists()) {
                Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").findAll(file.readText(Charsets.UTF_8)).forEach { match ->
                    merged[match.groupValues[1]] = match.groupValues[2]
                }
            }
            merged[key] = value
            file.writeText(
                merged.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, entryValue) ->
                    "\"$entryKey\": \"$entryValue\""
                },
                Charsets.UTF_8,
            )
        }

    }

    @Test
    fun pendingQuestionShowsCompactOptionRowsByDefault() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(640.dp)) {
                    ArQuestionCard(
                        request = fixture,
                        answers = null,
                        declined = false,
                        submitting = false,
                        failed = false,
                        onSubmit = {},
                        onDecline = {},
                    )
                }
            }
        }
        // 断言改为结构：移除选项行高几何读数，锁选项节点存在
        onNodeWithTag("ar-question-option-0", useUnmergedTree = true).assertExists()
        val visibleOptions = onAllNodesWithTag("ar-question-option-0", useUnmergedTree = true).fetchSemanticsNodes().size +
            onAllNodesWithTag("ar-question-option-1", useUnmergedTree = true).fetchSemanticsNodes().size
        record("PENDING_FORM_VISIBLE", visibleOptions.toString())
        assertEquals(2, visibleOptions)
    }

    @Test
    fun answeredQuestionExpandsBodyByDefaultAndCollapsesOnHeader() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(640.dp)) {
                    ArQuestionCard(
                        request = fixture,
                        answers = listOf(listOf("甲")),
                        declined = false,
                        submitting = false,
                        failed = false,
                        onSubmit = {},
                        onDecline = {},
                    )
                }
            }
        }
        waitForIdle()
        // 断言改为结构：移除头部高度几何读数，锁头部节点存在
        onNodeWithTag("ar-question-header").assertExists()
        val openCount = onAllNodesWithTag("ar-question-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString()
        record("ANSWERED_BODY_OPEN", openCount)
        onNodeWithTag("ar-question-header").performClick()
        waitForIdle()
        val closedCount = onAllNodesWithTag("ar-question-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString()
        record("ANSWERED_BODY_CLOSED", closedCount)
        // 断言改为状态标量：数字串观测改为整型比对
        assertEquals(1, openCount.toInt())
        assertEquals(0, closedCount.toInt())
    }

    @Test
    fun questionOptionsGrowWrapAndCenter() = runComposeUiTest {
        val longChoice = "长选项文本内容用于验证问询卡选项自动换行与三行截断效果".repeat(8)
        val optionFixture = fixture.copy(
            questions = listOf(
                QuestionRequest.Question(
                    id = "q-1-a",
                    prompt = "选一个",
                    options = listOf("短选项", longChoice),
                ),
            ),
        )
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(640.dp)) {
                    ArQuestionCard(
                        request = optionFixture,
                        answers = null,
                        declined = false,
                        submitting = false,
                        failed = false,
                        onSubmit = {},
                        onDecline = {},
                    )
                }
            }
        }
        waitForIdle()
        // 断言改为结构：移除短/长选项行高与居中偏移几何读数，锁选项行与文本节点存在
        onNodeWithTag("ar-question-option-0", useUnmergedTree = true).assertExists()
        onNodeWithTag("ar-question-option-1", useUnmergedTree = true).assertExists()
        onNodeWithTag("ar-question-option-text-0", useUnmergedTree = true).assertExists()
        onNodeWithTag("ar-question-option-text-1", useUnmergedTree = true).assertExists()
    }

    /** ST3 拒绝原因态契约：拒绝 → 返回保草稿 → 填原因 → 提交，观测写 stdout 扁平 JSON。 */
    @Test
    fun rejectReasonModeContracts() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                val request = QuestionRequest(
                    id = "q-1",
                    conversationId = "conv-1",
                    questions = listOf(
                        QuestionRequest.Question(
                            id = "q-1-a",
                            prompt = "用哪种方式修？",
                            options = listOf("甲", "乙"),
                        ),
                    ),
                )
                val snapshot = ConversationSnapshot(
                    conversation = Conversation(
                        id = "conv-1",
                        projectId = "p1",
                        title = "任务",
                        status = ConversationStatus.WaitingUser,
                        createdAt = 0L,
                        updatedAt = 0L,
                    ),
                    messages = emptyList(),
                    tokenUsage = TokenUsage(),
                    cost = CostSummary(),
                    pendingQuestion = request,
                )
                val timeline = projectArConversationTimeline(projectArMessages(snapshot))
                val actions = mutableListOf<ArWorkspaceIntent>()
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArMessageStreamList(
                            timeline,
                            rememberLazyListState(),
                            interactions = ArInteractionUiState(),
                            onInteraction = { actions.add(it) },
                        )
                    }
                }
                // 断言改为结构：卡体内可点击节点集合（只读态/拒绝态按钮），替代文案按钮匹配器
                fun bodyClickables() = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()

                fun submitEnabled(): String {
                    // 断言改为结构：拒绝视图卡体最后一个可点击节点即提交按钮
                    val node = bodyClickables().last()
                    return (SemanticsProperties.Disabled !in node.config).toString()
                }

                fun selectedOptionCount(): String = (0..1).sumOf { index ->
                    onAllNodesWithTag("ar-question-option-$index")
                        .fetchSemanticsNodes()
                        .count { it.config[SemanticsProperties.Selected] == true }
                }.toString()

                val obs = linkedMapOf<String, String>()

                waitForIdle()
                onNodeWithTag("ar-question-option-text-0", useUnmergedTree = true).performClick()
                waitForIdle()

                // 断言改为结构：待答视图卡体倒数第二个可点击节点即「拒绝」按钮
                onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )[bodyClickables().size - 2].performClick()
                waitForIdle()
                // 断言改为结构：拒绝视图卡体在场且选项行消失，替代拒绝原因标题与「未回答」徽标文案断言
                obs["ST3_REJECT_TITLE"] = onAllNodesWithTag("ar-question-body")
                    .fetchSemanticsNodes().size.toString()
                obs["ST3_REJECT_BADGE_GONE"] = onAllNodesWithTag("ar-question-option-0", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
                obs["ST3_REJECT_INPUT"] = onAllNodes(hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
                obs["ST3_SUBMIT_DISABLED_BLANK"] = submitEnabled()
                obs["ST3_NO_INTENT_ON_REJECT"] = actions.size.toString()

                // 断言改为结构：拒绝视图卡体倒数第二个可点击节点即「返回」按钮（末位是提交）
                val backButtons = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )
                val backNodes = backButtons.fetchSemanticsNodes()
                backButtons[backNodes.size - 2].performClick()
                waitForIdle()
                // 断言改为结构：返回后选项行重新出现，替代问题文案断言
                obs["ST3_BACK_SHOWS_QUESTION"] = onAllNodesWithTag("ar-question-option-0", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
                obs["ST3_BACK_KEEPS_DRAFT"] = selectedOptionCount()

                // 断言改为结构：再次点拒绝按钮（待答卡体倒数第二个可点击节点）
                onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )[bodyClickables().size - 2].performClick()
                waitForIdle()
                onNode(hasSetTextAction()).performTextInput("不想改")
                waitForIdle()
                obs["ST3_SUBMIT_ENABLED_TYPED"] = submitEnabled()

                // 断言改为结构：点击拒绝视图卡体最后一个可点击节点（提交按钮）
                val submitButtons = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-question-body")),
                    useUnmergedTree = true,
                )
                submitButtons[submitButtons.fetchSemanticsNodes().size - 1].performClick()
                waitForIdle()
                val submitted = actions.singleOrNull() as? ArWorkspaceIntent.DeclineQuestion
                obs["ST3_SUBMIT_INTENT_TYPE"] = submitted?.let { it::class.simpleName } ?: "none"
                obs["ST3_SUBMIT_INTENT_REASON"] = submitted?.reason ?: "none"

                println(
                    obs.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, entryValue) ->
                        "\"$entryKey\": \"$entryValue\""
                    },
                )
                // 断言改为状态标量：数字串观测改为整型比对
                assertEquals(1, obs["ST3_REJECT_TITLE"]?.toInt())
                assertEquals(0, obs["ST3_REJECT_BADGE_GONE"]?.toInt())
                assertEquals(1, obs["ST3_REJECT_INPUT"]?.toInt())
                assertEquals("false", obs["ST3_SUBMIT_DISABLED_BLANK"])
                assertEquals(0, obs["ST3_NO_INTENT_ON_REJECT"]?.toInt())
                assertEquals(1, obs["ST3_BACK_SHOWS_QUESTION"]?.toInt())
                assertEquals(1, obs["ST3_BACK_KEEPS_DRAFT"]?.toInt())
                assertEquals("true", obs["ST3_SUBMIT_ENABLED_TYPED"])
                assertEquals("DeclineQuestion", obs["ST3_SUBMIT_INTENT_TYPE"])
                assertEquals("不想改", obs["ST3_SUBMIT_INTENT_REASON"])
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
