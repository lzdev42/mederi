package xyz.mederi.ui.aeroui.welcome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertTriangle
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.Info
import compose.icons.feathericons.Key
import compose.icons.feathericons.Layers
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Shield
import compose.icons.feathericons.Terminal
import compose.icons.feathericons.X
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_common_close
import mederi.app.shared.generated.resources.ar_welcome_badge_pending
import mederi.app.shared.generated.resources.ar_welcome_badge_ready
import mederi.app.shared.generated.resources.ar_welcome_banner_chk_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_chk_title
import mederi.app.shared.generated.resources.ar_welcome_banner_dl_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_dl_title
import mederi.app.shared.generated.resources.ar_welcome_banner_fail_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_fail_title
import mederi.app.shared.generated.resources.ar_welcome_banner_idle_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_idle_title
import mederi.app.shared.generated.resources.ar_welcome_banner_inst_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_inst_title
import mederi.app.shared.generated.resources.ar_welcome_banner_perm_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_perm_title
import mederi.app.shared.generated.resources.ar_welcome_banner_ready_desc
import mederi.app.shared.generated.resources.ar_welcome_banner_ready_title
import mederi.app.shared.generated.resources.ar_welcome_install_all
import mederi.app.shared.generated.resources.ar_welcome_installing
import mederi.app.shared.generated.resources.ar_welcome_recheck
import mederi.app.shared.generated.resources.ar_welcome_security_note
import mederi.app.shared.generated.resources.ar_welcome_skip
import mederi.app.shared.generated.resources.ar_welcome_start
import mederi.app.shared.generated.resources.ar_welcome_status_failed
import mederi.app.shared.generated.resources.ar_welcome_status_installing
import mederi.app.shared.generated.resources.ar_welcome_status_missing
import mederi.app.shared.generated.resources.ar_welcome_status_ready
import mederi.app.shared.generated.resources.ar_welcome_subtitle
import mederi.app.shared.generated.resources.ar_welcome_terminal_title
import mederi.app.shared.generated.resources.ar_welcome_title
import mederi.app.shared.generated.resources.ar_welcome_tools_summary_missing
import mederi.app.shared.generated.resources.ar_welcome_tools_summary_ready
import mederi.app.shared.generated.resources.ar_welcome_tools_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.ArToolInstallStatus
import xyz.mederi.ui.aeroui.components.ArBadge
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArWelcomeContent(
    runtimeTools: List<ArRuntimeToolItem>,
    installStage: ArInstallStage,
    terminalLogs: List<String>,
    isInstalling: Boolean,
    isModal: Boolean,
    onStartInstall: () -> Unit,
    onCheckEnvironment: () -> Unit,
    onClose: () -> Unit,
    onOpenWorkspace: () -> Unit,
    /** 可选工作目录阶段（模态弹窗可跳过化；非模态欢迎页不渲染） */
    workdirSetup: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val hasMissingTools = runtimeTools.any { it.status == ArToolInstallStatus.MISSING }
    val isAllReady = !hasMissingTools && runtimeTools.isNotEmpty()

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. 顶部 Header 与简短说明
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.tint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FeatherIcons.Layers,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(Res.string.ar_welcome_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.ink,
                            letterSpacing = (-0.4).sp
                        )
                        ArBadge(
                            text = stringResource(if (isAllReady) Res.string.ar_welcome_badge_ready else Res.string.ar_welcome_badge_pending),
                            color = if (isAllReady) colors.tint else colors.soft,
                            textColor = if (isAllReady) colors.accentStrong else colors.ink
                        )
                    }
                    Text(
                        text = stringResource(Res.string.ar_welcome_subtitle),
                        fontSize = 12.sp,
                        color = colors.muted
                    )
                }
            }

            // 右侧区域：安全说明徽标 + 模态窗关闭按钮
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.paper)
                        .border(1.dp, colors.line, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = FeatherIcons.Shield,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(Res.string.ar_welcome_security_note),
                        fontSize = 11.sp,
                        color = colors.text,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (isModal) {
                    ArIconButton(
                        icon = FeatherIcons.X,
                        onClick = onClose,
                        contentDescription = stringResource(Res.string.ar_common_close),
                        size = ArControlSize.L)
                }
            }
        }

        // 1.5 工作目录前置阶段（仅模态弹窗注入；可跳过，确认后由真仓储落盘）
        workdirSetup?.invoke()

        // 2. 依赖工具链矩阵 (一行两个科学排列)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(Res.string.ar_welcome_tools_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink
                )
                val missingCount = runtimeTools.count { it.status == ArToolInstallStatus.MISSING }
                Text(
                    text = if (missingCount > 0) {
                        stringResource(Res.string.ar_welcome_tools_summary_missing, runtimeTools.size, missingCount)
                    } else {
                        stringResource(Res.string.ar_welcome_tools_summary_ready, runtimeTools.size)
                    },
                    fontSize = 11.sp,
                    color = colors.faint
                )
            }

            // 2 列网格呈现（按容器宽计算固定列宽，不用空 Spacer 占位）
            val chunkedTools = runtimeTools.chunked(2)
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val gap = 10.dp
                val colWidth = ((maxWidth - gap) / 2).coerceAtLeast(0.dp)
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chunkedTools.forEach { rowTools ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap)
                        ) {
                            rowTools.forEach { tool ->
                                Box(modifier = Modifier.width(colWidth)) {
                                    ArToolItemRow(tool = tool)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. 极其清晰醒目的「用户配合操作指引条 (Action Guidance Banner)」
        ArActionGuidanceBanner(
            stage = installStage,
            isInstalling = isInstalling,
            isAllReady = isAllReady
        )

        // 4. 底部沉浸式终端日志视窗 (Installation Console)
        ArTerminalWindow(
            logs = terminalLogs,
            stage = installStage,
            isInstalling = isInstalling
        )

        // 5. 底部操作栏 (Action Footer)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // 左侧辅助操作：重新检查
            ArButton(
                onClick = onCheckEnvironment,
                variant = ArButtonVariant.OUTLINE,
                leadingIcon = FeatherIcons.RefreshCw,
                text = stringResource(Res.string.ar_welcome_recheck),
                enabled = !isInstalling
            )

            // 右侧主要操作组
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isAllReady) {
                    ArButton(
                        onClick = onOpenWorkspace,
                        variant = ArButtonVariant.PRIMARY,
                        leadingIcon = FeatherIcons.CheckCircle,
                        text = stringResource(Res.string.ar_welcome_start)
                    )
                } else {
                    ArButton(
                        onClick = onClose,
                        variant = ArButtonVariant.GHOST,
                        text = stringResource(Res.string.ar_welcome_skip),
                        enabled = !isInstalling
                    )

                    ArButton(
                        onClick = onStartInstall,
                        variant = ArButtonVariant.PRIMARY,
                        text = stringResource(if (isInstalling) Res.string.ar_welcome_installing else Res.string.ar_welcome_install_all),
                        enabled = !isInstalling
                    )
                }
            }
        }
    }
}

