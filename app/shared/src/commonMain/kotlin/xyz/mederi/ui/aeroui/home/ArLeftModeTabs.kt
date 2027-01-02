package xyz.mederi.ui.aeroui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_topbar_assistant
import mederi.app.shared.generated.resources.ar_settings_topbar_work
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 左栏顶部双模式下划线 tab：文字 + 选中下划线，无胶囊底与边框。 */
@Composable
fun ArLeftModeTabs(
    selectedMode: ArAppMode,
    onModeSelect: (ArAppMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ArLeftModeTab(
            label = stringResource(Res.string.ar_settings_topbar_assistant),
            selected = selectedMode == ArAppMode.CHAT,
            onClick = { onModeSelect(ArAppMode.CHAT) },
            modifier = Modifier.testTag("ar-left-mode-tab-assistant"),
        )
        ArLeftModeTab(
            label = stringResource(Res.string.ar_settings_topbar_work),
            selected = selectedMode == ArAppMode.AGENT,
            onClick = { onModeSelect(ArAppMode.AGENT) },
            modifier = Modifier.testTag("ar-left-mode-tab-work"),
        )
    }
}

@Composable
private fun ArLeftModeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    // IntrinsicSize.Max 锁住列宽贴合文本本身，避免子项 fillMaxWidth() 把首个 tab 撑满整行并挤飞第二个 tab。
    Column(
        modifier = modifier
            .width(IntrinsicSize.Max)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 2.dp)
            .semantics {
                this.selected = selected
                this.role = Role.Tab
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.textPrimary else colors.textMuted,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) colors.accent else Color.Transparent),
        )
    }
}
