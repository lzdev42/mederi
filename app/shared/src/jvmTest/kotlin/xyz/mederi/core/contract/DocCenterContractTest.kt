package xyz.mederi.core.contract

import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.ServerAiCore
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.ProjectDocCenterDoc
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectDocRevision
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.server.serverModule
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 文档中心契约：四处同步方法名 + DTO wire + server 路由 + ServerAiCore REST 客户端。 */
class DocCenterContractTest {

    private val json = Json { ignoreUnknownKeys = true }

    private companion object {
        val METHODS = listOf(
            "listProjectDocCenter", "readProjectDocCenterDoc", "markProjectDocRead", "markSessionRead",
        )
        val LAYERS = listOf(
            "app/shared/src/commonMain/kotlin/xyz/mederi/core/contract/AiCore.kt",
            "app/shared/src/jvmMain/kotlin/xyz/mederi/core/bridge/MederiAiCore.kt",
            "app/shared/src/commonMain/kotlin/xyz/mederi/core/bridge/ServerAiCore.kt",
            "app/shared/src/jvmMain/kotlin/xyz/mederi/server/Server.kt",
        )
    }

    private fun repo(): File = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .first { File(it, "gradlew").exists() }

    /** 四方法名必须在四个契约文件逐一出现（契约同步硬性规矩）。 */
    @Test
    fun fourMethodsPresentInAllFourLayers() {
        val root = repo()
        LAYERS.forEach { rel ->
            val text = File(root, rel).readText(Charsets.UTF_8)
            METHODS.forEach { method ->
                assertTrue(text.contains(method), "$rel missing contract method $method")
            }
        }
        record("FOUR_LAYERS_SYNC", LAYERS.size.toString())
    }

    /** DTO 跨端 wire 兼容：列表项未读 + 打开文档修订记录 round-trip。 */
    @Test
    fun dtoWireRoundTrip() {
        val item = ProjectDocCenterItem("2026-12-17-log", "评审", "log", 2, 1L, "会话A", "简述", true, false)
        val doc = ProjectDocCenterDoc(
            docId = item.docId, title = item.title, category = "log", description = "简述",
            version = 2, updatedAt = 1L, author = "会话A", content = "# 正文",
            revisions = listOf(ProjectDocRevision(2, 1L, "会话A", "补充结论")),
        )
        assertEquals(item, json.decodeFromString<ProjectDocCenterItem>(json.encodeToString(item)))
        assertEquals(doc, json.decodeFromString<ProjectDocCenterDoc>(json.encodeToString(doc)))
        assertTrue(json.decodeFromString<ProjectDocCenterItem>(json.encodeToString(item)).unread)
        record("DTO_ROUNDTRIP", doc.revisions.first().note)
    }

    /** 四条路由薄转调契约方法，成功 → 200（含路径参数）。 */
    @Test
    fun routesSucceed() = testApplication {
        val mock = object : AiCore by MockAiCore() {
            override suspend fun listProjectDocCenter(projectId: String): Result<List<ProjectDocCenterItem>> =
                Result.success(emptyList())
            override suspend fun readProjectDocCenterDoc(projectId: String, docId: String): Result<ProjectDocCenterDoc> =
                Result.success(ProjectDocCenterDoc("d", "t", "log", "", 1, 0L, "", ""))
            override suspend fun markProjectDocRead(projectId: String, docId: String): Result<Unit> = Result.success(Unit)
            override suspend fun markSessionRead(conversationId: String): Result<Unit> = Result.success(Unit)
        }
        application { serverModule(aiCore = mock, ready = ReadyInfo(ready = true, configDir = "test")) }

        val listStatus = client.get("/v1/projects/p/doc-center").status
        val readStatus = client.get("/v1/projects/p/doc-center/d").status
        val markDocStatus = client.post("/v1/projects/p/doc-center/d/read").status
        val markSessionStatus = client.post("/v1/sessions/c/read").status
        assertEquals(HttpStatusCode.OK, listStatus)
        assertEquals(HttpStatusCode.OK, readStatus)
        assertEquals(HttpStatusCode.OK, markDocStatus)
        assertEquals(HttpStatusCode.OK, markSessionStatus)
        record("ROUTES_STATUS", "${listStatus.value}/${markSessionStatus.value}")
    }

    /** 遥控端 REST 客户端：列表 GET 返 JSON 数组、标记 POST 返 200 均解析为成功。 */
    @Test
    fun remoteClientCallsRest() = kotlinx.coroutines.runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = if (exchange.requestURI.path.endsWith("/doc-center")) "[]" else "{}"
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", ContentType.Application.Json.toString())
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = ServerAiCore("http://127.0.0.1:${server.address.port}")
            assertTrue(client.listProjectDocCenter("p").getOrThrow().isEmpty())
            assertTrue(client.markProjectDocRead("p", "d").isSuccess)
            assertTrue(client.markSessionRead("c").isSuccess)
            record("REST_CLIENT", "1")
        } finally {
            server.stop(0)
        }
    }

    private fun record(key: String, observed: String) {
        val file = File("build/doc-center-observations.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching { json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8)) }
                .getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + (key to observed)), Charsets.UTF_8)
    }
}
