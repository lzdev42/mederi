package xyz.mederi.server

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.dto.SetWorkingDirectoryInput
import xyz.mederi.core.contract.dto.WorkingDirectoryResponse
import xyz.mederi.debug.DebugLog
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST4：工作目录 REST 路由观测（serverModule 暴露 GET/POST /v1/working-directory）。
 * 与 [xyz.mederi.core.bridge.WorkdirContractTest] 同写 build/workdir-contract-observations.json。
 */
class WorkdirRouteTest {

    companion object {
        private val observationFile = File("build/workdir-contract-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), observationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun getWorkingDirectoryReturnsCurrentValue() = testApplication {
        val root = Files.createTempDirectory("st4-workdir-route").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            // 无密码测试环境走 v1Routes 无鉴权路径；user.home 注入 temp 防污染真实家目录。
            val home = File(root, "home").apply { mkdirs() }
            System.setProperty("user.home", home.absolutePath)
            val configDir = File(root, "config")
            val core = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                core.initialize().getOrThrow()
                application { serverModule(aiCore = core, ready = ReadyInfo(ready = true, configDir = configDir.path)) }
                val client = createClient { install(ContentNegotiation) { json(json) } }

                val response = client.get("/v1/working-directory")
                assertEquals(HttpStatusCode.OK, response.status)
                record("SERVER_ROUTE_STATUS", response.status.value.toString())

                // 同一路由的 POST 也要转调到 core（DTO 序列化，不手拼 JSON）。
                val target = File(root, "ws-route")
                val posted = client.post("/v1/working-directory") {
                    contentType(ContentType.Application.Json)
                    setBody(SetWorkingDirectoryInput(target.path))
                }
                assertEquals(HttpStatusCode.OK, posted.status)
                val after = client.get("/v1/working-directory")
                assertEquals(HttpStatusCode.OK, after.status)
                assertEquals(target.path, json.decodeFromString<WorkingDirectoryResponse>(after.bodyAsText()).path)
            } finally {
                core.shutdown()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
