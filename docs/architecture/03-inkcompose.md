# 03 · inkcompose 模块（富文本渲染库，:inkcompose，包 xyz.emuci）

> 单 KMP 模块，目标平台 jvm / android / iosArm64+Simulator / wasmJs（无 js 目标）。约 520 个 .kt 文件（common/平台源集 389 + 测试 131）。
> 对 app 层暴露的**公共 API 只有 `xyz.emuci.inkcompose` 包**，内部领域包不要对外引用。
> 领域依赖：除 markdown-renderer → {latex/syntax/diagram}（嵌入渲染）与 diff → syntax（代码高亮复用）外，其余领域零依赖。

## 1. 公共 API（`common/entry/` + `common/image/`）

| 符号 | 文件 | 说明 |
|---|---|---|
| `MarkdownView(...)` | `common/entry/kotlin/xyz/emuci/inkcompose/MarkdownView.kt` | 统一渲染入口 Composable |
| `RenderStyle` | `common/entry/kotlin/xyz/emuci/inkcompose/RenderStyleExport.kt` | 排版版式配置（纯几何与结构规则，提供 `RenderStyle.Chat` 与 `RenderStyle.Github` 两套预设） |
| `MarkdownColors` | `common/entry/kotlin/xyz/emuci/inkcompose/RenderStyleExport.kt` | 色彩皮肤配置（纯颜色系统，解耦排版版式，提供 `light` / `dark` / `fromMaterial3` / `auto`） |
| `MarkdownConfig` | `common/entry/kotlin/xyz/emuci/inkcompose/RenderStyleExport.kt` | Markdown 解析与渲染配置（方言、表情、标题编号、`enableHighlight` 高亮开关、流式合并阈值等） |
| `LocalRenderStyle` / `LocalMarkdownColors` / `LocalMarkdownConfig` | 同目录 RenderStyleExport.kt | 排版风格、色彩皮肤与解析配置的 CompositionLocal 注入 |
| `RenderType` | 同目录 RenderType.kt | `AUTO / TEXT / MARKDOWN / LATEX / MERMAID / VLR / CODE` |
| `SelectionMenuAction` | 同目录 SelectionMenuAction.kt | sealed interface：`Copy` / `Paste` / `Custom(label, onClick: (String) -> Unit, leadingIcon: (@Composable () -> Unit)? = null, enabled: Boolean = true)`；完整有序菜单数组，不使用字符串判定动作 |
| `MermaidCacheConfig` | 同目录（object + 顶层 expect 函数） | `setBaseDirectory(path)` / `getBaseDirectory()` / `clearSessionCache(sessionKey)` |
| `LocalSessionKey` | 同目录 | `compositionLocalOf<String?>`，会话标识用于图表缓存前缀 |
| `MarkdownExporter` | `common/entry/kotlin/xyz/emuci/inkcompose/MarkdownExporter.kt` | Markdown 文档导出器（object）：`setBrowser(browser: KBrowser?)` / `getBrowser()` + `suspend toHtml`×2（自包含 HTML 字符串；ST7 起 suspend——跨平台 Compose Resources 字体读取为挂起点，JVM classloader 快路径即时完成）+ `suspend toPdf`×2（`Result<String>`，KBPdf.fromHtml 打印矢量 PDF——KBrowser 0.2.2 起；`browser` 参数不再被消费，保留向后兼容）；配置 `HtmlExportOptions` / `PdfExportOptions`（含 `landscape`/`printBackground`/`browser: KBrowser?`；`landscape` 现阶段 KBPdf 未暴露横向设置暂不生效） |
| `DiffView` / `MultiFileDiffView` | `common/entry/kotlin/xyz/emuci/inkcompose/DiffView.kt` | 差异查看器：`DiffView` 4 重载（`DiffFile` 结构化 / unified `patch` 字符串 / `oldText,newText` 文本对比）+ `MultiFileDiffView` 多文件列表 |
| `DiffFile` / `DiffHunk` / `DiffLine` / `DiffStats` | `common/entry/kotlin/xyz/emuci/inkcompose/DiffModels.kt` | 4 个 typealias → 内部 `xyz.emuci.diff.model.*`（对外入口别名） |
| `InkImage(...)` | `common/image/kotlin/xyz/emuci/inkcompose/InkImage.kt` | 统一图片组件（Coil3）：网络 URL、base64 data URI、本地文件（`~/`、`/abs`、`file://`、Windows 盘符 `C:\`/`C:/` → `file:///`、Android `content://`）、SVG（jvm/ios/wasm=Skia SVGDOM，android=coil-svg ServiceLoader）；失败显示可见占位不静默；配套 public `getInkImageLoader(context)`（进程级共享 loader）+ `InkSvgSanitizer`（`sanitizeSvgForSkia`，修复 Skia SVGDOM 渐变缺陷，被 `InkSvgDecoder.jvm.kt` 调用） |

**MarkdownView 参数签名**：

```kotlin
fun MarkdownView(
    content: String, modifier: Modifier = Modifier,
    type: RenderType = RenderType.AUTO, isStreaming: Boolean = false,
    language: String? = null,
    style: RenderStyle = RenderStyle.Chat,   // Chat（会话） / Github（GFM） / Document（文档阅读器）
    colors: MarkdownColors? = null,          // 色彩皮肤：null 时由 MaterialTheme.colorScheme 自动推导
    markdownTheme: MarkdownTheme? = null,    // 传统主题兼容覆盖（若传入则优先使用）
    codeTheme: CodeTheme? = null,
    markdownConfig: MarkdownConfig = LocalMarkdownConfig.current,
    latexConfig: LatexConfig = LatexConfig(),
    diagramTheme: DiagramTheme = DiagramTheme.Default,
    onLinkClick: ((String) -> Unit)? = null,
    enableSelection: Boolean = true,
    selectionMenuActions: List<SelectionMenuAction> = listOf(SelectionMenuAction.Copy, SelectionMenuAction.Paste),
    enableScrollOverride: Boolean? = null,   // null=BoxWithConstraints 自动检测; LazyColumn 中传 false
    sessionKey: String? = null,              // 回退到 LocalSessionKey
    onPasteRequested: (() -> Unit)? = null, // 宿主读取剪贴板并写入可编辑目标；null 时 Paste 禁用
)
```

分发：`AUTO`→`MARKDOWN`；MARKDOWN 内 `BoxWithConstraints.hasBoundedHeight` 自动选 StaticColumn/LazyColumn；`LATEX`→`Latex`，`MERMAID`→`DiagramBlockView`，`VLR`→`VTextView`，`TEXT` / `CODE` 通过 `literalRenderDocument(content, type, language)` 直接构造字面量 AST（不做 Markdown 解析），再经 `Markdown(document)` 复用同一选区/菜单；代码节点关闭行号；外层 `CompositionLocalProvider(LocalSessionKey, LocalRenderStyle, LocalMarkdownColors, LocalMarkdownConfig)`。

菜单调用方式（`label` 由宿主自己的 i18n 提供；`pasteIntoInput` 负责读取剪贴板并更新输入目标）：

```kotlin
MarkdownView(
    content = content,
    selectionMenuActions = listOf(
        SelectionMenuAction.Copy,
        SelectionMenuAction.Paste,
        SelectionMenuAction.Custom(label = label, onClick = addToInput),
    ),
    onPasteRequested = pasteIntoInput,
)
```

