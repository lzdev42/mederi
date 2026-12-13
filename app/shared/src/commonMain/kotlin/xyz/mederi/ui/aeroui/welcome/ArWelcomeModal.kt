package xyz.mederi.ui.aeroui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Info
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_welcome_workdir_browse
import mederi.app.shared.generated.resources.ar_welcome_workdir_confirm
import mederi.app.shared.generated.resources.ar_welcome_workdir_default
import mederi.app.shared.generated.resources.ar_welcome_workdir_desc
import mederi.app.shared.generated.resources.ar_welcome_workdir_label
import mederi.app.shared.generated.resources.ar_welcome_skip
import mederi.app.shared.generated.resources.ar_welcome_workdir_title
import mederi.app.shared.generated.resources.ar_welcome_workdir_windows_hint
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.settings.ArSettingsField
import xyz.mederi.ui.aeroui.settings.ArWorkingDirectoryHints
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero UI 风格环境安装与就绪模态窗 (ArWelcomeModal)
 *
 * 渲染运行时检测/安装流程（[ArInstallStage] 驱动）+ 可跳过的工作目录前置阶段：
 * 路径预填当前真值，确认经 [onSetWorkingDirectory] 落盘，跳过不写；C 盘与旧数据残留提示随输入即时呈现。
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
    /** 软件级工作目录真值（"-" = 缺数据占位；预填输入框，未设置时回落到默认路径） */
    workingDirectory: String? = null,
    /** 旧数据残留提示（桌面宿主探测到 ~/.mederi 旧目录时为 true；遥控端 false） */
    legacyDataDirectoryHint: Boolean = false,
    /** 跳过工作目录阶段（不调用 set；默认已自动落位） */
    onSkipWorkingDirectory: () -> Unit = {},
    /** 「浏览」按钮回调：宿主提供原生目录选择器（desktop 宿主后续接线）；Fake 下点击等同确认输入框当前值 */
    onBrowseWorkingDirectory: (String) -> Unit = {},
    /** 「确认」按钮回调：确认并设定工作目录（processIntent(SetWorkingDirectory)） */
    onSetWorkingDirectory: (String) -> Unit = {},
    /** Windows 多盘提示开关（宿主按真实磁盘检测结果传入；UI 不做文件系统探测） */
    suggestNonSystemDrive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    var showWorkdirStage by remember { mutableStateOf(true) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.scrim)
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints {
            // 高度自适应内容，仅设置上限（可用高度的 92%），避免内容少时底部大片空白
            Box(
                modifier = Modifier
                    .clickable(enabled = false, onClick = {})
                    .widthIn(max = 1040.dp)
                    .fillMaxWidth(0.94f)
                    .heightIn(max = maxHeight * 0.92f)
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
                    workdirSetup = if (showWorkdirStage) {
                        {
                            ArWorkingDirectorySetupContent(
                                currentPath = workingDirectory,
                                legacyDataDirectoryHint = legacyDataDirectoryHint,
                                suggestNonSystemDrive = suggestNonSystemDrive,
                                onBrowse = onBrowseWorkingDirectory,
                                onConfirm = { path ->
                                    onSetWorkingDirectory(path)
                                    showWorkdirStage = false
                                },
                                onSkip = {
                                    onSkipWorkingDirectory()
                                    showWorkdirStage = false
                                },
                            )
                        }
                    } else null,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * 工作目录选定阶段（安装引导流程的前置阶段）：
 * 会话数据库、skills、内置浏览器数据与助理工作目录均保存在工作目录，
 * 与 ~/.mederi 的软件基础配置分离；路径输入框预填默认值（可改），确认后才继续。
 */
@Composable
internal fun ArWorkingDirectorySetupContent(
    currentPath: String? = null,
    legacyDataDirectoryHint: Boolean = false,
    suggestNonSystemDrive: Boolean,
    onBrowse: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val defaultPath = stringResource(Res.string.ar_welcome_workdir_default)
    var pathDraft by remember(currentPath) {
        mutableStateOf(currentPath?.takeIf { it.isNotBlank() && it != "-" } ?: defaultPath)
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Header：图标 + 标题 + 用途说明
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
                    imageVector = FeatherIcons.Folder,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(Res.string.ar_welcome_workdir_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.ink,
                    letterSpacing = (-0.4).sp
                )
                Text(
                    text = stringResource(Res.string.ar_welcome_workdir_desc),
                    fontSize = 12.sp,
                    color = colors.muted,
                    lineHeight = 17.sp
                )
            }
        }

        // 2. Windows 多盘提示（仅宿主传参开启时显示，非强制）
        if (suggestNonSystemDrive) {
            ArSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = colors.amberTint,
                borderColor = colors.amber,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = FeatherIcons.Info,
                        contentDescription = null,
                        tint = colors.amber,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(Res.string.ar_welcome_workdir_windows_hint),
                        fontSize = 11.sp,
                        color = colors.ink
                    )
                }
            }
        }

        // 3. 路径输入（预填默认值，可改）+ 浏览按钮
        ArSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = colors.paper,
            borderColor = colors.line,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ArSettingsField(
                    value = pathDraft,
                    onValueChange = { pathDraft = it },
                    label = stringResource(Res.string.ar_welcome_workdir_label),
                    modifier = Modifier.weight(1f),
                )
                ArButton(
                    onClick = { onBrowse(pathDraft.trim().takeIf(String::isNotBlank).orEmpty()) },
                    variant = ArButtonVariant.OUTLINE,
                    text = stringResource(Res.string.ar_welcome_workdir_browse),
                )
            }
        }

        // 4. C 盘/重启生效/旧数据残留提示（随输入即时更新）
        ArWorkingDirectoryHints(path = pathDraft, legacyDataDirectoryHint = legacyDataDirectoryHint)

        // 5. 底部操作栏：可跳过（默认已自动落位，不调用 set）；确认才写入真值
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ArButton(
                onClick = onSkip,
                variant = ArButtonVariant.GHOST,
                text = stringResource(Res.string.ar_welcome_skip),
            )
            ArButton(
                onClick = { onConfirm(pathDraft.trim()) },
                variant = ArButtonVariant.PRIMARY,
                text = stringResource(Res.string.ar_welcome_workdir_confirm),
                enabled = pathDraft.isNotBlank()
            )
        }
    }
}