/**
 * 用户如何配合的操作指引条 (清晰明确告示当前用户需配合的动作)
 */
@Composable
private fun ArActionGuidanceBanner(
    stage: ArInstallStage,
    isInstalling: Boolean,
    isAllReady: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    val (icon, title, instruction, bgColor, borderColor, iconTint) = when {
        isAllReady || stage == ArInstallStage.READY -> {
            Tuple6(
                FeatherIcons.CheckCircle,
                stringResource(Res.string.ar_welcome_banner_ready_title),
                stringResource(Res.string.ar_welcome_banner_ready_desc),
                colors.tint,
                colors.accentStrong.copy(alpha = 0.35f),
                colors.accentStrong
            )
        }
        stage == ArInstallStage.PERMISSION -> {
            Tuple6(
                FeatherIcons.Key,
                stringResource(Res.string.ar_welcome_banner_perm_title),
                stringResource(Res.string.ar_welcome_banner_perm_desc),
                colors.amberTint,
                colors.amber,
                colors.amber
            )
        }
        stage == ArInstallStage.DOWNLOADING -> {
            Tuple6(
                FeatherIcons.Info,
                stringResource(Res.string.ar_welcome_banner_dl_title),
                stringResource(Res.string.ar_welcome_banner_dl_desc),
                colors.surface,
                colors.line,
                colors.text
            )
        }
        stage == ArInstallStage.INSTALLING -> {
            Tuple6(
                FeatherIcons.Terminal,
                stringResource(Res.string.ar_welcome_banner_inst_title),
                stringResource(Res.string.ar_welcome_banner_inst_desc),
                colors.surface,
                colors.line,
                colors.accentStrong
            )
        }
        stage == ArInstallStage.CHECKING -> {
            Tuple6(
                FeatherIcons.RefreshCw,
                stringResource(Res.string.ar_welcome_banner_chk_title),
                stringResource(Res.string.ar_welcome_banner_chk_desc),
                colors.surface,
                colors.line,
                colors.accentStrong
            )
        }
        stage == ArInstallStage.FAILED -> {
            Tuple6(
                FeatherIcons.AlertTriangle,
                stringResource(Res.string.ar_welcome_banner_fail_title),
                stringResource(Res.string.ar_welcome_banner_fail_desc),
                colors.redTint,
                colors.red,
                colors.red
            )
        }
        else -> { // IDLE
            Tuple6(
                FeatherIcons.Info,
                stringResource(Res.string.ar_welcome_banner_idle_title),
                stringResource(Res.string.ar_welcome_banner_idle_desc),
                colors.surface,
                colors.line,
                colors.accentStrong
            )
        }
    }

    ArSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        borderColor = borderColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(LocalArColors.current.bannerIconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = colors.ink
            )
            Text(
                text = instruction,
                fontSize = 11.sp,
                color = colors.text,
                lineHeight = 17.sp
            )
        }
        }
    }
}

