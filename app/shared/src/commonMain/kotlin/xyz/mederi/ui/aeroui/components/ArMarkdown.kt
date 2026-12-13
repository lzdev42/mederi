package xyz.mederi.ui.aeroui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import xyz.emuci.inkcompose.MarkdownView
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.inkcompose.SelectionMenuAction
import xyz.emuci.syntax.theme.LocalCodeTheme
import xyz.mederi.theme.MederiMarkdownConfig
import xyz.mederi.ui.aeroui.theme.rememberArMarkdownColors
import xyz.mederi.ui.aeroui.theme.rememberArRenderStyle

/**
 * Aero UI 统一 Markdown / 富文本渲染组件
 *
 * 桥接项目的 InkCompose 渲染管线，应用 Aero 专属色彩皮肤与排版版式：
 * - 纯文本、Markdown、代码语法高亮、LaTeX 数学公式、Mermaid 图表无缝全自动分发；
 * - 适配 Aero 主题三种模式（LIGHT / DARK / BLACK OLED）；
 * - 针对气泡与抽屉自动配置行高、圆角与留白。
 *
 * @param content Markdown 文本内容
 * @param modifier 外部修饰符
 * @param isStreaming 是否处于流式生成状态
 * @param sessionKey 会话标识（用于图表与公式缓存隔离）
 * @param compact 是否紧凑变体（如执行轨迹/思考气泡折叠区域）
 * @param style 排版版式（默认为 [RenderStyle.Chat]，长文阅读器传 [RenderStyle.Document]）
 * @param onLinkClick 链接点击回调
 * @param selectionMenuActions 文本选择菜单配置
 * @param enableScrollOverride 覆盖内部滚动检测（在 LazyColumn item 内务必传 false）
 * @param onPasteRequested 粘贴回调
 */
@Composable
fun ArMarkdown(
    content: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false,
    sessionKey: String? = null,
    compact: Boolean = false,
    style: RenderStyle = RenderStyle.Chat,
    onLinkClick: ((String) -> Unit)? = null,
    selectionMenuActions: List<SelectionMenuAction> = listOf(SelectionMenuAction.Copy, SelectionMenuAction.Paste),
    enableScrollOverride: Boolean? = null,
    onPasteRequested: (() -> Unit)? = null
) {
    val colors = rememberArMarkdownColors()
    val codeTheme = LocalCodeTheme.current
    val renderStyle = rememberArRenderStyle(style = style, compact = compact)
    var mediaTarget by remember { mutableStateOf<ArMediaTarget?>(null) }

    MarkdownView(
        content = content,
        modifier = modifier,
        isStreaming = isStreaming,
        style = renderStyle,
        colors = colors,
        codeTheme = codeTheme,
        markdownConfig = MederiMarkdownConfig,
        onLinkClick = onLinkClick,
        selectionMenuActions = selectionMenuActions,
        enableScrollOverride = enableScrollOverride,
        sessionKey = sessionKey,
        onPasteRequested = onPasteRequested,
        onImageClick = { data -> mediaTarget = ArMediaTarget.Image(data.url, data.altText) },
        onDiagramClick = { source -> mediaTarget = ArMediaTarget.Diagram(source) },
    )

    mediaTarget?.let { target ->
        ArMediaViewerDialog(target, sessionKey, onDismiss = { mediaTarget = null })
    }
}
