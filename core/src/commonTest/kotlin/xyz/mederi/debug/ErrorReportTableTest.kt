package xyz.mederi.debug

import ai.koog.http.client.KoogHttpClientException
import ai.koog.prompt.executor.clients.LLMClientException
import io.ktor.utils.io.ConnectionClosedException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 责任方推导表与流遥测字段通道的契约测试。
 * 三个观测值汇总为一行 JSON 写入 core/build/tmp/errorReportTable.json 供核对。
 */
class ErrorReportTableTest {

    private fun httpErrorChain(
        status: Int,
        errorBody: String = """{"error":{"message":"invalid_request"}}"""
    ): Throwable =
        LLMClientException(
            clientName = "MederiOpenAILLMClient",
            message = "Error from client: MederiOpenAILLMClient\nStatus code: $status",
            cause = KoogHttpClientException(
                clientName = "OpenAILLMClient",
                statusCode = status,
                errorBody = errorBody
            )
        )

    private fun streamBreakChain(): Throwable {
        val root = ConnectionClosedException("Connection closed - stream ended before completion")
        root.stackTrace = arrayOf(
            StackTraceElement("kotlinx.coroutines.scheduling.CoroutineScheduler\$Worker", "run", "CoroutineScheduler.kt", 1),
            StackTraceElement("kotlinx.coroutines.internal.DispatchedTask", "run", "DispatchedTask.kt", 2),
            StackTraceElement("xyz.mederi.provider.infrastructure.koog.sanitize.MederiOpenAILLMClient", "stream", "MederiOpenAILLMClient.kt", 1497)
        )
        val koog = KoogHttpClientException(
            clientName = "MederiOpenAILLMClient",
            statusCode = null,
            errorBody = null,
            cause = root
        )
        return LLMClientException(
            clientName = "MederiOpenAILLMClient",
            message = "Error from client: MederiOpenAILLMClient\nStatus code: 200",
            cause = koog
        )
    }

    @Test
    fun responsible_4xx_client() {
        val diagnostics = ErrorCollector.extractDiagnostics(httpErrorChain(400))
        assertEquals(ErrorCollector.FailureMode.HTTP_ERROR, diagnostics.failureMode)
        assertEquals(400, diagnostics.httpStatusCode)
        assertEquals("CLIENT", diagnostics.responsibleParty)
        recordObservation("responsible_4xx_client", diagnostics.responsibleParty)
    }

    @Test
    fun responsible_5xx_server() {
        val server5xx = ErrorCollector.extractDiagnostics(httpErrorChain(503))
        assertEquals(ErrorCollector.FailureMode.HTTP_ERROR, server5xx.failureMode)
        assertEquals("SERVER", server5xx.responsibleParty)

        val rateLimited = ErrorCollector.extractDiagnostics(httpErrorChain(429))
        assertEquals(ErrorCollector.FailureMode.HTTP_ERROR, rateLimited.failureMode)
        assertEquals("SERVER", rateLimited.responsibleParty)

        recordObservation("responsible_5xx_server", server5xx.responsibleParty)
    }

    @Test
    fun stream_telemetry_fields_present() {
        val context = ErrorContext(
            phase = "x",
            streamElapsedMs = 192000,
            streamCharsReceived = 2140,
            streamChunksReceived = 17
        )
        val ex = xyz.mederi.http.SseIdleTimeoutException("SSE idle timeout: no data received for 90s")
        val record = ErrorCollector.collect(ex, context)

        assertEquals(192000L, record.streamElapsedMs)
        assertEquals(2140L, record.streamCharsReceived)
        assertEquals(17, record.streamChunksReceived)
        val payload = record.toPayload()
        assertEquals("192000", payload["streamElapsedMs"])
        assertEquals("2140", payload["streamCharsReceived"])
        assertEquals("17", payload["streamChunksReceived"])

        val present = record.streamElapsedMs == 192000L &&
            record.streamCharsReceived == 2140L &&
            payload.containsKey("streamElapsedMs")
        recordObservation("stream_telemetry_fields_present", present.toString())
    }

