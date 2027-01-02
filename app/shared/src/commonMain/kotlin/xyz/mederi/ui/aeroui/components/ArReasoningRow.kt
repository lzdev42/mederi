package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.reasoning_thinking
import mederi.app.shared.generated.resources.reasoning_thought
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.reasoningPreview
import xyz.mederi.ui.common.BrainIcon

/**
 * 深度思考（Reasoning）折叠行。
 *
 * 过程层外观与 [ArTimelineToolRow] 同族：[ArAccordionRow] 外壳 + 脑图标 leading + 单行尾部预览；
 * 展开体用 [ArMarkdown] 渲染完整推理文本，限高视口内滚动（对齐旧 ReasoningBlock 200dp 上限，
 * 不做二级「解除限高」按钮）。
 *
 * - 标题：[ArMessageItem.isReasoningActive] 时「深度思考中...」并扫光，否则「已深度思考」静止；
 * - 脑图标 tint：活跃 [colors.accentStrong] / 静默 [colors.textMuted]。
 */
@Composable
internal fun ArReasoningRow(
    msg: ArMessageItem,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    var expanded by rememberSaveable(msg.id) { mutableStateOf(false) }
    val title = if (msg.isReasoningActive) {
        stringResource(Res.string.reasoning_thinking)
    } else {
        stringResource(Res.string.reasoning_thought)
    }
    ArAccordionRow(
        title = title,
        isExpanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = modifier,
        headPadding = 4.dp,
        bodyPadding = 6.dp,
        borderless = true,
        titleFontSize = ArType.Body,
        // 思考还在进行 → 标题扫光（与工具行同规则）；出结果即静止、折叠态静音灰。
        titleSweep = msg.isReasoningActive,
        titleColor = if (expanded) null else colors.textMuted,
        leadingContent = {
            Icon(
                imageVector = BrainIcon,
                contentDescription = null,
                tint = if (msg.isReasoningActive) colors.accentStrong else colors.textMuted,
                modifier = Modifier.size(14.dp),
            )
        },
        summaryContent = {
            val preview = reasoningPreview(msg.content)
            if (preview.isNotEmpty()) {
                ArOneLineDesc(
                    text = preview,
                    fontSize = ArType.Footnote,
                    color = colors.textMuted,
                )
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            ArMarkdown(content = msg.content, isStreaming = msg.isStreaming, enableScrollOverride = false)
        }
    }
}
