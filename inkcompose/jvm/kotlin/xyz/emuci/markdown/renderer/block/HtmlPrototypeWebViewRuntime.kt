package xyz.emuci.markdown.renderer.block

import xyz.kbrowser.webview.JcefChecker
import xyz.kbrowser.webview.KBPage
import xyz.kbrowser.webview.KBWebView
import xyz.kbrowser.webview.KBrowser
import java.io.File

/** 页面句柄最小接缝：生产包装 KBPage，测试可替换为无 JCEF 的桩。 */
internal interface PageHandle {
    val webView: KBWebView?
    fun close()
}

/**
 * HTML 原型块的 jvm 页面运行时。
 *
 * 复用宿主注入的 KBrowser 单例（与 SingleMermaidWorker 平行，不新建第二份浏览器运行时）；
 * 每块原型独占一个页面，由 Compose 组合生命周期驱动创建与销毁。
 */
object HtmlPrototypeWebViewRuntime {

    private const val VIEWPORT_WIDTH = 1200
    private const val VIEWPORT_HEIGHT = 800

    @Volatile
    private var attachedBrowser: KBrowser? = null

    /** 宿主（桌面 main.kt）注入已初始化就绪的 KBrowser 单例；未注入时组件走降级。 */
    fun attachBrowser(browser: KBrowser) {
        attachedBrowser = browser
    }

    fun isBrowserAttached(): Boolean = attachedBrowser != null

    fun isAvailable(): Boolean = isBrowserAttached() && JcefChecker.isJcefAvailable

    /** 页面工厂接缝：测试用桩替换 newPage+loadHtml，无需启动真 JCEF。 */
    internal var pageFactory: suspend (viewportWidth: Int, viewportHeight: Int) -> PageHandle? = ::realPageFactory

    /** 页面销毁接缝：测试用桩替换 close。 */
    internal var closePage: (PageHandle) -> Unit = ::realClosePage

    /** 会话级页面缓存：内容哈希寻址，滚回复用零重建；LRU 淘汰。 */
    private val pageCache = object {
        private val map = LinkedHashMap<String, PageHandle>()
        private val MAX_ENTRIES = 8

        fun get(key: String): PageHandle? = map.remove(key)?.let { handle ->
            // LRU 重插入
            map[key] = handle
            handle
        }

        fun put(key: String, handle: PageHandle) {
            map.remove(key)
            map[key] = handle
            while (map.size > MAX_ENTRIES) {
                val it = map.entries.iterator()
                if (!it.hasNext()) break
                val eldest = it.next()
                it.remove()
                closePage(eldest.value)
                closedCount++
            }
        }

        fun remove(handle: PageHandle) {
            map.entries.removeIf { it.value === handle }
        }

        fun clear() {
            val handles = map.values.toList()
            map.clear()
            handles.forEach { closePage(it); closedCount++ }
        }
    }

    /** 仅供测试断言的生命周期计数；生产路径不读取。 */
    internal var createdCount: Int = 0
    internal var closedCount: Int = 0
    internal var reusedCount: Int = 0

    private class KBPageHandle(private val page: KBPage) : PageHandle {
        override val webView: KBWebView get() = page.webView
        override fun close() = page.close()
    }

    private suspend fun realPageFactory(viewportWidth: Int, viewportHeight: Int): PageHandle? {
        val browser = attachedBrowser ?: return null
        return KBPageHandle(browser.newPage(viewportWidth = viewportWidth, viewportHeight = viewportHeight))
    }

    private fun realClosePage(handle: PageHandle) {
        handle.close()
    }

    /**
     * 解析原型文件引用为绝对路径；不可解析（相对路径等）返回 null。
     * 接受 file:// URL、绝对路径、~ 开头路径。
     */
    internal fun resolveSourceFile(sourceFile: String): String? {
        return runCatching {
            when {
                sourceFile.startsWith("file:", ignoreCase = true) ->
                    File(java.net.URI(sourceFile)).canonicalFile
                sourceFile.startsWith("~") -> {
                    val home = System.getProperty("user.home") ?: return null
                    val rest = sourceFile.removePrefix("~").removePrefix("/")
                    File(home, rest).canonicalFile
                }
                sourceFile.startsWith("/") -> File(sourceFile).canonicalFile
                else -> null
            }?.takeIf { it.isAbsolute }?.absolutePath
        }.getOrNull()
    }

    /**
     * 读取原型文件内容；文件不存在/不可读返回 null（调用方走降级）。
     */
    internal fun readPrototypeFile(sourceFile: String): String? {
        val path = resolveSourceFile(sourceFile) ?: return null
        val file = File(path)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    /** 文件指纹（mtime 毫秒）：作为 remember 键的一部分，文件被 AI 迭代后触发重读。 */
    internal fun fileFingerprint(sourceFile: String): Long {
        val path = resolveSourceFile(sourceFile) ?: return -1L
        return runCatching { File(path).lastModified() }.getOrDefault(-1L)
    }

    /** 建页并加载 HTML（内联源码或文件内容）：Composable 只做调用编排，逻辑层可独立测试。 */
    internal suspend fun acquirePage(html: String): PageHandle? {
        val handle = pageFactory(VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        if (handle == null) return null
        createdCount++
        try {
            // loadHtml 无返回值，失败不可观测即视为成功；不做额外错误通道。
            handle.webView?.loadHtml(html)
        } catch (t: Throwable) {
            releasePage(handle)
            return null
        }
        return handle
    }

    /**
     * 同步查缓存（组合挂载时用）：命中直接复用（刷新 LRU），未命中返回 null（调用方走防抖建页路径）。
     */
    internal fun peekCachedPage(html: String): PageHandle? {
        return pageCache.get(html.sha256Key())
    }

    /**
     * 建页或复用缓存页：同一内容滚回屏幕时不重建（CEF 建页 = 白屏期 + 重复开销）。
     * 内容以哈希寻址；缓存容量超限按 LRU 淘汰并关闭。
     * 页面创建即入缓存并常驻（组合销毁不 close，滚回直接复用）。
     */
    internal suspend fun acquireOrReusePage(html: String): PageHandle? {
        val key = html.sha256Key()
        pageCache.get(key)?.let { cached ->
            reusedCount++
            return cached
        }
        val handle = acquirePage(html) ?: return null
        pageCache.put(key, handle)
        return handle
    }

    /**
     * 归还页面：组合销毁时调用。页面由缓存持有，这里不关闭——
     * 同内容滚回屏幕时 acquireOrReusePage 直接复用，无白屏期。
     * 真正的关闭只发生在 LRU 淘汰与运行时释放。
     */
    internal fun recyclePage(handle: PageHandle) {
        // no-op：页面由缓存持有
    }

    /** 显式清空页面缓存（宿主关停/测试收尾调用），关闭全部缓存页。 */
    fun releaseAllPages() {
        pageCache.clear()
    }

    /** 离开组合时释放独占页面。 */
    internal fun releasePage(handle: PageHandle) {
        closedCount++
        closePage(handle)
    }

    /** 内容指纹：页面缓存的寻址键。 */
    private fun String.sha256Key(): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