    @Test
    fun stream_telemetry_attachedToException_reachesCollect() {
        val root = java.io.EOFException("stream closed before response")
        ErrorCollector.attachStreamTelemetry(root, elapsedMs = 4321L, charsReceived = 88L, chunksReceived = 3)
        val wrapped = LLMClientException("MederiOpenAILLMClient", "streaming failed", root)

        val record = ErrorCollector.collect(wrapped, ErrorContext(phase = "streaming"))
        assertEquals(4321L, record.streamElapsedMs)
        assertEquals(88L, record.streamCharsReceived)
        assertEquals(3, record.streamChunksReceived)
        assertEquals("4321", record.toPayload()["streamElapsedMs"])
        assertTrue(record.fullDiagnostic.contains("Exception chain (innermost): java.io.EOFException"))
    }

    @Test
    fun report_max_lines() {
        val record = ErrorCollector.collect(streamBreakChain(), ErrorContext(phase = "streaming"))
        val lines = record.fullDiagnostic.lineSequence().count()
        assertTrue(lines <= 25, "report has $lines lines:\n${record.fullDiagnostic}")
        recordReportObservation("report_max_lines", lines.toString())
    }

    @Test
    fun report_no_noise() {
        val record = ErrorCollector.collect(streamBreakChain(), ErrorContext(phase = "streaming"))
        val noiseTokens = listOf("DispatchedTask", "CoroutineScheduler", "ContinuationImpl", "Error from client")
        val noise = noiseTokens.sumOf { token -> record.fullDiagnostic.split(token).size - 1 }
        assertEquals(0, noise, record.fullDiagnostic)
        recordReportObservation("report_no_noise", noise.toString())
    }

    @Test
    fun report_servermessage_verbatim() {
        val body = """{"error":{"message":"Missing required parameter: input[33].output","type":"invalid_request_error"}}"""
        val record = ErrorCollector.collect(httpErrorChain(400, body), ErrorContext(phase = "model_call"))
        val verbatim = record.fullDiagnostic.contains("input[33].output")
        assertTrue(verbatim, record.fullDiagnostic)
        recordReportObservation("report_servermessage_verbatim", verbatim.toString())
    }

    @Test
    fun report_no_project_frames_note() {
        val pureNetwork = java.net.SocketException("Connection reset")
        pureNetwork.stackTrace = emptyArray()
        val record = ErrorCollector.collect(pureNetwork)
        val note = record.fullDiagnostic.contains("no project frames")
        assertTrue(note, record.fullDiagnostic)
        recordReportObservation("report_no_project_frames_note", note.toString())
    }

    @Test
    fun i18n_report_english_only() {
        val cases = listOf(
            ErrorCategory.NETWORK to java.net.SocketException("Connection reset"),
            ErrorCategory.API to httpErrorChain(400),
            ErrorCategory.AUTH to httpErrorChain(401),
            ErrorCategory.RATE_LIMIT to httpErrorChain(429),
            ErrorCategory.TOOL to IllegalArgumentException("bad tool argument"),
            ErrorCategory.CONFIG to IllegalArgumentException("no api key configured"),
            ErrorCategory.SERIALIZATION to IllegalArgumentException("json parse failed"),
            ErrorCategory.STATE to IllegalStateException("session state missing"),
            ErrorCategory.CANCELLED to object : kotlinx.coroutines.CancellationException("cancelled by user") {},
            ErrorCategory.INTERNAL to RuntimeException("internal failure"),
        )
        var cjkTotal = 0
        cases.forEach { (expected, throwable) ->
            val context = if (expected == ErrorCategory.TOOL) ErrorContext(phase = "tool_call") else ErrorContext(phase = "turn_execution")
            val record = ErrorCollector.collect(throwable, context)
            assertEquals(expected, record.category, "category mismatch for ${throwable::class.simpleName}")
            cjkTotal += record.fullDiagnostic.count { it in '\u4E00'..'\u9FFF' }
        }
        assertEquals(0, cjkTotal, "fullDiagnostic must contain no CJK characters")
        recordI18nObservation("i18n_report_english_only", cjkTotal.toString())
    }

