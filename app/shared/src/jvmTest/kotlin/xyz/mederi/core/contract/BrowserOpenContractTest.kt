package xyz.mederi.core.contract

import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.bridge.MederiModelMapper
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.ui.RightDockPanel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 内置浏览器打开（BROWSER_OPENED）契约观测：CoreEventType 镜像、reducer no-op、
 * CoreEvent JSON 编解码、MederiModelMapper 透传。
 * 观测写 build/browser-open-contract-observations.json。
 */
class BrowserOpenContractTest {

    private companion object {
        val observationFile = File("build/browser-open-contract-observations.json")
        val json = Json { ignoreUnknownKeys = true }
        const val URL = "https://example.com"

        fun record(key: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val payload = buildJsonObject {
                existing.forEach { (name, value) -> put(name, value) }
                put(key, observed)
            }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

    @Test
    fun contractMirrorResolved() {
        // valueOf 抛异常时测试直接失败，不落观测
        val resolved = CoreEventType.valueOf("BROWSER_OPENED").name
        assertEquals("BROWSER_OPENED", resolved)
        record("contract_mirror_resolved", resolved)
    }

    @Test
    fun reducerIsNoop() {
        val conv = Conversation(
            id = "conv-1",
            projectId = "p-1",
            title = "Test Conversation",
            status = ConversationStatus.Idle,
            createdAt = 1000L,
            updatedAt = 1000L,
        )
        val message = ChatMessage(
            id = "m-1",
            conversationId = "conv-1",
            role = ChatRole.User,
            blocks = listOf(ChatBlock.Text(id = "b-1", text = "打开浏览器")),
            createdAt = 1000L,
            completedAt = 1000L,
            parentMessageId = null,
            model = null,
            agent = null,
        )
        val snapshot = ConversationState(
            conversation = conv,
            messages = listOf(message),
            tokenUsage = TokenUsage(),
            cost = CostSummary(),
            activeDockPanel = RightDockPanel.FILES,
        )
        val event = CoreEvent(
            type = CoreEventType.BROWSER_OPENED,
            sessionId = "conv-1",
            payload = mapOf("url" to URL),
        )
        val reduced = ConversationStateReducer.apply(snapshot, event)
        assertEquals(snapshot, reduced)
        record("reducer_noop", if (reduced == snapshot) "unchanged" else "mutated")
    }

    @Test
    fun sseEventDecoded() {
        val event = CoreEvent(
            type = CoreEventType.BROWSER_OPENED,
            sessionId = "s1",
            payload = mapOf("url" to URL),
        )
        val wire = Json.encodeToString(CoreEvent.serializer(), event)
        val decoded = Json.decodeFromString(CoreEvent.serializer(), wire)
        val ok = decoded.type == CoreEventType.BROWSER_OPENED && decoded.payload["url"] == URL
        assertTrue(ok, "BROWSER_OPENED CoreEvent 经 SSE wire 编解码后类型与 payload 应保持")
        record("sse_event_decoded", if (ok) "ok" else "mismatch")
    }

    @Test
    fun mapperPayloadPreserved() {
        val observed = runCatching {
            val coreEvent = MederiEvent(
                type = xyz.mederi.domain.model.EventType.BROWSER_OPENED,
                sessionId = "s1",
                payload = mapOf("url" to URL),
                timestamp = "2026-12-26T00:00:00Z",
            )
            val mapped = MederiModelMapper.toCoreEvent(coreEvent)
            if (mapped.type.name == "BROWSER_OPENED" && mapped.payload["url"] == URL) "preserved" else "dropped"
        }.getOrDefault("dropped")
        record("mapper_payload_preserved", observed)
    }
}
