package xyz.mederi.provider

import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.ModelOrigin
import xyz.mederi.config.MederiIdentity
import xyz.mederi.metadata.ModelMetadata
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderAuthentication
import xyz.mederi.provider.oauth.ChatGptOAuthManager
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.domain.model.ReasoningParameter
import xyz.mederi.provider.domain.model.RemoteModelInfo
import xyz.mederi.debug.DebugLog
import xyz.mederi.http.MederiHttpClientFactory
import xyz.mederi.http.ProviderHttpException
import xyz.mederi.store.ApiKeyStore
import xyz.mederi.store.ProviderStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

private val lenientJson = Json { ignoreUnknownKeys = true }

/**
 * ProviderManager 默认实现。
 *
 * 持有 [ProviderStore] 和 [ApiKeyStore]，负责：
 * - 读时合并：list/get 返回的 Provider 自动合并 ApiKeyStore 中的密钥
 * - 写时剥离：保存 Provider 时剥离 apiKeys（由 ApiKeyStore 独立管理）
 * - 级联删除：删除 Provider 时级联删除其下所有 API Key
 * - Model 管理：Model 作为 Provider 内嵌列表，增删改通过整体保存 Provider 实现
 *
 * @param providerStore 供应商配置存储。
 * @param apiKeyStore API 密钥存储。
 */
