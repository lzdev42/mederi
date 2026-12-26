package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_media_viewer_close
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.InkImage
import xyz.emuci.inkcompose.MarkdownView
import xyz.emuci.inkcompose.RenderType
import xyz.mederi.theme.MederiMarkdownConfig
import xyz.mederi.ui.components.ZoomableMedia

/** 模态媒体预览的目标：图片或结构图源码。 */
internal sealed interface ArMediaTarget {
    data class Image(val url: String, val alt: String) : ArMediaTarget
    data class Diagram(val source: String) : ArMediaTarget
}

/**
 * 极简模态媒体浏览器：黑底遮罩 + 居中内容 + 右上关闭，点遮罩或 Esc 关闭。
 *
 * 由 [ArMarkdown] 宿主，点击 Markdown 内的图片 / 结构图时打开。
 */
@Composable
internal fun ArMediaViewerDialog(
    target: ArMediaTarget,
    sessionKey: String?,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.85f))
                .testTag("ar-media-viewer")
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onDismiss() },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                contentAlignment = Alignment.Center,
            ) {
                when (target) {
                    is ArMediaTarget.Image -> ZoomableMedia(Modifier.fillMaxSize()) {
                        InkImage(
                            model = target.url,
                            contentDescription = target.alt.takeIf { it.isNotBlank() },
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.High,
                        )
                    }

                    is ArMediaTarget.Diagram -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        MarkdownView(
                            content = target.source,
                            type = RenderType.MERMAID,
                            modifier = Modifier.fillMaxWidth(),
                            sessionKey = sessionKey,
                            markdownConfig = MederiMarkdownConfig,
                            enableScrollOverride = false,
                        )
                    }
                }
            }

            ArIconButton(
                icon = FeatherIcons.X,
                contentDescription = stringResource(Res.string.ar_media_viewer_close),
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .testTag("ar-media-viewer-close"),
            )
        }
    }
}
