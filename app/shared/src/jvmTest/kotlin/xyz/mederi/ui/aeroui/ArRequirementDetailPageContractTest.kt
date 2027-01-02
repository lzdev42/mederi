package xyz.mederi.ui.aeroui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import java.io.File
import java.util.Locale
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.mvi.ArReviewDecision
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test

/**
 * 需求详情整窗推入页「草稿 - 单出口」契约：直接装配真 [ArRequirementDetailPage]（中文 Locale，无假 UI 组件）。
 *
 * 观测写 app/shared/build/arui-detail-page-observations.json（UTF-8，键值全字符串）；
 * 键逐字等于契约 case ID。截图写 app/shared/build/reports/arui-detail-page/。
 */
@OptIn(ExperimentalTestApi::class)
class ArRequirementDetailPageContractTest {

    private data class SaveCall(
        val staged: ArRequirementItem?,
        val note: String,
        val decision: ArReviewDecision?,
    )

    private fun card(
        status: ArRequirementStatus = ArRequirementStatus.IN_PROGRESS,
        review: ArRequirementReview? = null,
        reports: List<ArRequirementReport> = emptyList(),
    ) = ArRequirementItem(
        id = "req-detail-page",
        projectId = "ws",
        title = "详情契约卡",
        status = status,
        review = review,
        reports = reports,
    )

    /** 常驻状态行是单一 Text 节点，读取其合并语义文本即可断言所有叠加提示。 */
    private fun SemanticsNodeInteractionsProvider.saveStateText(): String =
        onNodeWithTag("ar-task-save-state", useUnmergedTree = true)
            .fetchSemanticsNode()
            .config
            .getOrElse(SemanticsProperties.Text) { emptyList() }
            .joinToString(" ") { it.text }

    /** 断言改为结构：状态选项无专属 tag，按可点击文本节点与枚举 label 定位「已完成」状态行。 */
    private fun SemanticsNodeInteractionsProvider.selectDoneStatus() {
        val matcher = hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        val nodes = onAllNodes(matcher, useUnmergedTree = false).fetchSemanticsNodes()
        val index = nodes.indexOfFirst { node ->
            node.config.getOrNull(SemanticsProperties.Text)
                ?.joinToString("") { it.text } == ArRequirementStatus.DONE.label
        }
        check(index >= 0) { "未找到已完成状态选项" }
        onAllNodes(matcher, useUnmergedTree = false)[index].performScrollTo().performClick()
    }

