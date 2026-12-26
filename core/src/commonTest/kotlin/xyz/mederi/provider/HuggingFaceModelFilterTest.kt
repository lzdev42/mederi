package xyz.mederi.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * HuggingFaceModelFilter 决策纯函数测试。
 *
 * 样本来自对 https://huggingface.co/api/models/<模型名> 的实测（2026-12）：
 * - zai-org/GLM-5.3 / zai-org/GLM-5.3-Flash / BAAI/bge-m3：200，id 与查询名完全一致
 * - z-ai/glm-5.3 / z-ai/glm-5.3-flash：401，无 id
 * - baai/bge-m3：200，但重定向后 id 是 BAAI/bge-m3，与查询名大小写不一致
 */
class HuggingFaceModelFilterTest {

    // ==================== isHetznerEndpoint ====================

    @Test
    fun `内置 Hetzner 端点识别`() {
        assertTrue(HuggingFaceModelFilter.isHetznerEndpoint("https://inference.hetzner.com/v1"))
    }

    @Test
    fun `host 大小写与尾斜杠不影响识别`() {
        assertTrue(HuggingFaceModelFilter.isHetznerEndpoint("https://Inference.Hetzner.COM/"))
        assertTrue(HuggingFaceModelFilter.isHetznerEndpoint("https://inference.hetzner.com"))
    }

    @Test
    fun `非 Hetzner 端点不识别`() {
        assertFalse(HuggingFaceModelFilter.isHetznerEndpoint("https://api.openai.com/v1"))
        assertFalse(HuggingFaceModelFilter.isHetznerEndpoint("https://inference.hetzner.com.evil.io/v1"))
    }

    // ==================== isHuggingFaceRepoId ====================

    @Test
    fun `owner-repo 格式`() {
        assertTrue(HuggingFaceModelFilter.isHuggingFaceRepoId("zai-org/GLM-5.3"))
        assertTrue(HuggingFaceModelFilter.isHuggingFaceRepoId("BAAI/bge-m3"))
        // 多级段（org/sub/repo）只要首段与后续段非空即认 HF 格式
        assertTrue(HuggingFaceModelFilter.isHuggingFaceRepoId("a/b/c"))
    }

    @Test
    fun `非 HF 格式过滤`() {
        assertFalse(HuggingFaceModelFilter.isHuggingFaceRepoId("gpt-4o"))
        assertFalse(HuggingFaceModelFilter.isHuggingFaceRepoId("/repo"))
        assertFalse(HuggingFaceModelFilter.isHuggingFaceRepoId("owner/"))
        assertFalse(HuggingFaceModelFilter.isHuggingFaceRepoId(""))
    }

    // ==================== keepDecision：实测三样本 ====================

    @Test
    fun `200 且 id 一致则保留`() {
        val body = """{"id":"zai-org/GLM-5.3","private":false}"""
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 200, body))
    }

    @Test
    fun `401 过滤（HF 认不出的写法）`() {
        // 实测 z-ai/glm-5.3 → 401，无响应体 id
        assertFalse(HuggingFaceModelFilter.keepDecision("z-ai/glm-5.3", 401, null))
        assertFalse(HuggingFaceModelFilter.keepDecision("z-ai/glm-5.3", 401, """{"error":"Not Found"}"""))
    }

    @Test
    fun `200 但 id 大小写不一致则过滤（重复名去重关键）`() {
        // 实测 baai/bge-m3 → 200，但 id 是 BAAI/bge-m3
        val body = """{"id":"BAAI/bge-m3"}"""
        assertFalse(HuggingFaceModelFilter.keepDecision("baai/bge-m3", 200, body))
        // 反之，正确写法 BAAI/bge-m3 查询时 id 一致 → 保留
        assertTrue(HuggingFaceModelFilter.keepDecision("BAAI/bge-m3", 200, body))
    }

    // ==================== keepDecision：边界（拍板结果） ====================

    @Test
    fun `404 与 403 过滤（HF 明确认不出）`() {
        assertFalse(HuggingFaceModelFilter.keepDecision("z-ai/glm-5.3-flash", 404, null))
        assertFalse(HuggingFaceModelFilter.keepDecision("z-ai/glm-5.3-flash", 403, null))
    }

    @Test
    fun `5xx 与限流保留（校验服务故障 fail-open）`() {
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 500, null))
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 503, null))
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 429, null))
    }

    @Test
    fun `网络异常无响应保留（fail-open 不误杀）`() {
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", null, null))
    }

    @Test
    fun `3xx 重定向过滤（重定向即非权威写法，防御跟随被禁用）`() {
        // 实测 baai/bge-m3 不跟随时返回 307 → BAAI/bge-m3
        assertFalse(HuggingFaceModelFilter.keepDecision("baai/bge-m3", 307, null))
        assertFalse(HuggingFaceModelFilter.keepDecision("baai/bge-m3", 301, null))
    }

    @Test
    fun `200 但响应体解析不出 id 保留（HF 行为异常 fail-open）`() {
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 200, "not json"))
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 200, """{}"""))
        assertTrue(HuggingFaceModelFilter.keepDecision("zai-org/GLM-5.3", 200, null))
    }

    // ==================== huggingFaceModelsPath ====================

    @Test
    fun `路径拼接与特殊字符编码`() {
        assertEquals("api/models/zai-org/GLM-5.3", HuggingFaceModelFilter.huggingFaceModelsPath("zai-org/GLM-5.3"))
        // 空格编码为 %20（路径语义，非表单 +）
        assertEquals(
            "api/models/some-org/my%20model",
            HuggingFaceModelFilter.huggingFaceModelsPath("some-org/my model")
        )
    }
}
