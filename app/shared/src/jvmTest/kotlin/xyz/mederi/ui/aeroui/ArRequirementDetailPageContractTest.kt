package xyz.mederi.ui.aeroui

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.v2.runComposeUiTest
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.mvi.ArReviewDecision
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.math.abs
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

    private fun SemanticsNodeInteractionsProvider.screenshot(fileName: String) {
        val dir = File("build/reports/arui-detail-page").apply { mkdirs() }
        runCatching {
            ImageIO.write(
                onNodeWithTag("ar-requirement-detail-page").captureToImage().toAwtImage(),
                "png",
                File(dir, fileName),
            )
        }
    }

    @Test
    fun detailPageDraftSingleExitContract() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val observations = linkedMapOf<String, String>()
        try {
            // ── 沿用既有观测：整窗宽度 ──
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(requirement = card(), onClose = {})
                    }
                }
                val pageWidth = onNodeWithTag("ar-requirement-detail-page").fetchSemanticsNode().boundsInRoot.width
                val rootWidth = onRoot().fetchSemanticsNode().boundsInRoot.width
                observations["DETAIL_FULL_WIDTH"] = if (abs(pageWidth - rootWidth) < 1f) "1" else "0"
                screenshot("detail-page.png")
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
                screenshot("detail-page-save-no-change.png")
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
                screenshot("detail-page-save-needs-note.png")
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
                val topBefore = onNodeWithTag("ar-task-save-button").fetchSemanticsNode().boundsInRoot.top
                repeat(2) { onRoot().performTouchInput { swipeUp() } }
                waitForIdle()
                val topAfter = onNodeWithTag("ar-task-save-button").fetchSemanticsNode().boundsInRoot.top
                observations["detail_bottom_bar_pinned"] = if (abs(topAfter - topBefore) < 1f) "1" else "0"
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
                onNodeWithText("已完成").performScrollTo().performClick()
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                val pendingInTree = onAllNodesWithText("验收：通过（待保存）").fetchSemanticsNodes().isNotEmpty()
                val pendingInState = saveStateText().contains("验收：通过（待保存）")
                observations["detail_review_draft_pending"] = if (
                    pendingCalls.isEmpty() && pendingInTree && pendingInState
                ) "1" else "0"
                screenshot("detail-page-review-draft.png")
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
                onNodeWithText("已完成").performScrollTo().performClick()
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
                val sectionTitles = listOf("修订记录", "关联会话", "关联计划", "汇报", "人工验收")
                val present = sectionTitles.count { title ->
                    onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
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
