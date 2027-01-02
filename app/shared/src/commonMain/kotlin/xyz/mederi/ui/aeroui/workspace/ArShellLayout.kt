package xyz.mederi.ui.aeroui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 手风琴与对话列之间保底间距：只在留白 ≥ 手风琴宽 + 该值时手风琴才显示。 */
val ArShellAccordionGap: Dp = 10.dp

private val ArAccordionSlideSpec: FiniteAnimationSpec<IntOffset> = spring(
    stiffness = Spring.StiffnessMediumLow,
    dampingRatio = Spring.DampingRatioNoBouncy,
)

/**
 * 对话列的下限宽（加宽前的固定列宽）。
 * 窗口宽到能同时放下「最宽对话列 + 两侧手风琴留白」时对话列取最大宽；
 * 放不下时优先保左栏留白、把列缩到刚好给留白让位的宽度，但缩到这个下限为止——
 * 再窄的窗口左栏本来就自动隐藏，对话列直接取最大宽。
 */
val ArShellMinConversationWidth: Dp = 700.dp

/** 三层外壳的几何结果（窗口坐标系，单位 dp）。 */
@Immutable
data class ArShellGeometry(
    /** 内容容器左缘（= 左侧显式边栏宽，文件边栏占位时 > 0）。 */
    val contentLeft: Dp,
    /** 内容容器宽 = 窗口宽 − 左侧显式边栏 − 右侧弹出容器。 */
    val contentWidth: Dp,
    /** 对话列宽 = min(对话列最大宽, contentWidth)。 */
    val conversationWidth: Dp,
    /** 对话列左缘（窗口坐标）。 */
    val conversationLeft: Dp,
    /** 对话列中心（窗口坐标）。 */
    val conversationCenter: Dp,
    /** 对话列到内容容器左右两侧的留白。 */
    val sideMargin: Dp,
    val leftAccordionVisible: Boolean,
    val rightAccordionVisible: Boolean,
    /** 是否存在「临时浮层手风琴」（窄屏留白不足时手动打开）；有则显示遮罩。 */
    val scrimVisible: Boolean = false,
)

fun computeArShellGeometry(
    windowWidth: Dp,
    leftInsetWidth: Dp = 0.dp,
    rightPopupWidth: Dp = 0.dp,
    leftAccordionWidth: Dp = ArDimens.ProjectPaneWidth,
    rightAccordionWidth: Dp = ArDimens.SessionOverviewWidth,
    gap: Dp = ArShellAccordionGap,
    conversationMaxWidth: Dp = ArDimens.ChatMaxWidth,
    leftManualCollapsed: Boolean = false,
    rightManualCollapsed: Boolean = false,
    leftOverlay: Boolean = false,
    rightOverlay: Boolean = false,
): ArShellGeometry {
    val safeWindow = if (windowWidth.value.isFinite() && windowWidth > 0.dp) windowWidth else 0.dp
    val leftInset = leftInsetWidth.coerceIn(0.dp, safeWindow)
    val rightPopup = rightPopupWidth.coerceIn(0.dp, (safeWindow - leftInset).coerceAtLeast(0.dp))
    val contentLeft = leftInset
    val contentWidth = (safeWindow - leftInset - rightPopup).coerceAtLeast(0.dp)
    val conversationWidth = resolveConversationWidth(
        contentWidth = contentWidth,
        conversationMaxWidth = conversationMaxWidth,
        reservedSideMargin = leftAccordionWidth + gap,
    )
    val sideMargin = ((contentWidth - conversationWidth) / 2).coerceAtLeast(0.dp)
    val conversationLeft = contentLeft + sideMargin
    val conversationCenter = conversationLeft + conversationWidth / 2
    val leftAutoVisible = !leftManualCollapsed && sideMargin >= leftAccordionWidth + gap
    val rightAutoVisible = !rightManualCollapsed && rightPopup <= 0.dp &&
        sideMargin >= rightAccordionWidth + gap
    // 临时浮层只在「自动规则本来不显示」时才生效（留白变够时自动转正、不叠加遮罩）
    val leftOverlayEffective = leftOverlay && !leftAutoVisible
    val rightOverlayEffective = rightOverlay && !rightAutoVisible && rightPopup <= 0.dp
    val leftAccordionVisible = leftAutoVisible || leftOverlayEffective
    val rightAccordionVisible = rightAutoVisible || rightOverlayEffective
    val scrimVisible = leftOverlayEffective || rightOverlayEffective
    return ArShellGeometry(
        contentLeft = contentLeft,
        contentWidth = contentWidth,
        conversationWidth = conversationWidth,
        conversationLeft = conversationLeft,
        conversationCenter = conversationCenter,
        sideMargin = sideMargin,
        leftAccordionVisible = leftAccordionVisible,
        rightAccordionVisible = rightAccordionVisible,
        scrimVisible = scrimVisible,
    )
}

/**
 * 对话列宽：两侧留白都够放左栏时直接取最大宽（[conversationMaxWidth]）；
 * 放不下时把列缩到 `contentWidth − 2 × 留白`（前提是不小于 [ArShellMinConversationWidth]）；
 * 连下限都保不住就放弃留白、取最大宽（此时左右手风琴按留白规则自动隐藏）。
 */
