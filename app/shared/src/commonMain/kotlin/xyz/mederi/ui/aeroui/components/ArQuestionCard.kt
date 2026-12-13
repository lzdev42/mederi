package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import compose.icons.FeatherIcons
import compose.icons.feathericons.HelpCircle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_question_expired
import mederi.app.shared.generated.resources.ar_question_failure_reason
import mederi.app.shared.generated.resources.ar_question_submission_failed
import mederi.app.shared.generated.resources.ar_question_submitting
import mederi.app.shared.generated.resources.question_cancel
import mederi.app.shared.generated.resources.question_custom_placeholder
import mederi.app.shared.generated.resources.question_free_input_tag
import mederi.app.shared.generated.resources.question_input_placeholder
import mederi.app.shared.generated.resources.question_multi_tag
import mederi.app.shared.generated.resources.question_next
import mederi.app.shared.generated.resources.question_prev
import mederi.app.shared.generated.resources.question_single_tag
import mederi.app.shared.generated.resources.question_submit
import mederi.app.shared.generated.resources.question_title
import mederi.app.shared.generated.resources.tool_action_ask_answered
import mederi.app.shared.generated.resources.tool_action_ask_declined
import mederi.app.shared.generated.resources.tool_action_ask_unanswered
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.QuestionRequest
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** Answers stay as a view draft until submission. Resolution is supplied by workspace state. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArQuestionCard(
    request: QuestionRequest,
    answers: List<List<String>>?,
    declined: Boolean,
    submitting: Boolean,
    failed: Boolean,
    expired: Boolean = false,
    failureReason: String? = null,
    onSubmit: (List<List<String>>) -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    if (answers != null || declined) {
        ArQuestionSummary(request, answers.orEmpty(), declined, modifier)
        return
    }
    if (expired) {
        ArSurface(modifier.fillMaxWidth(), color = colors.bgSurfaceStrong) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            ) {
                Text(
                    text = stringResource(Res.string.ar_question_expired),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        return
    }
    val questions = request.questions
    if (questions.isEmpty()) return

    var draft by rememberSaveable(request.conversationId, request.id, request.questions, stateSaver = QuestionDraftSaver) {
        mutableStateOf(QuestionDraft(page = 0, answers = List(questions.size) { AnswerDraft() }))
    }
    val page = draft.page.coerceIn(0, questions.lastIndex)
    val question = questions[page]
    val current = draft.answers.getOrElse(page) { AnswerDraft() }
    val setCurrent: (AnswerDraft) -> Unit = { changed ->
        draft = draft.copy(answers = List(questions.size) { index ->
            if (index == page) changed else draft.answers.getOrElse(index) { AnswerDraft() }
        })
    }
    val response = questions.mapIndexed { index, item ->
        draft.answers.getOrElse(index) { AnswerDraft() }.response(item)
    }

    ArSurface(modifier.fillMaxWidth(), color = colors.bgSurfaceStrong) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingLg),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
            ) {
                Icon(
                    imageVector = FeatherIcons.HelpCircle,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(ArDimens.SpacingLg),
                )
                val type = when {
                    question.options.isEmpty() -> Res.string.question_free_input_tag
                    question.multiSelect -> Res.string.question_multi_tag
                    else -> Res.string.question_single_tag
                }
                Text(
                    text = stringResource(Res.string.question_title, page + 1, questions.size) + " · " + stringResource(type),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Text(question.prompt, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            val choiceOptions = question.options.distinct().filter(String::isNotBlank)
            if (choiceOptions.isNotEmpty()) {
                Column(
                    modifier = if (question.multiSelect) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                ) {
                    choiceOptions.forEach { choice ->
                        val selected = choice in current.options
                        ArQuestionOption(choice, selected, question.multiSelect, !submitting) {
                            val updated = when {
                                !question.multiSelect -> listOf(choice)
                                selected -> current.options - choice
                                else -> current.options + choice
                            }
                            setCurrent(current.copy(options = updated))
                        }
                    }
                }
            }
            key(page) {
                ArQuestionTextField(
                    value = current.text,
                    onChange = { setCurrent(current.copy(text = it)) },
                    isCustom = choiceOptions.isNotEmpty(),
                    enabled = !submitting,
                )
            }
            if (submitting || failed) {
                val text = when {
                    submitting -> stringResource(Res.string.ar_question_submitting)
                    !failureReason.isNullOrBlank() -> stringResource(Res.string.ar_question_failure_reason, failureReason)
                    else -> stringResource(Res.string.ar_question_submission_failed)
                }
                Text(
                    text = text,
                    color = if (submitting) colors.textSecondary else colors.red,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
            ) {
                ArButton(
                    text = stringResource(Res.string.question_cancel),
                    onClick = onDecline,
                    variant = ArButtonVariant.GHOST,
                    enabled = !submitting,
                )
                if (page > 0) {
                    ArButton(
                        text = stringResource(Res.string.question_prev),
                        onClick = { draft = draft.copy(page = page - 1) },
                        variant = ArButtonVariant.OUTLINE,
                        enabled = !submitting,
                    )
                }
                if (page < questions.lastIndex) {
                    ArButton(
                        text = stringResource(Res.string.question_next),
                        onClick = { draft = draft.copy(page = page + 1) },
                        enabled = !submitting && response[page].isNotEmpty(),
                    )
                } else {
                    ArButton(
                        text = stringResource(Res.string.question_submit),
                        onClick = { onSubmit(response) },
                        enabled = !submitting && response.all(List<String>::isNotEmpty),
                    )
                }
            }
        }
    }
}

@Composable
private fun ArQuestionOption(choice: String, active: Boolean, multiSelect: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = active,
        onClick = { if (enabled) onSelect() },
        modifier = Modifier.fillMaxWidth().semantics {
            role = if (multiSelect) Role.Checkbox else Role.RadioButton
            if (multiSelect) toggleableState = ToggleableState(active) else selected = active
            if (!enabled) disabled()
        },
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        selectedBg = colors.accentTint,
        unselectedBg = colors.bgInput,
        selectedBorderColor = colors.accent,
        unselectedBorderColor = colors.borderSubtle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            if (multiSelect) {
                Checkbox(
                    checked = active, onCheckedChange = null, enabled = enabled,
                    modifier = Modifier.size(ArDimens.SpacingXl),
                    colors = CheckboxDefaults.colors(checkedColor = colors.accentSolid, uncheckedColor = colors.textMuted),
                )
            } else {
                RadioButton(
                    selected = active, onClick = null, enabled = enabled,
                    modifier = Modifier.size(ArDimens.SpacingXl),
                    colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.textMuted),
                )
            }
            Text(choice, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ArQuestionTextField(value: String, onChange: (String) -> Unit, isCustom: Boolean, enabled: Boolean) {
    val colors = LocalArColors.current
    val label = if (isCustom) Res.string.question_custom_placeholder else Res.string.question_input_placeholder
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = isCustom,
        minLines = if (isCustom) 1 else 2,
        maxLines = if (isCustom) 1 else 5,
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            disabledTextColor = colors.textSecondary,
            focusedLabelColor = colors.accentStrong,
            unfocusedLabelColor = colors.textMuted,
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.borderStrong,
            focusedContainerColor = colors.bgInput,
            unfocusedContainerColor = colors.bgInput,
            cursorColor = colors.accentStrong,
        ),
    )
}

