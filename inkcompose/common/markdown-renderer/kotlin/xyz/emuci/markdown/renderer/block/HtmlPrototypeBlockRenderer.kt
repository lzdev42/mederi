package xyz.emuci.markdown.renderer.block

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.emuci.inkcompose.LocalSessionKey
import xyz.emuci.markdown.parser.ast.HtmlPrototypeBlock
import xyz.emuci.markdown.renderer.LocalMarkdownTheme
import xyz.emuci.markdown.renderer.internal.core.identity.RenderIdentity
import xyz.emuci.markdown.renderer.internal.core.model.HtmlPrototypeWidgetModel
import xyz.emuci.markdown.renderer.internal.util.parseDimensionDp

/** 左右沟槽宽度：沟槽属于对话滚动区域，鼠标在此滚动 = 滚动对话（不拦截滚轮事件）。 */
private val HTML_PROTOTYPE_GUTTER: Dp = 24.dp

/** 原型内容区最大宽度：不满铺对话列，超出宽度的空间留给居中留白与沟槽。 */
private val HTML_PROTOTYPE_MAX_WIDTH: Dp = 720.dp

/** 无显式 height 时的默认容器高度（DOM 无固有高度，不能无界测量）。 */
private val DEFAULT_HTML_PROTOTYPE_HEIGHT: Dp = 420.dp

private const val HTML_PROTOTYPE_TEST_TAG = "ink-html-prototype"

/**
 * HTML 原型块渲染器：布局外壳（限宽+边框+左右沟槽+固定高度）+ 平台视图接缝。
 *
 * 左右沟槽是 PRD 的核心交互语义：webview 不满铺对话列，沟槽属于对话滚动区，
 * 用户永远可以在沟槽上滚动对话（不解决滚轮事件穿透，沟槽就是通路）。
 */
@Composable
internal fun HtmlPrototypeBlockRenderer(
    node: HtmlPrototypeBlock,
    modifier: Modifier = Modifier,
) {
    val h = parseDimensionDp(node.height) ?: DEFAULT_HTML_PROTOTYPE_HEIGHT
    RenderHtmlPrototypeWidgetModel(
        model = HtmlPrototypeWidgetModel(
            identity = RenderIdentity(
                stableId = node.stableKey.toLong(),
                contentRevision = node.contentHash,
                layoutRevision = node.contentHash,
                paintRevision = 0L,
            ),
            html = node.literal,
            sourceFile = node.sourceFile,
            heightDp = h,
        ),
        modifier = modifier,
    )
}

@Composable
internal fun RenderHtmlPrototypeWidgetModel(
    model: HtmlPrototypeWidgetModel,
    modifier: Modifier = Modifier,
) {
    val theme = LocalMarkdownTheme.current
    val shellHeight = model.heightDp ?: DEFAULT_HTML_PROTOTYPE_HEIGHT
    val cornerShape = RoundedCornerShape(theme.codeBlockCornerRadius)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(HTML_PROTOTYPE_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(modifier = Modifier.width(HTML_PROTOTYPE_GUTTER))
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = HTML_PROTOTYPE_MAX_WIDTH)
                    .height(shellHeight)
                    .clip(cornerShape)
                    .border(
                        width = 1.dp,
                        color = theme.dividerColor,
                        shape = cornerShape,
                    ),
            ) {
                HtmlPrototypeBlockView(
                    html = model.html,
                    sourceFile = model.sourceFile,
                    sessionKey = LocalSessionKey.current,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(modifier = Modifier.width(HTML_PROTOTYPE_GUTTER))
    }
}