省略数组使用默认 Copy/Paste；传空数组隐藏菜单；数组是完整配置，不追加隐含动作。旧的 `xyz.emuci.markdown.renderer.SelectionMenuAction(label, ...)` 迁移为公共包 `xyz.emuci.inkcompose.SelectionMenuAction.Custom(label, ...)`，内置复制项直接使用 `Copy`。

## 2. MarkdownExporter（HTML / PDF 导出）

公共入口 `common/entry/kotlin/xyz/emuci/inkcompose/MarkdownExporter.kt`：

- `object MarkdownExporter`
  - `setBrowser(browser: KBrowser?)` / `getBrowser()`：宿主注入已初始化就绪的 KBrowser 全局单例（`toPdf` 在 `options.browser` 为空时回退用它）。0.2.2 起 PDF 走 KBPdf 自建离屏实例，注入的 browser 不再被消费（保留 API 兼容）。
  - `suspend toHtml(markdown, options)` / `suspend toHtml(document: Document, options)`：返回完整的自包含样式独立 HTML 页面字符串（ST7 起 suspend：字体按需读取为挂起点；调用方需协程上下文）。
  - `suspend toPdf(markdown, outputPath, options)` / `suspend toPdf(document, outputPath, options)`：返回 `Result<String>`，成功为生成的 PDF 绝对路径。
- 配置 DTO：`HtmlExportOptions`（title / customCss / embedFonts / flavour）；`PdfExportOptions`（title / customCss / embedFonts / `landscape` / `printBackground` / flavour / `browser: KBrowser?`）。
- 渲染增强 SPI（ST0 起新增）：`HtmlExportOptions` 追加 `theme: HtmlExportTheme(LIGHT|DARK)` / `codeTheme: CodeTheme?` / `embedMathFonts` / `embedMermaid` / `mermaidScript` / `lang` / `hooks: HtmlExportHooks?`；`toHtml` 内部经 `HtmlExportPipeline.defaultHooks()`（`common/entry/kotlin/xyz/emuci/inkcompose/HtmlExportPipeline.kt`）注入默认 hooks：math=LatexParser+MathMLVisitor（失败降级 `\(…\)` 纯文本）、code=IncrementalHighlighter→中立 `HtmlHighlightToken`（覆盖不完整降级）、diagram=暂 null（ST4 接 mermaid bootstrap）。
- markdown-parser 侧（`common/markdown-parser/kotlin/xyz/emuci/markdown/parser/html/`）：`HtmlExportHooks.kt`（`MathHtmlProvider`/`CodeHighlightProvider`/`DiagramBootstrapProvider`/`HtmlHighlightToken`/`HtmlExportHooks`/`HtmlExportRequirements` 收集器，域内零 latex/syntax/diagram 依赖）；`HtmlRenderer` 构造参数追加 `hooks`/`requirements`，`visitMathBlock`/`visitInlineMath` 走 hook 注入 MathML（`<div class="math-display">`/`<span class="math-inline">`），`visitDiagramBlock`/`visitVerticalTextBlock` 填充 requirements；`HtmlStyleSheet.kt` 生成 CSS 变量主题骨架（`:root`/`[data-theme="dark"]` 的 `--md-*` 变量 + 基础规则 + `.vtext`/`.page-break`/`@media print`/`.math-display`），替代内联样式字符串；`HtmlRenderer.Companion.HtmlPageOptions`（title/customCss/dark/fontBase64ByFamily/lang/hooks/requirements）+ 新 `renderFullHtmlPage(document, options)` 重载（旧 4 参签名 delegate，字体映射为 `mapOf("Noto Sans Mongolian" to base64)`）。ST6 扩展块：`visitTocPlaceholder` 两遍扫描真渲染（render 入口持 `rootDocument`，惰性 `collectHeadings` 全文档递归 + 域内 `extractTocText`，按 minDepth/maxDepth/excludeIds/order 过滤后输出 `<nav class="table-of-contents">` 嵌套 ul + `#id` 锚点，全过滤时输出空壳 nav）；`visitTabBlock` 输出 `role="tablist"` + `.tab-bar` 视觉标签列表（跳过空 title 的解析器占位 TabItem），`visitTabItem` 追加 `aria-selected="true"` 全展开（无 JS，打印完整性优先）；`visitColumnItem` 显式宽度改 `flex: 0 0 {width}`（无 width 由样式表 `flex:1 1 0` 均分）；`HtmlStyleSheet` 补全 admonition 5 类型 light/dark 双主题色板（色值逐值对齐 Compose `defaultAdmonitionStyles`/`darkAdmonitionStyles`，dark 走 `html[data-theme="dark"]` 选择器）+ `.custom-container`/`.tab-*`/`.columns-layout`/`.toc-*`/`.spoiler:hover`+print 揭示规则。
- 平台 actual 四份：
  - **jvm 真实现**（`jvm/kotlin/xyz/emuci/inkcompose/MarkdownExporter.jvm.kt`）：`readBundledFontBase64(fontFileName)` classloader 快路径读打包字体（`composeResources/xyz.emuci.inkcompose.resources/font/{蒙古文 NotoSansMongolian-Regular.ttf + KaTeX ×20}`，`@Volatile` map 进程级缓存，缺失缓存空串）；`exportMarkdownHtmlToPdfPlatform` = `KBPdf.fromHtml(html)` 转调（KBrowser 0.2.2+）：内建等待 load/字体/mermaid SVG（`.mermaid` → svg）/图片/`document.fonts.ready` 就绪后打印（60s 总超时），自建离屏 OSR browser，不消费注入 browser；fonts 传空 Map（HTML 已内嵌 `data:font/truetype` @font-face）；JCEF 不可用快速失败；手写 JCEF `printToPDF` 管线（loadHandler/delay(250)/Mutex）已删除。
  - **android / ios / wasmJs 真实现**（同包 `MarkdownExporter.{android,ios,wasmJs}.kt`，ST7 起三平台同构）：`readBundledFontBase64(fontFileName)` = `kotlin.io.encoding.Base64.encode(Res.readBytes("font/$fontFileName"))`（Compose Resources 生成 internal `Res`，同模块可见；`@Volatile` map 缓存 + 双读兜底，读取失败静默 null）；`exportMarkdownHtmlToPdfPlatform` 仍返回 `Result.failure(UnsupportedOperationException(...))` 桩。
- expect 三函数（均定义在 `MarkdownExporter.kt`）：`exportMarkdownHtmlToPdfPlatform`（suspend）+ `readBundledFontBase64(fontFileName)`（ST7 起 suspend，统一替代旧 `getBundledMongolianFontBase64`/`readKaTeXFontBase64` 双 expect）+ `readBundledMermaidScript`（非 suspend；mermaid.min.js 仅 JVM 资产，其余平台 null 桩走源码降级）。
- 字体按需嵌入开关链（two-pass 先探测再嵌）：`embedFonts` × `requirements.hasVerticalText`（vlr 块）→ 蒙古文 `@font-face`；`embedMathFonts` × `requirements.hasMath` → KaTeX 变体逐条 `@font-face`；`embedMermaid` × `requirements.hasDiagram` → mermaid bootstrap。任一信号缺失零嵌入（ST7 起蒙古文不再无条件嵌，仅 vlr 文档带 `@font-face`）。
- 测试：`jvm-test/kotlin/xyz/emuci/inkcompose/MarkdownExporterFullMatrixTest.kt`（ST9）——单文档全节点矩阵集成测试，一个 ExtendedFlavour 文档覆盖 ~60/66 种 AST 节点类型，`toHtml` 整页逐节点结构断言 + dark 主题色板抽查 + PDF 冒烟（JCEF assumeTrue 守卫）。

