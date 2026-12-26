package xyz.emuci.markdown.renderer.block

import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Test
import xyz.kbrowser.webview.KBWebView
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

/**
 * ST2 平台视图契约观测：降级判定 + 页面生命周期接缝。
 *
 * jvmTest 无 Compose 组合环境，通过 [HtmlPrototypeWebViewRuntime] 的 pageFactory/closePage
 * 桩计数断言「组合建 1 页、离开组合关 1 页」，不启动真 JCEF。
 */
class HtmlPrototypeBlockViewTest {

    @Test
    fun jvm_view_degrades_without_jcef() {
        assertFalse(HtmlPrototypeWebViewRuntime.isBrowserAttached())
        assertFalse(HtmlPrototypeWebViewRuntime.isAvailable())
        record("jvm_view_degrades_without_jcef", "degraded")
    }

    @Test
    fun page_reused_after_recycle() = runBlocking {
        val createdBefore = HtmlPrototypeWebViewRuntime.createdCount
        val closedBefore = HtmlPrototypeWebViewRuntime.closedCount
        val reusedBefore = HtmlPrototypeWebViewRuntime.reusedCount
        HtmlPrototypeWebViewRuntime.releaseAllPages()
        val fakeHandle = object : PageHandle {
            override val webView: KBWebView? = null
            override fun close() = Unit
        }
        var factoryCalls = 0
        var closeCalls = 0
        val originalFactory = HtmlPrototypeWebViewRuntime.pageFactory
        val originalClose = HtmlPrototypeWebViewRuntime.closePage
        HtmlPrototypeWebViewRuntime.pageFactory = { width, height ->
            factoryCalls++
            assertEquals(1200, width)
            assertEquals(800, height)
            fakeHandle
        }
        HtmlPrototypeWebViewRuntime.closePage = { handle ->
            closeCalls++
            assertSame(fakeHandle, handle)
        }
        try {
            val handle = HtmlPrototypeWebViewRuntime.acquireOrReusePage("<html><body>prototype</body></html>")
            assertSame(fakeHandle, handle)
            assertEquals(1, factoryCalls)

            // 模拟组合离开 → 归还缓存（不关闭）
            HtmlPrototypeWebViewRuntime.recyclePage(checkNotNull(handle))
            assertEquals(0, closeCalls)

            // 同内容再次获取 → 缓存命中复用，不再走工厂
            val reused = HtmlPrototypeWebViewRuntime.acquireOrReusePage("<html><body>prototype</body></html>")
            assertSame(fakeHandle, reused)
            assertEquals(1, factoryCalls)
            assertEquals(1, HtmlPrototypeWebViewRuntime.reusedCount - reusedBefore)

            // 收尾：清缓存关页
            HtmlPrototypeWebViewRuntime.releaseAllPages()
            assertEquals(1, closeCalls)
            val remaining = (HtmlPrototypeWebViewRuntime.createdCount - createdBefore) -
                (HtmlPrototypeWebViewRuntime.closedCount - closedBefore)
            assertEquals(0, remaining)
            record("page_reused_after_recycle", remaining.toString())
        } finally {
            HtmlPrototypeWebViewRuntime.pageFactory = originalFactory
            HtmlPrototypeWebViewRuntime.closePage = originalClose
            HtmlPrototypeWebViewRuntime.releaseAllPages()
        }
    }

    @Test
    fun prototype_file_resolved_and_read() {
        val tmp = java.io.File.createTempFile("proto", ".html")
        tmp.writeText("<html><body>file content</body></html>")
        tmp.deleteOnExit()
        // file:// URL、绝对路径、~ 展开、相对路径四形态
        val viaUrl = HtmlPrototypeWebViewRuntime.readPrototypeFile(tmp.toURI().toString())
        val viaAbs = HtmlPrototypeWebViewRuntime.readPrototypeFile(tmp.absolutePath)
        val tilde = HtmlPrototypeWebViewRuntime.resolveSourceFile("~/x.html")
        val relative = HtmlPrototypeWebViewRuntime.resolveSourceFile("rel/x.html")
        val ok = viaUrl != null && viaAbs != null &&
            tilde != null && tilde.startsWith(System.getProperty("user.home")) &&
            relative == null
        record("prototype_file_resolved_and_read", if (ok) "ok" else "fail")
        kotlin.test.assertTrue(ok, "file:// / 绝对路径可读，~ 可展开，相对路径拒绝")
        kotlin.test.assertEquals("<html><body>file content</body></html>", viaUrl)
    }

    @Test
    fun peek_miss_then_hit_and_lru_eviction() = runBlocking {
        HtmlPrototypeWebViewRuntime.releaseAllPages()
        val originalFactory = HtmlPrototypeWebViewRuntime.pageFactory
        val originalClose = HtmlPrototypeWebViewRuntime.closePage
        val closeCalls = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val contentOf = mutableMapOf<Int, String>()
        try {
            HtmlPrototypeWebViewRuntime.pageFactory = { _, _ ->
                val id = contentOf.size
                contentOf[id] = ""
                object : PageHandle {
                    override val webView: KBWebView? = null
                    override fun close() { closeCalls.add(id) }
                }
            }
            HtmlPrototypeWebViewRuntime.closePage = { handle -> handle.close() }

            val html = "<html><body>peek</body></html>"
            // 未建页：peek 必 miss
            kotlin.test.assertNull(HtmlPrototypeWebViewRuntime.peekCachedPage(html))
            // 建页：acquire 后 peek 命中同实例
            val h = HtmlPrototypeWebViewRuntime.acquireOrReusePage(html)
            kotlin.test.assertSame(h, HtmlPrototypeWebViewRuntime.peekCachedPage(html))

            // LRU 淘汰：再建 8 个不同内容页（共 9 > 上限 8），最老一页（peek 那页）被关闭
            repeat(8) { i ->
                HtmlPrototypeWebViewRuntime.acquireOrReusePage("<html><body>variant-$i</body></html>")
            }
            kotlin.test.assertTrue(closeCalls.isNotEmpty(), "LRU eviction should close the eldest page")
            kotlin.test.assertEquals(1, closeCalls.size)
            kotlin.test.assertNull(HtmlPrototypeWebViewRuntime.peekCachedPage(html))
            record("peek_and_lru_semantics", "ok")
        } finally {
            HtmlPrototypeWebViewRuntime.pageFactory = originalFactory
            HtmlPrototypeWebViewRuntime.closePage = originalClose
            HtmlPrototypeWebViewRuntime.releaseAllPages()
        }
    }

    companion object {
        private val observations = linkedMapOf<String, String>()
        private val observationFile = File("/tmp/st3-obs.json")

        private fun record(caseId: String, value: String) {
            observations[caseId] = value
        }

        @JvmStatic
        @AfterClass
        fun writeObservations() {
            val merged = linkedMapOf<String, String>()
            if (observationFile.exists()) {
                val entry = """"([^"]+)"\s*:\s*"((?:[^"\\]|\\.)*)"""".toRegex()
                entry.findAll(observationFile.readText()).forEach { match ->
                    merged[match.groupValues[1]] = match.groupValues[2]
                }
            }
            merged.putAll(observations)
            val json = buildString {
                append("{\n")
                merged.entries.forEachIndexed { index, (key, value) ->
                    append("  \"").append(key).append("\": \"")
                        .append(value.replace("\\", "\\\\").replace("\"", "\\\""))
                        .append("\"")
                    if (index < merged.size - 1) append(",")
                    append("\n")
                }
                append("}\n")
            }
            observationFile.writeText(json)
        }
    }
}