private data class Tuple6<A, B, C, D, E, F>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E,
    val sixth: F
)

/**
 * 工具矩阵卡片行（紧凑尺寸，适配 2 列网格）
 */
@Composable
private fun ArToolItemRow(
    tool: ArRuntimeToolItem,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    ArSurface(
        modifier = modifier.fillMaxWidth(),
        color = colors.paper,
        borderColor = colors.line,
        borderWidth = ArDimens.BorderThin
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                // 左侧 Mono 标签
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.soft)
                        .border(1.dp, colors.line, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tool.tag,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = colors.ink
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tool.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink
                        )
                        Text(
                            text = tool.recommendedVersion,
                            fontSize = 10.sp,
                            color = colors.faint,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Text(
                        text = tool.description,
                        fontSize = 11.sp,
                        color = colors.muted,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // 右侧状态药丸指示器
            when (tool.status) {
                ArToolInstallStatus.READY -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(colors.dotDone))
                        ArBadge(text = stringResource(Res.string.ar_welcome_status_ready), color = colors.tint, textColor = colors.accentStrong)
                    }
                }
                ArToolInstallStatus.MISSING -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(colors.faint))
                        ArBadge(text = stringResource(Res.string.ar_welcome_status_missing), color = colors.soft, textColor = colors.muted)
                    }
                }
                ArToolInstallStatus.INSTALLING -> {
                    val transition = rememberInfiniteTransition()
                    val rotation by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1200, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart
                        )
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = FeatherIcons.RefreshCw,
                            contentDescription = null,
                            tint = colors.accentStrong,
                            modifier = Modifier.size(12.dp).rotate(rotation)
                        )
                        ArBadge(text = stringResource(Res.string.ar_welcome_status_installing), color = colors.tint, textColor = colors.accentStrong)
                    }
                }
                ArToolInstallStatus.FAILED -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(colors.dotError))
                        ArBadge(text = stringResource(Res.string.ar_welcome_status_failed), color = colors.redTint, textColor = colors.dotError)
                    }
                }
            }
        }
    }
}

/**
 * 沉浸式 Aero 风格安装终端视窗（位于底部）
 */
@Composable
private fun ArTerminalWindow(
    logs: List<String>,
    stage: ArInstallStage,
    isInstalling: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val listState = rememberLazyListState()

    // 新日志自动平滑滚动到底部
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    val terminal = colors.terminal

    ArSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = terminal.bg,
        borderColor = terminal.border,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 终端顶栏（独立 Box 管理底色与内边距）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(terminal.headerBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(terminal.dotClose))
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(terminal.dotMinimize))
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(terminal.dotExpand))
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = FeatherIcons.Terminal,
                    contentDescription = null,
                    tint = terminal.muted,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = stringResource(Res.string.ar_welcome_terminal_title),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = terminal.muted,
                    letterSpacing = 0.5.sp
                )
            }

            // 右侧阶段状态指示
            Text(
                text = stage.label,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = if (isInstalling) colors.accentStrong else terminal.muted
            )
            }
        }

        // 终端日志列表
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 150.dp, max = 200.dp)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(logs, key = { index, _ -> index }) { _, line ->
                val lineTint = when {
                    line.startsWith("✔") || line.contains("[PASS]") -> terminal.success
                    line.startsWith(">>>") -> terminal.info
                    line.startsWith("==") -> terminal.warn
                    line.startsWith("🍺") -> terminal.gold
                    line.contains("Password:") || line.contains("授权") -> terminal.prompt
                    else -> terminal.text
                }
                Text(
                    text = line,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = lineTint,
                    lineHeight = 16.sp
                )
            }
        }
        }
    }
}