private fun resolveConversationWidth(
    contentWidth: Dp,
    conversationMaxWidth: Dp,
    reservedSideMargin: Dp,
): Dp {
    val fullWidth = minOf(conversationMaxWidth, contentWidth).coerceAtLeast(0.dp)
    if (contentWidth - conversationMaxWidth >= reservedSideMargin * 2) return fullWidth
    val widthKeepingAccordionMargin = contentWidth - reservedSideMargin * 2
    return if (widthKeepingAccordionMargin >= ArShellMinConversationWidth && widthKeepingAccordionMargin < conversationMaxWidth) {
        widthKeepingAccordionMargin
    } else {
        fullWidth
    }
}

@Composable
fun ArShellLayout(
    geometry: ArShellGeometry,
    leftAccordionWidth: Dp = ArDimens.ProjectPaneWidth,
    rightAccordionWidth: Dp = ArDimens.SessionOverviewWidth,
    /** content 槽按内容容器全宽布置（对话区自己把对话列在容器内居中）；false = 沿用对话列宽居中槽。 */
    contentFillsContainer: Boolean = false,
    modifier: Modifier = Modifier,
    leftInset: @Composable () -> Unit = {},
    rightPopup: @Composable () -> Unit = {},
    leftAccordion: @Composable () -> Unit = {},
    rightAccordion: @Composable () -> Unit = {},
    scrim: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = {
            Box { leftInset() }
            Box { rightPopup() }
            Box { content() }
            Box { if (geometry.scrimVisible) scrim() }            // 3
            Box {                                                 // 4
                AnimatedVisibility(
                    visible = geometry.leftAccordionVisible,
                    enter = slideInHorizontally(ArAccordionSlideSpec) { -it },
                    exit = slideOutHorizontally(ArAccordionSlideSpec) { -it },
                ) { leftAccordion() }
            }
            Box {                                                 // 5
                AnimatedVisibility(
                    visible = geometry.rightAccordionVisible,
                    enter = slideInHorizontally(ArAccordionSlideSpec) { it },
                    exit = slideOutHorizontally(ArAccordionSlideSpec) { it },
                ) { rightAccordion() }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val contentLeftPx = geometry.contentLeft.roundToPx().coerceIn(0, width)
        val contentWidthPx = geometry.contentWidth.roundToPx().coerceIn(0, width - contentLeftPx)
        val convWidthPx = geometry.conversationWidth.roundToPx().coerceIn(0, contentWidthPx)
        val convLeftPx = geometry.conversationLeft.roundToPx()
            .coerceIn(contentLeftPx, contentLeftPx + contentWidthPx - convWidthPx)
        val slotLeftPx = if (contentFillsContainer) contentLeftPx else convLeftPx
        val slotWidthPx = if (contentFillsContainer) contentWidthPx else convWidthPx
        val popupWidthPx = (width - contentLeftPx - contentWidthPx).coerceAtLeast(0)
        val leftAccordionWidthPx = leftAccordionWidth.roundToPx().coerceAtLeast(0)
        val rightAccordionWidthPx = rightAccordionWidth.roundToPx().coerceAtLeast(0)

        val leftInsetPlaceable = measurables[0].measure(Constraints.fixed(contentLeftPx, height))
        val rightPopupPlaceable = measurables[1].measure(Constraints.fixed(popupWidthPx, height))
        // contentFillsContainer：内容槽 = 整个内容容器（容器全宽），对话区自己把对话列在容器内居中。
        val contentPlaceable = measurables[2].measure(Constraints.fixed(slotWidthPx, height))
        val scrimPlaceable = measurables[3].measure(Constraints.fixed(width, height))
        // 手风琴槽常驻满宽测量（隐藏时槽内为空盒、不拦截事件）：位移由槽内 AnimatedVisibility 负责
        val leftAccordionPlaceable = measurables[4].measure(Constraints.fixed(leftAccordionWidthPx, height))
        val rightAccordionPlaceable = measurables[5].measure(Constraints.fixed(rightAccordionWidthPx, height))

        layout(width, height) {
            leftInsetPlaceable.placeRelative(0, 0)
            rightPopupPlaceable.placeRelative(contentLeftPx + contentWidthPx, 0)
            contentPlaceable.placeRelative(slotLeftPx, 0)
            if (geometry.scrimVisible) scrimPlaceable.placeRelative(0, 0)
            leftAccordionPlaceable.placeRelative(0, 0)
            rightAccordionPlaceable.placeRelative(contentLeftPx + contentWidthPx - rightAccordionWidthPx, 0)
        }
    }
}

/**
 * 手风琴临时浮层的遮罩：铺满容器、半透明可点关闭。
 * 由宿主外壳的 scrim 槽承载（层级在内容之上、手风琴之下）。
 */
@Composable
fun ArAccordionScrim(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalArColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bgBase.copy(alpha = 0.5f))
            .clickable(onClick = onDismiss)
            .testTag("ar-accordion-scrim"),
    )
}
