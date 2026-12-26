package xyz.mederi.http

import ai.koog.http.client.KoogHttpClient
import ai.koog.http.client.post
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * ST0：Provider HTTP 失败转储（仅终态失败落盘）验收测试。
 *
 * 行为契约（AC-1-dump）：
 * - 确定性失败（如 400）响应触发 [MederiHttpClientFactory] 的 `ProviderFailureMetadata` 插件把
 *   状态码 / 响应体 / 白名单重试头以多行 JSON 写入配置根下 `debug/` 目录的
 *   `provider-http-<timestamp>-<status>.json` 文件；
 * - 落盘键集合恰为 timestamp/status/url/responseBody/responseHeaders——不再抄 requestBody
 *   （当轮 prompt 原文已在 DB message_history 中，重复抄写只会放大转储）；敏感值
 *   （Authorization 头）不落盘；错误传播路径不变（仍抛 [ProviderHttpException]）；
 * - 429/5xx 等被重试策略消化的中间失败不落盘，但日志与异常传播照常；
 * - 目录内最多保留最近 50 个转储（写盘时顺带清理最旧的）。
 *
 * 目录重定向：转储目录经 JVM 属性 `mederi.config.dir` 解析（providerHttpDumpDir），
 * 优先于未装配时的 DebugLog 落盘目录。每个用例清空 Mederi.create 可能注入的全局目录并
 * 注入独立临时目录，避免污染真实家目录与并行用例；用例结束恢复原值与原属性。
 */
class ProviderHttpDumpTest {

    private var previousConfigDir: String? = null
    private var previousLogDirectory: java.io.File? = null
    private lateinit var configRoot: File

    /**
     * 契约观测值落盘（按键合并，用例执行顺序无关）：主代理验收命令直接读取该文件
     * 作为机器可比对的标量。失败路径不落盘（断言已抛错终止用例）。
     */
    private fun writeObservation(key: String, value: Boolean) {
        val file = File("build/contract-observations-dump.json")
        val existing = if (file.exists()) file.readText().trim()
            .removePrefix("{").removeSuffix("}") else ""
        val prefix = if (existing.isNotBlank()) "$existing," else ""
        file.writeText("""{$prefix"$key":$value}""")
    }

    @AfterTest
    fun tearDown() {
        previousConfigDir?.let { System.setProperty(configDirProperty, it) }
            ?: System.clearProperty(configDirProperty)
        DebugLog.logDirectory = previousLogDirectory
        if (::configRoot.isInitialized) configRoot.parentFile.deleteRecursively()
    }

    @Test
    fun deterministicFailureDumpsStatusUrlResponseBodyWithoutRequestBody() = runBlocking {
        redirectConfigRoot()
        withServer(handler = { exchange ->
            exchange.responseHeaders.set("Retry-After", "30")
            exchange.responseHeaders.set("Authorization", "Bearer never-leak")
            exchange.respond("bad request rejected", 400)
        }) { client, origin ->
            val requestBody = """{"model":"dump-model","messages":[{"role":"user","content":"hi"}]}"""
            try {
                val error = assertFailsWith<Exception> {
                    client.post<String, String>("v1/chat/completions", requestBody)
                }
                // 错误传播路径不变：仍抛 ProviderHttpException（落盘只是留痕，不改变异常链）。
                val causes = generateSequence(error as Throwable) { it.cause }.toList()
                assertNotNull(
                    causes.filterIsInstance<ProviderHttpException>().firstOrNull(),
                    "dump must not replace the original error propagation",
                )
            } finally {
                client.close()
            }

            val dumpFiles = dumpFiles()
            assertEquals(1, dumpFiles.size, "expected exactly one dump file, got ${dumpFiles.map { it.name }}")
            val dumpText = dumpFiles.single().readText()
            val dump = Json.parseToJsonElement(dumpText).jsonObject
            assertEquals(
                setOf("timestamp", "status", "url", "responseBody", "responseHeaders"),
                dump.keys,
                "requestBody must not be copied into dumps",
            )
            assertTrue(dumpText.lines().size > 1, "dump JSON must be multi-line, got: $dumpText")
            assertEquals(400, dump["status"]?.jsonPrimitive?.int)
            assertEquals("$origin/v1/chat/completions", dump["url"]?.jsonPrimitive?.content)
            assertEquals("bad request rejected", dump["responseBody"]?.jsonPrimitive?.content)
            assertEquals("30", dump.nested("responseHeaders", "retry-after"))
            assertTrue("never-leak" !in dumpText, "dump must not leak sensitive header values")
            assertTrue("dump-model" !in dumpText, "requestBody must not be dumped")
            writeObservation("dump_no_request_body", true)
        }
    }

