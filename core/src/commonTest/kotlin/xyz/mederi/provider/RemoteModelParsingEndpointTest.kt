package xyz.mederi.provider

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.provider.domain.model.ReasoningLevel
import java.io.File
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 端点元数据归一化：用实测样本验证商汤 / OpenCode Go / OpenRouter / Agnes 的
 * 模态、上下文、输出上限、推理档位与价格的解析结果。
 */
class RemoteModelParsingEndpointTest {

    private val sensenovaSample =
        """{"data":[""" +
            """{"id":"sensenova-6.8-flash-lite","object":"model","input_modalities":["text","image"],"context_length":262144,"max_output_length":65536},""" +
            """{"id":"kimi-k3","object":"model","input_modalities":["text"],"context_length":1048576,"max_output_length":131072},""" +
            """{"id":"deepseek-flash","object":"model","input_modalities":["text","image"],"context_length":1048576,"max_output_length":393216},""" +
            """{"id":"sensenova-6.8-flash","object":"model","input_modalities":["text","image"],"context_length":1048576,"max_output_length":131072},""" +
            """{"id":"glm-5.3","object":"model","input_modalities":["text"],"context_length":1048576,"max_output_length":131072},""" +
            """{"id":"sensenova-u1.6-lite","object":"model","input_modalities":["text","image"]},""" +
            """{"id":"sensenova-6.9-flash","object":"model","input_modalities":["text","image"],"context_length":1048576,"max_output_length":131072},""" +
            """{"id":"sensenova-decision","object":"model","input_modalities":["text","image","video"]}""" +
            """]}"""

    private val openCodeGoSample =
        """{"data":[{""" +
            """"id":"deepseek-v4.1-flash",""" +
            """"modalities":{"input":["text","image/jpeg","image/png","image/gif","image/webp"],"output":["text"]},""" +
            """"limit":{"context":1000000,"output":384000},""" +
            """"capabilities":{"tools":{"supported":true},"reasoning":{"supported":true,"effort":["low","high","max"]},"structured_output":true},""" +
            """"cost":{"text":{"input":{"price":0.15},"output":{"price":0.6}}}""" +
            """}]}"""

    private val openRouterSample =
        """{"data":[{""" +
            """"id":"moonshotai/kimi-k3.2-flash",""" +
            """"context_length":1048576,""" +
            """"architecture":{"input_modalities":["text","image","video"],"output_modalities":["text"]},""" +
            """"top_provider":{"context_length":1048576,"max_completion_tokens":943718},""" +
            """"pricing":{"prompt":"0.0000003","completion":"0.0000012"}""" +
            """}]}"""

    private val agnesSample =
        """{"data":[{""" +
            """"id":"agnes-2.5-pro","object":"model","created":1626777600,"owned_by":"custom","supported_endpoint_types":["responses"]""" +
            """}]}"""

    private val badPriceSample =
        """{"data":[""" +
            """{"id":"bad-abc","pricing":{"prompt":"abc","completion":"0.0000012"}},""" +
            """{"id":"bad-negative","pricing":{"prompt":"-0.5","completion":"-0.6"}}""" +
            """]}"""

    @Test
    fun `sensenova reads input modalities and max output length`() {
        val models = parseOpenAIModelsResponse(sensenovaSample)
        assertEquals(8, models.size)
        // 8 条中 kimi-k3 与 glm-5.3 为 ["text"]，其余 6 条含 image（含 sensenova-decision）
        assertEquals(6, models.count { it.supportsImages == true })
        assertEquals(false, models.first { it.providerModelId == "kimi-k3" }.supportsImages)
        assertEquals(false, models.first { it.providerModelId == "glm-5.3" }.supportsImages)
        assertEquals(true, models.first { it.providerModelId == "sensenova-decision" }.supportsImages)
        assertTrue(models.filter { it.contextWindow != null }.all { it.maxTokens != null })
        val flashLite = models.first { it.providerModelId == "sensenova-6.8-flash-lite" }
        assertEquals(262144, flashLite.contextWindow)
        assertEquals(65536, flashLite.maxTokens)
        assertEquals(393216, models.first { it.providerModelId == "deepseek-flash" }.maxTokens)
    }

