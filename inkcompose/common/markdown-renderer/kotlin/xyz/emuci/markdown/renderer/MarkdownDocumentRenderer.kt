package xyz.emuci.markdown.renderer

import xyz.emuci.inkcompose.SelectionMenuAction

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.text.rememberTextMeasurer
import xyz.emuci.syntax.theme.CodeTheme
import xyz.emuci.latex.renderer.measure.rememberLatexMeasurer
import xyz.emuci.markdown.parser.ast.Document
import xyz.emuci.markdown.renderer.internal.MarkdownEngineHost
import xyz.emuci.markdown.renderer.internal.RendererFacadeState
import xyz.emuci.markdown.renderer.internal.compose.ComposeRenderEnvironment
import xyz.emuci.markdown.renderer.internal.selection.LocalMarkdownSelectionController
import xyz.emuci.markdown.renderer.internal.selection.PopupTextToolbar
import xyz.emuci.markdown.renderer.internal.selection.PopupTextToolbarHost
import xyz.emuci.markdown.renderer.internal.selection.SelectionAutoScrollHost
import xyz.emuci.markdown.renderer.internal.selection.SelectionHandlesHost
import xyz.emuci.markdown.renderer.internal.selection.SelectionToolbarHost
import xyz.emuci.markdown.renderer.internal.selection.markdownSelectionGestures
import xyz.emuci.markdown.renderer.internal.selection.rememberMarkdownSelectionController
import xyz.emuci.markdown.runtime.MarkdownDirectiveRegistry

/**
 * 按 Document 隔离的 Markdown 容器宽度缓存（px），keyed by Document 引用。
 *
 * 用于 [MarkdownDocumentRenderer] 在 LazyColumn 回收重建 item 时提供正确的初始宽度：
 * - 避免 viewportWidthPx=0 → 内容不渲染 → 高度=0 → LazyColumn 判定不可见 → dispose → thrashing
 * - 按 Document 隔离避免不同宽度 item（用户消息 widthIn(680) vs 助手消息 fillMaxWidth）
 *   共享同一个全局宽度导致首帧宽度错误 → 布局重排 → 高度跳变 → 回弹
 *
 * Document 是普通类（引用相等），且 parsedDocumentCache 保证同一 markdown 返回同一实例，
 * 因此以 Document 为 key 是稳定且唯一的。
 *
 * 有界 LRU：防止长会话中无限持有 Document（连带 AST）引用。
 */
private val viewportWidthCache = object {
    private val map = LinkedHashMap<Document, Float>(64, 0.75f)
    private val maxEntries = 256

    operator fun get(key: Document): Float? = map[key]

    operator fun set(key: Document, value: Float) {
        map[key] = value
        if (map.size > maxEntries) {
            val eldest = map.keys.firstOrNull() ?: return
            map.remove(eldest)
        }
    }
}

