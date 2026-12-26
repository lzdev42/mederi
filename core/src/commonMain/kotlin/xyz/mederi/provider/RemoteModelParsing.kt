package xyz.mederi.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.domain.model.RemoteModelInfo

/**
 * 远端 /models 响应解析（纯函数，无网络依赖，可独立测试）。
 *
 * 网络层（ProviderManagerImpl.fetchRemoteModels）只负责 HTTP 与分页循环，
 * 解析、过滤、字段映射全部在此，用随机生成的响应样本做属性测试。
 */

internal val remoteModelJson = Json { ignoreUnknownKeys = true }

/** SIWC 的账号目录采用 models/slug，而非 API Key 的 data/id。不能混用两个协议。 */
@Serializable
private data class ChatGptModelList(val models: List<ChatGptModel>)

@Serializable
private data class ChatGptModel(
    val slug: String,
    @SerialName("display_name") val displayName: String,
    val visibility: String,
)

internal fun parseChatGptModelsResponse(raw: String): List<RemoteModelInfo> =
    remoteModelJson.decodeFromString<ChatGptModelList>(raw).models
        .filter { it.visibility == "list" }
        .map {
            require(it.slug.isNotBlank() && it.displayName.isNotBlank()) { "Invalid ChatGPT model catalog entry" }
            RemoteModelInfo(providerModelId = it.slug, name = it.displayName)
        }

// ==================== OpenAI 风格 ====================

/** OpenAI 风格 /models 响应：{"data":[{"id":...}]} */
@Serializable
internal data class RemoteModelListResponse(val data: List<RemoteModelItemWithMetadata>)

@Serializable
internal data class Modalities(
    val input: List<String>? = null,
    val output: List<String>? = null
)

@Serializable
internal data class Architecture(
    @SerialName("input_modalities") val inputModalities: List<String>? = null
)

@Serializable
internal data class Limit(
    val context: Int? = null,
    val output: Int? = null
)

@Serializable
internal data class TopProvider(
    @SerialName("max_completion_tokens") val maxCompletionTokens: Int? = null
)

@Serializable
internal data class ReasoningCap(
    val supported: Boolean? = null,
    val effort: List<String>? = null
)

@Serializable
internal data class Capabilities(
    val reasoning: ReasoningCap? = null
)

@Serializable
internal data class Pricing(
    val prompt: String? = null,
    val completion: String? = null
)

@Serializable
internal data class CostInput(val price: Double? = null)

@Serializable
internal data class CostOutput(val price: Double? = null)

@Serializable
internal data class CostText(
    val input: CostInput? = null,
    val output: CostOutput? = null
)

@Serializable
internal data class Cost(val text: CostText? = null)

/**
 * OpenAI 风格 /models 响应中的模型项：基础字段 + 各端点可选元数据。
 *
 * 实测来源：
 * - Hetzner：返回 `max_model_len`（vLLM 标准字段，如 262144）
 * - Agnes：只返回 OpenAI 基础字段，无任何窗口信息
 * - 商汤：`input_modalities`、`context_length`、`max_output_length`
 * - OpenCode Go：`modalities.input`、`limit`、`capabilities.reasoning`、`cost.text`
 * - OpenRouter：`architecture.input_modalities`、`context_length`、`top_provider`、`pricing`
 *
 * 兼容常见别名（不同推理框架命名不一），全部可选：
 * - max_model_len（vLLM）
 * - context_length / context_window / max_context_length / max_context_tokens
 * - max_tokens / max_output_tokens（注意：这俩是**输出**上限，映射到 maxTokens 而非 contextWindow）
 */
@Serializable
internal data class RemoteModelItemWithMetadata(
    val id: String,
    @SerialName("max_model_len") val maxModelLen: Int? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    @SerialName("context_window") val contextWindow: Int? = null,
    @SerialName("max_context_length") val maxContextLength: Int? = null,
    @SerialName("max_context_tokens") val maxContextTokens: Int? = null,
    @SerialName("max_output_tokens") val maxOutputTokens: Int? = null,
    @SerialName("max_output_length") val maxOutputLength: Int? = null,
    @SerialName("input_modalities") val inputModalities: List<String>? = null,
    val modalities: Modalities? = null,
    val architecture: Architecture? = null,
    val limit: Limit? = null,
    @SerialName("top_provider") val topProvider: TopProvider? = null,
    val capabilities: Capabilities? = null,
    val pricing: Pricing? = null,
    val cost: Cost? = null
) {
    /** 各别名字段中第一个非空的上下文窗口值 */
    val effectiveContextWindow: Int?
        get() = maxModelLen ?: contextWindow ?: contextLength ?: maxContextLength ?: maxContextTokens
            ?: limit?.context

    /** 图片输入能力：第一个存在的输入模态列表中含 image 或以 image/ 开头即为 true，全缺失为 null */
    val effectiveSupportsImages: Boolean?
        get() = (inputModalities ?: modalities?.input ?: architecture?.inputModalities)?.let { list ->
            list.any { it == "image" || it.startsWith("image/") }
        }

    /** 各端点的输出上限别名中第一个非空值 */
    val effectiveMaxTokens: Int?
        get() = maxOutputTokens ?: maxOutputLength ?: topProvider?.maxCompletionTokens ?: limit?.output

    val effectiveSupportsReasoning: Boolean?
        get() = capabilities?.reasoning?.supported

    /** effort 字符串忽略大小写匹配 ReasoningLevel 枚举名，无法识别的丢弃 */
    val effectiveReasoningLevels: List<ReasoningLevel>
        get() = capabilities?.reasoning?.effort
            ?.mapNotNull { raw -> ReasoningLevel.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
            ?: emptyList()

    /** OpenRouter 字符串单价（美元/单 token）换算为美元/百万 token；非法或负值返回 null */
    private fun perMillionFromOpenRouter(raw: String?): Double? =
        raw?.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }?.times(1_000_000)

    /** OpenCode Go 数值单价已是美元/百万 token；负值视为无效 */
    private fun nonNegativePerMillion(value: Double?): Double? =
        value?.takeIf { it >= 0 && it.isFinite() }

    val effectiveInputPrice: Double?
        get() = perMillionFromOpenRouter(pricing?.prompt) ?: nonNegativePerMillion(cost?.text?.input?.price)

    val effectiveOutputPrice: Double?
        get() = perMillionFromOpenRouter(pricing?.completion) ?: nonNegativePerMillion(cost?.text?.output?.price)
}

