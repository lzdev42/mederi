package xyz.mederi.ui.aeroui

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TodoItem
import xyz.mederi.core.contract.models.TodoStatus
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.ui.aeroui.data.projectArSessionOverview
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ArTodoStatusWireContractTest {

    @Test
    fun contract() {
        val inProgress = projectArSessionOverview(
            snapshot(todos = listOf(TodoItem(id = "t1", content = "a", status = TodoStatus.InProgress))),
            rawMessages = emptyList(),
            bgTasks = emptyList(),
        )
        val allStatuses = projectArSessionOverview(
            snapshot(
                todos = listOf(
                    TodoItem(id = "t1", content = "a", status = TodoStatus.Pending),
                    TodoItem(id = "t2", content = "b", status = TodoStatus.InProgress),
                    TodoItem(id = "t3", content = "c", status = TodoStatus.Completed),
                    TodoItem(id = "t4", content = "d", status = TodoStatus.Cancelled),
                    TodoItem(id = "t5", content = "e", status = TodoStatus.Failed),
                ),
            ),
            rawMessages = emptyList(),
            bgTasks = emptyList(),
        )

        val observations = linkedMapOf(
            "TS1_in_progress_wire" to inProgress.todos.single().status,
            "TS2_all_statuses_wire" to allStatuses.todos.joinToString(",") { it.status },
        )
        val outFile = File("build/ar-todo-status-observations.json")
        outFile.parentFile?.mkdirs()
        val json = Json { prettyPrint = true }
        val serializer = MapSerializer(String.serializer(), String.serializer())
        outFile.writeText(json.encodeToString(serializer, observations), Charsets.UTF_8)

        assertEquals("in_progress", observations["TS1_in_progress_wire"], "TS1_in_progress_wire 实际值=${observations["TS1_in_progress_wire"]}")
        assertEquals(
            "pending,in_progress,completed,cancelled,failed",
            observations["TS2_all_statuses_wire"],
            "TS2_all_statuses_wire 实际值=${observations["TS2_all_statuses_wire"]}",
        )
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }

    private fun conversation() = Conversation(
        id = "conv-1",
        projectId = "p1",
        title = "任务",
        status = ConversationStatus.Idle,
        createdAt = NOW - 86_400_000L,
        updatedAt = NOW,
        modelId = null,
        thinkingLevel = null,
        apiKeyId = null,
        draftText = null,
    )

    private fun snapshot(
        todos: List<TodoItem> = emptyList(),
    ) = ConversationSnapshot(
        conversation = conversation(),
        messages = emptyList(),
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
        todos = todos,
    )
}
