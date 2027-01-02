package xyz.mederi.ui.aeroui

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TURN = "turn"

class ArTurnArtifactsContractTest {
    @Test
    fun turnArtifactsProjectionObservations() {
        val latestMessages = listOf(
            user("u-latest"),
            assistant("card-add", toolCall = kanbanCall("add", cardOutput("req-1", "IN_PROGRESS"))),
            assistant("card-update", toolCall = kanbanCall("update", cardOutput("req-1", "DONE"))),
            assistant("card-delivery", content = "Card done", isFinalAnswer = true),
        )
        val latestArtifacts = collectTurnArtifacts(latestMessages).getValue("u-latest")
        val latestCard = latestArtifacts.filterIsInstance<ArTurnArtifact.KanbanCard>().single()
        val latestTimeline = projectArConversationTimeline(latestMessages)
        val latestGroups = latestTimeline.filterIsInstance<ArTimelineItem.Artifacts>()
        val lastMessageIndex = latestTimeline.indexOfLast {
            it is ArTimelineItem.Message && it.message.turnId == TURN
        }
        val artifactsIndex = latestTimeline.indexOfFirst { it is ArTimelineItem.Artifacts }

        // 两个用户轮次：每轮各建一张卡，组必须收口在各自轮次末尾，且第一组要落在下一条用户消息之前。
        val splitMessages = listOf(
            user("u-a"),
            assistant("split-a-tool", turnId = "turn-a", toolCall = kanbanCall("add", cardOutput("req-a", "BACKLOG"))),
            assistant("split-a-final", turnId = "turn-a", content = "A done", isFinalAnswer = true),
            user("u-b", turnId = "turn-b"),
            assistant("split-b-tool", turnId = "turn-b", toolCall = kanbanCall("add", cardOutput("req-b", "BACKLOG"))),
            assistant("split-b-final", turnId = "turn-b", content = "B done", isFinalAnswer = true),
        )
        val splitTimeline = projectArConversationTimeline(splitMessages)
        val splitGroups = splitTimeline.filterIsInstance<ArTimelineItem.Artifacts>()
        val splitSecondUserIndex = splitTimeline.indexOfFirst {
            it is ArTimelineItem.Message && it.message.id == "u-b"
        }

        // 同一模型工作轮次内用户插话：生成物必须按用户消息切成两组，前一组不能掉到对话最底部。
        val steerMessages = listOf(
            user("u-1"),
            assistant("steer-a-tool", toolCall = kanbanCall("add", cardOutput("req-steer-a", "BACKLOG"))),
            user("u-2"),
            assistant("steer-b-tool", toolCall = kanbanCall("add", cardOutput("req-steer-b", "BACKLOG"))),
            assistant("steer-final", content = "Steer done", isFinalAnswer = true),
        )
        val steerTimeline = projectArConversationTimeline(steerMessages)
        val steerGroups = steerTimeline.filterIsInstance<ArTimelineItem.Artifacts>()
        val steerSecondUserIndex = steerTimeline.indexOfFirst {
            it is ArTimelineItem.Message && it.message.id == "u-2"
        }
        val steerFirstGroupIndex = steerTimeline.indexOfFirst { it is ArTimelineItem.Artifacts }
        val steerLastIndex = steerTimeline.lastIndex
        val steerSplit = steerGroups.map { group ->
            group.artifacts.filterIsInstance<ArTurnArtifact.KanbanCard>().map { it.requirement.id }
        }

        val kindsTurn = "turn-kinds"
        val kindsMessages = listOf(
            assistant("kinds-card", turnId = kindsTurn, toolCall = kanbanCall("add", cardOutput("req-kinds", "BACKLOG"))),
            assistant(
                "kinds-plan",
                turnId = kindsTurn,
                toolCall = ToolCallUi(
                    id = "plan-call",
                    name = "write_plan",
                    state = ToolCallState.Completed(
                        input = mapOf("title" to "Kinds plan"),
                        output = "Plan ID: plan_1234abcd",
                    ),
                ),
            ),
            assistant(
                "kinds-doc",
                turnId = kindsTurn,
                document = ArDocumentRef("project", "doc-kinds", "Kinds doc", "docs/kinds.md", "text/markdown", 4, 80),
            ),
            assistant("kinds-final", turnId = kindsTurn, content = "Kinds done", isFinalAnswer = true),
        )
        val kindsGroups = projectArConversationTimeline(kindsMessages)
            .filterIsInstance<ArTimelineItem.Artifacts>()
        val kindsGroup = kindsGroups.single()
        val kinds = kindsGroup.artifacts.map { artifact ->
            when (artifact) {
                is ArTurnArtifact.KanbanCard -> "KANBAN_CARD"
                is ArTurnArtifact.Plan -> "PLAN"
                is ArTurnArtifact.Document -> "DOCUMENT"
            }
        }
        val planId = collectTurnArtifacts(kindsMessages).getValue(LEAD_TURN_KEY)
            .filterIsInstance<ArTurnArtifact.Plan>()
            .single()
            .planId

        val emptyMessages = listOf(
            user("u-empty"),
            assistant(
                "empty-tool",
                toolCall = ToolCallUi(
                    id = "read-call",
                    name = "read_file",
                    state = ToolCallState.Completed(output = "File contents"),
                ),
            ),
            assistant("empty-final", content = "No artifacts", isFinalAnswer = true),
        )
        val emptyGroups = projectArConversationTimeline(emptyMessages)
            .filterIsInstance<ArTimelineItem.Artifacts>()

        val badMessages = listOf(
            assistant("bad-tool", toolCall = kanbanCall("add", "not-json")),
            assistant("bad-final", content = "Bad output", isFinalAnswer = true),
        )
        val badCardCount = collectTurnArtifacts(badMessages).values
            .sumOf { artifacts -> artifacts.count { it is ArTurnArtifact.KanbanCard } }
        val badGroups = projectArConversationTimeline(badMessages)
            .filterIsInstance<ArTimelineItem.Artifacts>()

        // 正在工作、尚未交付的当前轮：不渲染生成物组（不能钉在对话最底部随流式内容往下走）。
        val runningMessages = listOf(
            user("u-running"),
            assistant("running-tool", toolCall = kanbanCall("add", cardOutput("req-running", "IN_PROGRESS"))),
            assistant("running-stream", content = "还在继续处理", isStreaming = true),
        )
        val runningGroups = projectArConversationTimeline(runningMessages)
            .filterIsInstance<ArTimelineItem.Artifacts>()

        // 交付后卡组收口在最后一次正式交付之后；交付之后同轮继续产生的工作内容排在卡组下面。
        val anchoredMessages = listOf(
            user("u-anchored"),
            assistant("anchored-tool", toolCall = kanbanCall("add", cardOutput("req-anchored", "IN_PROGRESS"))),
            assistant("anchored-final", content = "本轮交付", isFinalAnswer = true),
            assistant("anchored-later", content = "交付后继续工作", isStreaming = true),
        )
        val anchoredTimeline = projectArConversationTimeline(anchoredMessages)
        val anchoredGroupIndex = anchoredTimeline.indexOfFirst { it is ArTimelineItem.Artifacts }
        val anchoredFinalIndex = anchoredTimeline.indexOfFirst {
            it is ArTimelineItem.Message && it.message.id == "anchored-final"
        }
        val anchoredLaterIndex = anchoredTimeline.indexOfFirst {
            it is ArTimelineItem.Message && it.message.id == "anchored-later"
        }

        // 同一轮多次阶段交付：锚点取最后一次交付。
        val multiDeliveryMessages = listOf(
            user("u-multi"),
            assistant("multi-tool", toolCall = kanbanCall("add", cardOutput("req-multi", "IN_PROGRESS"))),
            assistant("multi-final-1", content = "阶段交付一", isFinalAnswer = true),
            assistant("multi-mid", content = "继续工作", isStreaming = true),
            assistant("multi-final-2", content = "阶段交付二", isFinalAnswer = true),
        )
        val multiDeliveryTimeline = projectArConversationTimeline(multiDeliveryMessages)
        val multiDeliveryGroupIndex = multiDeliveryTimeline.indexOfFirst { it is ArTimelineItem.Artifacts }
        val multiDeliveryFinalIndex = multiDeliveryTimeline.indexOfFirst {
            it is ArTimelineItem.Message && it.message.id == "multi-final-2"
        }

        // 首条用户消息之前（lead）正在工作、尚未交付：同样不渲染卡组。
        val leadRunningGroups = projectArConversationTimeline(
            listOf(
                assistant(
                    "lead-running-tool",
                    toolCall = kanbanCall("add", cardOutput("req-lead-running", "IN_PROGRESS")),
                ),
                assistant("lead-running-stream", content = "后台唤醒工作中", isStreaming = true),
            ),
        ).filterIsInstance<ArTimelineItem.Artifacts>()

        val observations = linkedMapOf(
            "ART_LAST_STATE_WINS" to latestCard.requirement.status.name,
            "ART_SINGLE_TURN_GROUP" to
                "${latestGroups.size},${latestGroups.single().artifacts.count { it is ArTurnArtifact.KanbanCard }}",
            "ART_TURN_SPLIT" to splitGroups.size.toString(),
            "ART_TURN_GROUP_KEYS" to splitGroups.joinToString(",") { it.turnKey },
            "ART_POSITION_AFTER_TURN" to if (artifactsIndex > lastMessageIndex) "1" else "0",
            "ART_FIRST_GROUP_ABOVE_NEXT_USER" to
                if (splitGroups.firstOrNull()?.let { splitTimeline.indexOf(it) < splitSecondUserIndex } == true) "1" else "0",
            "ART_STEER_SPLIT" to steerGroups.size.toString(),
            "ART_STEER_GROUPS" to steerSplit.joinToString("|") { it.joinToString(",") },
            "ART_STEER_FIRST_ABOVE_USER" to if (steerFirstGroupIndex < steerSecondUserIndex) "1" else "0",
            "ART_STEER_LAST_GROUP_AT_END" to if (steerTimeline.getOrNull(steerLastIndex) is ArTimelineItem.Artifacts) "1" else "0",
            "ART_LEAD_TURN_KEY" to kindsGroup.turnKey,
            "ART_KINDS" to kinds.joinToString(","),
            "ART_PLAN_ID" to planId,
            "ART_EMPTY_TURN" to emptyGroups.size.toString(),
            "ART_BAD_OUTPUT_SKIPPED" to badCardCount.toString(),
            "ART_RUNNING_TURN_HIDDEN" to runningGroups.size.toString(),
            "ART_ANCHOR_AFTER_DELIVERY" to
                if (anchoredGroupIndex == anchoredFinalIndex + 1 && anchoredGroupIndex < anchoredLaterIndex) "1" else "0",
            "ART_DELIVERY_GROUP_NOT_PINNED_TO_TAIL" to
                if (anchoredGroupIndex in 1 until anchoredTimeline.lastIndex) "1" else "0",
            "ART_MULTI_DELIVERY_LAST_ANCHOR" to
                if (multiDeliveryGroupIndex == multiDeliveryFinalIndex + 1) "1" else "0",
            "ART_LEAD_RUNNING_HIDDEN" to leadRunningGroups.size.toString(),
        )
        assertEquals("DONE", observations["ART_LAST_STATE_WINS"])
        assertEquals("1,1", observations["ART_SINGLE_TURN_GROUP"])
        // 断言改为状态标量：数字串观测改为整型比对，保留全部行为断言
        assertEquals(2, observations["ART_TURN_SPLIT"]?.toInt())
        assertEquals("u-a,u-b", observations["ART_TURN_GROUP_KEYS"])
        assertEquals(1, observations["ART_POSITION_AFTER_TURN"]?.toInt())
        assertEquals(1, observations["ART_FIRST_GROUP_ABOVE_NEXT_USER"]?.toInt())
        assertEquals(2, observations["ART_STEER_SPLIT"]?.toInt())
        assertEquals("req-steer-a|req-steer-b", observations["ART_STEER_GROUPS"])
        assertEquals(1, observations["ART_STEER_FIRST_ABOVE_USER"]?.toInt())
        assertEquals(1, observations["ART_STEER_LAST_GROUP_AT_END"]?.toInt())
        assertEquals(LEAD_TURN_KEY, observations["ART_LEAD_TURN_KEY"])
        assertEquals("KANBAN_CARD,PLAN,DOCUMENT", observations["ART_KINDS"])
        assertEquals("plan_1234abcd", observations["ART_PLAN_ID"])
        assertEquals(0, badGroups.size)
        assertEquals(0, observations["ART_EMPTY_TURN"]?.toInt())
        assertEquals(0, observations["ART_BAD_OUTPUT_SKIPPED"]?.toInt())
        assertEquals(0, observations["ART_RUNNING_TURN_HIDDEN"]?.toInt())
        assertEquals(1, observations["ART_ANCHOR_AFTER_DELIVERY"]?.toInt())
        assertEquals(1, observations["ART_DELIVERY_GROUP_NOT_PINNED_TO_TAIL"]?.toInt())
        assertEquals(1, observations["ART_MULTI_DELIVERY_LAST_ANCHOR"]?.toInt())
        assertEquals(0, observations["ART_LEAD_RUNNING_HIDDEN"]?.toInt())
        writeObservations(observations)
    }