@Composable
private fun ArQuestionSummary(
    request: QuestionRequest,
    answers: List<List<String>>,
    declined: Boolean,
    modifier: Modifier,
) {
    val colors = LocalArColors.current
    ArSurface(modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(ArDimens.SpacingMd),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
        ) {
            Text(
                text = stringResource(if (declined) Res.string.tool_action_ask_declined else Res.string.tool_action_ask_answered),
                color = colors.textSecondary,
                style = MaterialTheme.typography.labelMedium,
            )
            if (!declined) {
                request.questions.forEachIndexed { index, question ->
                    Column(verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                        Text(question.prompt, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        val response = answers.getOrNull(index).orEmpty().joinToString(" · ")
                        Text(
                            text = response.ifBlank { stringResource(Res.string.tool_action_ask_unanswered) },
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

private data class AnswerDraft(val text: String = "", val options: List<String> = emptyList()) {
    fun response(question: QuestionRequest.Question): List<String> {
        val chosen = options.filter { it in question.options && it.isNotBlank() }
        val accepted = if (question.multiSelect) chosen else chosen.take(1)
        val custom = text.trim().takeIf(String::isNotEmpty)
        return (accepted + listOfNotNull(custom)).distinct()
    }
}

private data class QuestionDraft(val page: Int, val answers: List<AnswerDraft>)

// Chat list items may leave the viewport while waiting for the user's answer.
private val QuestionDraftSaver = listSaver<QuestionDraft, Any>(
    save = { draft ->
        buildList {
            add(draft.page)
            draft.answers.forEach { add(ArrayList(listOf(it.text) + it.options)) }
        }
    },
    restore = { saved ->
        QuestionDraft(
            page = saved.first() as Int,
            answers = saved.drop(1).map { item ->
                val values = (item as List<*>).filterIsInstance<String>()
                AnswerDraft(text = values.firstOrNull().orEmpty(), options = values.drop(1))
            },
        )
    },
)
