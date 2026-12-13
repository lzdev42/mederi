package xyz.emuci.markdown.renderer

import xyz.emuci.inkcompose.SelectionMenuAction

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import xyz.emuci.syntax.theme.CodeTheme
import xyz.emuci.markdown.parser.ast.Document
import xyz.emuci.markdown.runtime.MarkdownDirectivePlugin
import xyz.emuci.markdown.runtime.MarkdownDirectiveRegistry
import xyz.emuci.markdown.runtime.MarkdownDirectivePipeline

/**
 * Markdown 渲染器的顶层 Composable 入口。
 *
 * 自动异步解析 Markdown 文本并渲染。
 *
 * 普通用法：
 * ```
 * Markdown(markdown = "# Hello World")
 * ```
 *
 * 流式用法（LLM 逐 token 输出场景）：
 * ```
 * var text by remember { mutableStateOf("") }
 * var isStreaming by remember { mutableStateOf(true) }
 *
 * LaunchedEffect(Unit) {
 *     tokens.collect { token ->
 *         text += token
 *     }
 *     isStreaming = false
 * }
 *
 * Markdown(markdown = text, isStreaming = isStreaming)
 * ```
 *
 * @param markdown 原始 Markdown 文本
 * @param isStreaming 是否处于流式生成中。为 true 时启用增量解析，避免全量重解析导致的闪烁
 * @param theme 可选的自定义主题，默认跟随系统日夜间模式
 * @param config 解析配置，控制 Markdown 方言（Flavour）和解析行为，默认使用 [MarkdownConfig.Default]（ExtendedFlavour 全功能）
 * @param scrollState 滚动状态，外部可控制滚动位置
 * @param enableScroll 是否启用 Markdown 内部滚动容器
 * @param enableSelection 是否启用文本选择（自研选区层 overlay，支持跨 block 连续选中并复用系统复制菜单；与渲染模式正交，长文档仍走虚拟化渲染）
 * @param header Markdown 内容前方插槽，会和正文处于同一滚动容器中
 * @param footer Markdown 内容后方插槽，会和正文处于同一滚动容器中
 * @param imageContent 自定义图片渲染组件，null 则使用默认占位渲染
 * @param onLinkClick 链接点击回调
 * @param onImageClick 图片点击回调；null 时不给图片附加点击行为（默认）
 * @param onDiagramClick 结构图点击回调，参数为图表源码；null 时不给图表附加点击行为（默认）
 * @param directivePlugins Markdown 指令插件列表，用于接入输入转换器和 directive 自定义渲染器
 */
@Composable
fun Markdown(
    markdown: String,
    modifier: Modifier = Modifier,
    theme: MarkdownTheme = MarkdownTheme.auto(),
    codeTheme: CodeTheme? = null,
    config: MarkdownConfig = MarkdownConfig.Default,
    scrollState: ScrollState = rememberScrollState(),
    isStreaming: Boolean = false,
    enableScroll: Boolean = true,
    enableSelection: Boolean = true,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    imageContent: MarkdownImageRenderer? = null,
    onLinkClick: ((String) -> Unit)? = null,
    onImageClick: ((MarkdownImageData) -> Unit)? = null,
    onDiagramClick: ((String) -> Unit)? = null,
    directivePlugins: List<MarkdownDirectivePlugin> = emptyList(),
    selectionMenuActions: List<SelectionMenuAction> = listOf(SelectionMenuAction.Copy, SelectionMenuAction.Paste),
    onPasteRequested: (() -> Unit)? = null,
) {
    val directiveRegistry = remember(directivePlugins) { MarkdownDirectiveRegistry(directivePlugins) }
    val runtimePipeline = remember(directiveRegistry) { MarkdownDirectivePipeline(directiveRegistry) }
    val effectiveStreaming = isStreaming && runtimePipeline.supportsStreamingFastPath
    val document = rememberStreamingDocument(
        markdown = markdown,
        isStreaming = effectiveStreaming,
        config = config,
        runtimePipeline = runtimePipeline,
    )

    if (document == null) {
        return
    } else {
        MarkdownDocumentRenderer(
            document = document,
            modifier = modifier,
            theme = theme,
            codeTheme = codeTheme,
            config = config,
            scrollState = scrollState,
            isStreaming = effectiveStreaming,
            enableScroll = enableScroll,
            enableSelection = enableSelection,
            header = header,
            footer = footer,
            imageContent = imageContent,
            onLinkClick = onLinkClick,
            onImageClick = onImageClick,
            onDiagramClick = onDiagramClick,
            directiveRegistry = directiveRegistry,
            selectionMenuActions = selectionMenuActions,
            onPasteRequested = onPasteRequested,
        )
    }
}