## 3. Markdown 渲染管线

### 3.1 全管线流程图

```mermaid
flowchart TD
    SRC["输入: content 字符串<br/>(完整 / 流式 append / 编辑 insert-delete-replace)"] --> PIPE["MarkdownDirectivePipeline (markdown-runtime)<br/>输入转换器把宿主自定义语法归一为官方 {% directive %} 语法<br/>组合 source map; 无 transformer 时保留流式快路径"]
    PIPE --> PARSER["MarkdownParser (flavour=ExtendedFlavour)<br/>三种模式统一走 IncrementalEngine"]
    PARSER --> ENGINE["IncrementalEngine (增量核心)<br/>DirtyRegionTracker 计算脏行范围→块边界双向扩展<br/>NodeReuser 复用脏区外旧节点(行范围+内容哈希)<br/>EditOperation: Insert/Delete/Replace/Append"]
    STREAM["StreamingParser (流式)"] --> ENGINE
    CLOSER["InlineAutoCloser<br/>O(n) 扫描未闭合行内结构(反引号 $ ** [)<br/>生成修复后缀保障流式 AST 正确"] --> STREAM
    ENGINE --> AST["AST: Document<br/>38 个块级节点 / 约 28 个行内节点<br/>(Node/ContainerNode/LeafNode, 带 lineRange+contentHash)"]
    AST --> PP["PostProcessor 体系 (9 个, 按 priority)<br/>HeadingId/HtmlFilter/Abbreviation/VerticalText<br/>ColumnsLayout/Diagram(mermaid围栏→DiagramBlock)/Figure/BlockAttribute/Bibliography"]
    PP --> COMPILE["DefaultRenderModelCompiler<br/>AST → 纯数据 render model<br/>RenderCompileCache: key=(inlineRevision, stableId) 流式 tick 间复用"]
    COMPILE --> RM["RenderDocumentModel<br/>sealed RenderBlockModel + InlineModel(atoms: TextAtom/WidgetAtom)<br/>RenderIdentity: stableId/contentRevision/layoutRevision/paintRevision (FNV-1a)"]
    RM --> LAYOUT["DefaultMarkdownLayoutEngine<br/>逐块产出 LayoutBlockModel (几何+AnnotatedString 纯数据)"]
    LAYOUT --> IFLOW["InlineFlowLayoutEngine<br/>文本 run + Widget 混排折行<br/>InlineFlowLayoutCache/InlineRenderResultCache/InlineLayoutEpoch(跨回收稳定身份)"]
    LAYOUT --> TBL["TableLayoutAlgorithm<br/>min/max content width 列宽分配"]
    IFLOW --> HOST["MarkdownEngineHost<br/>compile → layout → composePainter.Paint<br/>全局 sharedMarkdownBlockLayoutCache(LazyColumn 回收复用块布局)"]
    TBL --> HOST
    HOST --> PAINT["DefaultMarkdownComposePainter<br/>MarkdownDocumentRenderer(按 Document 隔离 + viewportWidth LRU)"]
    PAINT --> SEL["Selection 体系 (自研跨块选区层)<br/>MarkdownSelectionController/SelectionAnchor(块stableId+字符偏移,reflow不变)<br/>SelectionModelIndex/CoordinateRegistry(支持 LazyColumn 虚拟化)<br/>SelectionGeometry/PtTExtractor/PopupTextToolbar"]
```

### 3.2 解析器要点（`common/markdown-parser/kotlin/xyz/emuci/markdown/parser/`）

- **入口** `MarkdownParser.kt`：`MarkdownParser(flavour=ExtendedFlavour, customEmojiMap, enableAsciiEmoticons, enableLinting, appendCoalesceThreshold=0, enableHighlight=null)`（`enableHighlight: Boolean?` null=跟随 flavour 默认；`InlineParser` 行内扩展开关（自动链接/扩展行内/强调合并/删除线）统一由 `MarkdownFlavour` 单源提供，`enableHighlight` 保留独立覆盖参数）；完整 `parse()` / 流式 `beginStream+append+endStream` / 编辑 `insert/delete/replace`；暴露 `document`、`sourceText`、`diagnostics`。
- **Flavour 体系**（`flavour/`）：`MarkdownFlavour`（接口：blockStarters + postProcessors 定义方言；行内开关 `enableGfmAutolinks/enableExtendedInline/enableEmphasisCoalescing/enableStrikethrough/enableHighlight` 默认值）→ `CommonMarkFlavour`（零扩展，`enableHighlight=false`）→ `GFMFlavour`（+表格/任务列表/删除线/自动链接，`enableHighlight=false`）→ `MarkdownExtraFlavour`（PHP Extra，明确排除 math/emoji/directive，`enableHighlight=false`）→ `ExtendedFlavour`（默认全集，`enableHighlight=true`）；`FlavourCache`：内置单例方言全局共享、预构建冻结 `BlockStarterRegistry`。
- **BlockStarter 体系**（`block/starters/`）：接口 `priority`（越小越先）+ `canInterruptParagraph` + `tryStart(cursor, lineIdx, tip)`；17 个实现：Heading/SetextHeading/FencedCodeBlock/IndentedCodeBlock/BlockQuote/ListItem/Table/ThematicBreak/HtmlBlock/FrontMatter/CustomContainer/MathBlock/FootnoteDefinition/DefinitionDescription/DirectiveBlock/PageBreak/TabBlock。辅助：`BlockParser`（块级主循环）、`OpenBlock`（栈节点）、`TableParser`。
- **Front Matter 无损回退（2026-11-04）**：`BlockParser` 在接纳文档首行 FrontMatter 候选前，确认相同 `---` / `+++` 闭合符位于本次解析范围内；未闭合时直接走普通 Markdown，保留标题、列表、表格、代码、链接定义与原始行号，不在 EOF 丢弃正文。注册路径 `BlockStarterRegistry.tryStart(cursor, lineIdx, tip, accept: (OpenBlock)->Boolean={true})` 拒绝候选后还原游标并继续其他开启器；legacy `BlockStarters.tryStartBlock(..., allowFrontMatter: Boolean=true)` 同步遵循判定，不修改共享方言注册表。合法闭合 YAML/TOML 和空元数据保持原语义。
- **Front Matter 增量边界**：未闭合前缀在流式输出中作为普通 Markdown 显示；`IncrementalEngine` 发现后续追加闭合符时从首行重解析，重新分类为元数据。对首行含元数据定界符的文档执行编辑时保守全量重解析，以处理远处闭合符的添加/删除，避免只重排尾部而留下旧正文或隐藏块；其他文档沿用原增量策略。回归见 `common-test/markdown-parser/.../FrontMatterFallbackTest.kt`。
- **PostProcessor 体系**（`block/postprocessors/`）：接口 `priority + process(document)`；`PostProcessorRegistry`（Copy-on-Write 原子注册表，`withDefaults()`）；10 个：HeadingIdProcessor、HtmlFilterProcessor、AbbreviationProcessor、VerticalTextProcessor（```vlr→VerticalTextBlock）、ColumnsLayoutProcessor、DiagramProcessor（mermaid 围栏→DiagramBlock）、HtmlPrototypeProcessor（315，```html 围栏双形态识别→HtmlPrototypeBlock：文件引用（单行 .html 绝对路径/file:// URL，sourceFile 携带路径）或自包含页面源码（literal 携带））、FigureProcessor、BlockAttributeProcessor、BibliographyProcessor。
- **AST**（`ast/`）：`Node`→`ContainerNode`/`LeafNode`。块级 39 个（Document/Heading/SetextHeading/Paragraph/ThematicBreak/FencedCodeBlock/IndentedCodeBlock/BlockQuote/ListBlock/ListItem/HtmlBlock/LinkReferenceDefinition/Table*/FootnoteDefinition/MathBlock/DefinitionList*/Admonition/FrontMatter/BlankLine/TocPlaceholder/AbbreviationDefinition/CustomContainer/DiagramBlock/VerticalTextBlock/ColumnsLayout*/PageBreak/DirectiveBlock/TabBlock*/BibliographyDefinition/Figure/HtmlPrototypeBlock；`BlockNodes.kt` 另含非节点 `BibEntry` data class）；行内约 28 个（Text/Soft|HardLineBreak/Emphasis/StrongEmphasis/Strikethrough/InlineCode/Link/Image/Autolink/InlineHtml/HtmlEntity/EscapedChar/FootnoteReference/InlineMath/Highlight/Superscript/Subscript/InsertedText/Emoji/StyledText/Abbreviation/KeyboardInput/DirectiveInline/CitationReference/Spoiler/WikiLink/RubyText）。`inline/InlineParser`（CommonMark 分隔符算法链表实现）+ `InlineScanner`。
- **基础设施**：`core/SourceText`（行偏移索引+contentHash）、`LineCursor`（tab 展开）、`AttributeParser`、`HtmlEntities`；`html/HtmlRenderer`（AST→HTML，SSR/导出）；`lint/`（Diagnostic/LintingPostProcessor）。

