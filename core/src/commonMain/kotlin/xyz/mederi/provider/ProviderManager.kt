package xyz.mederi.provider

import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.ModelOrigin
import xyz.mederi.metadata.ModelMetadata
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.domain.model.ReasoningParameter
import xyz.mederi.provider.domain.model.RemoteModelInfo

/**
 * 供应商管理器。
 *
 * Provider 和 Model 的唯一真理源。所有供应商配置、API Key、Model 的读写都必须通过 ProviderManager。
 *
 * 核心职责：
 * - Provider CRUD（读写时自动处理 API Key 的合并/剥离）
 * - API Key 管理（增删改查、设置默认）
 * - Model 管理（Provider 内嵌模型的增删改查、跨供应商聚合查询）
 * - 级联删除：删除 Provider 时级联删除其下所有 API Key
 */
interface ProviderManager {

    // === Provider ===

    suspend fun list(): List<Provider>
    suspend fun listWithoutKeys(): List<Provider>
    suspend fun get(id: String): Provider?
    suspend fun require(id: String): Provider

    suspend fun create(
        name: String,
        type: ProviderType,
        baseUrl: String,
        reasoningParameter: ReasoningParameter?,
        responseSanitization: Boolean,
        modelsDevKey: String? = null
    ): Provider

    suspend fun update(
        id: String,
        name: String?,
        baseUrl: String?,
        reasoningParameter: ReasoningParameter?,
        modelsDevKey: String? = null,
        type: ProviderType? = null
    ): Provider

    /**
     * [update] 的开关扩展入口（与原签名共存，既有实现零改动）：
     * 合并语义 null = 不改；[metadataOverridesManual] 控制用户点「刷新模型」时是否覆盖存量元数据。
     */
    suspend fun update(
        id: String,
        name: String?,
        baseUrl: String?,
        reasoningParameter: ReasoningParameter?,
        modelsDevKey: String? = null,
        type: ProviderType? = null,
        metadataOverridesManual: Boolean? = null
    ): Provider = update(id, name, baseUrl, reasoningParameter, modelsDevKey, type)

    /**
     * 设置供应商 LLM 限流重试配置（**replace 语义**，与 [update] 的合并语义刻意不同）。
     *
     * 本方法是显式写入，retryMaxDelaySeconds 的 null 表示清除设置、恢复全局默认区间，**不是**"不改动"：
     * - autoRetryEnabled = 自动重试开关；false = 不重试，临时故障立即上抛。
     * - retryMaxDelaySeconds null = 清除，恢复全局默认区间（默认随机 0~30 秒）。
     * - 0 = 无延迟立即重试。
     * - N >= 1 = 随机 1~N 秒。
     *
     * @throws IllegalArgumentException retryMaxDelaySeconds < 0 时抛出（不兜底、不静默钳位）。
     */
    suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Provider

    suspend fun delete(id: String)

    /** Create an independent ChatGPT subscription connection. */
    suspend fun createChatGptProvider(): Provider =
        throw UnsupportedOperationException("ChatGPT authorization is not available")

    // === API Key ===

