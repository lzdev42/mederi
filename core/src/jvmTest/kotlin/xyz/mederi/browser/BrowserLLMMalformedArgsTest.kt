package xyz.mederi.browser

import ai.koog.agents.core.tools.ToolBase
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AIModel
import xyz.mederi.infrastructure.koog.MALFORMED_TOOL_ARGS_PLACEHOLDER
import xyz.mederi.infrastructure.koog.prepareInboundToolArguments
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.infrastructure.koog.KoogClientFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs
import xyz.mederi.infrastructure.koog.InboundToolArgumentsResult

/**
 * ST3 浏览器 LLM 坏 JSON 降级：
 * - 流式：坏工具参数不抛 fatal，Completed 仍发出；对应调用 argsJson 为占位符，
 *   精简反馈（formatToolJsonErrorForModel 产出）进响应 text。
 * - 非流式：client 层抛 JsonRecordException 时降级为仅含反馈文本的 BrowserLLMResponse。
 */
class BrowserLLMMalformedArgsTest {

    private val badArgs = """{"command":"pwd" "offset":1}"""

    private val toolDescriptor = ToolDescriptor(
        name = "bash",
        description = "Bash",
        requiredParameters = listOf(
            ToolParameterDescriptor("command", "Command", ToolParameterType.String)
        ),
    )

    private class TestProviderManager(private val provider: Provider) : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
        override suspend fun list() = listOf(provider)
        override suspend fun listWithoutKeys() = listOf(provider)
        override suspend fun get(id: String) = provider
        override suspend fun require(id: String) = provider
        override suspend fun create(name: String, type: ProviderType, baseUrl: String, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, modelsDevKey: String?, type: ProviderType?) = unused()
        override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = unused()
        override suspend fun delete(id: String) = unused()
        override suspend fun listKeys(providerId: String) = provider.apiKeys
        override suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean) = unused()
        override suspend fun deleteKey(providerId: String, keyId: String) = unused()
        override suspend fun setDefaultKey(providerId: String, keyId: String) = unused()
        override suspend fun getDefaultKeyValue(providerId: String): String? = "test-key"
        override suspend fun getKeyValue(providerId: String, keyId: String): String? = "test-key"
        override suspend fun listModels(providerId: String) = unused()
        override suspend fun addModel(providerId: String, providerModelId: String, name: String, supportsReasoning: Boolean, reasoningLevel: ReasoningLevel, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean, reasoningLevels: List<ReasoningLevel>, isEnabled: Boolean, inputPricePerMillion: Double?, outputPricePerMillion: Double?) = unused()
        override suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean) = unused()
        override suspend fun applyRemoteMetadata(providerId: String, modelId: String, endpoint: xyz.mederi.provider.domain.model.RemoteModelInfo?, catalog: xyz.mederi.metadata.ModelMetadata?) = unused()
        override suspend fun updateUserModel(providerId: String, modelId: String, name: String?, supportsReasoning: Boolean?, reasoningLevel: ReasoningLevel?, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean?, reasoningLevels: List<ReasoningLevel>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?) = unused()
        override suspend fun deleteModel(providerId: String, modelId: String) = unused()
        override suspend fun getModel(modelId: String) = unused()
        override suspend fun listAllModels() = unused()
        override suspend fun fetchRemoteModels(providerId: String) = unused()
        override suspend fun fetchRemoteModelIds(providerId: String) = unused()
    }

    private class ScriptClient(provider: Provider) : LLMClient() {
        private val delegate = KoogClientFactory.create(provider, "test-key")
        override val clientName: String = "BrowserMalformedTest"
        override fun llmProvider() = delegate.llmProvider()
        override fun close() = delegate.close()
        override suspend fun execute(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Message.Assistant {
            val check = prepareInboundToolArguments("bash", """{"command":"pwd" "offset":1}""", tools.firstOrNull { it.name == "bash" })
            throw assertIs<InboundToolArgumentsResult.Invalid>(check).fatalException
        }
        override fun executeStreaming(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): Flow<StreamFrame> = flow {
            emit(StreamFrame.ToolCallComplete("c1", "bash", """{"command":"pwd" "offset":1}"""))
            emit(StreamFrame.TextComplete("thinking"))
            emit(StreamFrame.End("tool_calls", ResponseMetaInfo.create(KoogClock.System)))
        }
        override suspend fun executeMultipleChoices(prompt: Prompt, model: LLModel, tools: List<ToolDescriptor>): LLMChoice = error("unused")
        override suspend fun moderate(prompt: Prompt, model: LLModel) = delegate.moderate(prompt, model)
        override suspend fun models(): List<LLModel> = emptyList()
        override fun getStandardJsonSchemaGenerator() = delegate.getStandardJsonSchemaGenerator()
        override fun getBasicJsonSchemaGenerator() = delegate.getBasicJsonSchemaGenerator()
    }

    private fun helperFor(client: LLMClient): BrowserLLMHelper {
        val model = AIModel(id = "test-model", providerModelId = "test-model", name = "Test")
        val provider = Provider(
            id = "test-provider",
            name = "Test",
            type = ProviderType.OPENAI_CHAT,
            baseUrl = "http://unused.invalid/v1",
            models = listOf(model),
            apiKeys = listOf(ProviderApiKey("key", "Test", "test-key", true)),
        )
        return BrowserLLMHelper(
            providerManager = TestProviderManager(provider),
            aiModel = model,
            reasoningLevel = ReasoningLevel.NONE,
            clientOverrideForTesting = client
        )
    }

    private fun stubTool(): ToolBase<*, *> = NavigateTool(FakeBrowserControl())

    @Test
    fun streamingMalformedArgsDegradesToPlaceholderAndFeedback() = runBlocking {
        val provider = Provider("p", "T", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1")
        val helper = helperFor(ScriptClient(provider))
        val events = helper.callWithToolsStreaming("sys", "user", listOf(stubTool())).toList()
        val completed = events.filterIsInstance<BrowserLLMStreamEvent.Completed>().single()
        assertEquals(1, completed.response.toolCalls.size)
        assertEquals(MALFORMED_TOOL_ARGS_PLACEHOLDER, completed.response.toolCalls.single().argsJson)
        assertTrue(completed.response.text.contains("Invalid JSON arguments for tool 'bash'"), completed.response.text)
        assertTrue(completed.response.text.contains("Cause:"), completed.response.text)
        assertTrue(!completed.response.text.contains("Context:"), completed.response.text)
    }

    @Test
    fun nonStreamingFatalDegradesToFeedbackText() = runBlocking {
        val provider = Provider("p", "T", ProviderType.OPENAI_CHAT, "http://unused.invalid/v1")
        val helper = helperFor(ScriptClient(provider))
        val response = helper.callWithTools("sys", "user", listOf(stubTool()))
        assertTrue(response.toolCalls.isEmpty())
        assertTrue(response.text.contains("tool arguments invalid"), response.text)
        assertTrue(response.text.contains("JSON syntax location"), response.text)
    }
}
