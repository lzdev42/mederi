package xyz.mederi.provider.infrastructure.koog

import ai.koog.prompt.executor.clients.openai.OpenAIChatParams
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.domain.model.ReasoningParameter

/**
 * AC-2-max-tokens：OPENAI_CHAT 输出上限字段端点探测。
 *
 * 命中探测表的端点必须发旧字段 `max_tokens`（Koog maxTokens 置 null）；
 * 未命中（含 null/blank baseUrl）保持 Koog 默认通道
 * （`max_completion_tokens`，字段透传、additionalProperties 无 max_tokens）；
 * OPENAI_RESPONSES / GOOGLE 不受 baseUrl 影响。
 */
class KoogParamsBuilderMaxTokensTest {

    /** 探测表全量 host（移植自 opencode detectMaxTokensField）。 */
    private val legacyHosts = listOf(
        "https://api.deepseek.com/v1",
        "https://api.moonshot.ai/v1",
        "https://api.together.xyz/v1",
        "https://api.z.ai/v1",
        "https://open.bigmodel.cn/api/paas/v4",
        "https://integrate.api.nvidia.com/v1",
        "https://api.cerebras.ai/v1",
        "https://llm.chutes.ai/v1",
        "https://gateway.ai.cloudflare.com/v1/accounts/x/aigateway",
        "https://api.cloudflare.com/client/v4",
    )

    private fun buildChat(
        baseUrl: String?,
        maxTokens: Int? = 4096,
        level: ReasoningLevel = ReasoningLevel.NONE,
        parameter: ReasoningParameter? = ReasoningParameter(mapOf(ReasoningLevel.NONE to null)),
    ): OpenAIChatParams = KoogParamsBuilder.build(
        type = ProviderType.OPENAI_CHAT,
        reasoningLevel = level,
        reasoningParameter = parameter,
        maxTokens = maxTokens,
        baseUrl = baseUrl,
    ) as OpenAIChatParams

    @Test
    fun legacyEndpointsSendMaxTokensField() {
        for (baseUrl in legacyHosts) {
            val params = buildChat(baseUrl)
            assertNull(params.maxTokens, "$baseUrl 应置空 Koog maxTokens，避免双字段同发")
            assertEquals(
                JsonPrimitive(4096),
                params.additionalProperties?.get("max_tokens"),
                "$baseUrl 应通过 additionalProperties 发 max_tokens",
            )
        }
    }

    @Test
    fun legacyEndpointDeepseekWithReasoningFragmentMergesBothKeys() {
        val parameter = ReasoningParameter.forOpenAIChat()
        val params = buildChat(
            baseUrl = "https://api.deepseek.com/v1",
            level = ReasoningLevel.HIGH,
            parameter = parameter,
        )
        assertNull(params.maxTokens)
        assertEquals(JsonPrimitive(4096), params.additionalProperties?.get("max_tokens"))
        assertEquals(JsonPrimitive("high"), params.additionalProperties?.get("reasoning_effort"))
    }

    @Test
    fun nonListedEndpointsKeepKoogChannel() {
        val baseUrls = listOf(
            "https://api.openai.com/v1",
            "https://example.com/v1",
        )
        for (baseUrl in baseUrls) {
            val params = buildChat(baseUrl)
            assertEquals(4096, params.maxTokens, "$baseUrl 应原值透传 maxTokens")
            assertTrue(
                (params.additionalProperties?.containsKey("max_tokens") ?: false).not(),
                "$baseUrl 不应注入 max_tokens 键",
            )
        }
    }

    @Test
    fun nullOrBlankBaseUrlKeepsCurrentBehavior() {
        for (baseUrl in listOf<String?>(null, "", "   ")) {
            val params = buildChat(baseUrl)
            assertEquals(4096, params.maxTokens)
            assertTrue(
                (params.additionalProperties?.containsKey("max_tokens") ?: false).not(),
                "baseUrl=$baseUrl 不应注入 max_tokens 键",
            )
        }
    }

    @Test
    fun nullMaxTokensInjectsNoKeyEvenOnLegacyEndpoint() {
        val params = buildChat("https://api.deepseek.com/v1", maxTokens = null)
        assertNull(params.maxTokens)
        assertTrue(
            (params.additionalProperties?.containsKey("max_tokens") ?: false).not(),
            "maxTokens 为 null 时不应注入任何键",
        )
    }

    @Test
    fun detectionIsCaseInsensitiveOnHost() {
        val params = buildChat("HTTPS://API.DEEPSEEK.COM/v1")
        assertNull(params.maxTokens)
        assertEquals(JsonPrimitive(4096), params.additionalProperties?.get("max_tokens"))
    }

    @Test
    fun responsesAndGoogleIgnoreBaseUrl() {
        val responses = KoogParamsBuilder.build(
            type = ProviderType.OPENAI_RESPONSES,
            reasoningLevel = ReasoningLevel.NONE,
            reasoningParameter = ReasoningParameter.forOpenAIResponses(),
            maxTokens = 4096,
            baseUrl = "https://api.deepseek.com/v1",
        )
        assertEquals(4096, responses.maxTokens)

        val google = KoogParamsBuilder.build(
            type = ProviderType.GOOGLE,
            reasoningLevel = ReasoningLevel.NONE,
            reasoningParameter = null,
            maxTokens = 4096,
            baseUrl = "https://api.deepseek.com/v1",
        )
        assertEquals(4096, google.maxTokens)
    }
}
