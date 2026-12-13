package xyz.mederi.core.contract

import com.sun.net.httpserver.HttpServer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.ServerAiCore
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.RequirementItemDto
import xyz.mederi.core.contract.models.ReviewRequirementInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.server.serverModule
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 人工验收契约（KD1）：POST approve/reject 路由 + ServerAiCore REST 桥 + 详情 review 投影。
 *
 * 验收=用户裁决，不进 AI 工具面；契约薄转调，不在 server 层加工业务状态。
 * 沿用 MockAiCore + Ktor testApplication / 真 HttpServer 模式（见 ProjectPlansHttpTest）。
 */
class RequirementReviewHttpTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun approveRouteReturnsApprovedDetail() = testApplication {
        var seen: Pair<String, String>? = null
        val mock = object : AiCore by MockAiCore() {
            override suspend fun approveRequirement(requirementId: String, reviewer: String): Result<RequirementItemDto> {
                seen = requirementId to reviewer
                return Result.success(detail(requirementId, "APPROVED", reviewer))
            }
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }
        val client = createClient { install(ContentNegotiation) { json(json) } }

        val response = client.post("/v1/requirements/req-1/approve") {
            contentType(ContentType.Application.Json)
            setBody(ReviewRequirementInput("alice"))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("req-1" to "alice", seen, "路由必须把 id/reviewer 原样转调 AiCore")
        val detail = json.decodeFromString<RequirementItemDto>(response.bodyAsText())
        assertEquals("APPROVED", detail.reviewStatus)
        assertEquals("alice", detail.reviewReviewer)
    }

    @Test
    fun rejectRouteRequiresReasonAndReturnsRejectedBacklogDetail() = testApplication {
        var rejectCalls = 0
        val reason = "不满足验收条件：接口 500"
        val mock = object : AiCore by MockAiCore() {
            override suspend fun rejectRequirement(
                requirementId: String,
                reviewer: String,
                reason: String,
            ): Result<RequirementItemDto> {
                rejectCalls++
                return Result.success(
                    detail(requirementId, "REJECTED", reviewer, reason, status = "BACKLOG")
                )
            }
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }
        val client = createClient { install(ContentNegotiation) { json(json) } }

        val missing = client.post("/v1/requirements/req-1/reject") {
            contentType(ContentType.Application.Json)
            setBody(ReviewRequirementInput("alice"))
        }
        assertEquals(HttpStatusCode.BadRequest, missing.status)
        assertTrue(missing.bodyAsText().contains("驳回原因必填"), "400 文案须说明原因必填")
        assertEquals(0, rejectCalls, "缺原因不得转调 AiCore")

        val response = client.post("/v1/requirements/req-1/reject") {
            contentType(ContentType.Application.Json)
            setBody(ReviewRequirementInput("alice", reason))
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(1, rejectCalls)
        val detail = json.decodeFromString<RequirementItemDto>(response.bodyAsText())
        assertEquals("BACKLOG", detail.status)
        assertEquals("REJECTED", detail.reviewStatus)
        assertEquals(reason, detail.reviewRejectionReason, "驳回原因原文从契约可读")
    }

    @Test
    fun detailRouteReturnsReviewFields() = testApplication {
        val mock = object : AiCore by MockAiCore() {
            override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> =
                Result.success(detail(requirementId, "APPROVED", "bob"))
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }

        val response = client.get("/v1/requirements/req-2")
        assertEquals(HttpStatusCode.OK, response.status)
        val detail = json.decodeFromString<RequirementItemDto>(response.bodyAsText())
        assertEquals("APPROVED", detail.reviewStatus)
        assertEquals("bob", detail.reviewReviewer)
        assertTrue(detail.reviewReviewedAt!!.isNotBlank())
    }

    @Test
    fun remoteBridgePostsReviewRequestsOverHttp() = runBlocking {
        val seen = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/requirements/req-3/approve") { exchange ->
            seen += String(exchange.requestBody.readBytes(), Charsets.UTF_8)
            respond(exchange, json.encodeToString(detail("req-3", "APPROVED", "carol")))
        }
        server.createContext("/v1/requirements/req-3/reject") { exchange ->
            seen += String(exchange.requestBody.readBytes(), Charsets.UTF_8)
            respond(exchange, json.encodeToString(detail("req-3", "REJECTED", "carol", "失败原因\n第二行", "BACKLOG")))
        }
        server.start()
        try {
            val bridge = ServerAiCore("http://127.0.0.1:${server.address.port}", passwordProvider = { "secret" })
            val approved = bridge.approveRequirement("req-3", "carol").getOrThrow()
            assertEquals("APPROVED", approved.reviewStatus)
            val rejected = bridge.rejectRequirement("req-3", "carol", "失败原因\n第二行").getOrThrow()
            assertEquals("BACKLOG", rejected.status)
            assertEquals("REJECTED", rejected.reviewStatus)
            assertEquals("失败原因\n第二行", rejected.reviewRejectionReason)
            assertTrue(seen[0].contains("carol") && !seen[0].contains("失败原因"), "approve body=${seen[0]}")
            assertTrue(seen[1].contains("失败原因"), "reject body=${seen[1]}")
        } finally {
            server.stop(0)
        }
    }

    private fun respond(
        exchange: com.sun.net.httpserver.HttpExchange,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", ContentType.Application.Json.toString())
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun detail(
        id: String,
        reviewStatus: String,
        reviewer: String,
        reason: String? = null,
        status: String = "DONE",
    ) = RequirementItemDto(
        id = id,
        projectId = "proj-1",
        type = "REQUIREMENT",
        title = "验收卡",
        summary = "s",
        detail = "d",
        status = status,
        createdAt = 1L,
        updatedAt = 2L,
        revisions = emptyList(),
        reviewStatus = reviewStatus,
        reviewReviewer = reviewer,
        reviewReviewedAt = "2026-12-12T00:00:00Z",
        reviewRejectionReason = reason,
    )
}
