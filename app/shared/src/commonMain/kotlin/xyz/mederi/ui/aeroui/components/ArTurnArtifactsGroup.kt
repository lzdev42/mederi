package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Package
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_project_plan_status_approved
import mederi.app.shared.generated.resources.ar_project_plan_status_completed
import mederi.app.shared.generated.resources.ar_project_plan_status_in_progress
import mederi.app.shared.generated.resources.ar_project_plan_status_pending
import mederi.app.shared.generated.resources.ar_project_plan_status_unknown
import mederi.app.shared.generated.resources.ar_project_plan_status_voided
import mederi.app.shared.generated.resources.ar_task_drawer_plan_version
import mederi.app.shared.generated.resources.ar_turn_artifact_doc_meta
import mederi.app.shared.generated.resources.ar_turn_artifact_kind_document
import mederi.app.shared.generated.resources.ar_turn_artifact_kind_plan
import mederi.app.shared.generated.resources.ar_turn_artifact_missing
import mederi.app.shared.generated.resources.ar_turn_artifacts_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArTurnArtifact
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** 会话轮次尾部的「本轮生成物」卡片组：看板卡 / 计划卡 / 文档卡共用视觉语言，各自独立路由。 */
@Composable
internal fun ArTurnArtifactsGroup(
    artifacts: List<ArTurnArtifact>,
    onOpenKanban: (ArRequirementItem) -> Unit,
    onOpenPlan: (ArTurnArtifact.Plan) -> Unit,
    onOpenDocument: (ArDocumentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    Box(modifier.fillMaxWidth().testTag("ar-turn-artifacts-group")) {
        ArEventCard(
            headerTag = "ar-artifacts-header",
            bodyTag = "ar-artifacts-body",
            leading = { Icon(FeatherIcons.Package, null, Modifier.size(14.dp), tint = colors.accentStrong) },
            title = {
                Text(
                    stringResource(Res.string.ar_turn_artifacts_title, artifacts.size),
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
            },
            body = {
                artifacts.forEach { artifact ->
                    key(artifact.key) {
                        when (artifact) {
                            is ArTurnArtifact.KanbanCard -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                    .background(colors.bgSubtle)
                                    .clickable(enabled = !artifact.missing) { onOpenKanban(artifact.requirement) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("ar-turn-artifact-${artifact.requirement.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ArBadge(
                                    text = artifact.requirement.type.localizedLabel(),
                                    color = colors.accentTint,
                                    textColor = colors.accentStrong,
                                )
                                Text(
                                    text = artifact.requirement.title,
                                    fontSize = ArType.Footnote,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                ArBadge(text = artifact.requirement.status.localizedLabel())
                                if (artifact.missing) {
                                    ArBadge(text = stringResource(Res.string.ar_turn_artifact_missing))
                                }
                            }
                            is ArTurnArtifact.Plan -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                    .background(colors.bgSubtle)
                                    .clickable(enabled = !artifact.missing && artifact.projectId.isNotBlank()) {
                                        onOpenPlan(artifact)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("ar-turn-artifact-plan-${artifact.planId}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ArBadge(
                                    text = stringResource(Res.string.ar_turn_artifact_kind_plan),
                                    color = colors.accentTint,
                                    textColor = colors.accentStrong,
                                )
                                Text(
                                    text = artifact.title,
                                    fontSize = ArType.Footnote,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (artifact.status.isNotBlank()) {
                                    ArBadge(text = planStatusText(artifact.status))
                                }
                                if (artifact.version > 0) {
                                    Text(
                                        text = stringResource(Res.string.ar_task_drawer_plan_version, artifact.version),
                                        fontSize = ArType.Caption,
                                        color = colors.textMuted,
                                    )
                                }
                            }
                            is ArTurnArtifact.Document -> Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                    .background(colors.bgSubtle)
                                    .clickable { onOpenDocument(artifact.ref) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("ar-turn-artifact-doc-${artifact.ref.docId}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ArBadge(
                                    text = stringResource(Res.string.ar_turn_artifact_kind_document),
                                    color = colors.accentTint,
                                    textColor = colors.accentStrong,
                                )
                                Text(
                                    text = artifact.ref.title,
                                    fontSize = ArType.Footnote,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(
                                        Res.string.ar_turn_artifact_doc_meta,
                                        artifact.ref.lineCount,
                                        artifact.ref.charCount,
                                    ),
                                    fontSize = ArType.Caption,
                                    color = colors.textMuted,
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun planStatusText(status: String): String = when (status.uppercase()) {
    "PENDING_APPROVAL" -> stringResource(Res.string.ar_project_plan_status_pending)
    "APPROVED" -> stringResource(Res.string.ar_project_plan_status_approved)
    "IN_PROGRESS" -> stringResource(Res.string.ar_project_plan_status_in_progress)
    "COMPLETED" -> stringResource(Res.string.ar_project_plan_status_completed)
    "VOIDED" -> stringResource(Res.string.ar_project_plan_status_voided)
    else -> stringResource(Res.string.ar_project_plan_status_unknown)
}
