package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_reader_error_title
import mederi.app.shared.generated.resources.ar_reader_loading
import mederi.app.shared.generated.resources.ar_reader_retry
import org.jetbrains.compose.resources.stringResource
import xyz.emuci.inkcompose.RenderStyle
import xyz.emuci.inkcompose.SelectionMenuAction
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 唯一阅读渲染实现：加载 / 失败重试 / 空态 / 正文的文档样式 Markdown（含复制菜单）。
 *
 * 所有阅读外壳（对话侧停靠阅读器、后续独立阅读外壳）只能调用本组件；
 * 外壳只负责容器、标题与专属动作，禁止在别处再写一套 ArMarkdown(style = Document) 阅读分支。
 * [trailingAction] 供外壳注入自己的动作（如关闭 / 打开执行会话），错误态出现在重试按钮之后。
 */
@Composable
internal fun ArReaderContent(
    markdown: String?,
    loading: Boolean = false,
    error: String? = null,
    errorTitle: String? = null,
    onRetry: (() -> Unit)? = null,
    contentKey: Any? = null,
    emptyText: String? = null,
    modifier: Modifier = Modifier,
    trailingAction: @Composable (() -> Unit)? = null,
    loadingText: String = stringResource(Res.string.ar_reader_loading),
    retryText: String = stringResource(Res.string.ar_reader_retry),
) {
    val colors = LocalArColors.current
    Box(modifier.fillMaxSize().testTag("ar-reader-content")) {
        when {
            loading -> Box(
                Modifier.fillMaxSize().testTag("ar-reader-loading"),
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
                    Text(loadingText, color = colors.textSecondary, fontSize = 12.sp)
                }
            }

            error != null -> Column(
                Modifier.fillMaxSize().testTag("ar-reader-error"),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            ) {
                Text(
                    text = errorTitle ?: stringResource(Res.string.ar_reader_error_title),
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (error.isNotBlank()) {
                    Text(text = error, color = colors.textSecondary, fontSize = 11.sp)
                }
                if (onRetry != null) {
                    ArButton(
                        onClick = onRetry,
                        modifier = Modifier.testTag("ar-reader-retry"),
                        variant = ArButtonVariant.OUTLINE,
                        text = retryText,
                    )
                }
                trailingAction?.invoke()
            }

            markdown == null -> {
                if (!emptyText.isNullOrBlank()) {
                    Text(emptyText, color = colors.textMuted, fontSize = 12.sp)
                }
            }

            else -> Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).padding(ArDimens.SpacingMd)) {
                    ArMarkdown(
                        content = markdown,
                        style = RenderStyle.Document,
                        sessionKey = contentKey?.toString(),
                        enableScrollOverride = true,
                        selectionMenuActions = listOf(SelectionMenuAction.Copy),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                // 正文加载成功时也要展示外壳专属动作（如「打开执行会话」），此前只在错误态出现。
                trailingAction?.invoke()
            }
        }
    }
}
