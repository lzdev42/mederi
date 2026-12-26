package xyz.mederi.api

import xyz.mederi.domain.model.AIModel
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ReasoningLevel

/**
 * Provider API。
 */
interface ProviderApi {

    suspend fun list(): List<Provider>
    suspend fun create(request: CreateProviderRequest): Provider
    suspend fun get(id: String): Provider
    suspend fun update(id: String, request: UpdateProviderRequest): Provider

    /**
     * 设置供应商 LLM 限流重试配置（replace 语义，见 [ProviderManager]）。
     *
     * autoRetryEnabled=false = 不重试；retryMaxDelaySeconds=null 清除设置恢复全局默认区间；
     * 0 = 无延迟立即重试；N >= 1 = 随机 1~N 秒。
     * retryMaxDelaySeconds 负数抛 MederiValidationException。
     */
    suspend fun setRetrySettings(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Provider
    suspend fun delete(id: String)

    suspend fun addKey(providerId: String, request: CreateApiKeyRequest): ProviderApiKey
    suspend fun listKeys(providerId: String): List<ProviderApiKey>
    suspend fun deleteKey(providerId: String, keyId: String)
    suspend fun setDefaultKey(providerId: String, keyId: String)

    suspend fun listModels(providerId: String): List<AIModel>
    suspend fun addModel(providerId: String, request: CreateModelRequest): AIModel
    suspend fun updateModel(providerId: String, modelId: String, request: UpdateModelRequest): AIModel
    suspend fun deleteModel(providerId: String, modelId: String)

    /**
     * 刷新模型列表：从供应商 /models 端点同步列表——**以远端为准增删 FETCHED 模型，不碰存量模型的元数据**：
     * 远端新模型落库，远端已不存在的 FETCHED 模型删除，MANUAL 模型（用户手动添加）保留。
     * （机制翻转：系统永不自动纠正存量数据，元数据应用只经 [autoSetupModels] 显式触发）。
     *
     * @param overrideExisting true = 用户显式开启覆盖开关，远端仍在的 FETCHED 存量按 端点 > 目录 > 本地 覆盖；
     *   MANUAL 模型永不进自动合并。false（默认）= 保持原行为，只增删列表、不碰存量元数据。
     */
    suspend fun refreshModels(providerId: String, overrideExisting: Boolean = false): List<String>

    /**
     * 「自动设置」：用户显式触发，把 models.dev 目录元数据应用到该供应商全部 FETCHED 模型。
     * 目录数据进入存量模型的**唯一**通道；用户覆盖（supportsImagesOverride）优先于目录。
     *
     * @return 实际更新（字段发生变化）的模型数。
     */
    suspend fun autoSetupModels(providerId: String): Int
}

/**
 * 创建供应商请求。
 */
data class CreateProviderRequest(
    val name: String,
    val type: ProviderTypeRequest,
    val baseUrl: String,
    val apiKeys: List<CreateApiKeyRequest> = emptyList(),
    val models: List<CreateModelRequest> = emptyList(),
    val reasoningParameter: ReasoningParameterRequest? = null,
    val responseSanitization: Boolean = false,
    val fetchModels: Boolean = true,
    /**
     * models.dev 目录的供应商 key（如 "agnes"、"opencode-go"）。null = 目录按端点 baseUrl 匹配。
     * 内置供应商创建时由预设写入；自定义供应商一般留空。
     */
    val modelsDevKey: String? = null,
    /**
     * 「覆盖手动设置」开关初始值（默认 false）。true = 端点元数据可靠的内置预设
     * （端点自述 或 端点+目录拼齐）出厂即开覆盖：刷新时端点+目录元数据直接应用于存量模型。
     */
    val metadataOverridesManual: Boolean = false
)


/**
 * 更新供应商请求。
 */
data class UpdateProviderRequest(
    val name: String? = null,
    val baseUrl: String? = null,
    val reasoningParameter: ReasoningParameterRequest? = null,
    val modelsDevKey: String? = null,
    val type: ProviderTypeRequest? = null,
    val metadataOverridesManual: Boolean? = null
)

/**
 * 创建 API Key 请求。
 */
data class CreateApiKeyRequest(
    val name: String,
    val value: String,
    val isDefault: Boolean = false
)

/**
 * 创建模型请求。
 */
data class CreateModelRequest(
    val providerModelId: String,
    val name: String,
    val supportsReasoning: Boolean = false,
    val reasoningLevel: ReasoningLevel = ReasoningLevel.NONE,
    val contextWindow: Int? = null,
    val maxTokens: Int? = null,
    val supportsImages: Boolean = false,
    val reasoningLevels: List<ReasoningLevel> = emptyList(),
    val isEnabled: Boolean = true
)

/**
 * 更新模型请求。
 */
data class UpdateModelRequest(
    val name: String? = null,
    val supportsReasoning: Boolean? = null,
    val reasoningLevel: ReasoningLevel? = null,
    val contextWindow: Int? = null,
    val maxTokens: Int? = null,
    val supportsImages: Boolean? = null,
    val reasoningLevels: List<ReasoningLevel>? = null,
    val isEnabled: Boolean? = null,
    val optimizeForRequestCount: Boolean? = null,
)

/**
 * 供应商类型请求（简化字符串，如 "OPENAI_CHAT"）。
 */
typealias ProviderTypeRequest = String

/**
 * Reasoning 参数请求。
 */
typealias ReasoningParameterRequest = xyz.mederi.provider.domain.model.ReasoningParameter