### 3.3 渲染器要点（`common/markdown-renderer/kotlin/xyz/emuci/markdown/renderer/`）

- **管线层次**：`Markdown.kt`（顶层 Composable：异步解析+文档缓存，Static/Lazy 双模式；`MarkdownStreaming.kt` 全局 `parsedDocumentCache` key=(markdown, MarkdownConfig) 防跨配置污染，`MarkdownConfig.enableHighlight: Boolean?=null` 透传 `MarkdownParser`（null=跟随 flavour））→ `internal/RendererFacadeState`（门面状态）→ `internal/MarkdownEngineHost`（三段管线宿主，持有 InlineLayoutRuntime + 全局共享块布局缓存）→ `MarkdownDocumentRenderer`（按 Document 隔离 + viewportWidth 有界 LRU 防 LazyColumn 高度 thrash；**宽度量化**（2026-12）：`onSizeChanged` 写 `viewportWidthPx` 前对齐 64px 网格（`quantizeViewportWidth`），拖拽/面板动画的连续小步变宽落在同一网格内时状态零变化→零重组零重测，跨网格才真实重排一次；文本块折行按网格代表宽度计算（≤64px 误差，换行位置略早/晚，不截断不溢出），表格列宽由 Compose Layout 按实际约束逐帧计算不受影响——根治容器拖拽变宽时整棵 markdown 子树每帧全量重组重测的掉帧；量化在写入点完成，`MarkdownBlockLayoutCache` 的 key 保持精确宽度即可命中）→ `internal/compose/`（`MarkdownComposePainter` 绘制接口 + `DefaultMarkdownComposePainter` + `ComposeRenderEnvironment` + `InlineLayoutContent`）。
- **顶层包文件**（除 `Markdown.kt` 入口、`MarkdownConfig`/`MarkdownTheme`/`MarkdownColors`/`RenderStyle` 预设与上文各 internal 组件外）：`MarkdownImage.kt` / `MarkdownLayouts.kt` / `MarkdownNavigationController.kt` / `MarkdownRenderMode.kt` / `MarkdownStreaming.kt` / `RendererContext.kt` / `FootnoteNavigation.kt`（`SelectionMenuAction` 已移至公共 `xyz.emuci.inkcompose` 包）。
- **Render model 编译**（`internal/core/`）：`compile/RenderModelCompiler`（接口）→ `DefaultRenderModelCompiler`（唯一实现，AST→纯数据）；`RenderCompileEnvironment`；`compile/InlineCompiler`；`compile/RenderCompileCache`；`identity/RenderIdentity`（四元组 revision，FNV-1a 内容寻址）；`model/`（RenderDocumentModel/RenderBlockModel(sealed)/InlineModel(InlineAtom=TextAtom+WidgetAtom)/WidgetModel(sealed Inline+Block 两族)）。
- **布局引擎**（`internal/layout/`）：`engine/MarkdownLayoutEngine`(接口)→`DefaultMarkdownLayoutEngine`(object)；`LayoutEnvironment`（viewportWidth/blockSpacing/theme/density/textMeasurer/latexMeasurer/epoch…）；`BlockMeasurementKernel`；`engine/MarkdownLayoutSource` / `engine/TableLayoutMetrics`；`inline/InlineFlowLayoutEngine.computeInlineFlowLayout` + 缓存三件（`InlineFlowLayoutCache`/`InlineRenderResultCache`/`InlineLayoutEpoch` 跨回收稳定环境身份）+ `InlineLayoutRuntime`（每 Host 运行时）+ `InlineFlowInput`/`InlineFlowModels`/`InlineLayoutBlockSupport`/`InlineLayoutMetrics`/`LayoutInlineRunGeometry`；`table/TableLayoutAlgorithm`；`list/ListLayoutMetrics`；输出 `model/LayoutBlockModel/LayoutDocumentModel/LayoutGeometry`；`widget/BlockWidgetLayoutProtocol`（图/表/竖排测量摆放协议）。
- **Block renderer**（`block/`，分发器 `BlockRenderer`）：Paragraph/Heading/BlockQuote/List/Table/CodeBlock（info-string `{title/linenos/highlight}`）/MathBlock（嵌入 Latex）/DiagramBlock（→DiagramBlockView）/VerticalTextBlock（→VTextView）/Admonition（`> [!NOTE]`）/CustomContainer（`:::type`）/Directive（`{% tag %}` 外部插件，渲染桥 `internal/adapter/DirectiveScopeAdapters`）/Figure/FigureCaption/ColumnsLayout/TabBlock/Bibliography/PageBreak/ThematicBreak/HtmlPrototype（→HtmlPrototypeBlockRenderer→HtmlPrototypeBlockView expect/actual）/Misc（HtmlBlock/FrontMatter/脚注）。
- **媒体点击回调（2026-12）**：`MarkdownView` / `Markdown`（两个重载）新增 `onImageClick: ((MarkdownImageData) -> Unit)?` 与 `onDiagramClick: ((String) -> Unit)?`（默认 null；null 时渲染 DOM 与旧版逐字一致，不产生 clickable/testTag）。`ProvideRendererContext` 以 `rememberUpdatedState` 包装后经 `LocalOnImageClick` / `LocalOnDiagramClick` 下发（与 `LocalOnLinkClick` 同模式，回调换引用不触发下游重组）；`DefaultMarkdownImage` 在回调非空时给图片挂无涟漪 `clickable` + testTag `ink-md-image-click`（段落内联图片与 Figure 图片共用），`DiagramBlockRenderer` 的图表区域在 `onDiagramClick` 非空时挂无涟漪 `clickable` + testTag `ink-diagram-click`。
- **Selection**（`internal/selection/`，自研跨块选区层）：
  - `MarkdownSelectionController` 聚合逻辑选区、可见块几何和剪贴板；`MarkdownSelectionState` 保存 range、activeHandle、输入模式与 window 坐标 `contextMenuAnchor` / `dragPointerInWindow`；`SelectionAnchor` 使用 stableId + UTF-16 字符偏移，reflow 不变。`SelectionModelIndex` 全文轻量索引让未布局块也可全选/复制，`SelectionCoordinateRegistry` 仅保留可见坐标，支持虚拟化；块命中同时考虑纵向与横向距离（dy*1000+dx），并排多列不会误吸附到首列。
  - `SelectionTextFragmentRegistry`（同目录新文件）：`observer(block, baseOffset)` / `removeBlock` / `offsetAt` / `highlightBoxes` / `positionFor`。代码行、表格单元格、正文与行内代码注册真实 `TextLayoutResult` + `LayoutCoordinates`，分别用于字符命中、高亮、手柄。高亮合并同行相邻字符矩形。`SelectionTextScope` / `LocalSelectionTextScope` 传递所属块与单元格基偏移；syntax 域 `CodeTextSelectionObserver` / `LocalCodeTextSelectionObserver`（`common/syntax-render/.../renderer/CodeTextSelectionObserver.kt`）提供无 markdown 依赖的布局观察桥；行号与代码工具栏不纳入选区。
  - `SelectionGestures`：鼠标从 down 固定锚点、直接拖选，双击选词、Shift-click 扩选；链接点击保持可用，链接起点跨过拖动阈值后抢占选区，双击/长按拖动按词边界双向扩选并保留起始词；普通触摸滑动交给滚动容器，长按才选词并拖动，词边界使用文本引擎 Unicode 分词。Ctrl/Cmd+C、Ctrl+Insert、Copy 键复制，Ctrl/Cmd+A 全选，Escape 清除。菜单关闭和复制保留选区；触屏选区手柄可继续调整，鼠标模式不创建触屏手柄 Popup，避免拦截端点处的下一次框选。
  - `SelectionAutoScrollHost(controller, lazyListState, enableScroll, dispatcher)`（`SelectionAutoScroll.kt`）：指针固定在 window 坐标，按 `root.boundsInWindow()`（被祖先列表裁切后的可见矩形）计算 48dp 边缘内的逐帧速度；内部 LazyColumn 先滚，未消费部分经 nested-scroll post-scroll 传给父列表，滚动后重新命中字符；鼠标/触摸/手柄松开即清除滚动指针。`selectionAutoScrollVelocity` 为纯几何函数；`selectionScrollAllowance` 分方向门控：静态模式（`enableScroll=false`）只有内容真的溢出可见边的那一侧（`contentTop < visibleTop` / `contentBottom > visibleBottom`）才允许滚——完整可见的消息气泡自身边缘不是阅读视口边缘，否则指针刚进气泡末尾就会带动外层列表滚动；内部 LazyColumn 模式恒定双向允许（内容在容器内部虚拟化）。
  - `SelectionToolbarHost(controller, onPasteRequested)` 保鲜宿主粘贴回调，向 `TextToolbar.showMenu` 提供复制、粘贴与全选能力（能力不等于显示项）。`PopupTextToolbar.MenuState` 完整保存 rect 与 copy/paste/cut/selectAll 回调。`PopupTextToolbarHost` 经 `resolveToolbarActions` 穷举公共 `SelectionMenuAction`，严格按数组顺序渲染；空数组不显示，默认数组仅 Copy/Paste，宿主未提供粘贴目标时 Paste 禁用，Custom 直接调用开发者回调。中英文默认文案在 `common/composeResources/values{,-en}/selection.xml`。
  - 菜单使用 MaterialTheme 色彩、圆角/描边/阴影、hover/禁用反馈；鼠标 36dp 行高，触屏 48dp。`SelectionMenuPositionProvider(selectionBounds, mouse, spacing)` 使用 window 坐标，鼠标贴右键位置下方、触屏优先选区上方，支持 RTL、上下翻转与窗口夹界。桌面弹窗支持方向键、Home/End、Enter/Space/Escape、复制/粘贴快捷键。
  - `expect plainTextClipEntry` 平台剪贴板编码；`expect PointerEvent.isSecondaryClick()` 在 JVM 用 PointerButton、Android/iOS/wasmJs 用通用按钮状态支持真实外接鼠标，JVM/wasmJs 的 macOS Control-click 同样打开上下文菜单；`SurrogateSupport` 防 emoji 代理对切半。

