package xyz.emuci.markdown.renderer.block

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import xyz.emuci.markdown.renderer.LocalMarkdownTheme
import xyz.kbrowser.webview.LoadingState
import xyz.kbrowser.webview.KBWebView as KBWebViewComposable

/**
 * jvm 端活 webview：每块原型独占一个页面，组合生命周期驱动获取与归还。
 *
 * 左右沟槽由 [HtmlPrototypeBlockRenderer] 提供，webview 不拦截/转发滚轮事件。
 *
 * 页面经 [HtmlPrototypeWebViewRuntime] 的会话级缓存复用：同一内容（哈希寻址）滚回时直接复用
 * 已建页面，不销毁不重建，消除滚动闪白与 CEF 重复建页开销；缓存按 LRU 上限淘汰。
 *
 * 首建白屏遮罩：CEF 建页到首帧渲染之间存在露白窗口（SwingPanel 默认白底），
 * 加载完成前用主题背景色整块遮住，避免肉眼白闪。
 *
 * 建页防抖：流式围栏内容逐 chunk 增长时（未闭合 ```html 围栏即被识别为原型块），
 * 页面不销毁不重建，防抖窗口静默后才建；流式期间旧页保留 + 遮罩兜底。
 *
 * 互操作容器深染：Compose SwingPanel 的互操作容器（SwingInteropViewGroup）与深层 Swing 组件
 * 默认白底，对话流布局移动/点击的合成瞬态会短暂外露白底 = 肉眼闪白（探针实证：移动 75 次全区
 * 重绘全部白闪，三层白底染成主题色后移动/点击零闪）。挂载后把组及深层组件染成主题背景色，
 * 非 opaque 预填关闭，瞬态变成深色对深色，肉眼不可见。
 */

/** 建页防抖窗口：内容静默该时长后才建/换页（流式 chunk 间隔远小于此值，防抖持续生效）。 */
internal const val PAGE_BUILD_DEBOUNCE_MS = 400L
@Composable
internal actual fun HtmlPrototypeBlockView(
    html: String,
    sourceFile: String?,
    sessionKey: Any?,
    modifier: Modifier,
) {
    // sessionKey 预留给后续会话级缓存/复用策略，当前不消费。
    if (!HtmlPrototypeWebViewRuntime.isAvailable()) {
        HtmlPrototypeSourceFallback(
            html = html,
            sourceFile = sourceFile,
            reason = "JCEF/浏览器运行时不可用，已降级为源码展示",
            modifier = modifier,
        )
        return
    }
    // 文件形态：读宿主文件系统上的原型文件内容；remember 避免每次重组重读磁盘。
    // 读不到（被清理/路径错）走降级并显式标注。
    // remember 键含文件 mtime：AI 迭代原型文件后同一路径引用会重新读入
    //（mtime stat 纳秒级，远低于全量读盘；内联形态恒 null 不触发）
    val pageHtml = remember(sourceFile, sourceFile?.let { HtmlPrototypeWebViewRuntime.fileFingerprint(it) }) {
        if (sourceFile != null) HtmlPrototypeWebViewRuntime.readPrototypeFile(sourceFile) else null
    }
    if (sourceFile != null && pageHtml == null) {
        HtmlPrototypeSourceFallback(
            html = html,
            sourceFile = sourceFile,
            reason = "原型文件不存在或不可读：$sourceFile",
            modifier = modifier,
        )
        return
    }
    val contentHtml = pageHtml ?: html

    // 挂载即查缓存：滚回屏幕的相同内容零等待直接复显；未命中才走防抖建页。
    // remember 键含 contentHtml：内容变化时 page 归零（新内容等待防抖后建新页）。
    var page by remember(contentHtml) {
        mutableStateOf(HtmlPrototypeWebViewRuntime.peekCachedPage(contentHtml))
    }
    // 建页防抖：流式围栏内容逐 chunk 增长时，LaunchedEffect 被新内容不断取消重启，
    // 页面不建；围栏停止增长（防抖窗口静默）后才建一次。
    // 这是持续闪白的根除点：原实现每 chunk 销毁重建 CEF 页 = 建页白屏期每 chunk 重演。
    LaunchedEffect(contentHtml) {
        if (page == null) {
            kotlinx.coroutines.delay(PAGE_BUILD_DEBOUNCE_MS)
            page = HtmlPrototypeWebViewRuntime.acquireOrReusePage(contentHtml)
        }
    }
    DisposableEffect(page) {
        onDispose {
            // 归还缓存而非关闭；LRU 淘汰或运行时释放时才真正 close
            page?.let { HtmlPrototypeWebViewRuntime.recyclePage(it) }
        }
    }

    val currentWebView = page?.webView
    if (currentWebView != null) {
        val theme = LocalMarkdownTheme.current
        // 互操作容器深染：页面挂载后把白底 Swing 组件树染成主题色（幂等，可随主题/换页重跑）
        LaunchedEffect(currentWebView) {
            javax.swing.SwingUtilities.invokeLater {
                tintKbInteropGroups(theme.codeBlockBackground)
            }
        }
        Box(modifier) {
            KBWebViewComposable(currentWebView, Modifier.fillMaxSize())
            // 首建白屏遮罩：加载完成前整块盖住（缓存复用页已完成，直接透出）
            val loading by currentWebView.loadingState.collectAsState()
            if (loading !is LoadingState.Finished) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(theme.codeBlockBackground),
                )
            }
        }
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

/**
 * 深染本块原型 webview 的互操作组件树：只处理包含 KBrowser 组件的 SwingInteropViewGroup。
 * 组本身染主题背景色（保持 opaque）；组内深层 JComponent 染色并关闭 opaque 白底预填
 * （L&F paintComponent 先铺不透明背景再画 CEF 帧的路径，白底预填在移动瞬态外露）。
 */
private fun tintKbInteropGroups(bg: androidx.compose.ui.graphics.Color) {
    val awt = java.awt.Color(bg.value.toInt(), true)
    for (window in java.awt.Window.getWindows()) {
        val groups = mutableListOf<java.awt.Container>()
        collectInteropGroups(window, groups)
        for (group in groups) {
            if (containsKbComponent(group)) {
                group.background = awt
                tintDescendants(group, awt)
            }
        }
    }
}

private fun collectInteropGroups(container: java.awt.Container?, out: MutableList<java.awt.Container>) {
    if (container == null) return
    for (child in container.components) {
        if (child.javaClass.name == "androidx.compose.ui.awt.SwingInteropViewGroup") {
            out.add(child as java.awt.Container)
        }
        (child as? java.awt.Container)?.let { collectInteropGroups(it, out) }
    }
}

private fun containsKbComponent(container: java.awt.Container): Boolean {
    for (child in container.components) {
        if (child.javaClass.name.startsWith("xyz.kbrowser.")) return true
        if (child is java.awt.Container && containsKbComponent(child)) return true
    }
    return false
}

private fun tintDescendants(container: java.awt.Container, awt: java.awt.Color) {
    for (child in container.components) {
        if (child is javax.swing.JComponent) {
            child.background = awt
            child.isOpaque = false
        }
        (child as? java.awt.Container)?.let { tintDescendants(it, awt) }
    }
}
