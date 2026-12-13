package xyz.mederi.ui.aeroui

import xyz.mederi.ui.aeroui.mvi.ArDocumentReaderState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.tools.ArDockTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * 文档卡点击「打开」后的 reader 状态归属测试（回归：readerDocument 曾写在
 * ArWorkspaceUiState 顶层、而 ArDockToolPane 读 ArDockUiState.readerDocument，
 * 两字段互不连通导致面板恒空）。
 *
 * 契约：reader 三态只归 [xyz.mederi.ui.aeroui.tools.ArDockUiState] 所有，
 * OpenDocument/DocumentReaderLoaded/DocumentReaderFailed 全部经 updateDock 写入；
 * 陈旧回包（docId 不匹配）不得覆盖当前文档。
 */
class ArWorkspaceDocumentReaderReducerTest {

    private val doc = ArDocumentRef(
        projectId = "proj_1",
        docId = "doc_1",
        title = "报告",
        path = "projects/proj_1/documents/2026/doc_1.md",
        mimeType = "text/markdown",
        lineCount = 3,
        charCount = 12,
    )

    private val state = ArWorkspaceUiState(
        currentWorkspace = ArWorkspaceItem(id = "ws1", name = "工作区", path = "/tmp/ws1"),
    )

    @Test
    fun openDocumentWritesLoadingIntoDock() {
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenDocument(doc))
        assertEquals(ArDockTool.READER, opened.dock.tool)
        assertEquals("ws1", opened.dock.workspaceId)
        val reader = opened.dock.readerDocument
        assertIs<ArDocumentReaderState.Loading>(reader)
        assertEquals(doc, reader.document)
    }

    @Test
    fun loadedWritesContentIntoDock() {
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenDocument(doc))
        val loaded = ArWorkspaceReducer.reduce(
            opened,
            ArWorkspaceIntent.DocumentReaderLoaded(doc, "# 正文"),
        )
        val reader = loaded.dock.readerDocument
        assertIs<ArDocumentReaderState.Content>(reader)
        assertEquals("# 正文", reader.markdown)
        assertEquals("doc_1", reader.document.docId)
    }

    @Test
    fun staleLoadedDoesNotOverwriteCurrentDocument() {
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenDocument(doc))
        val stale = doc.copy(docId = "doc_old")
        val after = ArWorkspaceReducer.reduce(
            opened,
            ArWorkspaceIntent.DocumentReaderLoaded(stale, "旧正文"),
        )
        val reader = after.dock.readerDocument
        assertIs<ArDocumentReaderState.Loading>(reader)
        assertEquals("doc_1", reader.document.docId)
    }

    @Test
    fun failedWritesErrorIntoDock() {
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenDocument(doc))
        val failed = ArWorkspaceReducer.reduce(
            opened,
            ArWorkspaceIntent.DocumentReaderFailed(doc, "文档已删除/不存在"),
        )
        val reader = failed.dock.readerDocument
        assertIs<ArDocumentReaderState.Error>(reader)
        assertEquals("文档已删除/不存在", reader.message)
    }

    @Test
    fun openArtifactClearsDocumentReader() {
        val opened = ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.OpenDocument(doc))
        val artifact = ArArtifactItem(
            identifier = "art1",
            title = "产物",
            type = "markdown",
            content = "body",
            isCompleted = true,
            lineCount = 1,
            charCount = 4,
        )
        val switched = ArWorkspaceReducer.reduce(opened, ArWorkspaceIntent.OpenArtifact(artifact))
        assertEquals(ArDockTool.READER, switched.dock.tool)
        assertEquals(artifact, switched.dock.readerArtifact)
        assertNull(switched.dock.readerDocument)
    }
}
