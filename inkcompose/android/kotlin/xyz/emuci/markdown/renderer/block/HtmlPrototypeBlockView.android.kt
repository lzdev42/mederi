package xyz.emuci.markdown.renderer.block

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal actual fun HtmlPrototypeBlockView(
    html: String,
    sourceFile: String?,
    sessionKey: Any?,
    modifier: Modifier,
) {
    // Android 端不支持内嵌交互渲染，诚实降级为源码折叠展示。
    HtmlPrototypeSourceFallback(html = html, modifier = modifier)
}
