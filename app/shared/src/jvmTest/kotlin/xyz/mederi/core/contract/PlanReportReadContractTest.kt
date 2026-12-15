package xyz.mederi.core.contract

import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.post
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import java.net.InetSocketAddress
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.bridge.ServerAiCore
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.server.serverModule
import xyz.mederi.ui.aeroui.withArRealHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 计划汇报已读契约：DTO 旧 wire 缺省、server 路由、真宿主读表投影 + observe 重拉、
 * 状态不变，以及 ServerAiCore REST 客户端。观测写 build/plan-report-read-contract-observations.json。
 */
class PlanReportReadContractTest {

    private companion object {
        const val PLAN_ID = "plan-report-read"
        val observationFile = File("build/plan-report-read-contract-observations.json")
        val json = Json { ignoreUnknownKeys = true }

        fun record(key: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val payload = buildJsonObject {
                existing.forEach { (name, value) -> put(name, value) }
                put(key, observed)
            }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    /** 旧 wire 无 reportRead 键 → kotlinx 走 DTO 默认值 false。 */
    @Test
    fun legacyWireDefaultsToUnread() {
        val legacy = """{"id":"p","title":"t","version":1,"status":"COMPLETED","summary":"s","updatedAt":1,"subtasks":[],"sessionId":"c"}"""
        val item = json.decodeFromString<ProjectPlanItem>(legacy)
        assertEquals(false, item.reportRead)
        record("DTO_LEGACY_DEFAULT", if (item.reportRead) "1" else "0")
    }

    /** 路由薄转调契约写方法，成功 → 200。 */
    @Test
    fun markReportReadRouteSucceeds() = testApplication {
        val mock = object : AiCore by MockAiCore() {
            override suspend fun markPlanReportRead(projectId: String, planId: String): Result<Unit> =
                Result.success(Unit)
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }

        val response = client.post("/v1/projects/proj-1/plans/plan-x/report-read")
        assertEquals(HttpStatusCode.OK, response.status)
        record("MARK_ROUTE_STATUS", response.status.value.toString())
    }

    /** 真桥 + 真 PlanStore：标记只写读表，列表投影出 reportRead、状态不变，观察流收到刷新帧。 */
    @Test
    fun realHostProjectsReadFlagAndRefreshesPlanList() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("PlanReportRead")
            val sessionId = host.createConversation(projectId)
            val paths = requireNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))
            store.save(
                Plan(
                    id = PLAN_ID,
                    projectId = projectId,
                    sessionId = sessionId,
                    title = "汇报已读契约",
                    summary = "真计划摘要",
                    subtasks = listOf(
                        Subtask(0, "完成汇报", planDetail = "演示已读闭环"),
                    ),
                    status = PlanStatus.COMPLETED,
                    createdAt = "2026-12-10T00:00:00Z",
                    agentMode = AgentMode.APPROVAL,
                    version = 1,
                ),
            )

            val latest = MutableStateFlow<List<ProjectPlanItem>>(emptyList())
            val collector = launch {
                host.core.observeProjectPlans(projectId).collect { latest.value = it }
            }
            try {
                // 首帧到达后再标记，确保观察流已订阅本地 revision
                until { latest.value.any { it.id == PLAN_ID } }
                assertEquals(false, latest.value.first { it.id == PLAN_ID }.reportRead)

                host.core.markPlanReportRead(projectId, PLAN_ID).getOrThrow()

                val refreshed = runCatching {
                    withTimeout(10_000) {
                        while (latest.value.firstOrNull { it.id == PLAN_ID }?.reportRead != true) delay(10)
                        true
                    }
                }.getOrDefault(false)
                record("OBSERVE_REFRESH", if (refreshed) "1" else "0")
                assertTrue(refreshed, "标记已读后 observeProjectPlans 应收到 reportRead=true 的帧")

                val item = host.core.getProjectPlans(projectId).getOrThrow().first { it.id == PLAN_ID }
                record("HTTP_FLAG_SET", if (item.reportRead) "1" else "0")
                record("MARK_KEEPS_STATUS", item.status)
                assertEquals(true, item.reportRead)
                assertEquals("COMPLETED", item.status)
            } finally {
                collector.cancel()
            }
        }
    }

    /** 遥控端 REST 客户端：任意 POST 返回 200 + {} 时标记成功。 */
    @Test
    fun remoteClientPostsMarkReportRead() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val bytes = "{}".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", ContentType.Application.Json.toString())
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = ServerAiCore("http://127.0.0.1:${server.address.port}")
            assertTrue(client.markPlanReportRead("proj", "plan").isSuccess)
            record("SERVER_CLIENT_MARK", "1")
        } finally {
            server.stop(0)
        }
    }
}
