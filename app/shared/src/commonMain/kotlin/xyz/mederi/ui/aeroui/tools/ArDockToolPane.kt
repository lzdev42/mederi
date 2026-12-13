package xyz.mederi.ui.aeroui.tools

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Copy
import compose.icons.feathericons.File
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_browser
import mederi.app.shared.generated.resources.ar_dock_close_tool
import mederi.app.shared.generated.resources.ar_dock_diff_view
import mederi.app.shared.generated.resources.ar_dock_file_view
import mederi.app.shared.generated.resources.ar_dock_reader
import mederi.app.shared.generated.resources.dock_copy_full
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.mederi.ui.aeroui.ArArtifactItem
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.mvi.ArDocumentReaderState
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.components.atoms.CopyFeedbackScope
import xyz.mederi.ui.components.atoms.rememberCopyFeedback

private sealed interface ArDockPaneContent {
    data class File(val path: String?, val diff: Boolean) : ArDockPaneContent
    data object Browser : ArDockPaneContent
    data object Reader : ArDockPaneContent
}

@Composable
internal fun ArDockToolPane(
    dock: ArDockUiState,
    reducedMotion: Boolean,
    onIntent: (ArWorkspaceIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visibleFiles = remember(dock.snapshot.files, dock.reviewPaths, dock.showChanges) {
        dock.visibleDockFiles()
    }
    val activeDiffFile = if (dock.tool == ArDockTool.FILES && dock.showChanges) {
        visibleFiles.selectedDockFile(dock.selectedPath) ?: visibleFiles.firstOrNull()
    } else {
        null
    }
    val content = when (dock.tool) {
        ArDockTool.FILES -> {
            val resolvedPath = if (dock.showChanges) {
                activeDiffFile?.path
            } else {
                visibleFiles.selectedDockFile(dock.selectedPath)?.path
            }
            ArDockPaneContent.File(resolvedPath, dock.showChanges)
        }
        ArDockTool.BROWSER -> ArDockPaneContent.Browser
        ArDockTool.READER -> ArDockPaneContent.Reader
        null -> return
    }
    val colors = LocalArColors.current
    val documentState = dock.readerDocument
    val readerArtifact = dock.readerArtifact
    val readerText: String? = when {
        documentState is ArDocumentReaderState.Content -> documentState.markdown
        readerArtifact != null -> readerArtifact.content
        else -> null
    }
    val copyFeedback = rememberCopyFeedback()
    val title = when (content) {
        ArDockPaneContent.Browser -> Res.string.ar_dock_browser
        ArDockPaneContent.Reader -> Res.string.ar_dock_reader
        is ArDockPaneContent.File -> if (content.diff) Res.string.ar_dock_diff_view else Res.string.ar_dock_file_view
    }
    ArSurface(modifier, color = colors.bgSurfaceStrong) {
        Column(
            modifier = Modifier.fillMaxSize().padding(ArDimens.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(title),
                    modifier = Modifier.weight(1f),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (content is ArDockPaneContent.Reader && !readerText.isNullOrBlank()) {
                    val copyText = readerText
                    CopyFeedbackScope(copyFeedback) { copied ->
                        ArIconButton(
                            icon = if (copied) FeatherIcons.Check else FeatherIcons.Copy,
                            contentDescription = stringResource(Res.string.dock_copy_full),
                            onClick = { copyFeedback.copy(copyText) },
                            tint = if (copied) colors.accentStrong else colors.textMuted,
                            modifier = Modifier.testTag("ar-dock-reader-copy"),
                        )
                    }
                }
                ArIconButton(
                    icon = FeatherIcons.X,
                    contentDescription = stringResource(Res.string.ar_dock_close_tool),
                    onClick = { onIntent(ArWorkspaceIntent.CloseDockTool) },
                )
            }
            if (content is ArDockPaneContent.File && content.diff && visibleFiles.size > 1) {
                ArDockDiffTabs(
                    files = visibleFiles,
                    selectedPath = content.path,
                    onSelect = { onIntent(ArWorkspaceIntent.SelectDockFile(it)) },
                )
            }
            Crossfade(
                targetState = content,
                modifier = Modifier.fillMaxWidth().weight(1f),
                animationSpec = if (reducedMotion) snap() else tween(180),
                label = "dock tool content",
            ) { shown ->
                when (shown) {
                    ArDockPaneContent.Browser -> ArDockBrowser(
                        page = dock.snapshot.browser,
                        onNavigate = { onIntent(ArWorkspaceIntent.NavigateDockBrowser(it)) },
                        onBack = { onIntent(ArWorkspaceIntent.BackDockBrowser) },
                        onForward = { onIntent(ArWorkspaceIntent.ForwardDockBrowser) },
                        onReload = { onIntent(ArWorkspaceIntent.ReloadDockBrowser) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    is ArDockPaneContent.File -> {
                        val file = dock.snapshot.files.firstOrNull { it.path == shown.path }
                        if (file == null) {
                            ArDockEmptyFileView(shown.diff, Modifier.fillMaxSize())
                        } else {
                            ArDockFilePreview(file, shown.diff, Modifier.fillMaxSize())
                        }
                    }
                    ArDockPaneContent.Reader -> ArDocumentReaderPane(
                        documentState = dock.readerDocument,
                        artifact = dock.readerArtifact,
                        onRetry = { onIntent(ArWorkspaceIntent.OpenDocument(it)) },
                        onClose = { onIntent(ArWorkspaceIntent.CloseDockTool) },
                    )
                }
            }
        }
    }
}

/** READER 内容：项目文档三态优先，未打开项目文档时兼容既有流式 artifact 阅读器。 */
@Composable
private fun ArDocumentReaderPane(
    documentState: ArDocumentReaderState?,
    artifact: ArArtifactItem?,
    onRetry: (ArDocumentRef) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalArColors.current
    when (val state = documentState) {
        null -> ArArtifactReaderView(artifact)
        is ArDocumentReaderState.Loading -> Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 1.5.dp,
                    color = colors.accentStrong,
                )
                Text("正在加载文档…", color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        is ArDocumentReaderState.Error -> Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            val isMissing = state.message == "文档已删除/不存在"
            Text(
                text = if (isMissing) "文档已删除/不存在" else "文档加载失败",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            val detail = state.message.removePrefix("文档加载失败：").trim()
            if (!isMissing && detail.isNotBlank()) {
                Text(text = detail, color = colors.textSecondary, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm)) {
                ArButton(onClick = { onRetry(state.document) }, variant = ArButtonVariant.OUTLINE, text = "重新打开")
                ArButton(onClick = onClose, variant = ArButtonVariant.GHOST, text = "关闭")
            }
        }
        is ArDocumentReaderState.Content -> Box(
            Modifier.fillMaxSize().padding(ArDimens.SpacingMd),
        ) {
            ArMarkdown(
                content = state.markdown,
                style = RenderStyle.Document,
                sessionKey = state.document.docId,
                enableScrollOverride = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 文档产物阅读器：null 走空态，非 null 用文档样式渲染 markdown（与 ArDockFilePreview markdown 分支同款用法）。
 * enableScrollOverride=true → InkCompose 内部 LazyColumn 虚拟化，重测成本 O(可见块数)；padding 留在外层 Box。 */
@Composable
private fun ArArtifactReaderView(artifact: ArArtifactItem?) {
    if (artifact == null) {
        ArDockEmptyFileView(showChanges = false, modifier = Modifier.fillMaxSize())
        return
    }
    Box(
        Modifier.fillMaxSize()
            .padding(ArDimens.SpacingMd),
    ) {
        ArMarkdown(
            content = artifact.content,
            style = RenderStyle.Document,
            sessionKey = artifact.identifier,
            enableScrollOverride = true,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ArDockDiffTabs(
    files: List<ArDockFile>,
    selectedPath: String?,
    onSelect: (String) -> Unit,
) {
    val nameCounts = remember(files) { files.groupingBy { it.path.substringAfterLast('/') }.eachCount() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
    ) {
        files.forEach { file ->
            key(file.path) {
                val fileName = file.path.substringAfterLast('/')
                val label = if ((nameCounts[fileName] ?: 0) > 1) file.path else fileName
                val isSelected = file.path == selectedPath
                ArChip(
                    text = label,
                    leadingIcon = FeatherIcons.File,
                    isActive = isSelected,
                    isAccent = isSelected,
                    onClick = { onSelect(file.path) },
                    modifier = Modifier.semantics { selected = isSelected },
                )
            }
        }
    }
}
