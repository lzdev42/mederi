package xyz.mederi.api.impl

import xyz.mederi.api.CreateApiKeyRequest
import xyz.mederi.api.CreateModelRequest
import xyz.mederi.api.CreateProviderRequest
import xyz.mederi.api.ProviderApi
import xyz.mederi.api.UpdateModelRequest
import xyz.mederi.api.UpdateProviderRequest
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.api.exception.mederiCall
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.ModelOrigin
import xyz.mederi.metadata.ModelCatalog
import xyz.mederi.provider.ModelMerge
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderApiKey
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.RemoteModelInfo

/**
 * ProviderApi 实现。
 *
 * 所有方法都通过 [mederiCall] 把底层异常转换为 Mederi 统一异常，
 * 确保调用方不需要关心 Kotlin 标准库异常的具体类型。
 */
internal const val DEFAULT_VISIBLE_MODEL_LIMIT = 10

class ProviderApiImpl(
    private val providerManager: ProviderManager,
    private val modelCatalog: ModelCatalog
) : ProviderApi {

    override suspend fun list(): List<Provider> = mederiCall {
        providerManager.list()
    }

    override suspend fun create(request: CreateProviderRequest): Provider = mederiCall {
        val created = providerManager.create(
            name = request.name,
            type = parseProviderType(request.type),
            baseUrl = request.baseUrl,
            reasoningParameter = request.reasoningParameter,
            responseSanitization = request.responseSanitization,
            modelsDevKey = request.modelsDevKey
        )

        // 内置预设的「覆盖手动设置」初始开关（端点元数据可靠的预设出厂即开；
        // 经既有 update 通道写入，避免 ProviderManager.create 改签名击碎 18 个测试替身）
        if (request.metadataOverridesManual) {
            providerManager.update(
                id = created.id,
                name = null,
                baseUrl = null,
                reasoningParameter = null,
                metadataOverridesManual = request.metadataOverridesManual
            )
        }

        // 创建时同时添加 API Key
        request.apiKeys.forEach { keyReq ->
            providerManager.addKey(created.id, keyReq.name, keyReq.value, keyReq.isDefault)
        }

        // 创建时同时添加模型
        request.models.forEach { modelReq ->
            providerManager.addModel(
                providerId = created.id,
                providerModelId = modelReq.providerModelId,
                name = modelReq.name,
                supportsReasoning = modelReq.supportsReasoning,
                reasoningLevel = modelReq.reasoningLevel,
                contextWindow = modelReq.contextWindow,
                maxTokens = modelReq.maxTokens,
                supportsImages = modelReq.supportsImages,
                reasoningLevels = modelReq.reasoningLevels
            )
        }
        // fetchModels=true 时从远端拉取模型列表并合并（与 refreshModels 共用同一合并逻辑）
        if (request.fetchModels && request.models.isEmpty()) {
            try {
                val remote = providerManager.fetchRemoteModels(created.id)
                mergeRemoteModels(created.id, remote)
                DebugLog.event("ProviderApi", "fetchModels: fetched ${remote.size} models from /models endpoint")
            } catch (e: Exception) {
                DebugLog.error("ProviderApi", "fetchModels failed: ${e.message}", e)
            }
        }
        // 返回添加 keys/models 后重新获取的完整 Provider（含合并后的 apiKeys 和 models）
        providerManager.get(created.id)!!
    }

    override suspend fun get(id: String): Provider = mederiCall {
        providerManager.require(id)
    }

    override suspend fun update(id: String, request: UpdateProviderRequest): Provider = mederiCall {
        providerManager.update(
            id = id,
            name = request.name,
            baseUrl = request.baseUrl,
            reasoningParameter = request.reasoningParameter,
            modelsDevKey = request.modelsDevKey,
            type = request.type?.let(::parseProviderType),
            metadataOverridesManual = request.metadataOverridesManual
        )
    }

    private fun parseProviderType(type: String): ProviderType = try {
        ProviderType.valueOf(type)
    } catch (e: IllegalArgumentException) {
        throw MederiValidationException(
            "Invalid provider type '$type'. Expected one of: ${ProviderType.entries.joinToString()}",
            e
        )
    }

    override suspend fun setRetrySettings(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Provider = mederiCall {
        providerManager.updateRetrySettings(providerId, autoRetryEnabled, retryMaxDelaySeconds)
    }

    override suspend fun delete(id: String) {
        mederiCall { providerManager.delete(id) }
    }

    override suspend fun addKey(providerId: String, request: CreateApiKeyRequest): ProviderApiKey = mederiCall {
        providerManager.addKey(providerId, request.name, request.value, request.isDefault)
    }

    override suspend fun listKeys(providerId: String): List<ProviderApiKey> = mederiCall {
        providerManager.listKeys(providerId)
    }

    override suspend fun deleteKey(providerId: String, keyId: String) {
        mederiCall { providerManager.deleteKey(providerId, keyId) }
    }

    override suspend fun setDefaultKey(providerId: String, keyId: String) {
        mederiCall { providerManager.setDefaultKey(providerId, keyId) }
    }

    override suspend fun listModels(providerId: String): List<AIModel> = mederiCall {
        providerManager.listModels(providerId)
    }

    override suspend fun addModel(providerId: String, request: CreateModelRequest): AIModel = mederiCall {
        providerManager.addModel(
            providerId = providerId,
            providerModelId = request.providerModelId,
            name = request.name,
            supportsReasoning = request.supportsReasoning,
            reasoningLevel = request.reasoningLevel,
            contextWindow = request.contextWindow,
            maxTokens = request.maxTokens,
            supportsImages = request.supportsImages,
            reasoningLevels = request.reasoningLevels,
            isEnabled = request.isEnabled
        )
    }

    override suspend fun updateModel(
        providerId: String,
        modelId: String,
        request: UpdateModelRequest
    ): AIModel = mederiCall {
        providerManager.updateUserModel(
            providerId = providerId,
            modelId = modelId,
            name = request.name,
            supportsReasoning = request.supportsReasoning,
            reasoningLevel = request.reasoningLevel,
            contextWindow = request.contextWindow,
            maxTokens = request.maxTokens,
            supportsImages = request.supportsImages,
            reasoningLevels = request.reasoningLevels,
            isEnabled = request.isEnabled,
            optimizeForRequestCount = request.optimizeForRequestCount,
        )
    }

    override suspend fun deleteModel(providerId: String, modelId: String) {
        mederiCall { providerManager.deleteModel(providerId, modelId) }
    }

    override suspend fun refreshModels(providerId: String, overrideExisting: Boolean): List<String> = mederiCall {
        // 开关（按供应商持久化的用户意图）与显式参数（单次调用覆盖）任一为真即覆盖：
        // UI 刷新按钮不带参数，开关是唯一驱动方；wire 调用方可单次强制覆盖。
        val effectiveOverride = overrideExisting || providerManager.require(providerId).metadataOverridesManual
        val remote = providerManager.fetchRemoteModels(providerId)

        mergeRemoteModels(providerId, remote, effectiveOverride)

        remote.map { it.providerModelId }
    }

    override suspend fun autoSetupModels(providerId: String): Int = mederiCall {
        val provider = providerManager.require(providerId)
        var updated = 0
        for (model in provider.models) {
            val meta = modelCatalog.getFor(provider.modelsDevKey, provider.baseUrl, model.providerModelId) ?: continue
            val after = providerManager.applyRemoteMetadata(providerId, model.id, endpoint = null, catalog = meta)
            if (after != model) updated++
        }
        updated
    }

    /**
     * 远端模型列表同步进存储（create(fetchModels) 与 refreshModels 共用）。
     *
     * **只同步列表，不碰已有模型的元数据**（2026-09 机制翻转：系统永不自动纠正存量数据——
     * 启动回填已移除；目录元数据进入存量模型的唯一通道 = [autoSetupModels] 显式触发）：
     * - 远端新模型：[ModelMerge.createFetched] 构建后落库（origin=FETCHED，带端点+目录元数据），
     *   默认可见规则 = 补足启用至 [DEFAULT_VISIBLE_MODEL_LIMIT] 个
     * - 远端仍在的模型：合并判定为 [overrideExisting]（调用方显式参数 OR 供应商开关
     *   metadataOverridesManual）为 false 一律跳过；true 时对 origin=FETCHED 存量按
     *   端点 + 目录覆盖元数据（[ModelMerge.mergeFetched] override=true），MANUAL 一律跳过
     * - 远端已不存在的 FETCHED 模型：删除（列表以远端为准，端点下线模型后不再留幽灵模型）
     * - MANUAL 模型：用户手动添加，远端列表不覆盖，永不随刷新删除
     */
    private suspend fun mergeRemoteModels(
        providerId: String,
        remote: List<RemoteModelInfo>,
        overrideExisting: Boolean = false
    ) {
        val provider = providerManager.require(providerId)
        val remoteIds = remote.map { it.providerModelId }.toSet()

        // 先删远端不再返回的拉取模型；手动模型保留（用户权威，远端无从知晓其存在）
        var removed = 0
        val removedIds = mutableSetOf<String>()
        for (model in provider.models) {
            if (model.origin == ModelOrigin.FETCHED && model.providerModelId !in remoteIds) {
                providerManager.deleteModel(providerId, model.id)
                removedIds += model.id
                removed++
            }
        }

        val remaining = provider.models.filterNot { it.id in removedIds }
        val existingByProviderId = remaining.associateBy { it.providerModelId }
        var enabledCount = remaining.count { it.isEnabled }
        var added = 0
        var skippedExisting = 0
        for (info in remote) {
            val existing = existingByProviderId[info.providerModelId]
            if (existing != null) {
                if (overrideExisting && existing.origin == ModelOrigin.FETCHED) {
                    val meta = modelCatalog.getFor(provider.modelsDevKey, provider.baseUrl, info.providerModelId)
                    providerManager.applyRemoteMetadata(providerId, existing.id, info, meta, override = true)
                } else {
                    skippedExisting++
                }
                continue
            }
            val meta = modelCatalog.getFor(provider.modelsDevKey, provider.baseUrl, info.providerModelId)
            val enabled = enabledCount < DEFAULT_VISIBLE_MODEL_LIMIT
            if (enabled) enabledCount++
            added++
            providerManager.addFetchedModel(
                providerId = providerId,
                merged = ModelMerge.createFetched(info.providerModelId, info, meta),
                isEnabled = enabled
            )
        }
        DebugLog.event(
            "ProviderApi",
            "mergeRemoteModels: $added added / $removed removed / $skippedExisting skipped(existing) (provider=$providerId)"
        )
    }
}
