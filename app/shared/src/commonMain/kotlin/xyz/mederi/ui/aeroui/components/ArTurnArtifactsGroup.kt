package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import mederi.app.shared.generated.resources.ar_turn_artifacts_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArDocumentRef
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArTurnArtifact
import xyz.mederi.ui.aeroui.board.ArBoardCard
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
    Column(
        modifier = modifier.fillMaxWidth().testTag("ar-turn-artifacts-group"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(Res.string.ar_turn_artifacts_title, artifacts.size),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            letterSpacing = 0.5.sp,
        )
        artifacts.forEach { artifact ->
            key(artifact.key) {
                when (artifact) {
                    is ArTurnArtifact.KanbanCard -> ArBoardCard(
                        requirement = artifact.requirement,
                        onClick = if (artifact.missing) null else { { onOpenKanban(artifact.requirement) } },
                        missing = artifact.missing,
                        modifier = Modifier.testTag("ar-turn-artifact-${artifact.requirement.id}"),
                    )
                    is ArTurnArtifact.Plan -> ArSurface(
                        modifier = Modifier.fillMaxWidth().testTag("ar-turn-artifact-plan-${artifact.planId}"),
                        color = colors.bgSurface,
                        onClick = if (artifact.missing || artifact.projectId.isBlank()) null else { { onOpenPlan(artifact) } },
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ArBadge(
                                    text = stringResource(Res.string.ar_turn_artifact_kind_plan),
                                    color = colors.accentTint,
                                    textColor = colors.accentStrong,
                                )
                                if (artifact.status.isNotBlank()) {
                                    ArBadge(text = planStatusText(artifact.status))
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                if (artifact.version > 0) {
                                    Text(
                                        text = stringResource(Res.string.ar_task_drawer_plan_version, artifact.version),
                                        fontSize = 10.sp,
                                        color = colors.textMuted,
                                    )
                                }
                            }
                            Text(
                                text = artifact.title,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (artifact.summary.isNotBlank()) {
                                Text(
                                    text = artifact.summary,
                                    fontSize = 10.sp,
                                    color = colors.textSecondary,
                                    lineHeight = 14.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    is ArTurnArtifact.Document -> ArSurface(
                        modifier = Modifier.fillMaxWidth().testTag("ar-turn-artifact-doc-${artifact.ref.docId}"),
                        color = colors.bgSurface,
                        onClick = { onOpenDocument(artifact.ref) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ArBadge(
                                text = stringResource(Res.string.ar_turn_artifact_kind_document),
                                color = colors.accentTint,
                                textColor = colors.accentStrong,
                            )
                            Text(
                                text = artifact.ref.title,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = stringResource(
                                    Res.string.ar_turn_artifact_doc_meta,
                                    artifact.ref.lineCount,
                                    artifact.ref.charCount,
                                ),
                                fontSize = 10.sp,
                                color = colors.textMuted,
                            )
                        }
                    }
                }
            }
        }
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