@Composable
internal fun MarkdownDocumentRenderer(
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
    directiveRegistry: MarkdownDirectiveRegistry = MarkdownDirectiveRegistry.Empty,
    selectionMenuActions: List<SelectionMenuAction> = listOf(SelectionMenuAction.Copy, SelectionMenuAction.Paste),
    onPasteRequested: (() -> Unit)? = null,
) {
    val renderMode = remember(enableScroll) {
        resolveMarkdownRenderMode(enableScroll = enableScroll)
    }
    val lazyListState = rememberLazyListState()
    val renderDocument = rememberRenderDocument(
        document = document,
        isStreaming = isStreaming,
    )
    ProvideMarkdownTheme(theme) {
        val engineHost = remember { MarkdownEngineHost() }
        val facadeState = remember(
            theme,
            config,
            codeTheme,
            imageContent,
            onLinkClick,
            directiveRegistry,
            isStreaming,
            enableSelection,
        ) {
            RendererFacadeState(
                theme = theme,
                config = config,
                codeTheme = codeTheme,
                imageRenderer = imageContent,
                onLinkClick = onLinkClick,
                directiveRegistry = directiveRegistry,
                isStreaming = isStreaming,
                enableSelection = enableSelection,
            )
        }
        val internalRenderDocument = remember(
            engineHost,
            renderDocument,
            theme,
            config,
            directiveRegistry,
            isStreaming,
        ) {
            engineHost.compile(
                document = renderDocument,
                facadeState = facadeState,
            )
        }
        val density = LocalDensity.current
        val latexMeasurer = rememberLatexMeasurer()
        val diagramHostRegistry = remember { DiagramHostRegistry() }
        val blockSpacingPx = with(density) { theme.blockSpacing.toPx() }

        // 不使用 BoxWithConstraints（SubcomposeLayout），避免 LazyColumn 反向滚动时
        // 同步 subcompose 整个 Markdown 内容导致测量卡顿。
        // 改用 onSizeChanged + mutableStateOf 在布局后获取宽度。
        // 关键：按 Document 隔离的宽度缓存做初始值，避免首帧 viewportWidthPx=0 → 高度=0 →
        // LazyColumn 判定 item 不可见 → dispose → thrashing；也避免不同宽度 item 共享错误宽度 → 回弹。
        //
        // 宽度量化：写入前对齐到 QUANTIZED_WIDTH_STEP_PX 网格。容器连续小步变宽
        // （拖拽分栏、开合面板动画、窗口微调）落在同一网格内时写入同值 → 状态零变化
        // → 零重组零重测，只有跨网格时才真实重排一次。文本块折行按网格代表宽度计算，
        // 与实际可用宽最多差一个步长（64px）：不截断不溢出，仅换行位置略早/晚，视觉可接受；
        // 表格列宽由 Compose Layout 按实际约束逐帧计算，不受此量化影响。
        var viewportWidthPx by remember {
            mutableStateOf(viewportWidthCache[document] ?: 0f)
        }
        Box(modifier = modifier.onSizeChanged { size ->
            val w = quantizeViewportWidth(size.width.toFloat())
            if (w != viewportWidthPx && w > 0f) {
                if (!isStreaming) {
                    viewportWidthCache[document] = w
                }
                viewportWidthPx = w
            }
        }) {
            if (viewportWidthPx > 0f) {
                val textMeasurer = rememberTextMeasurer()
                val selectionController = if (enableSelection) {
                    val selectionScope = rememberCoroutineScope()
                    rememberMarkdownSelectionController(selectionScope, textMeasurer)
                } else {
                    null
                }
                selectionController?.bindClipboard(LocalClipboard.current)
                val popupToolbar = remember { PopupTextToolbar() }
                val selectionScrollDispatcher = remember { NestedScrollDispatcher() }
                val selectionScrollConnection = remember { object : NestedScrollConnection {} }
                val navigationController = rememberMarkdownNavigationController(
                    renderMode = renderMode,
                    enableScroll = enableScroll,
                    scrollState = scrollState,
                    lazyListState = lazyListState,
                    onLinkClick = onLinkClick,
                )
                val layoutSource = remember(
                    engineHost,
                    internalRenderDocument,
                    facadeState,
                    renderMode,
                    viewportWidthPx,
                    blockSpacingPx,
                    density,
                    textMeasurer,
                    latexMeasurer,
                    diagramHostRegistry,
                ) {
                    // 两种模式统一走 layoutSession（按块惰性排版 + 全局共享块缓存）。
                    // StaticColumn 曾用 engineHost.layout 整篇急切排版并绕过
                    // sharedMarkdownBlockLayoutCache，导致每条聊天消息滚出再滚回时
                    // 全量重测文本；统一 session 后，块布局结果跨 item 重建复用。
                    engineHost.layoutSession(
                        renderDocument = internalRenderDocument,
                        facadeState = facadeState,
                        viewportWidth = viewportWidthPx,
                        blockSpacing = blockSpacingPx,
                        onLinkClick = navigationController.linkClickDelegate,
                        onFootnoteClick = navigationController.onFootnoteClick,
                        density = density,
                        textMeasurer = textMeasurer,
                        latexMeasurer = latexMeasurer,
                        diagramHostRegistry = diagramHostRegistry,
                    )
                }
                navigationController.footnoteDefinitionItemIndexes =
                    layoutSource.metadata.footnoteDefinitionItemIndexes
                if (selectionController != null) {
                    LaunchedEffect(internalRenderDocument) {
                        selectionController.updateDocument(internalRenderDocument.blocks)
                    }
                }
                Box(
                    modifier = if (selectionController != null) {
                        Modifier
                            .onGloballyPositioned { selectionController.registry.setRoot(it) }
                            .nestedScroll(selectionScrollConnection, selectionScrollDispatcher)
                            .markdownSelectionGestures(selectionController)
                    } else {
                        Modifier
                    },
                ) {
                    CompositionLocalProvider(
                        LocalMarkdownSelectionController provides selectionController,
                        LocalTextToolbar provides popupToolbar,
                    ) {
                        ProvideRendererContext(
                            document = renderDocument,
                            onLinkClick = onLinkClick,
                            onFootnoteClick = navigationController.onFootnoteClick,
                            onFootnoteBackClick = navigationController.onFootnoteBackClick,
                            footnoteNavigationState = navigationController.footnoteNavigationState,
                            imageContent = imageContent,
                            onImageClick = onImageClick,
                            onDiagramClick = onDiagramClick,
                            config = config,
                            codeTheme = codeTheme,
                            isStreaming = isStreaming,
                            directiveRegistry = directiveRegistry,
                            diagramHostRegistry = diagramHostRegistry,
                        ) {
                            engineHost.composePainter.Paint(
                                document = layoutSource,
                                environment = ComposeRenderEnvironment(
                                    modifier = Modifier.fillMaxWidth(),
                                    renderMode = renderMode,
                                    enableScroll = enableScroll,
                                    scrollState = scrollState,
                                    lazyListState = lazyListState,
                                    header = header,
                                    footer = footer,
                                ),
                            )
                        }
                        if (selectionController != null) {
                            SelectionAutoScrollHost(selectionController, lazyListState, enableScroll, selectionScrollDispatcher)
                            SelectionHandlesHost(selectionController)
                            SelectionToolbarHost(selectionController, onPasteRequested)
                            PopupTextToolbarHost(popupToolbar, selectionController, selectionMenuActions)
                        }
                    }
                }
            }
        }
    }
}

/** 容器宽度量化网格步长（px）：拖拽/动画产生的连续小宽度变化吸附到网格。 */
private const val QUANTIZED_WIDTH_STEP_PX = 64f

/** 宽度对齐到量化网格（首帧 0 保持 0，正值向下取整到网格边界）。 */
private fun quantizeViewportWidth(widthPx: Float): Float =
    if (widthPx <= 0f) widthPx else (widthPx / QUANTIZED_WIDTH_STEP_PX).toInt() * QUANTIZED_WIDTH_STEP_PX
