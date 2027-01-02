package xyz.mederi.core.contract

import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.VoidRequestStatus
import xyz.mederi.server.serverModule
import xyz.mederi.ui.aeroui.withArRealHost

/** ST1 契约四处同步：作废请求进快照 + 批准/拒绝方法 + 项目计划待批标记。观测写 build/plan-void-contract-obs.json。 */
class PlanVoidRequestContractTest {

    private companion object {
        val observationFile = File("build/plan-void-contract-obs.json")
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

        fun pendingVoidPlan(projectId: String, sessionId: String, planId: String) = Plan(
            id = planId,
            projectId = projectId,
            title = "待批作废计划",
            summary = "用于验证作废请求契约",
            sessionId = sessionId,
            subtasks = listOf(Subtask(index = 0, name = "步骤一", planDetail = "做点事")),
            status = PlanStatus.IN_PROGRESS,
            createdAt = "2026-12-11T00:00:00Z",
            agentMode = AgentMode.APPROVAL,
            voidReason = "需求已变更，需要作废",
            voidRequestStatus = VoidRequestStatus.PENDING,
        )
    }

    @Test
    fun st1_snapshot_pending_hydrated() = runTest {
        withArRealHost { host ->
            val projectId = host.createProject("VoidHydration")
            val sessionId = host.createConversation(projectId)
            val planId = "plan_void_hydr_1"
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            PlanStore(projectId, plansRoot).save(pendingVoidPlan(projectId, sessionId, planId))

            val snapshot = host.core.getSnapshot(sessionId).getOrThrow()
            val request = snapshot.planVoidRequests.find { it.planId == planId }
            assertNotNull(request, "快照必须带出待批作废请求")
            assertEquals("PENDING", request.status)
            assertTrue(request.reason.isNotBlank(), "作废理由必须透出")
            record("st1_snapshot_pending_hydrated", request.status)
        }
    }

    @Test
    fun st1_snapshot_rejected_after_resolve() = runTest {
        withArRealHost { host ->
            val projectId = host.createProject("VoidReject")
            val sessionId = host.createConversation(projectId)
            val planId = "plan_void_reject_1"
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            val store = PlanStore(projectId, plansRoot)
            store.save(pendingVoidPlan(projectId, sessionId, planId))

            host.core.resolvePlanVoidRequest(sessionId, planId, approved = false).getOrThrow()
            val snapshot = host.core.getSnapshot(sessionId).getOrThrow()
            val request = snapshot.planVoidRequests.find { it.planId == planId }
            assertNotNull(request, "拒绝后作废请求仍应留在快照里")
            assertEquals("REJECTED", request.status)
            assertEquals(PlanStatus.IN_PROGRESS.name, requireNotNull(store.load(planId)).status.name)
            record("st1_snapshot_rejected_after_resolve", request.status)
        }
    }

    @Test
    fun st1_route_approve_voids_plan() = testApplication {
        withArRealHost { host ->
            val projectId = host.createProject("VoidRoute")
            val sessionId = host.createConversation(projectId)
            val planId = "plan_void_route_1"
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            PlanStore(projectId, plansRoot).save(pendingVoidPlan(projectId, sessionId, planId))

            application {
                serverModule(
                    aiCore = host.core,
                    ready = ReadyInfo(ready = true, configDir = File(host.root, "config").path),
                )
            }
            val response = client.post("/v1/sessions/$sessionId/plans/$planId/void-request") {
                contentType(ContentType.Application.Json)
                setBody("""{"approved":true}""")
            }
            val voidedFile = File(plansRoot, "plans-voided/$planId/plan.json")
            assertTrue(voidedFile.isFile, "批准作废后计划文件应移入 plans-voided/")
            val diskStatus = Json.decodeFromString(Plan.serializer(), voidedFile.readText()).status.name
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("VOIDED", diskStatus)
            record(
                "st1_route_approve_voids_plan",
                "${if (response.status.value == 200) "OK" else "HTTP_${response.status.value}"}:$diskStatus",
            )
        }
    }

    @Test
    fun st1_project_plan_pending_flag() = runTest {
        withArRealHost { host ->
            val projectId = host.createProject("VoidPendingFlag")
            val sessionId = host.createConversation(projectId)
            val planId = "plan_void_flag_1"
            val plansRoot = requireNotNull(host.core.runtimePaths).projectPlansRoot(projectId)
            PlanStore(projectId, plansRoot).save(pendingVoidPlan(projectId, sessionId, planId))

            val items = host.core.getProjectPlans(projectId).getOrThrow()
            val item = items.find { it.id == planId }
            assertNotNull(item, "项目计划列表必须包含该计划")
            assertEquals(true, item.voidRequestPending)
            record("st1_project_plan_pending_flag", item.voidRequestPending.toString())
        }
    }
}
