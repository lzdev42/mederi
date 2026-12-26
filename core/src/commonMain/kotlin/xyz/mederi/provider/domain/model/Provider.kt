package xyz.mederi.provider.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import xyz.mederi.domain.model.AIModel

@Serializable
enum class ProviderAuthentication { API_KEY, CHATGPT_OAUTH }

/**
 * 供应商聚合根（可序列化，用于 JSON 配置）。
 *
 * 注意：API 密钥（[apiKeys]）不写入 JSON，存在 SQLite 中。
 * 加载 Provider 时由 ProviderManager 从 ApiKeyStore 合并。
 *
 * @param id 系统生成的供应商唯一 ID。
 * @param name 供应商显示名称。
 * @param type 供应商类型。
 * @param baseUrl 用户输入的完整端点，如 "https://api.openai.com/v1"。
 * @param apiKeys API 密钥列表（运行时从 SQLite 合并，不序列化）。
 * @param reasoningParameter 推理参数配置，null 表示不支持 reasoning。
 * @param models 模型列表（AIModel）。
 * @param responseSanitization 是否需要响应清洗（供应商返回字段不标准，如 vLLM 兼容端点）。
 *   注意：配了 [reasoningParameter] 的供应商会自动使用 [MederiOpenAILLMClient]（能解析推理内容），
 *   无需额外开启此标志。此标志主要用于无推理但有非标准字段名的供应商。
 * @param modelsDevKey models.dev 目录的供应商 key（如 "agnes"、"opencode-go"）。
 *   用于模型元数据同步时的精确匹配；null = 按端点 baseUrl 自动匹配目录。
 *   内置供应商创建时写入，自定义供应商通常为 null。
 */
@Serializable
data class Provider(
    val id: String,
    val name: String,
    val type: ProviderType,
    val baseUrl: String,
    val reasoningParameter: ReasoningParameter? = null,
    val models: List<AIModel> = emptyList(),
    val responseSanitization: Boolean = false,
    val modelsDevKey: String? = null,
    /**
     * LLM 限流是否自动重试环境态临时故障（限流/网关过载/网络中断）。
     * false = 不重试，临时故障立即上抛（含服务端 Retry-After 建议也忽略）。
     */
    val autoRetryEnabled: Boolean = true,
    /**
     * LLM 限流重试的最大随机等待秒数（[autoRetryEnabled] 开启时生效）：
     * - null（默认）= 全局默认区间（默认随机 0~30 秒）。
     * - 0 = 无延迟立即重试。
     * - N >= 1 = 随机 1~N 秒。
     *
     * 重试时服务端 Retry-After 建议优先（+0~1 秒抖动），无建议才用此区间；
     * null 表示未按供应商设置，走全局默认区间。
     */
    val retryMaxDelaySeconds: Int? = null,
    /**
     * 用户点「刷新模型」时，端点 + 目录元数据是否覆盖存量（含用户手动设置的图片能力覆盖）：
     * - false（默认）= 刷新只增删列表，不改写存量模型元数据；
     * - true = 远端仍在的 FETCHED 存量按 端点 > 目录 > 本地 重算元数据；MANUAL 模型永不进自动合并，仅列表层面保留。
     *
     * 系统任何时候都不会主动写存量：本开关只改变用户显式点「刷新模型」时的行为。
     */
    val metadataOverridesManual: Boolean = false,
    @Transient
    val apiKeys: List<ProviderApiKey> = emptyList(),
    val authentication: ProviderAuthentication = ProviderAuthentication.API_KEY,
    /** Runtime-only credential refresh; never serialized or exposed through UI DTOs. */
    @Transient val accessTokenProvider: (suspend () -> String)? = null
) {
    /**
     * 获取默认 API 密钥。
     */
    val defaultApiKey: ProviderApiKey?
        get() = apiKeys.find { it.isDefault } ?: apiKeys.firstOrNull()

    /**
     * 是否支持 reasoning。
     */
    val supportsReasoning: Boolean
        get() = reasoningParameter != null && models.any { it.supportsReasoning }

    /**
     * 根据模型 ID 获取模型。
     */
    fun getModel(modelId: String): AIModel? = models.find { it.id == modelId }

    /**
     * 根据供应商模型 ID 获取模型。
     */
    fun getModelByProviderId(providerModelId: String): AIModel? =
        models.find { it.providerModelId == providerModelId }
}
