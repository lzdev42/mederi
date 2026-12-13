package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.copy
import mederi.app.shared.generated.resources.copy_done
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.diff.algorithm.MyersDiffAlgorithm
import xyz.emuci.diff.model.DiffFile
import xyz.emuci.diff.model.DiffLine
import xyz.emuci.diff.parser.UnifiedDiffParser
import xyz.emuci.diff.syntax.DiffSyntaxHighlighter
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.syntax.ast.TokenType
import xyz.emuci.syntax.renderer.CodeBlock
import xyz.emuci.syntax.theme.CodeTheme
import xyz.mederi.ui.aeroui.components.ArMarkdown
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArColors
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.theme.toCodeTheme
import xyz.mederi.util.rememberClipboardCopy

@Composable
internal fun ArDockFilePreview(file: ArDockFile, showChanges: Boolean, modifier: Modifier) {
    val colors = LocalArColors.current
    val language = remember(file.path) { UnifiedDiffParser.detectLanguage(file.path) }
    val readerCodeTheme = remember(colors) { colors.toCodeTheme(backgroundOverride = Color.Transparent) }

    ArSurface(modifier = modifier, color = colors.bgSurfaceStrong) {
        Column(Modifier.fillMaxSize()) {
            SelectionContainer {
                Text(
                    file.path,
                    modifier = Modifier.padding(ArDimens.SpacingMd),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(thickness = ArDimens.BorderThin, color = colors.borderSubtle)
            key(file.path, showChanges) {
                when {
                    showChanges -> {
                        // 真链主路径：before/after Myers 直算（FileDiff 契约数据）
                        // fallback：Fake/旧数据 diff 字符串解析（零行为变化）
                        val diffText = file.diff.orEmpty()
                        val parsedDiff = when {
                            file.before != null -> remember(file.before, file.after, language) {
                                MyersDiffAlgorithm.computeDiff(
                                    oldText = file.before ?: "",
                                    newText = file.after ?: "",
                                    filePath = file.path,
                                )
                            }
                            else -> remember(diffText, language) {
                                UnifiedDiffParser.parse(diffText).firstOrNull()?.let { parsed ->
                                    if (language != null) parsed.copy(language = language) else parsed
                                }
                            }
                        }
                        when {
                            parsedDiff != null -> ArReaderDiffView(
                                diff = parsedDiff,
                                rawDiff = diffText,
                                language = language.orEmpty(),
                                colors = colors,
                                codeTheme = readerCodeTheme,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            diffText.isBlank() -> ArDockEmptyFileView(
                                showChanges = true,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                            )
                            else -> Box(
                                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                            ) {
                                CodeBlock(
                                    code = diffText,
                                    language = "diff",
                                    theme = readerCodeTheme,
                                    showLineNumbers = false,
                                    showCopyButton = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    language == "markdown" -> {
                        // enableScrollOverride=true → InkCompose 内部 LazyColumn 虚拟化，重测成本 O(可见块数)
                        Box(
                            Modifier.fillMaxWidth().weight(1f)
                                .padding(ArDimens.SpacingMd),
                        ) {
                            ArMarkdown(
                                content = file.content,
                                style = RenderStyle.Document,
                                sessionKey = file.path,
                                enableScrollOverride = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    else -> {
                        SelectionContainer(Modifier.fillMaxWidth().weight(1f)) {
                            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                CodeBlock(
                                    code = file.content,
                                    language = language.orEmpty(),
                                    theme = readerCodeTheme,
                                    showLineNumbers = true,
                                    showCopyButton = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArReaderDiffView(
    diff: DiffFile,
    rawDiff: String,
    language: String,
    colors: ArColors,
    codeTheme: CodeTheme,
    modifier: Modifier = Modifier,
) {
    val lines = remember(diff) { diff.hunks.flatMap { it.lines } }
    if (lines.isEmpty()) {
        ArDockEmptyFileView(showChanges = true, modifier = modifier)
        return
    }
    val copyToClipboard = rememberClipboardCopy()
    var copied by remember(rawDiff) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    val lineHeight = 20.sp
    val lineHeightDp = with(LocalDensity.current) { lineHeight.toDp() }
    val lineNumberStyle = remember(codeTheme) {
        TextStyle(
            color = codeTheme.colorFor(TokenType.COMMENT).copy(alpha = 0.5f),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = lineHeight,
            textAlign = TextAlign.End,
        )
    }
    val codeTextStyle = remember(codeTheme) {
        TextStyle(
            color = codeTheme.colorFor(TokenType.PLAIN),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = lineHeight,
        )
    }

    Column(modifier = modifier) {
        if (language.isNotBlank() || rawDiff.isNotBlank()) {
            DisableSelection {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = language,
                        color = codeTheme.colorFor(TokenType.COMMENT),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(4.dp),
                    )
                    Text(
                        text = if (copied) "✓ ${stringResource(Res.string.copy_done)}" else stringResource(Res.string.copy),
                        color = codeTheme.colorFor(TokenType.FUNCTION).copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .padding(4.dp)
                            .clickable {
                                copyToClipboard(rawDiff)
                                copied = true
                            },
                    )
                }
            }
        }
        SelectionContainer(Modifier.fillMaxWidth().weight(1f)) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            ) {
                Column(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .widthIn(min = maxWidth)
                        .width(IntrinsicSize.Max)
                        .padding(vertical = 8.dp),
                ) {
                    lines.forEach { diffLine ->
                        val (lineNoText, rowBg) = when (diffLine) {
                            is DiffLine.Unchanged -> diffLine.newLineNo.toString() to Color.Transparent
                            is DiffLine.Added -> "+${diffLine.newLineNo}" to colors.diffAddedBg
                            is DiffLine.Deleted -> "-${diffLine.oldLineNo}" to colors.diffRemovedBg
                        }
                        val highlighted = remember(diffLine.content, language, codeTheme) {
                            DiffSyntaxHighlighter.highlightLine(diffLine.content, language, codeTheme)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().height(lineHeightDp).background(rowBg),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DisableSelection {
                                BasicText(
                                    text = lineNoText,
                                    style = lineNumberStyle,
                                    modifier = Modifier.width(40.dp).padding(end = 8.dp),
                                    maxLines = 1,
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(lineHeightDp)
                                        .background(codeTheme.colorFor(TokenType.COMMENT).copy(alpha = 0.3f)),
                                )
                            }
                            BasicText(
                                text = highlighted,
                                style = codeTextStyle,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
