package xyz.mederi.ui.aeroui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 全屏视图兼容入口（若需要独立全屏展示）
 */
@Composable
fun ArWelcomeScreen(
    runtimeTools: List<ArRuntimeToolItem>,
    installStage: ArInstallStage,
    terminalLogs: List<String>,
    isInstalling: Boolean,
    onStartInstall: () -> Unit,
    onCheckEnvironment: () -> Unit,
    onSkip: () -> Unit,
    onOpenWorkspace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg),
        contentAlignment = Alignment.TopCenter
    ) {
        ArWelcomeContent(
            runtimeTools = runtimeTools,
            installStage = installStage,
            terminalLogs = terminalLogs,
            isInstalling = isInstalling,
            isModal = false,
            onStartInstall = onStartInstall,
            onCheckEnvironment = onCheckEnvironment,
            onClose = onSkip,
            onOpenWorkspace = onOpenWorkspace,
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 1040.dp)
                .fillMaxWidth()
        )
    }
}
