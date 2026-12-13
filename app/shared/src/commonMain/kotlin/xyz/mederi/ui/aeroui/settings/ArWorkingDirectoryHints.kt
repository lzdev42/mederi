package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertTriangle
import compose.icons.feathericons.Info
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_workdir_advisory_c_drive
import mederi.app.shared.generated.resources.ar_workdir_legacy_data_hint
import mederi.app.shared.generated.resources.ar_workdir_restart_hint
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.isWindowsPlatform
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 工作目录输入下方的三类提示：C 盘警示（随输入即时变化）、改路径重启生效提示、
 * 旧数据残留提示（仅桌面宿主探测到 ~/.mederi 旧目录时显示）。
 */
@Composable
internal fun ArWorkingDirectoryHints(
    path: String,
    legacyDataDirectoryHint: Boolean,
    /** 平台判定可注入（默认走 expect/actual），便于纯函数测试与截图宿主复现 Windows 文案 */
    isWindows: Boolean = isWindowsPlatform,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val cDriveWarning = workingDirectoryAdvisory(path, isWindows) == WorkdirAdvisory.WARN_C_DRIVE
    if (!cDriveWarning && !legacyDataDirectoryHint) {
        Text(
            text = stringResource(Res.string.ar_workdir_restart_hint),
            fontSize = 11.sp,
            color = colors.muted,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (cDriveWarning) {
            ArSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = colors.amberTint,
                borderColor = colors.amber,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = FeatherIcons.AlertTriangle,
                        contentDescription = null,
                        tint = colors.amber,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(Res.string.ar_workdir_advisory_c_drive),
                        fontSize = 11.sp,
                        color = colors.ink,
                    )
                }
            }
        }
        if (legacyDataDirectoryHint) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = FeatherIcons.Info,
                    contentDescription = null,
                    tint = colors.amber,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(Res.string.ar_workdir_legacy_data_hint),
                    fontSize = 11.sp,
                    color = colors.ink,
                )
            }
        }
        Text(
            text = stringResource(Res.string.ar_workdir_restart_hint),
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}
