package xyz.mederi.provider

import xyz.mederi.domain.model.AIModel
import xyz.mederi.metadata.ModelMetadata
import xyz.mederi.provider.domain.model.RemoteModelInfo

/**
 * 远端元数据合并——FETCHED 模型元数据的**唯一**写入实现（表驱动，穷举测试锁定）。
 *
 * 两个同步入口共用本函数，只能喂不同输入、带不进不同规则：
 * - refresh（endpoint != null）：端点 + 目录全量权威重同步
 * - 启动回填（endpoint == null）：只有目录信息，只补空、绝不覆盖已填字段
 *
 * 字段所有权表（新增 AIModel 元数据字段必须在此登记，见 AGENTS.md）：
 *
 * | 类别             | 字段                                             | 规则 |
 * |------------------|--------------------------------------------------|------|
 * | 用户权威         | isEnabled、reasoningLevel、origin、id、optimizeForRequestCount | 恒保留，本函数不触碰 |
 * | 用户覆盖         | supportsImagesOverride                            | 字段恒保留不改写；override=false 时压过端点/目录/本地，override=true 时忽略（「覆盖手动设置」开关开的刷新） |
 * | 端点可说         | contextWindow、maxTokens                         | refresh = endpoint ?: catalog ?: keep；回填 = keep ?: catalog（只补空） |
 * | 端点可说         | supportsReasoning                                | endpoint ?: catalog ?: keep（单一表达式，两路径恒一致） |
 * | 端点可说·目录兜底 | supportsImages（生效值）、reasoningLevels、价格   | refresh = endpoint ?: catalog ?: keep（图片能力 override=false 时用户覆盖最高）；回填 = keep ?: catalog（只补空） |
 * | 名称             | name                                             | refresh = endpoint（displayName）；回填 = keep |
 *
 * 端点优先/覆盖语义说明：
 * - 端点是第一手数据（models.dev 目录会滞后，商汤为实例）：refresh 路径的图片能力、
 *   supportsReasoning、价格、档位统一按 端点 > 目录 > 本地 取值，端点/目录均缺时保留本地。
 * - supportsReasoning 用单一表达式：回填时 endpoint 恒为 null 不参与竞争，端点优先安全，
 *   refresh 与回填零冲突（不会跨重启闪烁）。
 * - override=true（「覆盖手动设置」开关开的刷新）：图片能力无视 supportsImagesOverride，
 *   按 端点 > 目录 > 本地 强制重算；但**不改写 supportsImagesOverride 字段本身**，
 *   关掉开关后刷新用户覆盖自动恢复生效。override=false 时用户覆盖仍最高。
 * - 回填路径（endpoint == null）只补空、绝不覆盖已填字段（可能是端点给的部署值）。
 *
 * MANUAL 模型不进本函数（用户权威，调用方负责跳过）。
 */
object ModelMerge {

    /**
     * 合并远端元数据进已有 FETCHED 模型。
     *
     * @param endpoint /models 端点解析结果；null = 启动回填场景（无端点信息）。
     * @param catalog models.dev 目录元数据；null = 目录未收录（保持本地值）。
     * @param override 「覆盖手动设置」开关开的刷新：图片能力无视用户覆盖强制重算，但不改写覆盖字段本身。
     */
    fun mergeFetched(
        existing: AIModel,
        endpoint: RemoteModelInfo?,
        catalog: ModelMetadata?,
        override: Boolean = false
    ): AIModel {
        val refreshing = endpoint != null
        return existing.copy(
            // 端点可说：refresh 端点优先（部署实际值，如 Hetzner max_model_len）；
            // 回填只补空——绝不覆盖已填值（可能是端点给的部署值，目录更笼统）
            contextWindow = when {
                refreshing -> endpoint?.contextWindow ?: catalog?.contextWindow ?: existing.contextWindow
                else -> existing.contextWindow ?: catalog?.contextWindow
            },
            maxTokens = when {
                refreshing -> endpoint?.maxTokens ?: catalog?.maxOutputTokens ?: existing.maxTokens
                else -> existing.maxTokens ?: catalog?.maxOutputTokens
            },
            // 端点可说·目录兜底：单一表达式，回填 endpoint 恒 null 不参与竞争（防跨路径打架）
            supportsReasoning = endpoint?.supportsReasoning ?: catalog?.supportsReasoning ?: existing.supportsReasoning,
            // 图片能力：override=false 用户覆盖 > 端点 > 目录 > 本地；
            // override=true 无视用户覆盖，端点 > 目录 > 本地兜底；覆盖字段本身恒不改写
            supportsImages = when {
                override -> endpoint?.supportsImages ?: catalog?.supportsImages ?: existing.supportsImages
                else -> existing.supportsImagesOverride
                    ?: endpoint?.supportsImages
                    ?: catalog?.supportsImages
                    ?: existing.supportsImages
            },
            inputPricePerMillion = when {
                refreshing -> endpoint?.inputPricePerMillion ?: catalog?.inputPricePerMillion ?: existing.inputPricePerMillion
                else -> existing.inputPricePerMillion ?: catalog?.inputPricePerMillion
            },
            outputPricePerMillion = when {
                refreshing -> endpoint?.outputPricePerMillion ?: catalog?.outputPricePerMillion ?: existing.outputPricePerMillion
                else -> existing.outputPricePerMillion ?: catalog?.outputPricePerMillion
            },
            // 档位：refresh 端点非空列表 > 目录非空列表 > 本地；空列表视为未标注
            reasoningLevels = when {
                refreshing -> endpoint?.reasoningLevels?.takeIf { it.isNotEmpty() }
                    ?: catalog?.reasoningLevels?.takeIf { it.isNotEmpty() }
                    ?: existing.reasoningLevels
                else -> existing.reasoningLevels.takeIf { it.isNotEmpty() } ?: catalog?.reasoningLevels.orEmpty()
            },
            // 名称只来自端点（目录无 displayName）；回填不动
            name = endpoint?.name ?: existing.name
        )
    }

    /**
     * 从零构建新增 FETCHED 模型（refresh 拉到新模型时用）。
     * 与 [mergeFetched] 同一张规则表：空模板 + 全量远端输入。
     */
    fun createFetched(providerModelId: String, endpoint: RemoteModelInfo, catalog: ModelMetadata?): AIModel =
        mergeFetched(
            existing = AIModel(id = "", providerModelId = providerModelId, name = endpoint.name),
            endpoint = endpoint,
            catalog = catalog
        )
}
