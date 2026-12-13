package xyz.mederi.core.contract

import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.ServerAiCore
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.server.serverModule
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST4 项目级计划契约：server 路由 + ServerAiCore REST 桥都拿到 core 原样状态与版本号。
 * 沿用 WorkspaceHttpTest 的 mock AiCore + Ktor testApplication 模式，观测写 build/pp-http-observations.json。
 */
class ProjectPlansHttpTest {

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val plans = listOf(
            ProjectPlanItem(
                "plan-active", "Active plan", 1, "IN_PROGRESS", "active summary", 200L,
                listOf(ProjectPlanSubtaskItem(0, "wire subtask", "IN_PROGRESS")), "conv-1",
            ),
            ProjectPlanItem(
                "plan-done", "Done plan", 2, "COMPLETED", "done summary", 100L,
                emptyList(), "conv-2",
            ),
        )
        val observationFile = File("build/pp-http-observations.json")

        fun record(caseId: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val observations = existing + (caseId to observed)
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(observations), Charsets.UTF_8,
            )
        }
    }

    @Test
    fun projectPlansRouteReturnsAllProjectPlansWithRawStatusAndVersion() = testApplication {
        val mock = object : AiCore by MockAiCore() {
            override suspend fun getProjectPlans(projectId: String): Result<List<ProjectPlanItem>> =
                Result.success(plans)
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }

        val response = client.get("/v1/projects/proj-1/plans")
        assertEquals(HttpStatusCode.OK, response.status)
        val observed = response.bodyAsText()
        val items = json.decodeFromString<List<ProjectPlanItem>>(observed)
        assertEquals(2, items.size)
        assertEquals("IN_PROGRESS", items.first().status)
        assertEquals(1, items.first().version)
        assertEquals("wire subtask", items.first().subtasks.single().name)
        assertEquals("conv-1", items.first().sessionId)
        record("ST4_HTTP_PROJECT_PLANS", "${items.size},${items.first().version}")
    }

    @Test
    fun remoteBridgeRequestsProjectPlansOverHttp() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val payload = json.encodeToString(ListSerializer(ProjectPlanItem.serializer()), plans)
        server.createContext("/v1/projects/proj-1/plans") { exchange ->
            val bytes = payload.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", ContentType.Application.Json.toString())
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = ServerAiCore("http://127.0.0.1:${server.address.port}", passwordProvider = { "secret" })
            val items = client.getProjectPlans("proj-1").getOrThrow()
            assertEquals(2, items.size)
            assertEquals("IN_PROGRESS", items.first().status)
            assertEquals(1, items.first().version)
        assertEquals("IN_PROGRESS", items.first().subtasks.single().status)
        assertEquals("conv-1", items.first().sessionId)
            record("ST4_HTTP_PROJECT_PLANS", "${items.size},${items.first().version}")
        } finally {
            server.stop(0)
        }
    }
}
