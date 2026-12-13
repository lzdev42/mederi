package xyz.emuci.markdown.renderer.block

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.emuci.diagram.DiagramBlockView
import xyz.emuci.diagram.MermaidSourceDetector
import xyz.emuci.diagram.DiagramCodeFallback
import xyz.emuci.markdown.renderer.DiagramHostRoute
import xyz.emuci.markdown.renderer.LocalDiagramHostRegistry
import xyz.emuci.markdown.renderer.LocalIsStreaming
import xyz.emuci.markdown.renderer.LocalOnDiagramClick
import xyz.emuci.markdown.parser.ast.DiagramBlock
import xyz.emuci.markdown.renderer.LocalMarkdownTheme
import xyz.emuci.inkcompose.LocalSessionKey
import xyz.emuci.markdown.renderer.internal.core.identity.renderIdentityFromText
import xyz.emuci.markdown.renderer.internal.core.identity.renderIdentityFromValues
import xyz.emuci.markdown.renderer.internal.core.model.DiagramBlockWidgetModel
import xyz.emuci.markdown.renderer.internal.selection.plainTextClipEntry
import xyz.emuci.syntax.i18n.Strings

/**
 * 图表块渲染器。
 *
 * 路由由 [MermaidSourceDetector] 三态检测驱动：Diagram → [DiagramBlockView]
 * （xyz.emuci.diagram 域的 expect/actual，全平台 mermaid Web 渲染）；
 * Pending / Fallback → [DiagramCodeFallback] 源码展示，避免丢失原始内容。
 */
@Composable
internal fun DiagramBlockRenderer(
    node: DiagramBlock,
    modifier: Modifier = Modifier,
) {
    RenderDiagramBlockWidgetModel(
        model = DiagramBlockWidgetModel(
            identity = xyz.emuci.markdown.renderer.internal.core.identity.RenderIdentity(
                stableId = node.stableKey.toLong(),
                contentRevision = node.contentHash,
                layoutRevision = node.contentHash,
                paintRevision = 0L,
            ),
            hostKey = renderIdentityFromValues(
                renderIdentityFromText("DiagramHost"),
                renderIdentityFromText(node.diagramType.lowercase()),
                node.lineRange.startLine.toLong(),
            ),
            diagramType = node.diagramType,
            code = node.literal,
        ),
        modifier = modifier,
    )
}

@Composable
internal fun RenderDiagramBlockWidgetModel(
    model: DiagramBlockWidgetModel,
    modifier: Modifier = Modifier,
) {
    val theme = LocalMarkdownTheme.current
    val isStreaming = LocalIsStreaming.current
    val hostRegistry = LocalDiagramHostRegistry.current
    val interactionSource = remember { MutableInteractionSource() }
    val diagramBackground = theme.diagramTheme.colors.canvas
    val code = model.code.trimEnd('\n')
    val diagramType = model.diagramType.lowercase()
    val detection = remember(code, diagramType) {
        MermaidSourceDetector.detect(
            source = code,
            hint = diagramType,
        )
    }
    val typeName = remember(model.diagramType) {
        model.diagramType.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase() else it.toString()
        }
    }
    val hostKey = model.hostKey
    val currentSessionId = LocalSessionKey.current
    val effectiveSessionKey = if (!currentSessionId.isNullOrBlank()) {
        currentSessionId
    } else {
        hostKey
    }
    val route = hostRegistry.route(
        hostKey = hostKey,
        detectedDiagram = detection.shouldRouteToDiagram,
        hasCode = code.isNotBlank(),
        isStreaming = isStreaming,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(theme.codeBlockCornerRadius))
            .background(diagramBackground)
            .padding(theme.codeBlockPadding),
    ) {
        when (route) {
            DiagramHostRoute.Diagram -> {
                val onDiagramClick = LocalOnDiagramClick.current
                val expanded = hostRegistry.isCodeExpanded(hostKey)
                val clipboard = LocalClipboard.current
                val scope = rememberCoroutineScope()
                var copied by remember(hostKey) { mutableStateOf(false) }
                LaunchedEffect(copied) {
                    if (copied) {
                        delay(1500)
                        copied = false
                    }
                }
                val diagramView: @Composable () -> Unit = {
                    DiagramBlockView(
                        source = code,
                        theme = theme.diagramTheme,
                        languageHint = diagramType,
                        sessionKey = effectiveSessionKey,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { size ->
                                if (size.height > 0) {
                                    hostRegistry.recordHeightPx(hostKey, size.height.toFloat())
                                }
                            },
                    )
                }
                Column(Modifier.fillMaxWidth()) {
                    if (!isStreaming && code.isNotBlank()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = if (expanded) 6.dp else 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier
                                    .weight(1f)
                                    .testTag("ink-diagram-bar")
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { hostRegistry.setCodeExpanded(hostKey, !expanded) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (expanded) "▾" else "▸",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    typeName,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                if (copied) "✓ " + Strings.copied() else Strings.copy(),
                                Modifier
                                    .testTag("ink-diagram-copy")
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            clipboard.setClipEntry(plainTextClipEntry(code))
                                        }
                                        copied = true
                                    }
                                    .padding(4.dp),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (expanded) {
                            Text(
                                code,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = 4.dp)
                                    .testTag("ink-diagram-code"),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (onDiagramClick != null) {
                        Box(
                            Modifier
                                .testTag("ink-diagram-click")
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) { onDiagramClick(code) },
                        ) {
                            diagramView()
                        }
                    } else {
                        diagramView()
                    }
                }
            }

            DiagramHostRoute.Pending -> {
                if (code.isBlank()) {
                    Spacer(modifier = Modifier.fillMaxWidth())
                } else {
                    DiagramCodeFallback(
                        code = code,
                        typeName = typeName,
                        modifier = Modifier.fillMaxWidth(),
                        decorate = false,
                    )
                }
            }

            DiagramHostRoute.Fallback -> {
                DiagramCodeFallback(
                    code = code,
                    typeName = typeName,
                    modifier = Modifier.fillMaxWidth(),
                    decorate = false,
                )
            }
        }
    }
}