    @Test
    fun dumpCountIsCappedAtFiftyMostRecentFiles() = runBlocking {
        redirectConfigRoot()
        withServer(handler = { exchange ->
            exchange.respond("invalid request", 400)
        }) { client, _ ->
            try {
                repeat(55) { i ->
                    runCatching { client.post<String, String>("v1/chat/completions", "request-$i") }
                }
            } finally {
                client.close()
            }
            val files = dumpFiles()
            assertTrue(files.isNotEmpty(), "expected dump files after repeated failures")
            assertTrue(
                files.size <= 50,
                "dump directory must keep at most 50 files, got ${files.size}",
            )
        }
    }

    @Test
    fun transientFailuresAreNotDumped() = runBlocking {
        redirectConfigRoot()
        listOf(429 to "rate limit exceeded", 503 to "service unavailable").forEach { (status, body) ->
            withServer(handler = { exchange ->
                exchange.responseHeaders.set("Retry-After", "30")
                exchange.respond(body, status)
            }) { client, _ ->
                try {
                    val error = assertFailsWith<Exception> {
                        client.post<String, String>("v1/chat/completions", "request")
                    }
                    val causes = generateSequence(error as Throwable) { it.cause }.toList()
                    assertNotNull(
                        causes.filterIsInstance<ProviderHttpException>().firstOrNull(),
                        "transient failure must still propagate as ProviderHttpException",
                    )
                } finally {
                    client.close()
                }
                assertEquals(emptyList<File>(), dumpFiles(), "transient $status failure must not be dumped")
            }
        }
        writeObservation("transient_not_dumped", true)
    }

    // --- helpers ---

    private fun redirectConfigRoot() {
        val tmp = Files.createTempDirectory("provider-http-dump-test").toFile()
        configRoot = File(tmp, "config-root").apply { mkdirs() }
        previousLogDirectory = DebugLog.logDirectory
        DebugLog.logDirectory = null
        previousConfigDir = System.setProperty(configDirProperty, configRoot.absolutePath)
    }

    private fun dumpFiles(): List<File> =
        File(configRoot, "debug")
            .listFiles { file -> file.isFile && file.name.startsWith("provider-http-") && file.name.endsWith(".json") }
            ?.sortedBy { it.name }
            ?: emptyList()

    private fun JsonObject.nested(group: String, key: String): String? =
        (this[group] as? JsonObject)?.get(key)?.jsonPrimitive?.content

    private suspend fun withServer(
        handler: (HttpExchange) -> Unit,
        block: suspend (KoogHttpClient, String) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        val executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "mederi-dump-http-test").apply { isDaemon = true }
        }
        server.executor = executor
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
            } catch (_: IOException) {
                // 客户端取消请求时连接断开属正常现象。
            } finally {
                exchange.close()
            }
        }
        server.start()
        val origin = "http://127.0.0.1:${server.address.port}"
        val client = MederiHttpClientFactory.create("dump-test", baseUrl = "$origin/")
        try {
            block(client, origin)
        } finally {
            client.close()
            server.stop(0)
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS), "test HTTP fixture did not stop")
        }
    }

    private fun HttpExchange.respond(body: String, status: Int = 200, contentType: String = "text/plain") {
        requestBody.close()
        val bytes = body.toByteArray(Charsets.UTF_8)
        responseHeaders.set("Content-Type", "$contentType; charset=utf-8")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private companion object {
        val configDirProperty: String = MederiIdentity.PRODUCT_NAME + ".config.dir"
    }
}