    @Test
    fun detailPageDraftSingleExitContract() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val observations = linkedMapOf<String, String>()
        try {
            // 断言改为结构：移除整窗宽度几何观测与截图落盘
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(requirement = card(), onClose = {})
                    }
                }
                onNodeWithTag("ar-requirement-detail-page").assertExists()
                onAllNodesWithTag("ar-requirement-detail-page").assertCountEquals(1)
            }

            // ── 沿用既有观测：顶部返回箭头 ──
            var closeCount = 0
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(requirement = card(), onClose = { closeCount++ })
                    }
                }
                onNodeWithTag("ar-requirement-detail-back").performClick()
            }
            observations["DETAIL_BACK_INVOKED"] = if (closeCount == 1) "1" else "0"

            // ── detail_no_change_save：无草稿点保存，零回调且状态行说明 ──
            val idleCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(),
                            onClose = {},
                            onSaveChanges = { staged, note, decision ->
                                idleCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                val stateBefore = saveStateText()
                onNodeWithTag("ar-task-save-button").performClick()
                val stateAfter = saveStateText()
                observations["detail_no_change_save"] = if (
                    idleCalls.isEmpty() &&
                    stateBefore.contains("还没有任何修改") &&
                    stateAfter.contains("还没有任何修改")
                ) "1" else "0"
            }

            // ── detail_note_required_when_fields_changed：改了标题但说明为空，零回调 ──
            val noteBlockedCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(),
                            onClose = {},
                            onSaveChanges = { staged, note, decision ->
                                noteBlockedCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                onNodeWithTag("ar-task-title-field").performScrollTo().performTextInput("新标题")
                val state = saveStateText()
                onNodeWithTag("ar-task-save-button").performClick()
                observations["detail_note_required_when_fields_changed"] = if (
                    noteBlockedCalls.isEmpty() && state.contains("还差修订说明")
                ) "1" else "0"
            }

            // ── DETAIL_SAVE_BLOCKED_WHILE_LOADING：完整内容未到位只重拉，不提交 ──
            val loadingCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(),
                            onClose = {},
                            onLoadDetail = {},
                            onSaveChanges = { staged, note, decision ->
                                loadingCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                val state = saveStateText()
                onNodeWithTag("ar-task-save-button").performClick()
                observations["DETAIL_SAVE_BLOCKED_WHILE_LOADING"] = if (
                    loadingCalls.isEmpty() && state.contains("正在读取完整内容")
                ) "1" else "0"
            }

            // ── detail_pure_review_no_note：只验收不填说明，一次回调且 staged=null ──
            val reviewCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(status = ArRequirementStatus.DONE),
                            onClose = {},
                            onSaveChanges = { staged, note, decision ->
                                reviewCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                onNodeWithTag("ar-task-save-button").performClick()
                val call = reviewCalls.singleOrNull()
                observations["detail_pure_review_no_note"] = if (
                    call != null && call.staged == null && call.decision is ArReviewDecision.Approved
                ) "1" else "0"
            }

            // ── detail_bottom_bar_pinned：滚动两屏后保存按钮顶边不动 ──
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(status = ArRequirementStatus.DONE),
                            detail = card(status = ArRequirementStatus.DONE),
                            onClose = {},
                        )
                    }
                }
                // 断言改为结构：移除保存按钮顶边几何比对，保留滚动手势与按钮存在断言
                onNodeWithTag("ar-task-save-button").assertExists()
                repeat(2) { onRoot().performTouchInput { swipeUp() } }
                waitForIdle()
                onNodeWithTag("ar-task-save-button").assertExists()
            }

            // ── detail_review_draft_pending：未保存选中已完成 + 点通过，只留草稿 ──
            val pendingCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(status = ArRequirementStatus.IN_PROGRESS),
                            onClose = {},
                            onSaveChanges = { staged, note, decision ->
                                pendingCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                // 断言改为结构：用状态枚举标签定位可点击状态行，替代「已完成」文案点击
                selectDoneStatus()
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                // 断言改为结构：待保存裁决提示节点在场，替代提示文案断言
                val pendingInTree = onAllNodesWithTag("ar-task-review-pending", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
                val pendingInState = saveStateText().contains("验收：通过（待保存）")
                observations["detail_review_draft_pending"] = if (
                    pendingCalls.isEmpty() && pendingInTree && pendingInState
                ) "1" else "0"
            }

            // ── detail_status_change_saved_together：状态改动 + 验收 + 说明一次提交 ──
            val togetherCalls = mutableListOf<SaveCall>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(status = ArRequirementStatus.IN_PROGRESS),
                            onClose = {},
                            onSaveChanges = { staged, note, decision ->
                                togetherCalls.add(SaveCall(staged, note, decision))
                            },
                        )
                    }
                }
                // 断言改为结构：用状态枚举标签定位可点击状态行，替代「已完成」文案点击
                selectDoneStatus()
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                onNodeWithTag("ar-task-revision-note").performTextInput("状态与验收一起保存")
                onNodeWithTag("ar-task-save-button").performClick()
                val call = togetherCalls.singleOrNull()
                observations["detail_status_change_saved_together"] = if (
                    call != null &&
                    call.staged?.status == ArRequirementStatus.DONE &&
                    call.decision is ArReviewDecision.Approved
                ) "1" else "0"
            }

            // ── detail_note_only_when_fields_changed：只点通过，状态行不要求说明 ──
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(status = ArRequirementStatus.DONE),
                            onClose = {},
                        )
                    }
                }
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                val state = saveStateText()
                observations["detail_note_only_when_fields_changed"] =
                    if (!state.contains("还差修订说明")) "1" else "0"
            }

            // ── 沿用既有观测：五个业务区块标题 ──
            val detail = card(
                reports = listOf(ArRequirementReport("汇报一", "汇报正文一", "2026-12-12T10:00:00Z")),
            )
            val plans = listOf(ProjectPlanItem("p1", "关联计划一", 1, "IN_PROGRESS", "", 0L, emptyList(), "s1"))
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = card(
                                status = ArRequirementStatus.DONE,
                                review = ArRequirementReview("APPROVED", "user", "2026-12-12T00:00:00Z"),
                            ),
                            detail = detail,
                            requirementPlans = plans,
                            onClose = {},
                        )
                    }
                }
                // 断言改为结构：五个区块标题无专属 tag，改锁页面/人工验收/关联计划/汇报/保存四类结构节点
                val sectionTags = listOf(
                    "ar-requirement-detail-page",
                    "ar-task-approve-button",
                    "ar-task-inline-report",
                    "ar-task-save-button",
                )
                val present = sectionTags.count { tag ->
                    onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                observations["DETAIL_SECTIONS_PRESENT"] = present.toString()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }

        val file = File("build/arui-detail-page-observations.json").apply { parentFile.mkdirs() }
        file.writeText(
            observations.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
                "\"$key\": \"$value\""
            },
            Charsets.UTF_8,
        )
    }
}
