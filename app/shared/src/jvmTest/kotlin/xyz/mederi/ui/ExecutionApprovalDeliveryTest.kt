package xyz.mederi.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.theme.AppTheme
import xyz.mederi.ui.appstate.AppState
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class ExecutionApprovalDeliveryTest {
    private fun request(id: String = "request-1", conversation: String = "conversation-1") = ExecutionApprovalRequest(
        id, conversation, "child-1", "bash", command = "curl https://example.com", cwd = "/workspace",
        access = "network",
    )
    private fun snapshot(requests: List<ExecutionApprovalRequest>) = ConversationState(
        conversation = Conversation("conversation-1", "project", "Title", ConversationStatus.WaitingUser, 1, 1),
        messages = emptyList(), tokenUsage = TokenUsage(), cost = CostSummary(), pendingExecutionApprovals = requests,
    )
    private suspend fun until(predicate: () -> Boolean) = withTimeout(5000) { while (!predicate()) delay(10) }

    @Test
    fun allLiveRequestsRemainOutsideWorkTraceAndOtherConversationsAreExcluded() {
        val requests = listOf(request(), request("request-2"), request("foreign", "conversation-2"))
        val state = snapshot(requests)
        val items = computeChatItems(emptyList(), isWorking = false, snapshot = state)
        val cards = items.filterIsInstance<ChatListItem.ExecutionApproval>()
        assertEquals(listOf("request-1", "request-2"), cards.map { it.request.id })
        assertEquals(cards.size, cards.map { it.key }.distinct().size)
        assertTrue(items.none { it is ChatListItem.WorkTraceBlock })
        assertTrue(computeChatItems(emptyList(), false, snapshot(emptyList())).isEmpty())
    }

}
