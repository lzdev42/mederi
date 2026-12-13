package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Trash2
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_doc_delete
import mederi.app.shared.generated.resources.ar_doc_drawer_eyebrow
import mederi.app.shared.generated.resources.ar_doc_revision_history
import mederi.app.shared.generated.resources.ar_doc_revision_note_placeholder
import mederi.app.shared.generated.resources.ar_doc_revision_save
import mederi.app.shared.generated.resources.ar_doc_spec_appendix
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer

/**
 * Aero UI 项目文档详情抽屉（对齐 mederi.html 原型 docDrawer）
 *
 * 展示「最新正文 + 版本修订信息」组装结果：
 * - 顶栏（分类徽标 / 删除 / 关闭）固定，徽标元数据、正文、修订区整体单列滚动（ArMarkdown 以自然高度渲染，由本容器承载滚动）；
 * - 修订记录区：逐条倒序渲染 [ArDocumentItem.versions]（最新在上），versions 为空则整区不渲染（防御）；
 * - 修订编辑区：正文编辑 + 修订说明（必填），二者均非空才启用保存；经 [onReviseDocument] 透传，
 *   成功后由上游 documents 流回流推进 currentVersion，本抽屉本地草稿随之显式清空；
 * - 附录区：仅 [ArDocumentItem.specAppendix] 非空时渲染（单份存储、展示期拼接，次级排版）。
 */
@Composable
fun ArDocDrawer(
    document: ArDocumentItem?,
    onClose: () -> Unit,
    onDelete: (ArDocumentItem) -> Unit = {},
    onReviseDocument: (docId: String, content: String, revisionNote: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    if (document == null) return
    val doc = document

    // 本地编辑态以稳定列表键 doc.id 为 remember 键：切换文档重置；同一文档在途输入不被上游版本推进打断。
    // 保存成功后 versions 投影回流、currentVersion 推进，LaunchedEffect 显式清空草稿并同步最新正文（双保险）。
    var editContent by remember(doc.id) { mutableStateOf(doc.content) }
    var editNote by remember(doc.id) { mutableStateOf("") }
    LaunchedEffect(doc.id, doc.currentVersion) {
        editContent = doc.content
        editNote = ""
    }

    ArResizableDrawer(
        visible = true,
        onClose = onClose,
        side = ArDrawerSide.END,
        initialWidth = ArDimens.DocDrawerWidth,
        widthKey = "ar-doc-drawer",
        scrim = true,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
                // 抽屉顶栏（固定，关闭按钮始终可达）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(Res.string.ar_doc_drawer_eyebrow),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted,
                        letterSpacing = 1.sp
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        ArIconButton(
                            icon = FeatherIcons.Trash2,
                            onClick = { onDelete(doc) },
                            contentDescription = stringResource(Res.string.ar_doc_delete),
                            tint = colors.textMuted,
                            size = 26.dp
                        )
                        ArIconButton(
                            icon = FeatherIcons.X,
                            onClick = onClose,
                            size = 26.dp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // 可滚动主体（顶栏之外单列滚动；正文 ArMarkdown 以自然高度渲染，超长内容由此容器滚动）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    // 标签与元数据
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ArBadge(text = doc.category.label)
                        Text(
                            text = "${doc.author} · ${doc.time}",
                            fontSize = 11.sp,
                            color = colors.textMuted
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // 文档标题
                    Text(
                        text = doc.title,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        lineHeight = 24.sp
                    )

                    if (doc.description.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = doc.description,
                            fontSize = 11.5.sp,
                            color = colors.textSecondary,
                            lineHeight = 17.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 文档 Markdown 正文（最新正文，自然高度，随主体滚动）
                    ArMarkdown(
                        content = doc.content,
                        style = RenderStyle.Document,
                        enableScrollOverride = false
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                    Spacer(modifier = Modifier.height(14.dp))

                    // 修订记录区（倒序，最新在上；versions 为空则整区不渲染）
                    if (doc.versions.isNotEmpty()) {
                        Text(
                            text = stringResource(Res.string.ar_doc_revision_history),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        doc.versions.asReversed().forEachIndexed { index, revision ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "v${revision.version} · ${revision.author} · ${revision.time}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary
                                )
                                if (revision.note.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = revision.note,
                                        fontSize = 10.5.sp,
                                        color = colors.textSecondary,
                                        lineHeight = 15.sp
                                    )
                                }
                                if (index != doc.versions.lastIndex) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // 修订编辑区（正文编辑 + 修订说明必填；二者均非空才启用保存，经 onReviseDocument 透传）
                    OutlinedTextField(
                        value = editContent,
                        onValueChange = { editContent = it },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = TextStyle(
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                            lineHeight = 18.sp
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = editNote,
                        onValueChange = { editNote = it },
                        placeholder = {
                            Text(stringResource(Res.string.ar_doc_revision_note_placeholder), fontSize = 12.sp)
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            unfocusedBorderColor = colors.borderSubtle
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ArButton(
                        text = stringResource(Res.string.ar_doc_revision_save),
                        variant = ArButtonVariant.PRIMARY,
                        enabled = editContent.isNotBlank() && editNote.isNotBlank(),
                        onClick = { onReviseDocument(doc.docId, editContent, editNote) }
                    )

                    // 附录区（仅 specAppendix 非空时渲染：单份存储、展示期拼接，次级排版）
                    if (doc.specAppendix.isNotBlank()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(Res.string.ar_doc_spec_appendix),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = doc.specAppendix,
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
    }
}