    @Test
    fun i18n_values_both_present() {
        val keys = listOf(
            "error_brief_network", "error_brief_api", "error_brief_auth", "error_brief_rate_limit",
            "error_brief_config", "error_brief_serialization", "error_brief_state",
            "error_brief_tool", "error_brief_cancelled", "error_brief_internal"
        )
        var dir = File(".").canonicalFile
        var resourcesRoot: File? = null
        while (true) {
            val candidate = File(dir, "app/shared/src/commonMain/composeResources")
            if (candidate.isDirectory) {
                resourcesRoot = candidate
                break
            }
            val parent = dir.parentFile ?: break
            dir = parent
        }
        if (resourcesRoot == null) {
            recordI18nObservation("i18n_values_both_present", "-1")
            assertEquals(true, false, "cannot locate app/shared/src/commonMain/composeResources from ${File(".").canonicalFile}")
            return
        }
        val zh = File(resourcesRoot, "values/strings.xml").readText()
        val en = File(resourcesRoot, "values-en/strings.xml").readText()
        val missing = keys.count { key ->
            !zh.contains("<string name=\"$key\"") || !en.contains("<string name=\"$key\"")
        }
        assertEquals(0, missing, "missing error_brief_* keys in values/ or values-en/")
        recordI18nObservation("i18n_values_both_present", missing.toString())
    }

    private companion object {
        private var client4xx: String? = null
        private var server5xx: String? = null
        private var telemetry: String? = null
        private var reportMaxLines: String? = null
        private var reportNoNoise: String? = null
        private var serverMessageVerbatim: String? = null
        private var noProjectFramesNote: String? = null
        private var i18nReportEnglishOnly: String? = null
        private var i18nValuesBothPresent: String? = null

        @Synchronized
        private fun recordI18nObservation(key: String, value: String) {
            when (key) {
                "i18n_report_english_only" -> i18nReportEnglishOnly = value
                "i18n_values_both_present" -> i18nValuesBothPresent = value
            }
            appendI18nLineIfReady()
        }

        @Synchronized
        private fun appendI18nLineIfReady() {
            val englishOnly = i18nReportEnglishOnly ?: return
            val bothPresent = i18nValuesBothPresent ?: return
            val root = if (File(".").canonicalFile.name == "core") File(".") else File("core")
            val out = File(root, "build/tmp/errorReportTable.json")
            out.parentFile.mkdirs()
            out.appendText("""{"i18n_report_english_only":$englishOnly,"i18n_values_both_present":$bothPresent}""" + "\n")
        }

        @Synchronized
        private fun recordReportObservation(key: String, value: String) {
            when (key) {
                "report_max_lines" -> reportMaxLines = value
                "report_no_noise" -> reportNoNoise = value
                "report_servermessage_verbatim" -> serverMessageVerbatim = value
                "report_no_project_frames_note" -> noProjectFramesNote = value
            }
            val lines = reportMaxLines ?: return
            val noise = reportNoNoise ?: return
            val verbatim = serverMessageVerbatim ?: return
            val frames = noProjectFramesNote ?: return
            appendReportLine(lines, noise, verbatim, frames)
            appendI18nLineIfReady()
        }

        @Synchronized
        private fun appendReportLine(lines: String, noise: String, verbatim: String, frames: String) {
            val root = if (File(".").canonicalFile.name == "core") File(".") else File("core")
            val out = File(root, "build/tmp/errorReportTable.json")
            out.parentFile.mkdirs()
            out.appendText(
                """{"report_max_lines":$lines,"report_no_noise":$noise,"report_servermessage_verbatim":$verbatim,"report_no_project_frames_note":$frames}""" + "\n"
            )
        }

        @Synchronized
        private fun recordObservation(key: String, value: String) {
            when (key) {
                "responsible_4xx_client" -> client4xx = value
                "responsible_5xx_server" -> server5xx = value
                "stream_telemetry_fields_present" -> telemetry = value
            }
            val c = client4xx ?: return
            val s = server5xx ?: return
            val t = telemetry ?: return
            val root = if (File(".").canonicalFile.name == "core") File(".") else File("core")
            val out = File(root, "build/tmp/errorReportTable.json")
            out.parentFile.mkdirs()
            out.appendText("""{"responsible_4xx_client":"$c","responsible_5xx_server":"$s","stream_telemetry_fields_present":"$t"}""" + "\n")
            val lines = reportMaxLines
            val noise = reportNoNoise
            val verbatim = serverMessageVerbatim
            val frames = noProjectFramesNote
            if (lines != null && noise != null && verbatim != null && frames != null) {
                appendReportLine(lines, noise, verbatim, frames)
            }
            appendI18nLineIfReady()
        }
    }
}
