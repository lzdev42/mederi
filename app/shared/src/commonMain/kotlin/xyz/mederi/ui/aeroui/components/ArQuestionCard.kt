package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckCircle
import compose.icons.feathericons.HelpCircle
import compose.icons.feathericons.XCircle
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_question_expired
import mederi.app.shared.generated.resources.ar_question_failure_reason
import mederi.app.shared.generated.resources.ar_question_submission_failed
import mederi.app.shared.generated.resources.ar_question_submitting
import mederi.app.shared.generated.resources.question_description
import mederi.app.shared.generated.resources.question_decline
import mederi.app.shared.generated.resources.question_decline_reason_back
import mederi.app.shared.generated.resources.question_decline_reason_placeholder
import mederi.app.shared.generated.resources.question_decline_reason_submit
import mederi.app.shared.generated.resources.question_decline_reason_title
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
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArType
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** Answers stay as a view draft until submission. Resolution is supplied by workspace state. */
@Composable
internal fun ArQuestionCard(
    request: QuestionRequest,
    answers: List<List<String>>?,
    declined: Boolean,
    declineReason: String? = null,
    submitting: Boolean,
    failed: Boolean,
    expired: Boolean = false,
    failureReason: String? = null,
    onSubmit: (List<List<String>>) -> Unit,
    onDecline: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val questions = request.questions
    if (questions.isEmpty()) return
    if (answers != null || declined) {
        var readOnlyPage by rememberSaveable(request.conversationId, request.id, request.questions) {
            mutableStateOf(0)
        }
        val page = readOnlyPage.coerceIn(0, questions.lastIndex)
        val question = questions[page]
        val picked = answers.orEmpty().getOrNull(page).orEmpty()
        val freeTexts = picked.filter { it.isNotBlank() && it !in question.options }
        val showOptions = question.options.isNotEmpty()
        val readOnlyText = if (declined) {
            declineReason?.takeIf { it.isNotBlank() }
        } else if (!showOptions || freeTexts.isNotEmpty() || picked.none { it.isNotBlank() }) {
            freeTexts.joinToString(" · ").ifBlank { stringResource(Res.string.tool_action_ask_unanswered) }
        } else {
            null
        }
        // 记录态：沉下去的平层外壳 + 中性色头部（对比待答卡：浮起强面 + 强调色 + 表单控件）。
        ArSurface(modifier.fillMaxWidth(), color = colors.bgSurface) {
            ArEventCard(
                initiallyExpanded = true,
                headerTag = "ar-question-header",
                bodyTag = "ar-question-body",
                leading = {
                    Icon(
                        imageVector = if (declined) FeatherIcons.XCircle else FeatherIcons.CheckCircle,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(14.dp),
                    )
                },
                title = {
                    Text(
                        text = stringResource(Res.string.question_title, page + 1, questions.size),
                        fontSize = ArType.Body,
                        fontWeight = FontWeight.Medium,
                        color = colors.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(6.dp))
                    ArBadge(
                        text = stringResource(
                            if (declined) Res.string.tool_action_ask_declined else Res.string.tool_action_ask_answered,
                        ),
                        color = if (declined) colors.amberTint else colors.bgSubtle,
                        textColor = if (declined) colors.amber else colors.textSecondary,
                    )
                },
                body = {
                    Text(
                        question.prompt,
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = ArType.Prose,
                            lineHeight = ArType.ProseLineHeight,
                        ),
                    )
                    ArQuestionDescriptionFold(question)
                    val choiceOptions = question.options.distinct().filter(String::isNotBlank)
                    if (choiceOptions.isNotEmpty()) {
                        Column(
                            modifier = if (question.multiSelect) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                        ) {
                            choiceOptions.forEachIndexed { index, choice ->
                                ArAnsweredOption(
                                    index = index,
                                    choice = choice,
                                    selected = choice in picked,
                                    multiSelect = question.multiSelect,
                                )
                            }
                        }
                    }
                    if (readOnlyText != null) {
                        Text(
                            text = readOnlyText,
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Body),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(ArDimens.RadiusSm))
                                .background(colors.bgInput)
                                .border(ArDimens.BorderThin, colors.borderSubtle, RoundedCornerShape(ArDimens.RadiusSm))
                                .padding(horizontal = 11.dp, vertical = 8.dp)
                                .testTag("ar-question-answer-text"),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (page > 0) {
                            ArButton(
                                text = stringResource(Res.string.question_prev),
                                onClick = { readOnlyPage = page - 1 },
                                variant = ArButtonVariant.GHOST,
                                size = ArControlSize.S,
                            )
                        }
                        if (page < questions.lastIndex) {
                            ArButton(
                                text = stringResource(Res.string.question_next),
                                onClick = { readOnlyPage = page + 1 },
                                variant = ArButtonVariant.GHOST,
                                size = ArControlSize.S,
                            )
                        }
                    }
                },
            )
        }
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
    var draft by rememberSaveable(request.conversationId, request.id, request.questions, stateSaver = QuestionDraftSaver) {
        mutableStateOf(QuestionDraft(page = 0, answers = List(questions.size) { AnswerDraft() }))
    }
    var rejecting by rememberSaveable(request.conversationId, request.id) { mutableStateOf(false) }
    var rejectReason by rememberSaveable(request.conversationId, request.id) { mutableStateOf("") }
    if (rejecting) {
        ArSurface(modifier.fillMaxWidth(), color = colors.bgSurfaceStrong) {
            ArEventCard(
                initiallyExpanded = true,
                headerTag = "ar-question-header",
                bodyTag = "ar-question-body",
                leading = {
                    Icon(
                        imageVector = FeatherIcons.HelpCircle,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(14.dp),
                    )
                },
                title = {
                    Text(
                        text = stringResource(Res.string.question_decline_reason_title),
                        fontSize = ArType.Body,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                },
                body = {
                    OutlinedTextField(
                        value = rejectReason,
                        onValueChange = { rejectReason = it },
                        enabled = !submitting,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(Res.string.question_decline_reason_placeholder)) },
                        textStyle = TextStyle(fontSize = ArType.Prose),
                        minLines = 2,
                        maxLines = 5,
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
                    if (submitting || failed) {
                        val text = when {
                            submitting -> stringResource(Res.string.ar_question_submitting)
                            !failureReason.isNullOrBlank() -> stringResource(Res.string.ar_question_failure_reason, failureReason)
                            else -> stringResource(Res.string.ar_question_submission_failed)
                        }
                        Text(
                            text = text,
                            color = if (submitting) colors.textSecondary else colors.red,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ArButton(
                            text = stringResource(Res.string.question_decline_reason_back),
                            onClick = { rejecting = false },
                            variant = ArButtonVariant.OUTLINE,
                            enabled = !submitting,
                            size = ArControlSize.S,
                        )
                        ArButton(
                            text = stringResource(Res.string.question_decline_reason_submit),
                            onClick = { onDecline(rejectReason.trim()) },
                            variant = ArButtonVariant.PRIMARY,
                            enabled = !submitting && rejectReason.isNotBlank(),
                            size = ArControlSize.S,
                        )
                    }
                },
            )
        }
        return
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
    val type = when {
        question.options.isEmpty() -> Res.string.question_free_input_tag
        question.multiSelect -> Res.string.question_multi_tag
        else -> Res.string.question_single_tag
    }

    ArSurface(modifier.fillMaxWidth(), color = colors.bgSurfaceStrong) {
        ArEventCard(
            initiallyExpanded = true,
            headerTag = "ar-question-header",
            bodyTag = "ar-question-body",
            leading = {
                Icon(
                    imageVector = FeatherIcons.HelpCircle,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(14.dp),
                )
            },
            title = {
                Text(
                    text = stringResource(Res.string.question_title, page + 1, questions.size),
                    fontSize = ArType.Body,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(type),
                    fontSize = ArType.Caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
                ArBadge(
                    text = stringResource(Res.string.tool_action_ask_unanswered),
                    color = colors.accentTint,
                    textColor = colors.accentStrong,
                )
            },
            body = {
                Text(
                    question.prompt,
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = ArType.Prose,
                        lineHeight = ArType.ProseLineHeight,
                    ),
                )
                ArQuestionDescriptionFold(question)
                val choiceOptions = question.options.distinct().filter(String::isNotBlank)
                if (choiceOptions.isNotEmpty()) {
                    Column(
                        modifier = if (question.multiSelect) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
                    ) {
                        choiceOptions.forEachIndexed { index, choice ->
                            val selected = choice in current.options
                            ArQuestionOption(index, choice, selected, question.multiSelect, !submitting) {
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
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Footnote),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ArButton(
                        text = stringResource(Res.string.question_decline),
                        onClick = { rejecting = true },
                        variant = ArButtonVariant.GHOST,
                        enabled = !submitting,
                        size = ArControlSize.S,
                    )
                    if (page > 0) {
                        ArButton(
                            text = stringResource(Res.string.question_prev),
                            onClick = { draft = draft.copy(page = page - 1) },
                            variant = ArButtonVariant.OUTLINE,
                            enabled = !submitting,
                            size = ArControlSize.S,
                        )
                    }
                    if (page < questions.lastIndex) {
                        ArButton(
                            text = stringResource(Res.string.question_next),
                            onClick = { draft = draft.copy(page = page + 1) },
                            enabled = !submitting && response[page].isNotEmpty(),
                            size = ArControlSize.S,
                        )
                    } else {
                        ArButton(
                            text = stringResource(Res.string.question_submit),
                            onClick = { onSubmit(response) },
                            enabled = !submitting && response.all(List<String>::isNotEmpty),
                            size = ArControlSize.S,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun ArQuestionDescriptionFold(question: QuestionRequest.Question) {
    if (question.description.isBlank()) return
    var expanded by remember(question.id) { mutableStateOf(false) }
    ArAccordionRow(
        title = stringResource(Res.string.question_description),
        isExpanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.testTag("ar-question-desc"),
        headModifier = Modifier.testTag("ar-question-desc-header"),
        borderless = true,
        titleFillsWidth = true,
        bodyContent = {
            Box(Modifier.fillMaxWidth().testTag("ar-question-desc-body")) {
                ArMarkdown(
                    content = question.description,
                    compact = true,
                    enableScrollOverride = false,
                )
            }
        },
    )
}

@Composable
private fun ArQuestionOption(
    index: Int,
    choice: String,
    active: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val colors = LocalArColors.current
    ArSelectableRow(
        isSelected = active,
        onClick = { if (enabled) onSelect() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).testTag("ar-question-option-$index").semantics {
            role = if (multiSelect) Role.Checkbox else Role.RadioButton
            if (multiSelect) toggleableState = ToggleableState(active) else selected = active
            if (!enabled) disabled()
        },
        contentAlignment = Alignment.Center,
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        selectedBg = colors.accentTint,
        unselectedBg = colors.bgInput,
        selectedBorderColor = colors.accent,
        unselectedBorderColor = colors.borderSubtle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier.size(12.dp)
                    .clip(CircleShape)
                    .background(if (active) colors.accentSolid else Color.Transparent)
                    .border(ArDimens.BorderThin, if (active) colors.accentSolid else colors.textMuted, CircleShape),
            )
            Text(
                text = choice,
                modifier = Modifier.weight(1f).testTag("ar-question-option-text-$index"),
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Body),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 已回答 / 已拒绝卡的只读选项行（记录态，非表单控件）：
 * 选中 = accent 淡底 + accent 边 + 实心圆点 + 主文字；未选中 = 无底无框 + 弱化文字 + 空心点。
 * 语义仍暴露 role / selected（或 toggleableState）/ disabled，与待答选项行同名 tag。
 */
@Composable
private fun ArAnsweredOption(
    index: Int,
    choice: String,
    selected: Boolean,
    multiSelect: Boolean,
) {
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(ArDimens.RadiusSm)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(if (selected) colors.accentTint else Color.Transparent)
            .border(ArDimens.BorderThin, if (selected) colors.accent else Color.Transparent, shape)
            .testTag("ar-question-option-$index")
            .semantics {
                role = if (multiSelect) Role.Checkbox else Role.RadioButton
                if (multiSelect) toggleableState = ToggleableState(selected) else this.selected = selected
                disabled()
            }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(12.dp)
                .clip(CircleShape)
                .background(if (selected) colors.accentSolid else Color.Transparent)
                .border(ArDimens.BorderThin, if (selected) colors.accentSolid else colors.textMuted, CircleShape),
        )
        Text(
            text = choice,
            modifier = Modifier.weight(1f),
            color = if (selected) colors.textPrimary else colors.textMuted,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = ArType.Body),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArQuestionTextField(value: String, onChange: (String) -> Unit, isCustom: Boolean, enabled: Boolean) {
    val colors = LocalArColors.current
    val label = if (isCustom) Res.string.question_custom_placeholder else Res.string.question_input_placeholder
    if (isCustom) {
        ArTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = stringResource(label),
            size = ArControlSize.M,
            enabled = enabled,
        )
    } else {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(label)) },
            textStyle = TextStyle(fontSize = ArType.Prose),
            minLines = 2,
            maxLines = 5,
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