/**
 * Markdown 渲染器的顶层 Composable 入口，支持传入自定义 AST，供需要高度定制的场景使用。
 *
 * @param document Markdown AST
 * @param isStreaming 是否处于流式生成中。为 true 时启用增量解析，避免全量重解析导致的闪烁
 * @param theme 可选的自定义主题，默认跟随系统日夜间模式
 * @param config 解析配置，控制 Markdown 方言（Flavour）和解析行为，默认使用 [MarkdownConfig.Default]（ExtendedFlavour 全功能）
 * @param scrollState 滚动状态，外部可控制滚动位置
 * @param enableScroll 是否启用 Markdown 内部滚动容器
 * @param enableSelection 是否启用文本选择（自研选区层 overlay，支持跨 block 连续选中并复用系统复制菜单；与渲染模式正交，长文档仍走虚拟化渲染）
 * @param header Markdown 内容前方插槽，会和正文处于同一滚动容器中
 * @param footer Markdown 内容后方插槽，会和正文处于同一滚动容器中
 * @param imageContent 自定义图片渲染组件，null 则使用默认占位渲染
 * @param onLinkClick 链接点击回调
 * @param onImageClick 图片点击回调；null 时不给图片附加点击行为（默认）
 * @param onDiagramClick 结构图点击回调，参数为图表源码；null 时不给图表附加点击行为（默认）
 * @param directivePlugins Markdown 指令插件列表，用于接入 directive 自定义渲染器
 */
@Composable
fun Markdown(
    document: Document,
    modifier: Modifier = Modifier,
    theme: MarkdownTheme = MarkdownTheme.auto(),
    codeTheme: CodeTheme? = null,
    config: MarkdownConfig = MarkdownConfig.Default,
    scrollState: ScrollState = rememberScrollState(),
    isStreaming: Boolean = false,
    enableScroll: Boolean = true,
    enableSelection: Boolean = true,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    imageContent: MarkdownImageRenderer? = null,
    onLinkClick: ((String) -> Unit)? = null,
    onImageClick: ((MarkdownImageData) -> Unit)? = null,
    onDiagramClick: ((String) -> Unit)? = null,
    directivePlugins: List<MarkdownDirectivePlugin> = emptyList(),
    selectionMenuActions: List<SelectionMenuAction> = listOf(SelectionMenuAction.Copy, SelectionMenuAction.Paste),
    onPasteRequested: (() -> Unit)? = null,
) {
    val directiveRegistry = remember(directivePlugins) { MarkdownDirectiveRegistry(directivePlugins) }
    MarkdownDocumentRenderer(
        document = document,
        modifier = modifier,
        theme = theme,
        codeTheme = codeTheme,
        config = config,
        scrollState = scrollState,
        isStreaming = isStreaming,
        enableScroll = enableScroll,
        enableSelection = enableSelection,
        header = header,
        footer = footer,
        imageContent = imageContent,
        onLinkClick = onLinkClick,
        onImageClick = onImageClick,
        onDiagramClick = onDiagramClick,
        directiveRegistry = directiveRegistry,
        selectionMenuActions = selectionMenuActions,
        onPasteRequested = onPasteRequested,
    )
}

