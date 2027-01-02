package xyz.mederi.question

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.tools.AgentTools
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ask_user 每题 description 字段契约观测：schema 必填、空串放行、工具透传、旧事件兼容解码。
 * 每个用例输出一行 ACCEPTANCE_JSON 供验收采集。
 */
class AskUserDescriptionCoreTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun emitObservation(caseId: String, value: String) {
        println("ACCEPTANCE_JSON:{\"$caseId\":\"$value\"}")
    }

    @Test
    fun core_schema_required() {
        val descriptor = AgentTools.AskUserQuestionArg.serializer().descriptor
        val index = descriptor.getElementIndex("description")
        val observed = if (!descriptor.isElementOptional(index)) "required" else "optional"
        emitObservation("core_schema_required", observed)
        assertEquals("required", observed)
    }

    @Test
    fun core_missing_rejected() {
        val result = runCatching {
            json.decodeFromString<AgentTools.AskUserArgs>("""{"questions":[{"id":"q1","prompt":"p"}]}""")
        }
        val observed = if (result.exceptionOrNull() is SerializationException) "rejected" else "accepted"
        emitObservation("core_missing_rejected", observed)
        assertEquals("rejected", observed)
    }

    @Test
    fun core_empty_allowed() {
        val args = json.decodeFromString<AgentTools.AskUserArgs>(
            """{"questions":[{"id":"q1","prompt":"p","description":""}]}"""
        )
        val value = args.questions[0].description
        val observed = "ok|" + value.ifEmpty { "empty" }
        emitObservation("core_empty_allowed", observed)
        assertEquals("ok|empty", observed)
    }

    @Test
    fun core_tool_carries_description() = runBlocking {
        val bus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16)
        val requester = QuestionRequester("s1", bus)
        val tools = AgentTools(
            sessionId = "s1",
            historyStore = InMemoryHistoryStore(),
            sessionStore = null,
            eventBus = bus,
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            questionRequester = requester,
            skills = null
        )
        val args = AgentTools.AskUserArgs(
            listOf(AgentTools.AskUserQuestionArg(id = "q1", prompt = "p", description = "desc-alpha"))
        )
        val work = async { tools.AskUserTool().execute(args) }
        var pending: PendingQuestion? = null
        withTimeout(5_000) {
            while (pending == null) {
                pending = requester.pendingQuestion()
                if (pending == null) delay(10)
            }
        }
        val p = checkNotNull(pending)
        val observed = p.questions.first().description
        assertEquals(true, requester.resolve(p.questionId, listOf(listOf("A"))))
        work.await()
        emitObservation("core_tool_carries_description", observed)
        assertEquals("desc-alpha", observed)
    }

    @Test
    fun core_legacy_event_wire() {
        val oldQuestion = json.decodeFromString<Question>("""{"id":"q1","prompt":"p"}""")
        val newQuestion = json.decodeFromString<Question>("""{"id":"q1","prompt":"p","description":"desc-bravo"}""")
        val observed = "${oldQuestion.description.ifEmpty { "empty" }}|${newQuestion.description}"
        emitObservation("core_legacy_event_wire", observed)
        assertEquals("", oldQuestion.description)
        assertEquals("desc-bravo", newQuestion.description)
        assertEquals("empty|desc-bravo", observed)
    }
}