- **缓存设施**：`internal/util/LruCache`（通用有界 LRU，主线程无锁）、`DimensionUtils`（`parseDimensionDp`/`parseFontSizeSp` 字符串尺寸解析）、`CacheMutex`（class + 顶层 expect 函数：JVM=监视器锁/Native=AtomicInt CAS 自旋锁/wasm=直接执行）、RenderCompileCache、InlineRenderResultCache、InlineFlowLayoutCache、sharedMarkdownBlockLayoutCache、viewportWidthCache。

## 4. LaTeX 域

### 4.1 解析器（`common/latex-parser/`）

- **入口** `LatexParser.kt`：组件化 = `LatexTokenStream`（peek/advance/expect）+ `EnvironmentParser`（matrix/aligned/cases…）+ `CommandParser` + `ChemicalParser`（`\ce{}`）+ `LatexParserContext`（含自定义 `\newcommand`）。
- **handler 体系**（`component/handler/`）：`CommandRegistry`（`fun interface CommandHandler { parse(cmdName, ctx, stream): LatexNode? }` + 按类别 installXxxHandlers）；目录共 21 个文件（19 个分类 Handlers + `CommandRegistry` + `ParseUtils`）：Accent/Advanced/ArrowAndStack/BigOperator/Color/Delimiter/Fraction/Hyperlink/Macro/Operator/PackageCommand/Reference/Root/Section/Space/SpecialEffect/Style/Table/TextDirection。
- **增量**：`IncrementalLatexParser`（tree-sitter 风格三层：增量分词→AST 子树复用→容错解析）；`incremental/IncrementalTokenizer`（脏区分词+偏移平移复用）、`TreeReuser`（prefix/dirty/suffix 三段）、`TextEdit`（TSInputEdit 语义）。Tokenizer：`LatexTokenizer`（startOffset 增量扫描）。
- **AST**：`model/LatexNode.kt` sealed 约 50 个节点（Text/Command/Environment/Group/Superscript/Subscript/Fraction/Root/Matrix/Array/Symbol/Operator/Delimited/Accent/BigOperator/Stack/Binomial/Color/MathStyle/Aligned/Cases/Split/Multline/Eqnarray/Subequations/Boxed/Enclose/Phantom/NewCommand/Negation/Tag/Substack/Smash/SideSet/Tensor/Label/Ref/EqRef…），自描述协议（children/withSourceRange/withChildren/accept）；`SourceRange`。
- **基础设施**：`SymbolMap`（LaTeX 符号→Unicode 表）、`SourceMapper`（源码偏移↔AST 双向，编辑器集成）、`ParseDiagnostic`。
- **Visitor**：`LatexVisitor<T>`+Base、`MathMLVisitor`（AST→Presentation MathML）、`AccessibilityVisitor`（MathSpeak 风格屏幕阅读文本）。

### 4.2 渲染器（`common/latex-renderer/`）

