package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.tool_detail_empty_error
import mederi.app.shared.generated.resources.tool_detail_empty_output
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.common.ToolActionGroup
import xyz.mederi.ui.common.classifyToolAction
import xyz.mederi.ui.common.toolActionTitle
import xyz.mederi.ui.common.parseAskItems
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 工具调用折叠行。
 *
 * 状态只靠行本身表达，不带右侧状态文字（「已完成」是默认态，写在每一行上只是噪音）：
 * - 在跑（Running，或会话仍在工作时的无结果调用）→ 标题扫光；
 * - 完成 → 静止无标记；
 * - 失败 / 中断 → 标题标红 + 前置小叉（[FeatherIcons.X] 12dp，比 emoji 叉小一号）。
 *   中断 = 调用没有结果、会话也已不在工作态——这条永远不会再有结果，不能和「完成」拍平。
 */
@Composable
internal fun ArTimelineToolRow(
    tool: ToolCallUi,
    /** 会话是否仍处于工作态：决定「无结果的调用」算仍在跑（扫光）还是已中断（标红）。 */
    sessionWorking: Boolean = false,
) {
    val colors = LocalArColors.current
    var expanded by rememberSaveable(tool.id) { mutableStateOf(false) }
    val state = tool.state
    val isFailedState = tool.isFailed || state is ToolCallState.Failed
    val isUnresolved = state is ToolCallState.Running || state is ToolCallState.Pending
    val isInterrupted = state is ToolCallState.Pending && !sessionWorking
    val isRunning = isUnresolved && !isInterrupted
    val isAlert = isFailedState || isInterrupted
    val askItems = (state as? ToolCallState.Completed)?.let { parseAskItems(it.input, it.output) }.orEmpty()
    // 标题走本地化动作文案；原始 name 只在下方展开明细里出现。
    val title = toolActionTitle(
        group = ToolActionGroup(classifyToolAction(tool), listOf(tool)),
        isFailed = isFailedState,
        isRunning = state is ToolCallState.Running,
        answeredQuestionCount = askItems.count { it.answer != null },
        isAskDeclined = askItems.any { it.isDeclined },
    )
    ArAccordionRow(
        title = title,
        isExpanded = expanded,
        onToggle = { expanded = !expanded },
        headPadding = 4.dp,
        bodyPadding = 6.dp,
        borderless = true,
        titleFillsWidth = true,
        titleFontSize = ArType.Body,
        titleSweep = isRunning,
        // 完成 = 静音（折叠态更深的灰），展开阅读时回到正文色；失败/中断标红；在跑走扫光（亮）。
        titleColor = when {
            isAlert -> colors.red
            expanded -> null
            else -> colors.textMuted
        },
        leadingContent = if (isAlert) {
            {
                Icon(
                    imageVector = FeatherIcons.X,
                    contentDescription = null,
                    tint = colors.red,
                    modifier = Modifier.size(12.dp),
                )
            }
        } else {
            null
        },
    ) {
        val input = when (state) {
            is ToolCallState.Pending -> state.input
            is ToolCallState.Running -> state.input
            is ToolCallState.Completed -> state.input
            is ToolCallState.Failed -> state.input
        }
        val result = when (state) {
            is ToolCallState.Completed -> state.output.ifBlank {
                stringResource(if (tool.isFailed) Res.string.tool_detail_empty_error else Res.string.tool_detail_empty_output)
            }
            is ToolCallState.Failed -> state.error.ifBlank { stringResource(Res.string.tool_detail_empty_error) }
            else -> null
        }
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (input.isEmpty()) {
                    tool.target?.let { Text(it, style = TextStyle.Default, color = colors.textSecondary, fontSize = ArType.Footnote) }
                }
                input.forEach { (name, value) ->
                    Text("$name = $value", style = TextStyle.Default, color = colors.textSecondary, fontSize = ArType.Footnote)
                }
                result?.let { Text(it, style = TextStyle.Default, color = colors.textPrimary, fontSize = ArType.Footnote) }
            }
        }
    }
}