class ProviderManagerImpl(
    private val providerStore: ProviderStore,
    private val apiKeyStore: ApiKeyStore,
    private val chatGptAuth: ChatGptOAuthManager? = null,
) : ProviderManager {

    @Serializable
    data class RemoteModelListResponse(val data: List<RemoteModelItem>)

    @Serializable
    data class RemoteModelItem(val id: String)

    // ==================== Provider ====================

    override suspend fun list(): List<Provider> =
        providerStore.list().map { attachCredentials(it) }

    override suspend fun listWithoutKeys(): List<Provider> = providerStore.list().map { attachCredentials(it, false) }

    override suspend fun get(id: String): Provider? =
        providerStore.get(id)?.let { attachCredentials(it) }

    private suspend fun attachCredentials(provider: Provider, includeKeys: Boolean = true): Provider =
        if (provider.authentication == ProviderAuthentication.CHATGPT_OAUTH) provider.copy(
            apiKeys = emptyList(), accessTokenProvider = { requireNotNull(getDefaultKeyValue(provider.id)) },
        ) else if (includeKeys) provider.copy(apiKeys = withRotationKey(apiKeyStore.listByProvider(provider.id)))
        else provider

    override suspend fun createChatGptProvider(): Provider {
        check(chatGptAuth != null) { "ChatGPT authorization is not configured" }
        val provider = Provider(
            id = "prov_${UUID.randomUUID().toString().replace("-", "")}", name = "ChatGPT",
            type = ProviderType.OPENAI_RESPONSES, baseUrl = "https://api.openai.com/v1",
            reasoningParameter = ReasoningParameter.forType(ProviderType.OPENAI_RESPONSES),
            authentication = ProviderAuthentication.CHATGPT_OAUTH,
        )
        saveProviderInternal(provider)
        return require(provider.id)
    }

    override suspend fun require(id: String): Provider =
        get(id) ?: throw NoSuchElementException("Provider not found: $id")

    override suspend fun create(
        name: String,
        type: ProviderType,
        baseUrl: String,
        reasoningParameter: ReasoningParameter?,
        responseSanitization: Boolean,
        modelsDevKey: String?
    ): Provider {
        val effectiveReasoningParameter = reasoningParameter ?: ReasoningParameter.forType(type)
        validateReasoningParameter(effectiveReasoningParameter)
        val provider = Provider(
            id = "prov_${UUID.randomUUID().toString().take(8)}",
            name = name,
            type = type,
            baseUrl = baseUrl,
            reasoningParameter = effectiveReasoningParameter,
            models = emptyList(),
            responseSanitization = responseSanitization,
            modelsDevKey = modelsDevKey,
            apiKeys = emptyList()
        )
        saveProviderInternal(provider)
        return get(provider.id)!!
    }

    override suspend fun update(
        id: String,
        name: String?,
        baseUrl: String?,
        reasoningParameter: ReasoningParameter?,
        modelsDevKey: String?,
        type: ProviderType?
    ): Provider {
        return update(id, name, baseUrl, reasoningParameter, modelsDevKey, type, metadataOverridesManual = null)
    }

    override suspend fun update(
        id: String,
        name: String?,
        baseUrl: String?,
        reasoningParameter: ReasoningParameter?,
        modelsDevKey: String?,
        type: ProviderType?,
        metadataOverridesManual: Boolean?
    ): Provider {
        val existing = require(id)
        val updatedType = type ?: existing.type
        require(existing.authentication != ProviderAuthentication.CHATGPT_OAUTH || baseUrl == null || baseUrl == existing.baseUrl) {
            "The ChatGPT authorization endpoint cannot be changed"
        }
        require(existing.authentication != ProviderAuthentication.CHATGPT_OAUTH || updatedType == existing.type) {
            "The ChatGPT authorization protocol cannot be changed"
        }
        reasoningParameter?.let { validateReasoningParameter(it) }
        val updatedReasoningParameter = reasoningParameter ?: if (updatedType != existing.type) {
            ReasoningParameter.forType(updatedType)
        } else {
            existing.reasoningParameter
        }
        val updated = existing.copy(
            name = name ?: existing.name,
            type = updatedType,
            baseUrl = baseUrl ?: existing.baseUrl,
            reasoningParameter = updatedReasoningParameter,
            modelsDevKey = modelsDevKey ?: existing.modelsDevKey,
            metadataOverridesManual = metadataOverridesManual ?: existing.metadataOverridesManual
        )
        saveProviderInternal(updated)
        return updated
    }

    override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Provider {
        val existing = require(id)
        require(retryMaxDelaySeconds == null || retryMaxDelaySeconds >= 0) {
            "retryMaxDelaySeconds cannot be negative: $retryMaxDelaySeconds"
        }
        val updated = existing.copy(
            autoRetryEnabled = autoRetryEnabled,
            retryMaxDelaySeconds = retryMaxDelaySeconds
        )
        saveProviderInternal(updated)
        return updated
    }

    /**
     * 校验推理参数配置（写入前拦截）。
     *
     * 规则：所有以 "{" 开头的级别值必须是合法 JSON 对象（用户填什么发什么，
     * 只挡会发出畸形请求体的配置）。非法抛 IllegalArgumentException，
     * 经统一异常转换映射为 MederiValidationException。
     */
    private fun validateReasoningParameter(parameter: ReasoningParameter) {
        val error = parameter.validate()
        if (error != null) {
            throw IllegalArgumentException(error)
        }
    }

    override suspend fun delete(id: String) {
        if (require(id).authentication == ProviderAuthentication.CHATGPT_OAUTH) {
            // A failed remote revocation must remain visible; keep the provider for retry.
            requireNotNull(chatGptAuth).delete(id)
        }
        providerStore.delete(id)
        apiKeyStore.listByProvider(id).forEach { apiKeyStore.delete(id, it.id) }
    }

    // ==================== API Key ====================

    override suspend fun listKeys(providerId: String): List<ProviderApiKey> =
        if (require(providerId).authentication == ProviderAuthentication.CHATGPT_OAUTH) emptyList()
        else withRotationKey(apiKeyStore.listByProvider(providerId))

    override suspend fun addKey(
        providerId: String,
        name: String,
        value: String,
        isDefault: Boolean
    ): ProviderApiKey {
        requireApiKeyProvider(providerId)
        return apiKeyStore.add(providerId, name, value, isDefault)
    }

    override suspend fun deleteKey(providerId: String, keyId: String) {
        requireApiKeyProvider(providerId)
        if (keyId == API_KEY_ROTATION_ID) return
        apiKeyStore.delete(providerId, keyId)
    }

    override suspend fun setDefaultKey(providerId: String, keyId: String) {
        requireApiKeyProvider(providerId)
        if (keyId == API_KEY_ROTATION_ID) return
        apiKeyStore.setDefault(providerId, keyId)
    }

    override suspend fun getDefaultKeyValue(providerId: String): String? {
        val provider = require(providerId)
        return if (provider.authentication == ProviderAuthentication.CHATGPT_OAUTH) {
            require(provider.type == ProviderType.OPENAI_RESPONSES &&
                provider.baseUrl.trimEnd('/') == "https://api.openai.com/v1") {
                "ChatGPT authorization requires the official OpenAI Responses endpoint"
            }
            requireNotNull(chatGptAuth).accessToken(providerId)
        } else apiKeyStore.getDefaultValue(providerId)
    }

    override suspend fun getKeyValue(providerId: String, keyId: String): String? {
        requireApiKeyProvider(providerId)
        if (keyId == API_KEY_ROTATION_ID) return API_KEY_ROTATION_ID
        return apiKeyStore.getValue(providerId, keyId)
    }

    private suspend fun requireApiKeyProvider(providerId: String) {
        require(require(providerId).authentication == ProviderAuthentication.API_KEY) {
            "ChatGPT authorization does not use API keys"
        }
    }

    // ==================== Model ====================

    override suspend fun listModels(providerId: String): List<AIModel> =
        require(providerId).models

    override suspend fun addModel(
        providerId: String,
        providerModelId: String,
        name: String,
        supportsReasoning: Boolean,
        reasoningLevel: ReasoningLevel,
        contextWindow: Int?,
        maxTokens: Int?,
        supportsImages: Boolean,
        reasoningLevels: List<ReasoningLevel>,
        isEnabled: Boolean,
        inputPricePerMillion: Double?,
        outputPricePerMillion: Double?
    ): AIModel {
        val provider = providerStore.get(providerId)
            ?: throw NoSuchElementException("Provider not found: $providerId")
        val model = AIModel(
            id = "mdl_${UUID.randomUUID().toString().take(8)}",
            providerModelId = providerModelId,
            name = name,
            supportsReasoning = supportsReasoning,
            reasoningLevel = reasoningLevel,
            contextWindow = contextWindow,
            maxTokens = maxTokens,
            supportsImages = supportsImages,
            reasoningLevels = reasoningLevels,
            origin = ModelOrigin.MANUAL,
            isEnabled = isEnabled,
            inputPricePerMillion = inputPricePerMillion,
            outputPricePerMillion = outputPricePerMillion
        )
        saveProviderInternal(provider.copy(models = provider.models + model))
        return model
    }

    override suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean): AIModel {
        val provider = providerStore.get(providerId)
            ?: throw NoSuchElementException("Provider not found: $providerId")
        val model = merged.copy(
            id = "mdl_${UUID.randomUUID().toString().take(8)}",
            origin = ModelOrigin.FETCHED,
            isEnabled = isEnabled
        )
        saveProviderInternal(provider.copy(models = provider.models + model))
        return model
    }

    override suspend fun applyRemoteMetadata(
        providerId: String,
        modelId: String,
        endpoint: RemoteModelInfo?,
        catalog: ModelMetadata?
    ): AIModel {
        return applyRemoteMetadata(providerId, modelId, endpoint, catalog, override = false)
    }

    override suspend fun applyRemoteMetadata(
        providerId: String,
        modelId: String,
        endpoint: RemoteModelInfo?,
        catalog: ModelMetadata?,
        override: Boolean
    ): AIModel {
        val provider = providerStore.get(providerId)
            ?: throw NoSuchElementException("Provider not found: $providerId")
        val existing = provider.getModel(modelId)
            ?: throw NoSuchElementException("Model not found: $modelId")
        val merged = ModelMerge.mergeFetched(existing, endpoint, catalog, override = override)
        // 无变化不落库（回填路径每模型都会调，省一次写放大）
        if (merged == existing) return existing
        saveProviderInternal(provider.copy(models = provider.models.map { if (it.id == modelId) merged else it }))
        return merged
    }

    override suspend fun updateUserModel(
        providerId: String,
        modelId: String,
        name: String?,
        supportsReasoning: Boolean?,
        reasoningLevel: ReasoningLevel?,
        contextWindow: Int?,
        maxTokens: Int?,
        supportsImages: Boolean?,
        reasoningLevels: List<ReasoningLevel>?,
        isEnabled: Boolean?,
        optimizeForRequestCount: Boolean?,
    ): AIModel {
        val provider = providerStore.get(providerId)
            ?: throw NoSuchElementException("Provider not found: $providerId")
        val existing = provider.getModel(modelId)
            ?: throw NoSuchElementException("Model not found: $modelId")
        val updated = existing.copy(
            name = name ?: existing.name,
            supportsReasoning = supportsReasoning ?: existing.supportsReasoning,
            reasoningLevel = reasoningLevel ?: existing.reasoningLevel,
            contextWindow = contextWindow ?: existing.contextWindow,
            maxTokens = maxTokens ?: existing.maxTokens,
            supportsImages = supportsImages ?: existing.supportsImages,
            // 用户覆盖（用户权威）：FETCHED 模型经 UI 显式设置的图片能力，同步永不洗掉
            //（目录对长尾/私有模型经常缺数据或标错，用户显式设置必须压过目录）
            supportsImagesOverride = when {
                existing.origin == ModelOrigin.FETCHED && supportsImages != null -> supportsImages
                else -> existing.supportsImagesOverride
            },
            reasoningLevels = reasoningLevels ?: existing.reasoningLevels,
            isEnabled = isEnabled ?: existing.isEnabled,
            optimizeForRequestCount = optimizeForRequestCount ?: existing.optimizeForRequestCount,
        )
        saveProviderInternal(provider.copy(models = provider.models.map { if (it.id == modelId) updated else it }))
        return updated
    }

    override suspend fun deleteModel(providerId: String, modelId: String) {
        val provider = providerStore.get(providerId)
            ?: throw NoSuchElementException("Provider not found: $providerId")
        saveProviderInternal(provider.copy(models = provider.models.filter { it.id != modelId }))
    }

    // ==================== 跨供应商 Model 查询 ====================

    override suspend fun getModel(modelId: String): AIModel? =
        providerStore.list().firstNotNullOfOrNull { it.getModel(modelId) }

    override suspend fun listAllModels(): List<AIModel> =
        providerStore.list().flatMap { it.models }

    // ==================== 远端模型拉取 ====================
    // 解析逻辑抽在 RemoteModelParsing.kt（纯函数），网络层只负责 HTTP 与分页循环

    override suspend fun fetchRemoteModels(providerId: String): List<RemoteModelInfo> {
        val provider = require(providerId)
        val apiKey = getDefaultKeyValue(providerId)
            ?: throw IllegalStateException("未配置 API Key，无法拉取模型列表")

        val normalized = xyz.mederi.provider.infrastructure.UrlNormalizer.normalize(provider.baseUrl)
        val modelsPath = "${normalized.pathPrefix}models"

        return when (provider.type) {
            ProviderType.GOOGLE -> {
                val httpClient = MederiHttpClientFactory.create(
                    clientName = MederiIdentity.PRODUCT_NAME + "-models-fetch-google",
                    baseUrl = normalized.base,
                    headers = mapOf("x-goog-api-key" to apiKey)
                )
                try {
                    fetchGoogleModels(httpClient, modelsPath)
                } finally {
                    httpClient.close()
                }
            }
            else -> {
                val httpClient = MederiHttpClientFactory.create(
                    clientName = MederiIdentity.PRODUCT_NAME + "-models-fetch",
                    baseUrl = normalized.base,
                    headers = mapOf(
                        "Authorization" to "Bearer $apiKey",
                        "Content-Type" to "application/json"
                    )
                )
                try {
                    val remote = fetchOpenAIModels(httpClient, modelsPath,
                        provider.authentication == xyz.mederi.provider.domain.model.ProviderAuthentication.CHATGPT_OAUTH)
                    // Hetzner 按端点 host 识别（自定义供应商指向该端点同样生效），
                    // 其 /v1/models 存在大小写不一的重复名，合并前按 HF id 精确校验去重
                    if (HuggingFaceModelFilter.isHetznerEndpoint(provider.baseUrl)) {
                        filterHetznerModelsByHuggingFace(remote)
                    } else {
                        remote
                    }
                } finally {
                    httpClient.close()
                }
            }
        }
    }

    /**
     * Hetzner 专属：/v1/models 返回的模型名存在大小写不一的重复项（HF 仓库 id 才是权威写法）。
     * 逐模型 GET https://huggingface.co/api/models/<模型名>，仅当 200 且响应 id 与查询名
     * 逐字符一致（含大小写）才保留。判定与 URL 规则在 [HuggingFaceModelFilter]（纯函数，可独立测试）。
     *
     * fail-open：校验请求失败（网络异常/超时/5xx）的模型保留，宁可漏过滤不误杀。
     */
    private suspend fun filterHetznerModelsByHuggingFace(models: List<RemoteModelInfo>): List<RemoteModelInfo> {
        if (models.isEmpty()) return models

        val httpClient = MederiHttpClientFactory.create(
            clientName = MederiIdentity.PRODUCT_NAME + "-hetzner-hf-verify",
            baseUrl = HuggingFaceModelFilter.HUGGINGFACE_API_BASE,
        )
        try {
            // 顺序逐个校验（不做并发）：决策放决策层，此处只做网络；
            // 顺序请求对 HF 公开端点更友好，列表规模（几十个）下耗时可控
            val decisions = models.map { info ->
                withContext(Dispatchers.IO) {
                    if (!HuggingFaceModelFilter.isHuggingFaceRepoId(info.providerModelId)) {
                        false // 非 HF owner/repo 格式：纯 HF 模型池，直接过滤
                    } else {
                        var status: Int? = null
                        var body: String? = null
                        try {
                            body = httpClient.get<String>(
                                path = HuggingFaceModelFilter.huggingFaceModelsPath(info.providerModelId),
                                responseType = String::class,
                            )
                            status = 200
                        } catch (e: ProviderHttpException) {
                            status = e.statusCode
                        } catch (e: Exception) {
                            status = null
                        }
                        HuggingFaceModelFilter.keepDecision(info.providerModelId, status, body)
                    }
                }
            }
            val removed = models.filterIndexed { index, _ -> !decisions[index] }
            if (removed.isNotEmpty()) {
                DebugLog.event(
                    "ProviderMgr",
                    "Hetzner HF verify: filtered ${removed.size}/${models.size} models: " +
                        removed.joinToString(", ") { it.providerModelId }
                )
            }
            return models.filterIndexed { index, _ -> decisions[index] }
        } finally {
            httpClient.close()
        }
    }

    /** OpenAI 风格拉取（OPENAI_CHAT / OPENAI_RESPONSES）：单页，无分页 */
    private suspend fun fetchOpenAIModels(
        httpClient: ai.koog.http.client.KoogHttpClient,
        modelsPath: String,
        chatGptPlan: Boolean = false,
    ): List<RemoteModelInfo> {
        DebugLog.event("ProviderMgr", "fetchRemoteModels: path=$modelsPath")
        val response = httpClient.get<String>(
            path = modelsPath,
            responseType = String::class
        )
        DebugLog.data("ProviderMgr", "response (len=${response.length})", response)
        return if (chatGptPlan) parseChatGptModelsResponse(response) else parseOpenAIModelsResponse(response)
    }

    /**
     * Google 原生拉取（GOOGLE）。
     *
     * GET {base}/{versionPath}models，认证用 x-goog-api-key header。
     * 分页循环 nextToken（pageSize 上限 1000）；解析/过滤在 parseGoogleModelsResponse。
     */
    private suspend fun fetchGoogleModels(
        httpClient: ai.koog.http.client.KoogHttpClient,
        modelsPath: String
    ): List<RemoteModelInfo> {
        DebugLog.event("ProviderMgr", "fetchRemoteModels(GOOGLE): path=$modelsPath")

        val result = mutableListOf<RemoteModelInfo>()
        var pageToken: String? = null
        do {
            val response = httpClient.get<String>(
                path = modelsPath,
                responseType = String::class,
                parameters = googleModelsQueryParameters(pageToken)
            )
            DebugLog.data("ProviderMgr", "response page (len=${response.length})", response)

            val page = parseGoogleModelsResponse(response)
            result += page.models
            pageToken = page.nextPageToken
        } while (pageToken != null)

        return result
    }

    // ==================== 内部方法 ====================

    /**
     * 保存 Provider 时剥离 apiKeys（由 ApiKeyStore 独立管理）。
     */
    private suspend fun saveProviderInternal(provider: Provider) {
        providerStore.save(provider.copy(apiKeys = emptyList(), accessTokenProvider = null))
    }

    /**
     * 当供应商有 >1 个真实 key 时，追加虚拟"轮询"key 条目。
     * 此 key 由代码添加，不可从供应商设置编辑/删除。
     * id = [API_KEY_ROTATION_ID]，value 也是 [API_KEY_ROTATION_ID]（TurnExecutor 检测到此值走重试换 key）。
     */
    private fun withRotationKey(keys: List<ProviderApiKey>): List<ProviderApiKey> =
        if (keys.size > 1) keys + ProviderApiKey(
            id = API_KEY_ROTATION_ID,
            name = "轮询",
            maskedValue = "***",
            isDefault = false
        ) else keys
}
