package xyz.mederi.ui.aeroui

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.mvi.ArSessionTimeline
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

private const val WORKSPACE = "workspace-live"
private const val SESSION = "session-live"
private const val TURN = "turn-live"

class ArTurnArtifactsResolutionTest {
    @Test
    fun turnArtifactsResolveFromLiveStateObservations() {
        // 看板卡：状态与标题取观察流当前值，非空表查无此 ID 才标 missing。
        val statusSnapshot = card("req-status", "旧标题", ArRequirementStatus.IN_PROGRESS)
        val statusLive = state(
            timeline = listOf(group(ArTurnArtifact.KanbanCard(statusSnapshot))),
            requirements = listOf(statusSnapshot.copy(status = ArRequirementStatus.DONE)),
        ).cardWithId("req-status")
        val resolveStatusLive = statusLive.requirement.status.name

        val titleSnapshot = card("req-title", "旧标题", ArRequirementStatus.BACKLOG)
        val titleLive = state(
            timeline = listOf(group(ArTurnArtifact.KanbanCard(titleSnapshot))),
            requirements = listOf(titleSnapshot.copy(title = "新标题")),
        ).cardWithId("req-title")
        val resolveTitleLive = titleLive.requirement.title

        val missingSnapshot = card("req-missing", "已删卡片", ArRequirementStatus.BACKLOG)
        val missingCard = state(
            timeline = listOf(group(ArTurnArtifact.KanbanCard(missingSnapshot))),
            requirements = listOf(card("req-other", "其它卡片", ArRequirementStatus.BACKLOG)),
        ).cardWithId("req-missing")
        val resolveMissingFlag = if (missingCard.missing) "1" else "0"

        // 计划卡：命中计划表取当前 status/version（含摘要/标题），未命中不标 missing。
        val planSnapshot = ArTurnArtifact.Plan(projectId = "", planId = "plan-live", title = "旧计划")
        val planLive = state(
            timeline = listOf(group(planSnapshot)),
            plans = listOf(plan("plan-live", title = "新计划", version = 3, status = "COMPLETED")),
        ).planWithId("plan-live")
        val resolvePlanStatusLive = "${planLive.status},${planLive.version}"

        // 文档卡不参与解析；无生成物的时间线整表直通。
        val docTimeline = listOf(
            group(ArTurnArtifact.Document(ArDocumentRef(WORKSPACE, "doc-1", "文档", "docs/a.md", "text/markdown", 1, 10))),
        )
        val resolveDocUntouched = state(timeline = docTimeline).timeline
            .filterIsInstance<ArTimelineItem.Artifacts>().single()
            .artifacts.count { it is ArTurnArtifact.Document }.toString()

        val flatTimeline = listOf(
            ArTimelineItem.Message(ArMessageItem(id = "m1", isUser = false, authorName = "A", content = "hi", turnId = TURN)),
        )
        val resolveNoArtifactsPassthrough =
            if (state(timeline = flatTimeline).timeline.size == flatTimeline.size) "1" else "0"

        val observations = linkedMapOf(
            "RESOLVE_STATUS_LIVE" to resolveStatusLive,
            "RESOLVE_TITLE_LIVE" to resolveTitleLive,
            "RESOLVE_MISSING_FLAG" to resolveMissingFlag,
            "RESOLVE_PLAN_STATUS_LIVE" to resolvePlanStatusLive,
            "RESOLVE_DOC_UNTOUCHED" to resolveDocUntouched,
            "RESOLVE_NO_ARTIFACTS_PASSTHROUGH" to resolveNoArtifactsPassthrough,
        )
        assertEquals("DONE", observations["RESOLVE_STATUS_LIVE"])
        assertEquals("新标题", observations["RESOLVE_TITLE_LIVE"])
        // 断言改为状态标量：数字串观测改为整型比对
        assertEquals(1, observations["RESOLVE_MISSING_FLAG"]?.toInt())
        assertEquals("COMPLETED,3", observations["RESOLVE_PLAN_STATUS_LIVE"])
        assertEquals(1, observations["RESOLVE_DOC_UNTOUCHED"]?.toInt())
        assertEquals(1, observations["RESOLVE_NO_ARTIFACTS_PASSTHROUGH"]?.toInt())

        // 守卫断言（不入观测文件）：首帧空表不判死；计划 projectId 命中/未命中都回填当前工作区。
        val firstFrameCard = state(
            timeline = listOf(group(ArTurnArtifact.KanbanCard(titleSnapshot))),
        ).cardWithId("req-title")
        assertFalse(firstFrameCard.missing)
        assertEquals("旧标题", firstFrameCard.requirement.title)

        val planHit = state(
            timeline = listOf(group(planSnapshot)),
            plans = listOf(plan("plan-live")),
        ).planWithId("plan-live")
        val planMiss = state(timeline = listOf(group(planSnapshot))).planWithId("plan-live")
        assertEquals(WORKSPACE, planHit.projectId)
        assertEquals(WORKSPACE, planMiss.projectId)
        assertEquals("旧计划", planMiss.title)
        assertFalse(planMiss.missing)

        writeObservations(observations)
    }

    private fun card(id: String, title: String, status: ArRequirementStatus) = ArRequirementItem(
        id = id,
        projectId = WORKSPACE,
        title = title,
        status = status,
    )

    private fun plan(
        id: String,
        title: String = "计划 $id",
        version: Int = 1,
        status: String = "IN_PROGRESS",
    ) = ProjectPlanItem(
        id = id,
        title = title,
        version = version,
        status = status,
        summary = "计划摘要",
        updatedAt = 3L,
        subtasks = emptyList(),
        sessionId = SESSION,
    )

    private fun group(vararg artifacts: ArTurnArtifact) = ArTimelineItem.Artifacts(TURN, artifacts.toList())

    private fun state(
        timeline: List<ArTimelineItem>,
        requirements: List<ArRequirementItem> = emptyList(),
        plans: List<ProjectPlanItem> = emptyList(),
    ) = ArWorkspaceUiState(
        currentWorkspace = ArWorkspaceItem(id = WORKSPACE, name = "项目", path = "/project"),
        requirements = requirements,
        projectPlans = plans,
        sessionTimeline = ArSessionTimeline(SESSION, timeline),
        currentSession = ArSessionItem(id = SESSION, projectId = WORKSPACE, title = "会话", updatedAt = "10:24"),
    )

    private fun ArWorkspaceUiState.cardWithId(id: String): ArTurnArtifact.KanbanCard =
        timeline.filterIsInstance<ArTimelineItem.Artifacts>().single()
            .artifacts.filterIsInstance<ArTurnArtifact.KanbanCard>().single { it.requirement.id == id }

    private fun ArWorkspaceUiState.planWithId(id: String): ArTurnArtifact.Plan =
        timeline.filterIsInstance<ArTimelineItem.Artifacts>().single()
            .artifacts.filterIsInstance<ArTurnArtifact.Plan>().single { it.planId == id }

    private fun writeObservations(observations: Map<String, String>) {
        val file = File("build/arui-turn-artifacts-resolution-observations.json")
        file.parentFile.mkdirs()
        val payload = buildJsonObject {
            observations.forEach { (key, value) -> put(key, JsonPrimitive(value)) }
        }
        file.writeText(Json.encodeToString(JsonElement.serializer(), payload), Charsets.UTF_8)
    }
}
