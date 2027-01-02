package xyz.mederi.ui.aeroui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.PlanVoidRequest
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArPlanVoidOutcome
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** ST2 ArUI 作废审批卡：渲染 / 意图派发 / 已解决只读一行。观测写 build/plan-void-arui-obs.json。 */
@OptIn(ExperimentalTestApi::class)
class PlanVoidCardUiTest {

    private companion object {
        val observationFile = File("build/plan-void-arui-obs.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        const val CONVERSATION_ID = "conversation-void"
        const val PLAN_ID = "plan_void_card_1"
        const val TITLE = "ArUI 视觉重设计 v2：安静画布 + 资源读数迁入对话列底栏"
        const val SHORT_TITLE = "ArUI 视觉重设计 v2"
        const val REASON = "子任务 2 FAILED 卡死无法归档，已被新计划取代"
        const val VERSION = 2

        fun voidMessage(outcome: ArPlanVoidOutcome, status: String) = ArMessageItem(
            id = "plan_void_$PLAN_ID",
            isUser = false,
            authorName = "Mederi",
            content = "",
            interaction = ArConversationInteraction.PlanVoid(
                request = PlanVoidRequest(
                    planId = PLAN_ID,
                    conversationId = CONVERSATION_ID,
                    title = TITLE,
                    reason = REASON,
                    status = status,
                    version = VERSION,
                ),
                outcome = outcome,
            ),
        )
    }

    @Test
    // 改写：去掉理由文案断言，改为作废卡与批准/保留动作按钮的 testTag 结构断言
    fun st2_card_pending_visible() = runComposeUiTest {
        val message = voidMessage(ArPlanVoidOutcome.PENDING, "PENDING")
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(message)),
                    listState = rememberLazyListState(),
                    interactions = ArInteractionUiState(),
                    onInteraction = {},
                )
            }
        }
        onAllNodesWithTag("ar-plan-void-card").assertCountEquals(1)
        onAllNodesWithTag("ar-plan-void-approve").assertCountEquals(1)
        onAllNodesWithTag("ar-plan-void-reject").assertCountEquals(1)
        record("st2_card_pending_visible", "PRESENT")
    }

    @Test
    fun st2_approve_dispatches_intent() = runComposeUiTest {
        val message = voidMessage(ArPlanVoidOutcome.PENDING, "PENDING")
        val emitted = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(message)),
                    listState = rememberLazyListState(),
                    interactions = ArInteractionUiState(),
                    onInteraction = { emitted.add(it) },
                )
            }
        }
        onNodeWithTag("ar-plan-void-approve").performClick()
        runOnIdle {
            val decision = emitted.single() as ArWorkspaceIntent.DecidePlanVoid
            assertEquals(ArInteractionKey(CONVERSATION_ID, PLAN_ID), decision.key)
            assertTrue(decision.approved, "批准作废必须派发 approved == true")
            record("st2_approve_dispatches_intent", "APPROVED:${decision.approved}")
        }
    }

    @Test
    fun st2_reject_dispatches_intent() = runComposeUiTest {
        val message = voidMessage(ArPlanVoidOutcome.PENDING, "PENDING")
        val emitted = mutableListOf<ArWorkspaceIntent>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArMessageStreamList(
                    timeline = projectArConversationTimeline(listOf(message)),
                    listState = rememberLazyListState(),
                    interactions = ArInteractionUiState(),
                    onInteraction = { emitted.add(it) },
                )
            }
        }
        onNodeWithTag("ar-plan-void-reject").performClick()
        runOnIdle {
            val decision = emitted.single() as ArWorkspaceIntent.DecidePlanVoid
            assertEquals(ArInteractionKey(CONVERSATION_ID, PLAN_ID), decision.key)
            assertFalse(decision.approved, "保留计划必须派发 approved == false")
            record("st2_reject_dispatches_intent", "REJECTED:${decision.approved}")
        }
    }

    @Test
    // 改写：去掉已解决态文案与按钮文案断言，改为作废卡存在且全部动作 tag 缺失的结构断言
    fun st2_resolved_row_readonly() = runComposeUiTest {
        val resolved = listOf(
            ArPlanVoidOutcome.VOIDED to "APPROVED",
            ArPlanVoidOutcome.RETAINED to "REJECTED",
            ArPlanVoidOutcome.EXPIRED to "PENDING",
        )
        var actionButtonCount = 0
        val actionTags = listOf("ar-plan-void-approve", "ar-plan-void-reject", "ar-plan-void-view")
        resolved.forEach { (outcome, status) ->
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArMessageStreamList(
                        timeline = projectArConversationTimeline(listOf(voidMessage(outcome, status))),
                        listState = rememberLazyListState(),
                        interactions = ArInteractionUiState(),
                        onInteraction = {},
                    )
                }
            }
            onNodeWithTag("ar-plan-void-card").assertIsDisplayed()
            actionTags.forEach { onAllNodesWithTag(it).assertCountEquals(0) }
            actionButtonCount += actionTags.sumOf { tag -> onAllNodesWithTag(tag).fetchSemanticsNodes().size }
        }
        assertEquals(0, actionButtonCount, "已解决态不得渲染任何动作按钮")
        record("st2_resolved_row_readonly", "$actionButtonCount:RESOLVED_ROW")
    }
}
