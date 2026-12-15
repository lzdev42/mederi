package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.components.ArTurnArtifactsGroup
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 本轮生成物卡片组的真 UI 观测：三型渲染 / 三路意图 / 已删除不可点 / 消息流接线 / 截图。 */
@OptIn(ExperimentalTestApi::class)
class ArTurnArtifactsUiTest {

    @Test
    fun turnArtifactsUiObservations() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val observations = linkedMapOf<String, String>()

            // 看板卡渲染与状态文案（只放一张卡，避免计划状态同文案干扰计数）。
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(ArTurnArtifact.KanbanCard(card())),
                                onOpenKanban = {},
                                onOpenPlan = {},
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                val rendered = onAllNodesWithTag("ar-turn-artifact-req-x").fetchSemanticsNodes().size.toString()
                observations["UI_KANBAN_CARD_RENDERED"] = rendered
                assertEquals("1", rendered)
            }
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(ArTurnArtifact.KanbanCard(card())),
                                onOpenKanban = {},
                                onOpenPlan = {},
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                val done = onAllNodesWithText("已完成").fetchSemanticsNodes().size
                observations["UI_DONE_STATUS_VISIBLE"] = done.toString()
                assertTrue(done >= 1, "DONE 状态徽标应可见")
            }

            // 三型点击各自派发既有意图。
            val kanbanIntents = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(ArTurnArtifact.KanbanCard(card())),
                                onOpenKanban = { kanbanIntents.add("OpenRequirementDetail:${it.id}") },
                                onOpenPlan = {},
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                onNodeWithTag("ar-turn-artifact-req-x").performClick()
                runOnIdle {
                    val observed = kanbanIntents.singleOrNull().orEmpty()
                    observations["UI_CLICK_KANBAN"] = observed
                    assertEquals("OpenRequirementDetail:req-x", observed)
                }
            }
            val planIntents = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(
                                    ArTurnArtifact.Plan(
                                        projectId = "ws",
                                        planId = "plan-x",
                                        title = "计划一",
                                        status = "IN_PROGRESS",
                                        version = 2,
                                    ),
                                ),
                                onOpenKanban = {},
                                onOpenPlan = { planIntents.add("OpenPlanDetail:${it.planId}") },
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                onNodeWithTag("ar-turn-artifact-plan-plan-x").performClick()
                runOnIdle {
                    val observed = planIntents.singleOrNull().orEmpty()
                    observations["UI_CLICK_PLAN"] = observed
                    assertEquals("OpenPlanDetail:plan-x", observed)
                }
            }
            val documentIntents = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(
                                    ArTurnArtifact.Document(
                                        ArDocumentRef("ws", "doc-x", "文档一", "docs/x.md", "text/markdown", 3, 20),
                                    ),
                                ),
                                onOpenKanban = {},
                                onOpenPlan = {},
                                onOpenDocument = { documentIntents.add("OpenDocument:${it.docId}") },
                            )
                        }
                    }
                }
                onNodeWithTag("ar-turn-artifact-doc-doc-x").performClick()
                runOnIdle {
                    val observed = documentIntents.singleOrNull().orEmpty()
                    observations["UI_CLICK_DOC"] = observed
                    assertEquals("OpenDocument:doc-x", observed)
                }
            }

            // 已删除卡：尝试点击但不得派发任何意图。
            val missingIntents = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 320.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(ArTurnArtifact.KanbanCard(card(), missing = true)),
                                onOpenKanban = { missingIntents.add("OpenRequirementDetail:${it.id}") },
                                onOpenPlan = {},
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                val clickAttempt = runCatching { onNodeWithTag("ar-turn-artifact-req-x").performClick() }
                runOnIdle {
                    observations["UI_MISSING_DISABLED"] = missingIntents.size.toString()
                    assertEquals(0, missingIntents.size, "已删除卡不得派发点击意图")
                    assertTrue(clickAttempt.isFailure || missingIntents.isEmpty(), "已删除卡点击尝试后不得派发意图")
                }
            }

            // 真消息流接线：Artifacts 时间线项渲染出卡片组。
            runComposeUiTest {
                val listState = LazyListState()
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 420.dp).background(LocalArColors.current.bgBase)) {
                            ArMessageStreamList(
                                timeline = listOf(
                                    ArTimelineItem.Message(assistantMessage()),
                                    ArTimelineItem.Artifacts("t", listOf(ArTurnArtifact.KanbanCard(card()))),
                                ),
                                listState = listState,
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                            )
                        }
                    }
                }
                val inStream = onAllNodesWithTag("ar-turn-artifacts-group").fetchSemanticsNodes().isNotEmpty()
                observations["UI_IN_STREAM"] = if (inStream) "1" else "0"
                assertTrue(inStream, "消息流应渲染本轮生成物卡片组")
            }

            // 轮次收口：真实投影出来的两轮时间线里，第一轮卡组必须落在第二轮用户消息之上（不被钉在底部）。
            runComposeUiTest {
                val listState = LazyListState()
                val timeline = projectArConversationTimeline(
                    // 同一模型工作轮次（turnId 相同）里用户插话：这正是卡组曾掉到对话最底部的场景。
                    listOf(
                        userMessage("u-1", "第一轮问题", turnId = "turn-shared"),
                        assistantToolMessage("a-1-tool", "turn-shared", "req-turn-1"),
                        userMessage("u-2", "第二轮问题", turnId = "turn-shared"),
                        assistantToolMessage("a-2-tool", "turn-shared", "req-turn-2"),
                        assistantDeliveryMessage("a-2-final", "turn-shared", "第二轮做完了"),
                    ),
                )
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier
                                .size(width = 560.dp, height = 900.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-turn-artifacts-stream"),
                        ) {
                            ArMessageStreamList(
                                timeline = timeline,
                                listState = listState,
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                            )
                        }
                    }
                }
                waitForIdle()
                runOnIdle {
                    val groups = onAllNodesWithTag("ar-turn-artifacts-group").fetchSemanticsNodes()
                    observations["UI_TURN_GROUP_COUNT"] = groups.size.toString()
                    assertTrue(groups.size >= 2, "两个对话轮次应各自渲染一组生成物")
                    val firstGroupBottom = onNodeWithTag("ar-turn-artifact-req-turn-1").getBoundsInRoot().bottom
                    val secondUserTop = onNodeWithText("第二轮问题").getBoundsInRoot().top
                    val above = firstGroupBottom <= secondUserTop
                    observations["UI_FIRST_GROUP_ABOVE_NEXT_USER"] = if (above) "1" else "0"
                    assertTrue(above, "第一轮生成物组应在第二轮用户消息之上")
                }
                waitForIdle()
                val shot = runCatching {
                    val dir = File("build/reports/arui-turn-artifacts").apply { mkdirs() }
                    val file = File(dir, "turn-group-above-next-user.png")
                    val image = onNodeWithTag("ar-turn-artifacts-stream").captureToImage().toAwtImage()
                    val written = ImageIO.write(image, "png", file)
                    if (!written || !file.exists()) error("截图未落盘：${file.absolutePath}")
                    "1"
                }.getOrDefault("0")
                observations["UI_TURN_POSITION_SHOT"] = shot
                assertEquals("1", shot, "轮次位置截图应落盘")
            }

            // 交付后收口：卡组在本轮最后一次正式交付之后、后续流式工作之前（不钉在对话最底部）。
            runComposeUiTest {
                val listState = LazyListState()
                val timeline = projectArConversationTimeline(
                    listOf(
                        userMessage("u-anchored", "请处理这轮任务", turnId = "turn-anchored"),
                        assistantToolMessage("a-anchored-tool", "turn-anchored", "req-anchored"),
                        assistantDeliveryMessage("a-anchored-final", "turn-anchored", "本轮交付"),
                        ArMessageItem(
                            id = "a-anchored-later",
                            isUser = false,
                            authorName = "Mederi",
                            content = "交付后新内容",
                            turnId = "turn-anchored",
                        ),
                    ),
                )
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier
                                .size(width = 560.dp, height = 900.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-turn-artifacts-anchored-stream"),
                        ) {
                            ArMessageStreamList(
                                timeline = timeline,
                                listState = listState,
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                            )
                        }
                    }
                }
                waitForIdle()
                runOnIdle {
                    val groups = onAllNodesWithTag("ar-turn-artifacts-group").fetchSemanticsNodes()
                    observations["UI_ANCHORED_GROUP_COUNT"] = groups.size.toString()
                    assertTrue(groups.size == 1, "交付后的轮次应渲染一组生成物")
                    val groupTop = onNodeWithTag("ar-turn-artifact-req-anchored").getBoundsInRoot().top
                    val deliveryBottom = onNodeWithText("本轮交付").getBoundsInRoot().bottom
                    val laterTop = onNodeWithText("交付后新内容").getBoundsInRoot().top
                    val anchored = deliveryBottom <= groupTop && groupTop < laterTop
                    observations["UI_ANCHORED_GROUP_AFTER_DELIVERY"] = if (anchored) "1" else "0"
                    assertTrue(anchored, "生成物组应位于本轮交付之后、后续工作内容之前")
                }
                waitForIdle()
                val shot = runCatching {
                    val dir = File("build/reports/arui-turn-artifacts").apply { mkdirs() }
                    val file = File(dir, "turn-group-after-delivery.png")
                    val image = onNodeWithTag("ar-turn-artifacts-anchored-stream").captureToImage().toAwtImage()
                    val written = ImageIO.write(image, "png", file)
                    if (!written || !file.exists()) error("截图未落盘：${file.absolutePath}")
                    "1"
                }.getOrDefault("0")
                observations["UI_ANCHORED_SHOT"] = shot
                assertEquals("1", shot, "交付后收口截图应落盘")
            }

            // 尚未交付的当前轮：真实消息流不渲染生成物组（不钉在对话最底部）。
            runComposeUiTest {
                val listState = LazyListState()
                val timeline = projectArConversationTimeline(
                    listOf(
                        userMessage("u-running", "正在工作中", turnId = "turn-running"),
                        assistantToolMessage("a-running-tool", "turn-running", "req-running"),
                        ArMessageItem(
                            id = "a-running-stream",
                            isUser = false,
                            authorName = "Mederi",
                            content = "还在处理",
                            turnId = "turn-running",
                            isStreaming = true,
                        ),
                    ),
                )
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 640.dp).background(LocalArColors.current.bgBase)) {
                            ArMessageStreamList(
                                timeline = timeline,
                                listState = listState,
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                            )
                        }
                    }
                }
                waitForIdle()
                runOnIdle {
                    val count = onAllNodesWithTag("ar-turn-artifacts-group").fetchSemanticsNodes().size
                    observations["UI_RUNNING_TURN_GROUP_COUNT"] = count.toString()
                    assertEquals(0, count, "尚未交付的当前轮不应把生成物组钉在底部")
                }
            }

            // 三型 + 已删除态同屏截图。
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(width = 560.dp, height = 560.dp).background(LocalArColors.current.bgBase)) {
                            ArTurnArtifactsGroup(
                                artifacts = listOf(
                                    ArTurnArtifact.KanbanCard(card("req-shot")),
                                    ArTurnArtifact.Plan(
                                        projectId = "ws",
                                        planId = "plan-shot",
                                        title = "计划一",
                                        status = "IN_PROGRESS",
                                        version = 2,
                                        summary = "计划摘要",
                                    ),
                                    ArTurnArtifact.Document(
                                        ArDocumentRef("ws", "doc-shot", "文档一", "docs/x.md", "text/markdown", 3, 20),
                                    ),
                                    ArTurnArtifact.KanbanCard(card("req-deleted"), missing = true),
                                ),
                                onOpenKanban = {},
                                onOpenPlan = {},
                                onOpenDocument = {},
                            )
                        }
                    }
                }
                waitForIdle()
                val shot = runCatching {
                    val dir = File("build/reports/arui-turn-artifacts").apply { mkdirs() }
                    val file = File(dir, "artifacts-group.png")
                    val image = onNodeWithTag("ar-turn-artifacts-group").captureToImage().toAwtImage()
                    val written = ImageIO.write(image, "png", file)
                    if (!written || !file.exists()) error("截图未落盘：${file.absolutePath}")
                    "1"
                }.getOrDefault("0")
                observations["UI_SHOT"] = shot
                assertEquals("1", shot, "生成物组截图应落盘")
            }

            writeObservations(observations)
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    private fun card(
        id: String = "req-x",
        status: ArRequirementStatus = ArRequirementStatus.DONE,
    ) = ArRequirementItem(
        id = id,
        projectId = "ws",
        title = "需求卡",
        summary = "卡片摘要",
        status = status,
        updatedAtLabel = "刚刚",
    )

    private fun assistantMessage() = ArMessageItem(
        id = "msg-assistant",
        isUser = false,
        authorName = "Mederi",
        content = "助手消息",
        turnId = "t",
    )

    private fun userMessage(id: String, content: String, turnId: String = "turn-of-$id") = ArMessageItem(
        id = id,
        isUser = true,
        authorName = "You",
        content = content,
        turnId = turnId,
    )

    private fun assistantToolMessage(id: String, turnId: String, cardId: String) = ArMessageItem(
        id = id,
        isUser = false,
        authorName = "Mederi",
        content = "",
        turnId = turnId,
        toolCall = ToolCallUi(
            id = "call-$id",
            name = "kanban_tool",
            state = ToolCallState.Completed(
                input = mapOf("operation" to "add"),
                output = buildJsonObject {
                    put("id", JsonPrimitive(cardId))
                    put("projectId", JsonPrimitive("ws"))
                    put("type", JsonPrimitive("REQUIREMENT"))
                    put("title", JsonPrimitive("需求卡 $cardId"))
                    put("status", JsonPrimitive("BACKLOG"))
                    put("createdAt", JsonPrimitive(1L))
                    put("updatedAt", JsonPrimitive(2L))
                }.toString(),
            ),
        ),
    )

    private fun assistantDeliveryMessage(id: String, turnId: String, content: String) = ArMessageItem(
        id = id,
        isUser = false,
        authorName = "Mederi",
        content = content,
        turnId = turnId,
        isFinalAnswer = true,
    )

    private fun writeObservations(observations: Map<String, String>) {
        val file = File("build/arui-turn-artifacts-ui-observations.json").apply { parentFile.mkdirs() }
        val payload = buildJsonObject {
            observations.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
        }
        file.writeText(Json.encodeToString(JsonElement.serializer(), payload), Charsets.UTF_8)
    }
}