    suspend fun listKeys(providerId: String): List<ProviderApiKey>
    suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean): ProviderApiKey
    suspend fun deleteKey(providerId: String, keyId: String)
    suspend fun setDefaultKey(providerId: String, keyId: String)
    suspend fun getDefaultKeyValue(providerId: String): String?

    /**
     * 获取供应商指定密钥的明文值。
     *
     * agent 运行时按用户选定的 keyId 创建 LLM 客户端。keyId 不属于该供应商时返回 null。
     */
    suspend fun getKeyValue(providerId: String, keyId: String): String?

    // === Model ===

    suspend fun listModels(providerId: String): List<AIModel>

    /**
     * 添加用户手动模型（[ModelOrigin.MANUAL]，用户权威，同步永不触碰）。
     */
    suspend fun addModel(
        providerId: String,
        providerModelId: String,
        name: String,
        supportsReasoning: Boolean,
        reasoningLevel: ReasoningLevel,
        contextWindow: Int? = null,
        maxTokens: Int? = null,
        supportsImages: Boolean = false,
        reasoningLevels: List<ReasoningLevel> = emptyList(),
        isEnabled: Boolean = true,
        inputPricePerMillion: Double? = null,
        outputPricePerMillion: Double? = null
    ): AIModel

    /**
     * 添加远端拉取的新模型（[ModelOrigin.FETCHED]）。
     * 元数据必须先经 [ModelMerge] 合并产生——本方法是落库通道，不解释字段。
     */
    suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean): AIModel

    /**
     * 远端元数据合并落库入口；用户编辑走 [updateUserModel]。
     *
     * 显式自动设置使用 endpoint == null，仅对窗口/输出上限补空；
     * 能力、档位和价格等字段按 [ModelMerge] 的统一规则处理。
     * 普通刷新仅同步列表，不对存量模型调用本方法。
     *
     * @throws NoSuchElementException 模型不存在。
     */
    suspend fun applyRemoteMetadata(
        providerId: String,
        modelId: String,
        endpoint: RemoteModelInfo?,
        catalog: ModelMetadata?
    ): AIModel

    /**
     * [applyRemoteMetadata] 的覆盖模式入口（与原签名共存，既有实现零改动）：
     * [override] = true 时忽略用户手动设置的图片能力覆盖，但不改写覆盖字段本身。
     */
    suspend fun applyRemoteMetadata(
        providerId: String,
        modelId: String,
        endpoint: RemoteModelInfo?,
        catalog: ModelMetadata?,
        override: Boolean = false
    ): AIModel = applyRemoteMetadata(providerId, modelId, endpoint, catalog)

    /**
     * 用户编辑模型（设置页对话框唯一通道）。
     *
     * 拉取与手动模型均可修改名称、能力、窗口/输出上限和推理档位。
     * null 参数表示保留现值；FETCHED 图片能力同时写入用户覆盖，显式自动设置也保留。
     * 普通刷新只同步模型列表，不覆盖存量设置；显式自动设置仍按 [ModelMerge] 合并目录数据。
     *
     * @throws NoSuchElementException 模型不存在。
     */
    suspend fun updateUserModel(
        providerId: String,
        modelId: String,
        name: String? = null,
        supportsReasoning: Boolean? = null,
        reasoningLevel: ReasoningLevel? = null,
        contextWindow: Int? = null,
        maxTokens: Int? = null,
        supportsImages: Boolean? = null,
        reasoningLevels: List<ReasoningLevel>? = null,
        isEnabled: Boolean? = null,
        optimizeForRequestCount: Boolean? = null,
    ): AIModel

    suspend fun deleteModel(providerId: String, modelId: String)

    // === 跨供应商 Model 查询 ===

    suspend fun getModel(modelId: String): AIModel?
    suspend fun listAllModels(): List<AIModel>

    // === 远端模型拉取 ===

    /**
     * 从供应商的 /models 端点拉取可用模型及元数据。
     * 不写入存储，只返回远端列表。
     *
     * 按供应商类型分协议：
     * - OPENAI_CHAT / OPENAI_RESPONSES：GET {base}/{versionPath}models（Bearer），仅 id
     * - GOOGLE：GET {base}/{versionPath}models（x-goog-api-key），原生 Model 资源，
     *   解析 displayName / inputTokenLimit / outputTokenLimit / thinking
     */
    suspend fun fetchRemoteModels(providerId: String): List<RemoteModelInfo>

    /**
     * 从供应商的 /models 端点拉取可用模型 ID 列表（便捷方法）。
     */
    suspend fun fetchRemoteModelIds(providerId: String): List<String> =
        fetchRemoteModels(providerId).map { it.providerModelId }
}
