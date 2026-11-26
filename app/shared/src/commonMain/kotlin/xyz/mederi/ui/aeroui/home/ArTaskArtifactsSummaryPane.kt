package xyz.mederi.ui.aeroui.home

import xyz.mederi.ui.aeroui.components.arSubagentRoleLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Activity
import compose.icons.feathericons.Archive
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.FileText
import compose.icons.feathericons.Layers
import compose.icons.feathericons.Package
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_summary_empty_artifacts_desc
import mederi.app.shared.generated.resources.ar_summary_empty_artifacts_title
import mederi.app.shared.generated.resources.ar_summary_empty_history_desc
import mederi.app.shared.generated.resources.ar_summary_empty_history_title
import mederi.app.shared.generated.resources.ar_summary_empty_running_desc
import mederi.app.shared.generated.resources.ar_summary_empty_running_title
import mederi.app.shared.generated.resources.ar_summary_running_count
import mederi.app.shared.generated.resources.ar_summary_tab_artifacts
import mederi.app.shared.generated.resources.ar_summary_tab_history
import mederi.app.shared.generated.resources.ar_summary_tab_running
import mederi.app.shared.generated.resources.ar_summary_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 右侧面板：正在执行的任务、已执行任务与任务生产物汇总
 *
 * 当前为架构就绪的优雅占位视图（Placeholder），支持 Tab 切换，
 * 预留标准数据插槽，后续直接接入 AiCore 真实任务流与文件产物。
 */
@Composable
fun ArTaskArtifactsSummaryPane(
    modifier: Modifier = Modifier,
    runningJobs: List<ArAgentJob> = emptyList(),
    completedJobs: List<ArAgentJob> = emptyList(),
    artifacts: List<ArDocumentItem> = emptyList()
) {
    val colors = LocalArColors.current
    var selectedTab by remember { mutableStateOf(SummaryTab.RUNNING) }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .background(colors.bgPanel.copy(alpha = 0.5f))
            .border(
                width = 1.dp,
                color = colors.borderSubtle.copy(alpha = 0.5f),
                shape = RoundedCornerShape(0.dp)
            )
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        // 1. 顶部 Header 标题行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.tint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = FeatherIcons.Layers,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(13.dp)
                    )
                }

                Text(
                    text = stringResource(Res.string.ar_summary_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink
                )
            }

            // 徽标指示
            Text(
                text = stringResource(Res.string.ar_summary_running_count, runningJobs.size),
                fontSize = 11.sp,
                color = if (runningJobs.isNotEmpty()) colors.accentStrong else colors.muted
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. 分类切换 Tabs (执行中 / 历史记录 / 交付产物)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                .background(colors.surface)
                .border(1.dp, colors.line, RoundedCornerShape(ArDimens.RadiusSm))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SummaryTab.entries.forEach { tab ->
                val isSelected = selectedTab == tab
                val count = when (tab) {
                    SummaryTab.RUNNING -> runningJobs.size
                    SummaryTab.HISTORY -> completedJobs.size
                    SummaryTab.ARTIFACTS -> artifacts.size
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) colors.panel else Color.Transparent)
                        .clickable { selectedTab = tab },
                    contentAlignment = Alignment.Center
                ) {
                    val tabLabel = stringResource(tab.labelRes)
                    Text(
                        text = "$tabLabel${if (count > 0) " ($count)" else ""}",
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) colors.ink else colors.muted
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 3. 内容与空态占位区
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when (selectedTab) {
                SummaryTab.RUNNING -> {
                    if (runningJobs.isEmpty()) {
                        EmptySummaryState(
                            icon = FeatherIcons.Activity,
                            title = stringResource(Res.string.ar_summary_empty_running_title),
                            description = stringResource(Res.string.ar_summary_empty_running_desc),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(runningJobs, key = { it.id }) { job ->
                                JobItemCard(job)
                            }
                        }
                    }
                }

                SummaryTab.HISTORY -> {
                    if (completedJobs.isEmpty()) {
                        EmptySummaryState(
                            icon = FeatherIcons.Archive,
                            title = stringResource(Res.string.ar_summary_empty_history_title),
                            description = stringResource(Res.string.ar_summary_empty_history_desc),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(completedJobs, key = { it.id }) { job ->
                                JobItemCard(job)
                            }
                        }
                    }
                }

                SummaryTab.ARTIFACTS -> {
                    if (artifacts.isEmpty()) {
                        EmptySummaryState(
                            icon = FeatherIcons.Package,
                            title = stringResource(Res.string.ar_summary_empty_artifacts_title),
                            description = stringResource(Res.string.ar_summary_empty_artifacts_desc),
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(artifacts, key = { it.id }) { art ->
                                ArtifactItemCard(art)
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

private enum class SummaryTab(val labelRes: StringResource) {
    RUNNING(Res.string.ar_summary_tab_running),
    HISTORY(Res.string.ar_summary_tab_history),
    ARTIFACTS(Res.string.ar_summary_tab_artifacts)
}

@Composable
private fun EmptySummaryState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ArDimens.RadiusMd))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(ArDimens.RadiusMd))
            .padding(horizontal = 20.dp, vertical = 28.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.tint),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accentStrong,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = description,
            fontSize = 11.5.sp,
            color = colors.muted,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center
        )
        }
    }
}

@Composable
private fun JobItemCard(job: ArAgentJob) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = job.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink
            )
            Text(
                text = arSubagentRoleLabel(job.role),
                fontSize = 10.sp,
                color = colors.muted
            )
        }
        Text(
            text = job.durationText,
            fontSize = 10.sp,
            color = colors.faint
        )
    }
}

@Composable
private fun ArtifactItemCard(artifact: ArDocumentItem) {
    val colors = LocalArColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.line, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = FeatherIcons.FileText,
            contentDescription = null,
            tint = colors.accentStrong,
            modifier = Modifier.size(16.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artifact.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink
            )
            Text(
                text = artifact.time,
                fontSize = 10.sp,
                color = colors.muted
            )
        }
    }
}
