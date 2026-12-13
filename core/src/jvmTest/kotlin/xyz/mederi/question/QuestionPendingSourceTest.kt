package xyz.mederi.question

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import kotlin.test.Test
import kotlin.test.assertEquals

class QuestionPendingSourceTest {
    @Test
    fun pendingQuestionSource() = runBlocking {
        val events = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 8)
        val requester = QuestionRequester("sess_test", events)
        val questions = listOf(
            Question(id = "q1", prompt = "第一问", options = listOf("A", "B")),
            Question(id = "q2", prompt = "第二问", multiSelect = true),
        )

        var requested = ""
        val collector = launch {
            requested = events.first { it.type == EventType.QUESTION_REQUESTED }
                .payload.getValue("questionId")
        }

        val asker = launch { requester.request(questions) }
        withTimeout(5_000) { while (requested.isEmpty()) yield() }

        val pending = requester.pendingQuestion()
        val idMatches = if (pending?.questionId == requested) 1 else 0
        val questionCount = pending?.questions?.size ?: 0

        requester.resolve(requested, listOf(listOf("A"), emptyList()))
        asker.join()
        collector.cancel()
        val cleared = if (requester.pendingQuestion() == null) 1 else 0

        println("MEDERI_CASES:{\"CASE_PENDING_ID_MATCHES_EVENT\":$idMatches,\"CASE_PENDING_QUESTIONS_SIZE\":$questionCount,\"CASE_PENDING_CLEARED_AFTER_RESOLVE\":$cleared}")
        assertEquals(1, idMatches)
        assertEquals(2, questionCount)
        assertEquals(1, cleared)
    }
}
