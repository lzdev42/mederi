package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.File
import compose.icons.feathericons.Folder
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_changes_tab
import mederi.app.shared.generated.resources.ar_dock_files_tab
import mederi.app.shared.generated.resources.worktrace_collapse
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Immutable
data class ArDockFile(
    val path: String,
    val content: String,
    val diff: String? = null,
    /** 真实 diff 数据（FileDiff 契约直用）：before/after 渲染时 Myers 直算，优先于 [diff] 字符串。 */
    val before: String? = null,
    val after: String? = null,
)

@Composable
internal fun ArDockFileSidebar(
    dock: ArDockUiState,
    onIntent: (ArWorkspaceIntent) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
) {
    val visibleFiles = remember(dock.snapshot.files, dock.reviewPaths, dock.showChanges) { dock.visibleDockFiles() }
    val changedCount = if (dock.showChanges) visibleFiles.size else dock.snapshot.files.count { it.isChangedDockFile() }
    val selectedPath = visibleFiles.selectedDockFile(dock.selectedPath)?.path
    var expandedFolders by remember(dock.workspaceId) { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(dock.workspaceId, selectedPath) {
        if (selectedPath != null) {
            expandedFolders += generateSequence(selectedPath) { it.substringBeforeLast('/', "").ifEmpty { null } }
                .drop(1).toSet()
        }
    }

    ArSurface(
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(topEnd = 12.dp),
        color = containerColor,
        borderColor = LocalArColors.current.borderSubtle,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(ArDimens.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
        ) {
            Row(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            ) {
                ArChip(
                    text = stringResource(Res.string.ar_dock_files_tab),
                    isActive = !dock.showChanges,
                    onClick = { onIntent(ArWorkspaceIntent.ShowDockChanges(false)) },
                    modifier = Modifier.semantics { selected = !dock.showChanges },
                )
                ArChip(
                    text = stringResource(Res.string.ar_dock_changes_tab, changedCount),
                    isActive = dock.showChanges,
                    onClick = { onIntent(ArWorkspaceIntent.ShowDockChanges(true)) },
                    modifier = Modifier.semantics { selected = dock.showChanges },
                )
            }

            if (visibleFiles.isEmpty()) {
                ArDockEmptyFileView(dock.showChanges, Modifier.fillMaxWidth().weight(1f))
            } else {
                ArDockFileTree(
                    files = visibleFiles,
                    selectedPath = selectedPath,
                    expandedFolders = expandedFolders,
                    onToggleFolder = { folder ->
                        expandedFolders = if (folder in expandedFolders) {
                            expandedFolders - folder
                        } else {
                            expandedFolders + folder
                        }
                    },
                    onSelectFile = { onIntent(ArWorkspaceIntent.SelectDockFile(it)) },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

internal fun ArDockUiState.visibleDockFiles(): List<ArDockFile> {
    val scopedPaths = reviewPaths
    return if (showChanges) {
        snapshot.files.filter { file ->
            file.isChangedDockFile() && (scopedPaths == null || file.path in scopedPaths)
        }
    } else {
        snapshot.files
    }
}

/**
 * 变更文件判定（变更 Tab / Diff 面板 / 侧栏计数共用）：
 * - 真实 diff 数据（[ArDockFile.before] 非空，FileDiff 契约直用，渲染时 Myers 直算）优先；
 * - 或 unified diff 字符串非空（Fake / 旧数据 fallback）。
 */
private fun ArDockFile.isChangedDockFile(): Boolean = before != null || !diff.isNullOrBlank()

internal fun List<ArDockFile>.selectedDockFile(path: String?): ArDockFile? =
    firstOrNull { it.path == path }

@Composable
private fun ArDockFileTree(
    files: List<ArDockFile>,
    selectedPath: String?,
    expandedFolders: Set<String>,
    onToggleFolder: (String) -> Unit,
    onSelectFile: (String) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalArColors.current
    val tree = remember(files) { files.toDockFileTree() }
    val rows = remember(tree, expandedFolders) { tree.visibleRows(expandedFolders) }
    LazyColumn(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
        items(rows, key = { it.node.path }) { (node, depth) ->
            val isSelected = !node.isDirectory && node.path == selectedPath
            val isExpanded = node.path in expandedFolders
            ArSelectableRow(
                isSelected = isSelected,
                onClick = {
                    if (node.isDirectory) onToggleFolder(node.path) else onSelectFile(node.path)
                },
                modifier = Modifier.fillMaxWidth().semantics {
                    if (!node.isDirectory) selected = isSelected
                },
                selectedBg = colors.accentTint,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingSm)
                        .padding(start = ArDimens.SpacingMd * depth.coerceAtMost(8)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                ) {
                    Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                        if (node.isDirectory) {
                            Icon(
                                imageVector = if (isExpanded) FeatherIcons.ChevronDown else FeatherIcons.ChevronRight,
                                contentDescription = stringResource(
                                    if (isExpanded) Res.string.worktrace_collapse else Res.string.worktrace_expand,
                                ),
                                tint = colors.textSecondary,
                            )
                        }
                    }
                    Icon(
                        imageVector = if (node.isDirectory) FeatherIcons.Folder else FeatherIcons.File,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (isSelected) colors.accentStrong else colors.textMuted,
                    )
                    Text(
                        text = node.path.substringAfterLast('/'),
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private class DockFileNode(
    val path: String,
    val isDirectory: Boolean,
    val children: MutableList<DockFileNode> = mutableListOf(),
)

private data class DockFileTreeRow(val node: DockFileNode, val depth: Int)

private fun List<ArDockFile>.toDockFileTree(): List<DockFileNode> {
    val roots = mutableListOf<DockFileNode>()
    val directories = mutableMapOf<String, DockFileNode>()

    fun childrenOf(path: String): MutableList<DockFileNode> {
        if (path.isEmpty()) return roots
        return directories.getOrPut(path) {
            DockFileNode(path, isDirectory = true).also { node ->
                childrenOf(path.substringBeforeLast('/', "")).add(node)
            }
        }.children
    }

    for (file in this) {
        childrenOf(file.path.substringBeforeLast('/', "")).add(DockFileNode(file.path, isDirectory = false))
    }
    return roots
}

private fun List<DockFileNode>.visibleRows(expandedFolders: Set<String>): List<DockFileTreeRow> = buildList {
    val folderFirst = compareByDescending<DockFileNode> { it.isDirectory }.thenBy { it.path.lowercase() }

    fun visit(nodes: List<DockFileNode>, depth: Int) {
        for (node in nodes.sortedWith(folderFirst)) {
            add(DockFileTreeRow(node, depth))
            if (node.isDirectory && node.path in expandedFolders) visit(node.children, depth + 1)
        }
    }

    visit(this@visibleRows, 0)
}