```mermaid
flowchart LR
    IN["Latex(latex, config, isDarkTheme)<br/>AnimatedLatex(四种 LatexTransition)"] --> R["LatexRenderer.measure()<br/>产出 LatexRenderResult(layout+padding+highlightRects)<br/>Composable 绘制与导出共用; DrawScope.draw()"]
    R --> M["LatexMeasurer.measureNode/measureGroup<br/>MeasurerRegistry 按 handledNodeTypes 自动分发"]
    M --> MM["17 个分类测量器 (layout/measurer/)<br/>Accent/BigOperator/Binomial/BoxedPhantom/Delimiter/ExtensibleArrow<br/>Fraction/Matrix/Negation/Ref/Root/Script/SideSetTensor/Stack<br/>Substack/Tag/TextContent + NodeMeasurer 接口"]
    R --> LB["LineBreaker 罚分式断行<br/>(MathJax/KaTeX 风格: 空格>关系符>二元运算)"]
    R --> LC["LayoutCache (key=AST子树+RenderContext, 容量2048)<br/>NodeLayout(墨迹边界+draw lambda)/LayoutMap(点击交互)"]
    R --> EQ["EquationNumbering(公式编号+label)/GroupLayoutPostProcessor(积分号二次调整)/HighlightCalculator"]
    R --> FONT["KaTeX 字体: MathFontProvider(TeX度量接口)<br/>→TtfFontSetProvider(内置20个katex_*.ttf)<br/>←MathFontProviderFactory 唯一工厂; KaTeXFontMetrics v0.16.11 逐字形 em 度量"]
    R --> EXPORT["LatexExporter(PNG/JPEG/WEBP; SvgTextMode PATH/TEXT)<br/>SvgCanvas(renderToSvg common 编排 + expect renderToSvgPlatform)"]
```

- 公共入口：`Latex.kt`（`Latex(...)` + `LatexAutoWrap` 自适应换行版）、`AnimatedLatex.kt`（`LatexTransition{CROSSFADE, SLIDE_UP, SLIDE_DOWN, FADE_SLIDE}`）；配置 `model/RenderStyle.kt` 的 `LatexConfig`（fontSize/theme/lineBreaking/highlight/accessibilityEnabled/onNodeClick/onHyperlinkClick）与 `LatexTheme/LatexThemeColors`。

## 5. 语法高亮域

- **解析**（`common/syntax-parser/`）：`Lexer` 接口（`tokenize(code): List<CodeToken>`，range 全覆盖）；`LanguageRegistry`（object 注册表+别名+惰性默认注册）；`ConfigurableLexer`（规格驱动通用 Lexer：keywords/builtins/types/fixedTokens/注释/字符串/注解前缀/大小写/运算符，多数语言由它派生）；29 个语言 Lexer object（CppLexer 在 `CLexer.kt`、HtmlLexer 在 `XmlLexer.kt`，两文件各含 2 个 object；按 `lexer/` 目录文件：Bash/CLexer(C+Cpp)/Css/Dart/Diff/Dockerfile/Elixir/Go/Haskell/Java/JavaScript/Json/Kotlin/Lua/Php/PlainText/Python/RLang/Ruby/Rust/Scala/Sql/Swift/Toml/TypeScript/XmlLexer(Xml+Html)/Yaml，共 27 个语言文件）；`LanguageRegistry.registerDefaults()` 注册 28 个规范语言 + PlainText 兜底；`stream/IncrementalHighlighter`（稳定前缀 Token 复用+尾部脏区重解析+(language|code) AST 缓存）；模型 `CodeAst/CodeToken/TokenType`。
- **渲染**（`common/syntax-render/`）：`CodeBlock(code, language, title, isStreaming, theme, showLineNumbers, startLine, highlightedLines, showCopyButton…)`；`InlineCode/InlineCodeStyle/InlineCodeMeasurer`；`StreamingCursor`（流式光标动画）；`HighlightedString`（CodeLineKind 共 6 值：NORMAL/HIGHLIGHTED/DIFF_ADDED/DIFF_REMOVED/DIFF_META_HEADER/DIFF_META_HUNK，diff meta 行着色，与 `CodeTheme.backgroundForLine` 配套）；主题 `CodeTheme` 接口 + `OneDarkPro/DraculaPro/GithubLight/SolarizedLight` 内置 object（LocalCodeTheme 默认 OneDarkPro）；`i18n/Strings`（中英）+ `PlatformLocale`（object + expect `getPlatformLocaleLanguageCode`）。

## 6. 差异查看域（`common/diff/`）

- 目录结构 `common/diff/kotlin/xyz/emuci/diff/`：
  - `algorithm/MyersDiffAlgorithm.kt`：public `object MyersDiffAlgorithm`（`computeDiff(oldText, newText, contextRadius, filePath)` / `computeDiffLines(oldLines, newLines)`；Myers 差分 + hunk 构建）。
  - `parser/UnifiedDiffParser.kt`：public `object UnifiedDiffParser`（`parse(diffText): List<DiffFile>` 解析标准 git/unified diff；`detectLanguage(filePath)`）。
  - `model/DiffModel.kt`：`DiffFile`（oldPath/newPath/language/hunks/stats + displayPath/fileName）、`DiffHunk`（oldStart/oldCount/newStart/newCount/header/lines）、`DiffLine`（sealed：Unchanged/Added/Deleted）、`DiffStats`（additions/deletions + `calculate(hunks)`）。
  - `model/DiffDisplayModel.kt`：`DiffDisplayItem`（sealed：`CodeLine` / `Collapsed` 折叠区段 + 展开逻辑）。
  - `ui/`：`DiffFileHeader` / `DiffHunkExpander` / `DiffLineRow`（Composable 文件头、折叠胶囊、代码行）。
  - `syntax/DiffSyntaxHighlighter.kt`：public `object DiffSyntaxHighlighter`（`highlightLine(content, language, theme): AnnotatedString`，桥接 syntax-parser 的 `LanguageRegistry`/`Lexer` + syntax-render 的 `buildHighlightedString`）。
- 公共入口（`common/entry/kotlin/xyz/emuci/inkcompose/`）：
  - `DiffView.kt`：`DiffView` 4 重载（`DiffFile` 结构化输入 / `patch: String` unified diff 输入 / `oldText, newText` 文本对比输入）+ `MultiFileDiffView(diffs: List<DiffFile>)` 多文件列表。
  - `DiffModels.kt`：4 个 typealias（`DiffFile`/`DiffHunk`/`DiffLine`/`DiffStats` → 内部 `xyz.emuci.diff.model.*`）。
- 依赖链：diff → syntax-render（`DiffView`/`DiffSyntaxHighlighter` 复用 `xyz.emuci.syntax.theme.CodeTheme` + Lexer + 高亮）。
- 消费方：app/shared 的 DIFF 面板（`InfoPanels.kt` 的 `DiffPanelContent`）只用 `DiffView(oldText/newText, filePath)` 单文件重载渲染 turn 差异；`MultiFileDiffView` 无仓内消费方（公共 API，供外部宿主使用）。

## 7. 图表域（`common/diagram/`）