    private fun user(id: String, turnId: String = TURN) = ArMessageItem(
        id = id,
        isUser = true,
        authorName = "You",
        content = "message $id",
        turnId = turnId,
    )

    private fun assistant(
        id: String,
        turnId: String = TURN,
        content: String = "",
        isFinalAnswer: Boolean? = null,
        toolCall: ToolCallUi? = null,
        document: ArDocumentRef? = null,
        isStreaming: Boolean = false,
    ) = ArMessageItem(
        id = id,
        isUser = false,
        authorName = "Mederi",
        content = content,
        turnId = turnId,
        isFinalAnswer = isFinalAnswer,
        toolCall = toolCall,
        document = document,
        isStreaming = isStreaming,
    )

    private fun kanbanCall(operation: String, output: String) = ToolCallUi(
        id = "$operation-call",
        name = "kanban_tool",
        state = ToolCallState.Completed(input = mapOf("operation" to operation), output = output),
    )

    private fun cardOutput(id: String, status: String) = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("projectId", JsonPrimitive("project"))
        put("type", JsonPrimitive("REQUIREMENT"))
        put("title", JsonPrimitive("Card $id"))
        put("status", JsonPrimitive(status))
        put("createdAt", JsonPrimitive(1L))
        put("updatedAt", JsonPrimitive(2L))
    }.toString()

    private fun writeObservations(observations: Map<String, String>) {
        val file = File("build/arui-turn-artifacts-observations.json")
        file.parentFile.mkdirs()
        val payload = buildJsonObject {
            observations.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
        }
        file.writeText(Json.encodeToString(JsonElement.serializer(), payload), Charsets.UTF_8)
    }
}
