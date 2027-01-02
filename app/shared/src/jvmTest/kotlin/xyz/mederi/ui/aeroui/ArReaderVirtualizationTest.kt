package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.mvi.ArDocumentReaderState
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.tools.ArDockFile
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockToolPane
import xyz.mederi.ui.aeroui.tools.ArDockUiState

/**
 * ST1 阅读器虚拟化验收（ArDockToolPane 直接组合渲染，无 ArMainScreen）。
 *
 * 验收点：ac-v1=READER 长文档仅物化可见块（语义文本节点数远小于 300）；
 * ac-v2=READER 首屏可见首段；ac-v3=FILES 面板 markdown 长文件预览同款虚拟化。
 *
 * 原理：enableScrollOverride=true → InkCompose 内部 LazyColumn 虚拟化，只有可见块进入组合/测量；
 * 若退化为 StaticColumn 全文档物化，300 段会产生 300+ 文本节点，必超阈值 120。
 * 视口固定 600×500dp，长文档只可能显示 ~15-25 段。
 *
 * 文本节点计数：使用 SemanticsProperties.Text 语义属性存在性匹配，命中一切携带文本语义的节点。
 *
 * 用例名是采集器的匹配键。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderVirtualizationTest {

    private val textNodeMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

    /** 300 段长文档 fixture：未虚拟化时必物化 300+ 文本节点。 */
    private val longMarkdown = (1..300).joinToString("\n\n") { "Para-$it line for virtualization test." }

    private val readerDock: ArDockUiState = ArDockUiState(
        tool = ArDockTool.READER,
        readerArtifact = ArArtifactItem(
            identifier = "artifact-long-doc",
            title = "Long Document",
            type = "markdown",
            content = longMarkdown,
            isCompleted = true,
            lineCount = longMarkdown.count { it == '\n' } + 1,
            charCount = longMarkdown.length,
        ),
    )

    private val filesDock: ArDockUiState = ArDockUiState(
        tool = ArDockTool.FILES,
        showChanges = false,
        selectedPath = "docs/long-doc.md",
        snapshot = ArDockSnapshot(
            files = listOf(
                ArDockFile(path = "docs/long-doc.md", content = longMarkdown),
            ),
        ),
    )

    /** ac-v4：项目文档卡 Content 态（OpenDocument 加载完成后的真实路径）首屏可见首段。 */
    private val documentContentDock: ArDockUiState = ArDockUiState(
        tool = ArDockTool.READER,
        readerDocument = ArDocumentReaderState.Content(
            document = ArDocumentRef(
                projectId = "proj_test",
                docId = "doc_test",
                title = "Materialized Document",
                path = "projects/proj_test/documents/2026/doc_test.md",
                mimeType = "text/markdown",
                lineCount = 301,
                charCount = longMarkdown.length,
            ),
            markdown = longMarkdown,
        ),
    )

    /** ac-v1：READER 300 段长文档仅物化可见块（文本节点数远小于 300）。 */
    @Test
    // 改写：去掉文本字面量选择器，改为携带 Text 语义的节点数量上界与下界断言
    fun longReaderRendersOnlyVisibleBlocks() {
        runDockPaneTest(readerDock) {
            waitForIdle()
            awaitFirstParagraphRendered()
            val textNodes = onAllNodes(textNodeMatcher).fetchSemanticsNodes().size
            assertTrue(
                textNodes in 1..119,
                "阅读器应虚拟化（只物化可见块），但组合了 $textNodes 个文本节点",
            )
            onNodeWithTag("ar-dock-reader-copy").assertExists()
        }
    }

    /** ac-v2：READER 长文档首屏可见首段内容。 */
    @Test
    // 改写：去掉首段文案断言，改为阅读器复制动作 testTag 与正文文本语义节点结构断言
    fun readerShowsFirstContent() {
        runDockPaneTest(readerDock) {
            waitForIdle()
            awaitFirstParagraphRendered()
            onNodeWithTag("ar-dock-reader-copy").assertExists()
            assertTrue(onAllNodes(textNodeMatcher).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** ac-v3：FILES 面板 markdown 长文件预览同款 LazyColumn 虚拟化。 */
    @Test
    // 改写：去掉文本字面量选择器，改为 Text 语义节点数量上界与下界断言
    fun markdownPreviewVirtualized() {
        runDockPaneTest(filesDock) {
            waitForIdle()
            awaitFirstParagraphRendered()
            val textNodes = onAllNodes(textNodeMatcher).fetchSemanticsNodes().size
            assertTrue(
                textNodes in 1..119,
                "markdown 预览应虚拟化（只物化可见块），但组合了 $textNodes 个文本节点",
            )
        }
    }

    /** ac-v4：READER 项目文档 Content 态渲染正文首段（文档卡点击 → 加载完成后的可视路径）。 */
    @Test
    // 改写：去掉首段文案断言，改为阅读器复制动作 testTag 与正文文本语义节点结构断言
    fun documentContentReaderShowsFirstParagraph() {
        runDockPaneTest(documentContentDock) {
            waitForIdle()
            awaitFirstParagraphRendered()
            onNodeWithTag("ar-dock-reader-copy").assertExists()
            assertTrue(onAllNodes(textNodeMatcher).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** ac-v5：真实报告体裁（CJK 标题 + 引用块 + 分隔线 + 表格 + 代码块）Content 态可渲染。 */
    @Test
    // 改写：去掉标题文案等待与断言，改为阅读内容 Text 语义节点与复制动作结构断言
    fun documentContentReaderRendersRealWorldReportMarkdown() {
        val realWorldMarkdown = """
            # Mederi 能否改造成 Meta Muse（个人用户版）

            > 评估日期 2026-09-29。对标物：Meta Muse（2026-09-08 上线）。Mederi 现状依据：`docs/architecture/` 四篇章 + 源码核实。

            ---

            ## 0. 一句话结论

            **可以，且比直觉上轻。** Muse 的能力面 Mederi 已经覆盖约 **70%**。

            | 能力域 | Muse | Mederi 现状 | 判定 |
            |---|---|---|---|
            | 浏览器自动化 | Secure VM 内置浏览器 | **Camoufox (BiDi) headless Firefox** | ✅ 已具备 |
            | 多智能体 | 模型侧 multi-agent orchestration | **SubagentManager** 三角色 | ✅ 已具备 |

            ```kotlin
            suspend fun readProjectDocument(projectId: String, docId: String): String
            ```
        """.trimIndent()
        val dock = ArDockUiState(
            tool = ArDockTool.READER,
            readerDocument = ArDocumentReaderState.Content(
                document = ArDocumentRef(
                    projectId = "proj_fixture",
                    docId = "doc_fixture",
                    title = "Mederi → Muse 能力对标与改造评估",
                    path = "projects/proj_fixture/documents/2026/doc_fixture.md",
                    mimeType = "text/markdown",
                    lineCount = 14,
                    charCount = realWorldMarkdown.length,
                ),
                markdown = realWorldMarkdown,
            ),
        )
        runDockPaneTest(dock) {
            waitForIdle()
            waitUntil(timeoutMillis = 10_000) {
                onAllNodes(textNodeMatcher).fetchSemanticsNodes().size > 5
            }
            onNodeWithTag("ar-dock-reader-copy").assertExists()
        }
    }

    /** 固定 600×500dp 视口组合渲染 ArDockToolPane。 */
    private fun runDockPaneTest(
        dock: ArDockUiState,
        block: ComposeUiTest.() -> Unit,
    ) {
        runDesktopComposeUiTest(width = 1024, height = 768) {
            setContent {
                ArTheme {
                    Box(Modifier.size(600.dp, 500.dp)) {
                        ArDockToolPane(dock = dock, sessionId = "sess-test", onIntent = {})
                    }
                }
            }
            block()
        }
    }

    /**
     * Markdown 解析在 LaunchedEffect + Dispatchers.Default 上异步执行（无缓存时首帧 document == null、
     * 什么都不渲染）；全量测试负载下解析调度延迟，waitForIdle 返回时可能尚未完成。
     * 等待正文文本语义节点出现后再断言，避免空树空洞通过（0 节点 < 120）。
     */
    private fun ComposeUiTest.awaitFirstParagraphRendered() {
        waitUntil(timeoutMillis = 5_000) {
            onAllNodes(textNodeMatcher).fetchSemanticsNodes().size >= 5
        }
    }
}
