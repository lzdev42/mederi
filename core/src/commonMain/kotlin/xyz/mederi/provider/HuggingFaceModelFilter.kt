package xyz.mederi.provider

import kotlinx.serialization.Serializable
import java.net.URLEncoder

/**
 * Hetzner 模型列表的 HuggingFace 精确校验（决策纯函数，无网络依赖，可独立测试）。
 *
 * 背景：Hetzner 的 /v1/models 返回的模型名存在**大小写不一的重复项**（HF 仓库 id 才是权威写法）。
 * 用户实测三类样本（GET https://huggingface.co/api/models/<模型名>）：
 * - `zai-org/GLM-5.3`：200，响应 id 与查询名完全一致 → 有效
 * - `z-ai/glm-5.3`：401，无 id → HF 认不出的写法，无效
 * - `baai/bge-m3`：200，但重定向后 id 是 `BAAI/bge-m3`，与查询名**大小写不一致** → 无效副本
 *
 * 因此判定不能只看状态码，必须**逐字符比对响应体 id（区分大小写）**。
 */
internal object HuggingFaceModelFilter {

    /** HuggingFace 模型信息 API 的基地址（无认证，公开端点）。 */
    const val HUGGINGFACE_API_BASE = "https://huggingface.co"

    /** Hetzner 推理端点 host（拉取挂点识别用，自定义供应商指向该端点同样生效）。 */
    private const val HETZNER_HOST = "inference.hetzner.com"

    /**
     * 判断端点是否是 Hetzner（按 baseUrl host 识别，忽略大小写）。
     *
     * 只匹配 host，不关心路径——`https://inference.hetzner.com/v1` 与
     * 用户自定义添加的同 host 端点都算。
     */
    fun isHetznerEndpoint(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        val schemeEnd = trimmed.indexOf("://")
        val hostStart = if (schemeEnd >= 0) schemeEnd + 3 else 0
        val hostEnd = trimmed.indexOf('/', hostStart).let { if (it < 0) trimmed.length else it }
        val host = trimmed.substring(hostStart, hostEnd)
        // 去掉可能的端口与 userinfo（host:port / user@host），只比 host 名
        val hostName = host.substringAfterLast('@').substringBefore(':')
        return hostName.equals(HETZNER_HOST, ignoreCase = true)
    }

    /**
     * 模型名是否是 HuggingFace 的 owner/repo 格式。
     *
     * Hetzner 是纯 HF 模型池（用户拍板）：不含 `/` 的名字不是 HF 仓库 id，直接过滤。
     */
    fun isHuggingFaceRepoId(modelId: String): Boolean {
        val owner = modelId.substringBefore('/', "")
        val repo = modelId.substringAfter('/', "")
        return owner.isNotBlank() && repo.isNotBlank()
    }

    /**
     * 构建 HuggingFace 模型信息 API 的请求路径：`api/models/<owner>/<repo>`。
     *
     * owner / repo 各自做 URL 编码（仓库段内可能含空格等保留字符），`/` 分隔符保持字面。
     */
    fun huggingFaceModelsPath(modelId: String): String =
        modelId.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, Charsets.UTF_8.name())
                // URLEncoder 把空格编码为 "+"（表单语义），路径里应为 "%20"
                .replace("+", "%20")
        }.let { "api/models/$it" }

    /**
     * 校验判定（纯决策）：该模型是否保留在 Hetzner 模型列表里。
     *
     * @param queriedId Hetzner /models 返回的模型名（即 HF API 的查询名）。
     * @param status HF API 响应状态码；null = 请求本身失败（网络异常/超时，无响应）。
     * @param body HF API 响应体（200 时为模型信息 JSON）；null = 无响应体。
     * @return true = 保留。
     *
     * 判定规则（用户实测三样本 + 拍板的边界）：
     * - 200 且响应体 id 与查询名**逐字符一致（区分大小写）** → 保留（如 `zai-org/GLM-5.3`）
     * - 200 但 id 与查询名不一致 → 过滤（如 `baai/bge-m3` → HF id 是 `BAAI/bge-m3`，错误大小写副本）
     * - 200 但响应体解析不出 id → 保留（HF API 行为异常属服务故障，fail-open 宁可漏过滤不误杀）
     * - 401/403/404 → 过滤（HF 明确认不出的写法，如 `z-ai/glm-5.3` 得 401）
     * - 3xx 重定向 → 过滤：实测 `baai/bge-m3` 返回 307 重定向到 `BAAI/bge-m3`——
     *   重定向本身就是「查询名不是权威写法」的证据。正常路径下 HTTP 客户端会跟随重定向
     *   拿到 200 + 权威 id 走上面的不一致分支；此规则防御重定向被禁用的场景
     * - 其余状态（429/5xx…）或无响应（网络异常/超时） → 保留（fail-open：校验服务故障不该让模型消失）
     */
    fun keepDecision(queriedId: String, status: Int?, body: String?): Boolean = when (status) {
        200 -> {
            val hfId = parseHuggingFaceModelId(body)
            when {
                // 解析不出 id：无法证实也无法证伪，视为服务故障 → fail-open 保留
                hfId == null -> true
                // 大小写不一致的副本正是要过滤的目标
                hfId != queriedId -> false
                else -> true
            }
        }
        // HF 对「认不出的仓库名」返回 401（私有/不存在），404/403 同语义
        401, 403, 404 -> false
        // 307 等重定向：HF 用它把非权威大小写重定向到权威 id（实测 baai/bge-m3 → BAAI/bge-m3）
        in 300..399 -> false
        // 429 限流、5xx 故障、网络异常（status=null）：fail-open 保留
        else -> true
    }

    /** HuggingFace 模型信息 API 响应体（只取 id 字段，其余忽略）。 */
    @Serializable
    private data class HfModelInfo(val id: String? = null)

    /** 解析 HF API 响应体中的模型 id；null = 无响应体 / 不是合法 JSON / 缺 id 字段。 */
    fun parseHuggingFaceModelId(body: String?): String? {
        if (body == null) return null
        return try {
            remoteModelJson.decodeFromString<HfModelInfo>(body).id
        } catch (e: Exception) {
            null
        }
    }
}
