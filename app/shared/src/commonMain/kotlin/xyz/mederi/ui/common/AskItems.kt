package xyz.mederi.ui.common

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.QuestionRequest

/**
 * 问询解析结果：记录单个问题的内容与用户回答。
 */
data class ParsedAskItem(
    val id: String,
    val prompt: String,
    val options: List<String> = emptyList(),
    val answer: String? = null,
    val isDeclined: Boolean = false,
)

private val askResultJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class AskResult(
    val answers: List<AskAnswer> = emptyList(),
    val declined: Boolean = false,
    val declineReason: String? = null,
)

@Serializable
private data class AskAnswer(val questionId: String, val answers: List<String>)

internal fun String?.isAskDeclined(): Boolean {
    if (this == null) return false
    if (this == "User declined to answer the questions.") return true
    return runCatching { askResultJson.decodeFromString<AskResult>(this).declined }.getOrDefault(false)
}

/** 仅按 questionId 关联 ask_user 的结构化结果。无法解析的原始数据由工具明细展示。 */
fun parseAskItems(input: Map<String, String>, output: String?): List<ParsedAskItem> {
    val rawQuestions = input["questions"] ?: return emptyList()
    val questions = try {
        askResultJson.decodeFromString<List<QuestionRequest.Question>>(rawQuestions)
    } catch (_: SerializationException) {
        return emptyList()
    }
    if (questions.any { it.id.isBlank() || it.prompt.isBlank() } ||
        questions.map { it.id }.toSet().size != questions.size
    ) return emptyList()

    val isDeclined = output.isAskDeclined()
    val answersById = if (output != null && !isDeclined) {
        try {
            askResultJson.decodeFromString<AskResult>(output).answers.groupBy { it.questionId }
        } catch (_: SerializationException) {
            emptyMap()
        }
    } else {
        emptyMap()
    }
    return questions.map { question ->
        val answers = answersById[question.id]?.singleOrNull()?.answers
        ParsedAskItem(
            id = question.id,
            prompt = question.prompt,
            options = question.options,
            answer = answers?.takeIf { it.any(String::isNotBlank) }?.joinToString(", "),
            isDeclined = isDeclined,
        )
    }
}