    @Test
    fun `opencode go normalizes modalities limit reasoning and cost`() {
        val model = parseOpenAIModelsResponse(openCodeGoSample).single()
        assertEquals(true, model.supportsImages)
        assertEquals(1000000, model.contextWindow)
        assertEquals(384000, model.maxTokens)
        assertEquals(true, model.supportsReasoning)
        assertEquals(
            listOf(ReasoningLevel.LOW, ReasoningLevel.HIGH, ReasoningLevel.MAX),
            model.reasoningLevels
        )
        assertEquals(0.15, model.inputPricePerMillion!!, 1e-9)
        assertEquals(0.6, model.outputPricePerMillion!!, 1e-9)
    }

    @Test
    fun `openrouter normalizes architecture top provider and string pricing`() {
        val model = parseOpenAIModelsResponse(openRouterSample).single()
        assertEquals(true, model.supportsImages)
        assertEquals(1048576, model.contextWindow)
        assertEquals(943718, model.maxTokens)
        assertEquals(0.3, model.inputPricePerMillion!!, 1e-6)
        assertEquals(1.2, model.outputPricePerMillion!!, 1e-6)
    }

    @Test
    fun `agnes keeps metadata null`() {
        val model = parseOpenAIModelsResponse(agnesSample).single()
        assertNull(model.supportsImages)
        assertNull(model.contextWindow)
        assertNull(model.maxTokens)
        assertNull(model.supportsReasoning)
        assertNull(model.inputPricePerMillion)
        assertNull(model.outputPricePerMillion)
        assertTrue(model.reasoningLevels.isEmpty())
    }

    @Test
    fun `invalid or negative price string becomes null without throwing`() {
        val models = parseOpenAIModelsResponse(badPriceSample)
        assertEquals(2, models.size)
        assertTrue(models.all { it.inputPricePerMillion == null })
    }

    @Test
    fun `contract output`() {
        val sen = parseOpenAIModelsResponse(sensenovaSample)
        val imageModels = sen.count { it.supportsImages == true }
        val allHaveMaxTokens = sen.filter { it.contextWindow != null }.all { it.maxTokens != null }
        val decisionImages = sen.first { it.providerModelId == "sensenova-decision" }.supportsImages == true
        val kimiImages = sen.first { it.providerModelId == "kimi-k3" }.supportsImages

        val og = parseOpenAIModelsResponse(openCodeGoSample).single()
        val ogString = "ogImages=${og.supportsImages == true};ogCtx=${og.contextWindow};" +
            "ogMax=${og.maxTokens};ogLevels=${og.reasoningLevels.size};ogPrice=${og.inputPricePerMillion}"

        val or = parseOpenAIModelsResponse(openRouterSample).single()
        val orInPrice = round(or.inputPricePerMillion!! * 10) / 10
        val orOutPrice = round(or.outputPricePerMillion!! * 10) / 10
        val orString = "orImages=${or.supportsImages == true};orCtx=${or.contextWindow};" +
            "orMax=${or.maxTokens};orInPrice=$orInPrice;orOutPrice=$orOutPrice"

        val agnes = parseOpenAIModelsResponse(agnesSample).single()
        val bad = parseOpenAIModelsResponse(badPriceSample).first()

        val observations = linkedMapOf(
            "st1_sensenova_supports_images" to "imageModels=$imageModels;allHaveMaxTokens=$allHaveMaxTokens;decisionImages=$decisionImages",
            "st1_kimi_no_images" to "kimiImages=$kimiImages",
            "st1_opencode_go" to ogString,
            "st1_openrouter" to orString,
            "st1_regression_agnes" to "agnesImages=${agnes.supportsImages};agnesCtx=${agnes.contextWindow};agnesMax=${agnes.maxTokens}",
            "st1_bad_price_null" to "badPrice=${bad.inputPricePerMillion}"
        )
        val json = Json { prettyPrint = false }
        val line = json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations)
        File("build/contract-st1.json").apply { parentFile?.mkdirs() }.writeText(line)
    }
}
