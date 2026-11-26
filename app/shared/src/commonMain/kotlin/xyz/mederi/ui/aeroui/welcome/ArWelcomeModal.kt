package xyz.mederi.ui.aeroui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 风格环境安装与就绪模态窗 (ArWelcomeModal)
 */
@Composable
fun ArWelcomeModal(
    runtimeTools: List<ArRuntimeToolItem>,
    installStage: ArInstallStage,
    terminalLogs: List<String>,
    isInstalling: Boolean,
    onStartInstall: () -> Unit,
    onCheckEnvironment: () -> Unit,
    onClose: () -> Unit,
    onOpenWorkspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.scrim)
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clickable(enabled = false, onClick = {})
                .widthIn(max = 1040.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.92f)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.dp, colors.line, RoundedCornerShape(16.dp))
        ) {
            ArWelcomeContent(
                runtimeTools = runtimeTools,
                installStage = installStage,
                terminalLogs = terminalLogs,
                isInstalling = isInstalling,
                isModal = true,
                onStartInstall = onStartInstall,
                onCheckEnvironment = onCheckEnvironment,
                onClose = onClose,
                onOpenWorkspace = onOpenWorkspace,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
