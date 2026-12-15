package xyz.mederi.core.bridge

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.ui.aeroui.withArRealHost

/**
 * 实验：未批准计划在「关闭/切走再回来」后是否还能恢复成审批卡。
 *
 * 场景用真实 [MederiAiCore]：建项目 + 会话，把 PENDING_APPROVAL 计划写进项目计划根
 * （与生产相同位置），再取会话快照——pendingPlanApproval 必须恢复。
 */
class PlanApprovalHydrationTest {

    private fun pendingPlan(projectId: String, sessionId: String) = Plan(
        id = "plan_hydr0001",
        projectId = projectId,
        title = "待批准计划",
        summary = "用于验证审批卡恢复",
        sessionId = sessionId,
        subtasks = listOf(
            Subtask(index = 0, name = "步骤一", status = SubtaskStatus.PENDING, planDetail = "做点事")
        ),
        status = PlanStatus.PENDING_APPROVAL,
        createdAt = "2026-12-11T00:00:00Z",
        agentMode = AgentMode.APPROVAL,
    )

    @Test
    fun `pending plan is hydrated into snapshot after reopening conversation`() = kotlinx.coroutines.test.runTest {
        withArRealHost { host ->
            val projectId = host.createProject("Hydr")
            val sessionId = host.createConversation(projectId)

            // 与生产同源：计划根取 core 运行时路径（setWorkingDirectory 只落配置，路径在装配时解析）。
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            PlanStore(projectId, plansRoot).save(pendingPlan(projectId, sessionId))

            val snapshot = host.core.getSnapshot(sessionId).getOrThrow()
            assertNotNull(snapshot.pendingPlanApproval, "重开会话后 PENDING_APPROVAL 计划必须恢复为审批卡")
            assertEquals("plan_hydr0001", snapshot.pendingPlanApproval?.id)
            assertEquals("PENDING", snapshot.pendingPlanApproval?.status)
        }
    }

    @Test
    fun `pending plan reaches the ArUI timeline as a plan card`() = kotlinx.coroutines.runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("Card")
            val sessionId = host.createConversation(projectId)
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            PlanStore(projectId, plansRoot).save(pendingPlan(projectId, sessionId))

            val repo = xyz.mederi.ui.aeroui.data.ArCoreSessionRepository(host.core)
            val items = kotlinx.coroutines.withTimeout(20_000) { repo.observeMessages(sessionId).first() }
            val timeline = xyz.mederi.ui.aeroui.projectArConversationTimeline(items)

            fun flatten(list: List<xyz.mederi.ui.aeroui.ArTimelineItem>): List<xyz.mederi.ui.aeroui.ArTimelineItem.Message> =
                list.flatMap { item ->
                    when (item) {
                        is xyz.mederi.ui.aeroui.ArTimelineItem.Message -> listOf(item)
                        is xyz.mederi.ui.aeroui.ArTimelineItem.Tools -> emptyList()
                        is xyz.mederi.ui.aeroui.ArTimelineItem.Process -> flatten(item.items)
                        is xyz.mederi.ui.aeroui.ArTimelineItem.Artifacts -> emptyList()
                    }
                }

            val planCards = flatten(timeline).mapNotNull { it.message.interaction }
                .filterIsInstance<xyz.mederi.ui.aeroui.interaction.ArConversationInteraction.Plan>()
            assertEquals(1, planCards.size, "会话时间线必须渲染待批准计划卡")
            assertEquals("plan_hydr0001", planCards.single().request.id)
        }
    }
}
