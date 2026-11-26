package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.Edit2
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Plus
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_cancel
import mederi.app.shared.generated.resources.ar_common_close
import mederi.app.shared.generated.resources.ar_common_done
import mederi.app.shared.generated.resources.ar_popup_workspace_desc
import mederi.app.shared.generated.resources.ar_popup_workspace_eyebrow
import mederi.app.shared.generated.resources.ar_popup_workspace_title
import mederi.app.shared.generated.resources.ar_workspace_create_submit
import mederi.app.shared.generated.resources.ar_workspace_create_title
import mederi.app.shared.generated.resources.ar_workspace_delete
import mederi.app.shared.generated.resources.ar_workspace_dir_placeholder
import mederi.app.shared.generated.resources.ar_workspace_name_placeholder
import mederi.app.shared.generated.resources.ar_workspace_rename
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 工作区选择与管理模态弹窗
 */
@Composable
fun ArWorkspaceModal(
    isOpen: Boolean,
    workspaces: List<ArWorkspaceItem>,
    currentWorkspaceId: String,
    onSelectWorkspace: (ArWorkspaceItem) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onCreateWorkspace: (name: String, directory: String) -> Unit = { _, _ -> },
    onRenameWorkspace: (workspaceId: String, name: String) -> Unit = { _, _ -> },
    onDeleteWorkspace: (workspaceId: String) -> Unit = {},
) {
    val colors = LocalArColors.current

    if (!isOpen) return

    var showCreateForm by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newDir by remember { mutableStateOf("") }
    var renamingId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.72f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = ArDimens.ModalMaxWidth)
                .fillMaxWidth(0.9f)
                .clip(RoundedCornerShape(ArDimens.RadiusModal))
                .background(colors.bgSurfaceStrong)
                .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(ArDimens.RadiusModal))
                .clickable(enabled = false) {}
                .padding(ArDimens.SpacingXxl)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_popup_workspace_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_common_close),
                        size = 26.dp
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.ar_popup_workspace_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(Res.string.ar_popup_workspace_desc),
                            fontSize = 11.5.sp,
                            color = colors.textSecondary
                        )
                    }
                    ArButton(
                        text = stringResource(Res.string.ar_workspace_create_title),
                        leadingIcon = FeatherIcons.Plus,
                        variant = ArButtonVariant.OUTLINE,
                        onClick = { showCreateForm = !showCreateForm },
                    )
                }

                if (showCreateForm) {
                    Spacer(Modifier.height(12.dp))
                    ArSurface(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.bgSubtle,
                        borderColor = colors.borderSubtle,
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ArModalTextField(
                                value = newName,
                                onValueChange = { newName = it },
                                placeholder = stringResource(Res.string.ar_workspace_name_placeholder),
                            )
                            ArModalTextField(
                                value = newDir,
                                onValueChange = { newDir = it },
                                placeholder = stringResource(Res.string.ar_workspace_dir_placeholder),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                ArButton(
                                    text = stringResource(Res.string.ar_common_cancel),
                                    variant = ArButtonVariant.GHOST,
                                    onClick = {
                                        showCreateForm = false
                                        newName = ""
                                        newDir = ""
                                    },
                                )
                                ArButton(
                                    text = stringResource(Res.string.ar_workspace_create_submit),
                                    enabled = newName.isNotBlank() && newDir.isNotBlank(),
                                    onClick = {
                                        onCreateWorkspace(newName.trim(), newDir.trim())
                                        showCreateForm = false
                                        newName = ""
                                        newDir = ""
                                    },
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(workspaces, key = { it.id }) { ws ->
                        val isSelected = ws.id == currentWorkspaceId
                        val isRenaming = renamingId == ws.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) colors.bgHover else colors.bgSubtle)
                                .border(
                                    ArDimens.BorderThin,
                                    if (isSelected) colors.accent.copy(alpha = 0.5f) else colors.borderSubtle,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable(enabled = !isRenaming) {
                                    onSelectWorkspace(ws)
                                    onClose()
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = FeatherIcons.Folder,
                                contentDescription = null,
                                tint = if (isSelected) colors.accentStrong else colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                if (isRenaming) {
                                    ArModalTextField(
                                        value = renameDraft,
                                        onValueChange = { renameDraft = it },
                                        placeholder = stringResource(Res.string.ar_workspace_name_placeholder),
                                    )
                                } else {
                                    Text(
                                        text = ws.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = ws.path,
                                    fontSize = 10.sp,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isRenaming) {
                                ArIconButton(
                                    icon = FeatherIcons.Check,
                                    onClick = {
                                        if (renameDraft.isNotBlank()) {
                                            onRenameWorkspace(ws.id, renameDraft.trim())
                                        }
                                        renamingId = null
                                    },
                                    contentDescription = stringResource(Res.string.ar_common_done),
                                    size = 24.dp,
                                )
                                ArIconButton(
                                    icon = FeatherIcons.X,
                                    onClick = { renamingId = null },
                                    contentDescription = stringResource(Res.string.ar_common_cancel),
                                    size = 24.dp,
                                )
                            } else {
                                ArIconButton(
                                    icon = FeatherIcons.Edit2,
                                    onClick = {
                                        renamingId = ws.id
                                        renameDraft = ws.name
                                    },
                                    contentDescription = stringResource(Res.string.ar_workspace_rename),
                                    size = 24.dp,
                                )
                                if (workspaces.size > 1) {
                                    ArIconButton(
                                        icon = FeatherIcons.Trash2,
                                        onClick = { onDeleteWorkspace(ws.id) },
                                        contentDescription = stringResource(Res.string.ar_workspace_delete),
                                        size = 24.dp,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = FeatherIcons.Check,
                                        contentDescription = null,
                                        tint = colors.accentStrong,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ArButton(
                        text = stringResource(Res.string.ar_common_done),
                        onClick = onClose,
                        variant = ArButtonVariant.PRIMARY
                    )
                }
            }
        }
    }
}

@Composable
private fun ArModalTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.bgInput)
            .border(ArDimens.BorderThin, colors.borderStrong, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, fontSize = 12.sp, color = colors.textMuted)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = 12.sp, color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accentStrong),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