/**
 * 解析 OpenAI 风格 /models 响应。
 *
 * 严格 OpenAI 端点只返回 id；vLLM 兼容端点（如 Hetzner）额外带上下文窗口元数据
 * （max_model_len 等），有则解析进 RemoteModelInfo，没有则为 null（name 与 id 相同）。
 *
 * @throws RuntimeException 响应不是合法的 OpenAI 模型列表结构时。
 */
internal fun parseOpenAIModelsResponse(raw: String): List<RemoteModelInfo> {
    val parsed = try {
        remoteModelJson.decodeFromString<RemoteModelListResponse>(raw)
    } catch (e: Exception) {
        throw RuntimeException("响应格式异常：无法解析模型列表响应", e)
    }
    return parsed.data.map {
        RemoteModelInfo(
            providerModelId = it.id,
            name = it.id,
            contextWindow = it.effectiveContextWindow,
            maxTokens = it.effectiveMaxTokens,
            supportsImages = it.effectiveSupportsImages,
            supportsReasoning = it.effectiveSupportsReasoning,
            reasoningLevels = it.effectiveReasoningLevels,
            inputPricePerMillion = it.effectiveInputPrice,
            outputPricePerMillion = it.effectiveOutputPrice
        )
    }
}

// ==================== Google 原生 ====================

/** Google 原生 models.list 响应：{"models":[...], "nextPageToken": "..."} */
@Serializable
internal data class GoogleModelsResponse(
    // 无默认值：缺失 models 字段说明响应结构不对（如错误页/网关响应），必须报错而不是当空列表
    val models: List<GoogleModel>,
    val nextPageToken: String? = null
)

/**
 * Google 原生 Model 资源（仅解析需要的字段）。
 * name 形如 "models/gemini-2.5-flash"；thinking 为可选布尔字段。
 */
@Serializable
internal data class GoogleModel(
    val name: String = "",
    val displayName: String? = null,
    val inputTokenLimit: Int? = null,
    val outputTokenLimit: Int? = null,
    val supportedGenerationMethods: List<String> = emptyList(),
    val thinking: Boolean? = null
)

/** 一页解析结果：模型列表 + 下一页 token（null = 最后一页） */
internal data class GoogleModelsPage(
    val models: List<RemoteModelInfo>,
    val nextPageToken: String?
)

/**
 * 解析 Google 原生 models.list 单页响应。
 *
 * 远端返回的**全部模型**都进列表（不做 generateContent 过滤，embedding/TTS 等也列出，
 * 用户可手动删除）：
 * - name 去掉 "models/" 前缀作为 providerModelId
 * - displayName 缺省回退为 id
 * - thinking 字段缺失时 supportsReasoning 为 null（合并时保留本地值，不覆盖）
 *
 * @throws RuntimeException 响应不是合法的 Google 模型列表结构时。
 */
internal fun parseGoogleModelsResponse(raw: String): GoogleModelsPage {
    val parsed = try {
        remoteModelJson.decodeFromString<GoogleModelsResponse>(raw)
    } catch (e: Exception) {
        throw RuntimeException("响应格式异常：无法解析 Google 模型列表响应", e)
    }
    val models = parsed.models.mapNotNull { model ->
        val id = model.name.removePrefix("models/")
        if (id.isBlank()) return@mapNotNull null
        RemoteModelInfo(
            providerModelId = id,
            name = model.displayName ?: id,
            contextWindow = model.inputTokenLimit,
            maxTokens = model.outputTokenLimit,
            supportsReasoning = model.thinking
        )
    }
    return GoogleModelsPage(models = models, nextPageToken = parsed.nextPageToken)
}

/**
 * 构建 Google models.list 的查询参数。
 * @param pageToken null 表示第一页。
 */
internal fun googleModelsQueryParameters(pageToken: String?): Map<String, String> =
    buildMap {
        put("pageSize", "1000")
        if (pageToken != null) put("pageToken", pageToken)
    }
