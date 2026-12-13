package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.arui_timeline_tool_pending
import mederi.app.shared.generated.resources.mcp_status_failed
import mederi.app.shared.generated.resources.subagentui_status_completed
import mederi.app.shared.generated.resources.subagentui_status_running
import mederi.app.shared.generated.resources.tool_detail_empty_error
import mederi.app.shared.generated.resources.tool_detail_empty_output
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ToolCallState
import xyz.mederi.core.contract.models.ToolCallUi
import xyz.mederi.ui.chat.ToolActionGroup
import xyz.mederi.ui.chat.classifyToolAction
import xyz.mederi.ui.chat.toolActionTitle
import xyz.mederi.ui.components.parseAskItems
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArTimelineToolRow(tool: ToolCallUi) {
    val colors = LocalArColors.current
    var expanded by rememberSaveable(tool.id) { mutableStateOf(false) }
    val state = tool.state
    val isFailed = tool.isFailed || state is ToolCallState.Failed
    val askItems = (state as? ToolCallState.Completed)?.let { parseAskItems(it.input, it.output) }.orEmpty()
    val status = when {
        isFailed -> Res.string.mcp_status_failed
        state is ToolCallState.Completed -> Res.string.subagentui_status_completed
        state is ToolCallState.Running -> Res.string.subagentui_status_running
        else -> Res.string.arui_timeline_tool_pending
    }
    // 标题走老 UI 同一套本地化动作文案；原始 name 只在下方展开明细里出现。
    val title = toolActionTitle(
        group = ToolActionGroup(classifyToolAction(tool), listOf(tool)),
        isFailed = isFailed,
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
        summaryContent = {
            Text(
                text = stringResource(status),
                color = if (status == Res.string.mcp_status_failed) colors.red else colors.textMuted,
                fontSize = 11.sp,
            )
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
                    tool.target?.let { Text(it, color = colors.textSecondary, fontSize = 11.sp) }
                }
                input.forEach { (name, value) ->
                    Text("$name = $value", color = colors.textSecondary, fontSize = 11.sp)
                }
                result?.let { Text(it, color = colors.textPrimary, fontSize = 11.sp) }
            }
        }
    }
}
