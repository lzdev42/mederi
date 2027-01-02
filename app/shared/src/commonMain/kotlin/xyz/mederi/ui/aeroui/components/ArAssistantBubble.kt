package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 模型显示名（[ArMessageItem.authorName] 由投影层填入消息的模型名，空 = 无模型名） */
private val ArMessageItem.modelName: String
    get() = authorName

/**
 * 助理气泡底部 meta 行：供应商 · 模型名 · 时间 · 已激活 skill（任一段为空则不占位）。
 * skill 段追加在时间之后：多个 skill 合并为一段（段内仍以 " · " 分隔），空列表不追加段。
 * 纯函数、无 Compose 依赖，供契约测试直接观测。
 */
internal fun buildMetaLine(
    providerName: String,
    modelName: String,
    timestamp: String,
    activeSkills: List<String>,
): String {
    val segments = listOf(providerName, modelName, timestamp)
        .filter { it.isNotBlank() }
        .toMutableList()
    val skills = activeSkills.filter { it.isNotBlank() }.joinToString(" · ")
    if (skills.isNotEmpty()) segments += skills
    return segments.joinToString(" · ")
}

/**
 * AI 智能体助理普通消息气泡
 */
@Composable
fun ArAssistantBubble(
    msg: ArMessageItem,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val modelName = msg.modelName

    Column(modifier = modifier.fillMaxWidth()) {
        ArMarkdown(
            content = msg.content,
            isStreaming = msg.isStreaming,
            enableScrollOverride = false
        )

        // 底部操作行：非空正文可一键复制；供应商名 · 模型名 · 时间仅普通正文条目显示
        if (msg.content.isNotBlank()) {
            // 任一段缺失就不出现空分隔（旧历史无供应商名 → 退回模型名 · 时间）；skill 段在时间后，空不渲染
            val metaLine = buildMetaLine(msg.providerName, modelName, msg.timestamp, msg.activeSkills)
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ArMessageCopyButton(text = msg.content)
                if (msg.toolCall == null && metaLine.isNotBlank()) {
                    Text(
                        text = metaLine,
                        fontSize = ArType.Caption,
                        color = colors.textMuted
                    )
                }
            }
        }
    }
}