```mermaid
flowchart TD
    MD["Markdown DiagramProcessor<br/>mermaid 代码围栏 → DiagramBlock 节点"] --> R["DiagramBlockRenderer"] --> V["DiagramBlockView (internal expect)"]
    DET["MermaidSourceDetector<br/>detect(source, hint) 三态:<br/>DIAGRAM / PENDING(流式前缀未定) / NOT_DIAGRAM"] --> V
    V --> J["jvm: KBrowser JCEF 离屏 Worker<br/>150ms 防抖, 2x PNG<br/>SingleMermaidWorker: 全局唯一常驻 KBWebView<br/>宿主经 attachBrowser(KBrowser) 注入后才可用<br/>协程 Mutex 严格串行<br/>MermaidDiskCache 自愈落盘(注入即最终目录；库默认 java.io.tmpdir/inkcompose/mermaid)"]
    V --> A["android: KBrowser 桥接系统 WebView<br/>150ms 防抖 + 隐藏 1×1 WebView 离屏栅格化<br/>(Canvas 2x Base64 PNG) → AndroidMermaidDiskCache 落盘<br/>→ 全局 mobileRenderMutex 互斥 → 渲染完即卸载 WebView"]
    V --> I["ios: KBrowser 桥接 WKWebView<br/>150ms 防抖 + 隐藏 1×1 WebView 离屏栅格化<br/>(Canvas 2x Base64 PNG) → IosMermaidDiskCache 落盘(NSCachesDirectory)<br/>→ 全局 mobileRenderMutex 互斥 → 渲染完即卸载 WebView"]
    V --> W["wasmJs: mermaid.js CDN 优先 → 同源 ./mermaid.min.js 兜底<br/>→ 离屏 Canvas DPR≥2x 超采样 PNG → Skia 解码<br/>(MermaidDiagramDom, 纯离屏避免 DOM 覆盖层问题)"]
    J & A & I & W --> FB["失败/非 mermaid → DiagramCodeFallback 源码展示"]
    TH["mermaidConfigPayloadJson(theme: DiagramTheme)<br/>顶层 internal 函数(无 object, 位于 theme/ 目录)<br/>payload 顶层: theme('default'/'dark') + darkMode<br/>themeVariables 仅 background/fontFamily/fontSize<br/>严禁调色板变量或 themeCSS(历史渲染事故)"] --> J & A & I & W
    DTM["DiagramTheme(app侧颜色Token)<br/>DiagramTheme.material3(colorScheme)"] --> TH
```

- **jvm 渲染工作者** `SingleMermaidWorker`（`jvm/.../diagram/mermaid/SingleMermaidWorker.kt`）：`object`，全局唯一常驻 `KBWebView`，协程 Mutex 严格串行；宿主经 `attachBrowser(browser: KBrowser)` 注入已就绪的 KBrowser 单例，`isBrowserAttached()` 查询注入状态——**未注入前 Worker 不可用**，`ensureWorkerReady` 轮询等待 2s 后放弃；`KBrowser` 已升为 commonMain 依赖（宿主与库共享同一单例）。
- **磁盘缓存** `MermaidDiskCache`（`jvm/.../diagram/mermaid/MermaidDiskCache.kt`）：`MermaidCacheConfig.setBaseDirectory(path)` 的入参即**最终缓存目录**——库不做任何子目录拼接、不管理目录结构（目录布局完全归宿主/开发者），只在该目录里读写 PNG；未注入时默认 `java.io.tmpdir/inkcompose/mermaid`（Android/iOS 同理：`…/inkcompose/mermaid`）。具备目录/坏文件自愈 + 原子写（.tmp → renameTo）。宿主注入（桌面端 `<workingRoot>/cache/mermaid`、Android `cacheDir/mermaid`）落点见 `docs/architecture/00-overview.md` 平台注入矩阵。
- **源码折叠栏（2026-12）**：`DiagramHostRegistry` 新增 `codeExpanded`（`hostKey → Boolean` 的 `mutableStateMapOf`，随文档销毁保留、`reset()` 不清），使展开态在 LazyColumn 回收/重组后仍保留。`DiagramBlockRenderer` 的 `DiagramHostRoute.Diagram` 分支在非流式且源码非空时渲染默认收起的折叠栏：左侧类型名 + chevron 切换（testTag `ink-diagram-bar`），右侧复制按钮（testTag `ink-diagram-copy`，复制走 `LocalClipboard` + `plainTextClipEntry`，1.5s「已复制」反馈），展开后等宽横向滚动源码（testTag `ink-diagram-code`），图表渲染区在栏下方且点击行为不变。`LocalIsStreaming=true` 时不渲染栏（流式期间仍走既有源码降级，避免半截源码可复制）。
- **各平台 mermaid.js 加载策略**：
  - jvm：worker HTML 优先内嵌 `jvm/resources/mermaid.min.js`（inline `<script>` 内联），读取失败回退 CDN `cdn.jsdelivr.net/npm/mermaid@11`（`SingleMermaidWorker.kt:232-241` `buildWorkerHtml`）；
  - android / ios：移动端 worker 页只走 CDN（`buildMobileWorkerHtml`，无内嵌资源通道）；
  - wasmJs：**CDN 优先 → 同源 `./mermaid.min.js` 兜底**（`MermaidDiagramDom.wasmJs.kt:117`，urls 依次尝试，非"同源优先"）。

## 8. 竖排文字域（`common/vtext/`）

