package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.RefreshCw
import kotlinx.coroutines.delay
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.status_retry_in
import mederi.app.shared.generated.resources.status_retrying_progress
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.common.parseRetryHint

/**
 * 会话流底部重试状态横幅（ST4）：core 限流/供应商重试过程提示（[TurnStatus.Retrying] 同语义，
 * statusHint 原始串）在输入框上方展示。
 *
 * 左 [FeatherIcons.RefreshCw]（14.dp，amber）；主行 `status_retrying_progress`（第 N 次）+
 * 有倒计时时 `status_retry_in`（X 秒后重试，retryAtMillis 每秒重算，到点归零不再显示）；
 * 次行供应商真实原因（serverMsg）。amberTint 底 + amber 38% 描边，不抢错误条（红）语义。
 */
@Composable
fun ArRetryStatusBanner(
    statusHint: String,
    modifier: Modifier = Modifier,
) {
    val retryHint = parseRetryHint(statusHint) ?: return
    val colors = LocalArColors.current
    var remainingSeconds by remember {
        mutableIntStateOf(
            (retryHint.retryAtMillis?.let { ((it - currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0) }) ?: 0,
        )
    }
    LaunchedEffect(retryHint.retryAtMillis) {
        val retryAt = retryHint.retryAtMillis ?: return@LaunchedEffect
        while (true) {
            remainingSeconds = ((retryAt - currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            if (remainingSeconds <= 0) break
            delay(1000L)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ar-retry-status-banner")
            .clip(RoundedCornerShape(ArDimens.RadiusMd))
            .background(colors.amberTint)
            .border(
                width = ArDimens.BorderThin,
                color = colors.amber.copy(alpha = 0.38f),
                shape = RoundedCornerShape(ArDimens.RadiusMd),
            )
            .padding(horizontal = ArDimens.SpacingSm, vertical = ArDimens.SpacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = FeatherIcons.RefreshCw,
            contentDescription = null,
            tint = colors.amber,
            modifier = Modifier.size(14.dp),
        )

        Spacer(modifier = Modifier.width(ArDimens.SpacingSm))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.status_retrying_progress, retryHint.attempt),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                    color = colors.textPrimary,
                )
                if (remainingSeconds > 0) {
                    Text(
                        text = stringResource(Res.string.status_retry_in, remainingSeconds),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                        color = colors.textSecondary,
                    )
                }
            }
            retryHint.serverMsg?.let { serverMsg ->
                Text(
                    text = serverMsg,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                    color = colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
