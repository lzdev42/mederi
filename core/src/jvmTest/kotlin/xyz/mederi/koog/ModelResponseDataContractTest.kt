package xyz.mederi.koog

import ai.koog.prompt.executor.clients.LLMClientException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.infrastructure.koog.JsonRecordKind
import xyz.mederi.infrastructure.koog.ModelResponseFeedback
import xyz.mederi.infrastructure.koog.findModelResponseDataFailure
import xyz.mederi.infrastructure.koog.jsonRecordException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** 模型响应数据错误分类与 Harness 反馈契约：观测写 core/build/model-data-contract-observations.json。 */
class ModelResponseDataContractTest {
    companion object {
        private const val CASE_KIND_SSE = "CASE_KIND_SSE"
        private const val CASE_KIND_RESPONSE_BODY = "CASE_KIND_RESPONSE_BODY"
        private const val CASE_CLASSIFY_MATCH = "CASE_CLASSIFY_MATCH"
        private const val CASE_CLASSIFY_TOOL_ARGS_EXCLUDED = "CASE_CLASSIFY_TOOL_ARGS_EXCLUDED"
        private const val CASE_FEEDBACK_FORMAT = "CASE_FEEDBACK_FORMAT"

        private val CASE_IDS = listOf(
            CASE_KIND_SSE,
            CASE_KIND_RESPONSE_BODY,
            CASE_CLASSIFY_MATCH,
            CASE_CLASSIFY_TOOL_ARGS_EXCLUDED,
            CASE_FEEDBACK_FORMAT,
        )

        private val observationFile = File("build/model-data-contract-observations.json")
        private val json = Json { prettyPrint = true }

        private fun writeObservations(observations: Map<String, String>) {
            // 五个固定键必须全部落盘：缺失时显式写 missing，不能因为断言早期失败而留下空洞。
            val complete = CASE_IDS.associateWith { observations[it] ?: "missing" }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), complete),
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun modelResponseDataContract() {
        val observations = linkedMapOf<String, String>()
        try {
            val sseRecord = jsonRecordException(
                "Invalid provider JSON",
                JsonRecordKind.SSE_EVENT,
                "{\"id\":\"v\",\"choices\":null}",
                setOf("id", "choices"),
            )
            observations[CASE_KIND_SSE] = sseRecord.kind.name

            val bodyRecord = jsonRecordException(
                "Invalid provider JSON",
                JsonRecordKind.RESPONSE_BODY,
                "{\"id\":\"v\",\"choices\":null}",
                setOf("id", "choices"),
            )
            observations[CASE_KIND_RESPONSE_BODY] = bodyRecord.kind.name

            val wrapped = LLMClientException("MederiOpenAILLMClient", "Invalid provider JSON", sseRecord)
            observations[CASE_CLASSIFY_MATCH] =
                "match=${findModelResponseDataFailure(wrapped) != null}"

            val toolArgsRecord = jsonRecordException(
                "Invalid provider JSON",
                JsonRecordKind.RECEIVED_TOOL_ARGUMENTS,
                "{\"id\":\"v\",\"choices\":null}",
                setOf("id", "choices"),
            )
            observations[CASE_CLASSIFY_TOOL_ARGS_EXCLUDED] =
                "match=${findModelResponseDataFailure(toolArgsRecord) != null}"

            // 原始 JSON 含私有值与未知键；脱敏后的 record 只能带字段名/行列号/语法描述。
            val secret = "private-secret-value"
            val invalidJson = "{\"id\":\"$secret\",\"choices\":null,\"private-key\":\"$secret\"}"
            val invalidRecord = jsonRecordException(
                "Invalid provider JSON",
                JsonRecordKind.SSE_EVENT,
                invalidJson,
                setOf("id", "choices"),
            )
            val feedback = ModelResponseFeedback.forInvalidResponse(invalidRecord)
            val harnessHeader = feedback.lineSequence().firstOrNull() ==
                "[Harness notice — not a message from the user]"
            val nonUser = feedback.contains("not a message from the user")
            val reason = feedback.contains("Reason: ${invalidRecord.message}")
            val record = feedback.contains(invalidRecord.record) && feedback.contains("Fields:")
            val retryNote = feedback.contains("1 of 1") || feedback.contains("automatic retry")
            val secretLeaked = feedback.contains(secret) || feedback.contains("private-key")
            observations[CASE_FEEDBACK_FORMAT] = listOf(
                "harness_header" to harnessHeader,
                "non_user" to nonUser,
                "reason" to reason,
                "record" to record,
                "retry_note" to retryNote,
                "secret_leaked" to secretLeaked,
            ).joinToString(",") { (key, value) -> "$key=$value" }
        } finally {
            // 写盘发生在所有断言之前；断言失败时文件仍保留真实观测值。
            writeObservations(observations)
        }

        assertEquals("SSE_EVENT", observations[CASE_KIND_SSE])
        assertEquals("RESPONSE_BODY", observations[CASE_KIND_RESPONSE_BODY])
        assertEquals("match=true", observations[CASE_CLASSIFY_MATCH])
        assertEquals("match=false", observations[CASE_CLASSIFY_TOOL_ARGS_EXCLUDED])
        assertEquals(
            "harness_header=true,non_user=true,reason=true,record=true,retry_note=true,secret_leaked=false",
            observations[CASE_FEEDBACK_FORMAT],
        )
    }
}
