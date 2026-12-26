package xyz.emuci.markdown.renderer.block

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * HTML 原型块的渲染接缝（expect/actual）。
 * - jvm：KBrowser 活 webview（每块独立 KBPage，滚出可视区销毁）；JCEF 不可用降级源码折叠
 * - android / ios / wasmJs：源码折叠降级展示，不假装可交互
 */
@Composable
internal expect fun HtmlPrototypeBlockView(
    html: String,
    sourceFile: String?,
    sessionKey: Any?,
    modifier: Modifier,
)