- `VTextView`：**public** `@Composable fun VTextView(text, modifier, style, config: VTextConfig = VTextConfig())`（`common/vtext/kotlin/xyz/emuci/vtext/VTextView.kt`）——只读竖排（蒙古文/满文随列旋转连写、汉字假名直立补偿，自动加载 NotoSansMongolian）；`config.verticalFontFamily` 为空时回退打包字体。
- `VerticalText`（列度量 `ColumnMetrics`/`computeColumnMetrics`、Canvas 绘制、直立字符判定 `shouldBeUprightCodePoint`）。
- `VTextConfig`（`VTextConfig.kt`，6 字段）：`verticalFontFamily`（默认 Noto Sans Mongolian）、`ascentTrim`、`baselineShift`、`fixedWidth`、`columnSpacing`、`softWrap: Boolean = false`（自动折列换行；`VTextInternalConfig` 同步）。
- **`vlr` 块属性**：Markdown ```vlr 围栏可携带 `height`（如 `300dp`）、`fontSize`（如 `18sp`）、`wrap` 属性（解析进 `VerticalTextBlock` 的 `height/fontSize/wrap` + Kramdown/Pandoc 风格 `attributes`）；`VerticalTextBlockRenderer`（`markdown-renderer/block/VerticalTextBlockRenderer.kt`）解析为 `VerticalTextBlockWidgetModel`，`wrap` 传导为 `VTextView` 的 `VTextConfig.softWrap`（`wrap=true` 时自动折列，`false` 时对固定高度启用竖向滚动）。

## 9. runtime 域（`common/markdown-runtime/`）—— 宿主扩展机制

- `MarkdownDirectivePipeline`：按注册表顺序串联 input transformer，组合 source map；`supportsStreamingFastPath`。
- `MarkdownDirectivePlugin`（扩展插件接口，四合一）：`id`/`priority` + `inputTransformers` + `blockDirectiveRenderers`/`inlineDirectiveRenderers` + `htmlDirectiveFallbacks`。
- `MarkdownDirectiveRegistry`：插件按 priority+id 排序，聚合 tag→renderer 映射。
- `MarkdownInputTransformer`：把宿主自定义语法转换成官方 directive 语法（避免污染 parser）。
- `DirectiveBlockRenderScope`（tagName/args/content）暴露给外部插件渲染原生 Compose 内容；`HtmlDirectiveFallback`/`MarkdownSourceMap`/`MarkdownTransformResult`。
- **用途**：宿主 app 注册 `MarkdownDirectivePlugin` 注入自定义块/行内 UI；与渲染器经 `MarkdownConfig`/`RendererFacadeState.directiveRegistry` 打通。

## 10. 平台层（expect → actual 矩阵）

commonMain 全部顶层 expect 函数（零 expect class/object）：`DiagramBlockView`(diagram)、`setMermaidCacheBaseDirectory`/`getMermaidCacheBaseDirectory`/`clearMermaidSessionCache`(entry/MermaidCacheConfig)、`exportMarkdownHtmlToPdfPlatform`/`readBundledFontBase64`(entry/MarkdownExporter)、`inkExpandUserHome`/`inkSvgDecoderFactory`(image)、`getCurrentPlatform`/`measureGlyphBounds`/`renderToSvgPlatform`/`ImageBitmap.encodeToFormat`(latex-renderer)、`createCacheMutexHandle`/`withCacheMutexLock`/`plainTextClipEntry`/`isSecondaryClick`/`HtmlPrototypeBlockView`(markdown-renderer)、`getPlatformLocaleLanguageCode`(syntax)。

| 领域 | jvm | android | ios | wasmJs |
|---|---|---|---|---|
| diagram | DiagramBlockView.jvm + MermaidDiskCache + SingleMermaidWorker | DiagramBlockView.android + AndroidMermaidDiskCache | DiagramBlockView.ios + IosMermaidDiskCache | DiagramBlockView.wasmJs + MermaidDiagramDom |
| markdown-renderer | HtmlPrototypeBlockView.jvm + HtmlPrototypeWebViewRuntime（attachBrowser 注入；文件形态 = resolveSourceFile 读宿主文件内容后经 loadHtml/kbhtml scheme 加载，file:// URL（含 File.toURI 单斜杠变体）/绝对路径/~ 展开，读不到降级提示；实测 CEF 默认拦截 file 页内二次 fetch，故读文件走进程内 IO 而非 loadUrl(file://)；remember 键含文件 mtime，AI 迭代文件后自动重读）+ JCEF 不可用降级 + **闪白三层防护**：①页面缓存 acquireOrReusePage/peekCachedPage（内容哈希寻址、LRU 上限 8、滚出滚回复用零重建，DisposableEffect 仅归还 recyclePage 不 close）②建页防抖 PAGE_BUILD_DEBOUNCE_MS=400（未闭合 ```html 流式围栏逐 chunk 增长时 LaunchedEffect 被不断取消重启，不建不销毁 CEF 页——原实现每 chunk 销毁重建 = 持续闪白根因；围栏静默后建一次）③首帧遮罩（loadingState 未 Finished 前用主题 codeBlockBackground 整块盖住 CEF 建页白屏窗口，SwingPanel 默认白底不外露）④互操作容器深染（挂载后把含 KBrowser 组件的 SwingInteropViewGroup 及深层 JComponent 染主题 codeBlockBackground、非 opaque 预填关闭——对话流布局移动/点击的 AWT 合成瞬态外露的是 SwingPanel 白底容器与 L&F 白底预填，深染后瞬态深色对深色不可见；探针实证移动 75 次全区重绘零闪） | HtmlPrototypeBlockView.android + HtmlPrototypeSourceFallback（文件形态展示路径） | HtmlPrototypeBlockView.ios + HtmlPrototypeSourceFallback（同左） | HtmlPrototypeBlockView.wasmJs + HtmlPrototypeSourceFallback（同左） |
| image | InkImagePlatform.jvm（`inkExpandUserHome` + `inkSvgDecoderFactory`=Skia SVGDOM）+ InkSvgDecoder + MermaidCacheConfig | InkImagePlatform.android（`inkExpandUserHome` + `inkSvgDecoderFactory`=null 交 coil-svg）+ MermaidCacheConfig | InkImagePlatform.ios（同两函数）+ InkSvgDecoder + MermaidCacheConfig | InkImagePlatform.wasmJs（同两函数，含 SVG 解码器）+ InkSvgDecoder + MermaidCacheConfig(no-op) |
| latex | LatexExporter/SvgCanvas/GlyphBoundsProvider/Platform | 同左各 .android | 同左各 .ios | 同左各 .wasmJs |
| selection | SelectionClipboard/SelectionPointerEvent/CacheMutex | 同左 | 同左 | 同左 |
| i18n | PlatformLocale(Locale.getDefault) | 同左 | 同左 | 同左 |
| export | MarkdownExporter.jvm（真实现：KBPdf.fromHtml，KBrowser 0.2.2） | MarkdownExporter.android（桩：UnsupportedOperationException） | MarkdownExporter.ios（桩） | MarkdownExporter.wasmJs（桩） |

> `InkImagePlatform` 是**文件名**而非类名——四平台文件 `InkImagePlatform.{jvm,android,ios,wasmJs}.kt` 各只含 `inkExpandUserHome` + `inkSvgDecoderFactory` 两个 actual。

平台 actual 落在**嵌套包目录**（非平铺合并）：`jvm|android|ios|wasmJs/kotlin/xyz/emuci/{codehigh,diagram,inkcompose,latex,markdown}`；syntax 域 i18n actual 置 `codehigh/i18n/`（包仍 `xyz.emuci.syntax.i18n`）；diff 域无平台 actual。jvm 另有 `jvm/resources/`：`mermaid.min.js` + 11 个 `.pro` 文件（`META-INF/proguard/`：codehighlight-parser/render、diagram-core/layout/parser/render、latex-base/parser/renderer、syntax-parser/render）。

## 11. 构建配置（`inkcompose/build.gradle.kts`）

- 源集组织：`val inkModules = [entry, image, latex-parser, latex-renderer, syntax-parser, syntax-render, diagram, markdown-parser, markdown-runtime, markdown-renderer, vtext, diff]`（12 个领域目录）；`commonMain.kotlin.srcDirs(inkModules.map { "common/$it/kotlin" })`；commonTest 同法映射 `common-test/<domain>/kotlin`；`jvmMain←jvm/kotlin(+resources←jvm/resources)`、`jvmTest←jvm-test/kotlin`、`androidMain←android/kotlin`、`iosMain←ios/kotlin`、`wasmJsMain←wasmJs/kotlin`。
- 需要真实 Compose 或位图运行时的用例放在 `commonRenderTest`（`common-render-test/<domain>/kotlin`），由 JVM、iOS、wasmJs 和 Android 设备测试共享。Android 宿主 JVM 运行 `commonTest`，Android 设备测试使用 `AndroidJUnitRunner` 和测试 manifest 声明的 `ComponentActivity`。
- 依赖：commonMain `api` = compose.runtime/foundation/ui/material3/components.resources + kotlinx-coroutines-core；`implementation` = coil-compose、coil-network-ktor3、**ktor-client-core**（对齐 Ktor 版本消除 wasmJs 传递 npm `ws` 版本冲突）、**kbrowser**。androidMain 加 androidx.graphics.path + **ktor-client-cio**（库自带引擎保证 URL 图即用）+ coil-svg；iosMain ktor-client-darwin；jvmMain compose.desktop.currentOs + ktor-client-cio + **kotlinx-coroutinesSwing**。
- Compose resources：`packageOfResClass = "xyz.emuci.inkcompose.resources"`；`customDirectory("commonMain", common/composeResources)` —— KaTeX 字体 ×20 + NotoSansMongolian-Regular.ttf。
- 所有 Test 任务注入 JCEF JVM 参数（`--enable-native-access=jcef` 与两处 add-opens，服务 Mermaid 离屏渲染测试）。`jvmToolchain(25)`。
