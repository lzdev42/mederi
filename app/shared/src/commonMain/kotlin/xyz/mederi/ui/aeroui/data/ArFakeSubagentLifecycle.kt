package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.ui.aeroui.ArAgentDispatchItem
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArSubagentEvent

/** Finite, in-memory jobs for the ArUI preview. The conversation and overview receive the same transitions. */
internal class ArFakeSubagentLifecycle {
    private val background = CoroutineScope(Dispatchers.Default)
    private val transitions = Mutex()

    suspend fun dispatch(
        request: PlanApprovalRequest,
        jobs: MutableStateFlow<List<ArAgentJob>>,
        messages: MutableStateFlow<List<ArMessageItem>>,
    ) {
        val started = request.subtasks.map { subtask ->
            ArAgentJob(
                id = "${request.conversationId}:${request.id}:${subtask.index}",
                name = subtask.name,
                role = "EXECUTOR",
                description = subtask.name,
            )
        }
        if (started.isEmpty()) return

        transitions.withLock {
            jobs.update { it + started }
            val dispatch = ArSubagentEvent.Dispatched(started.map { ArAgentDispatchItem(it.id, it.name, it.role) })
            messages.update { it + timelineMessage("subagent-dispatch:${request.id}", dispatch) }
        }
        started.forEachIndexed { index, agent ->
            background.launch {
                val elapsedMs = 1400L + index * 1100L
                delay(elapsedMs)
                finish(jobs, messages, agent.id) { active ->
                    active.copy(
                        status = ArAgentStatus.SUCCESS,
                        durationText = "${elapsedMs / 1000.0}s",
                        resultSummary = "已完成「${active.name}」。",
                    )
                }
            }
        }
    }

    suspend fun cancel(
        jobs: MutableStateFlow<List<ArAgentJob>>, messages: MutableStateFlow<List<ArMessageItem>>, jobId: String,
    ): Result<Unit> = if (finish(jobs, messages, jobId) {
            it.copy(status = ArAgentStatus.CANCELLED, resultSummary = "任务已由用户停止。")
        }
    ) Result.success(Unit) else Result.failure(IllegalStateException("Agent job is not running"))

    private suspend fun finish(
        jobs: MutableStateFlow<List<ArAgentJob>>,
        messages: MutableStateFlow<List<ArMessageItem>>,
        jobId: String,
        transform: (ArAgentJob) -> ArAgentJob,
    ): Boolean = transitions.withLock {
        val job = jobs.value.firstOrNull { it.id == jobId && it.status == ArAgentStatus.RUNNING }
            ?: return@withLock false
        val report = transform(job)
        jobs.update { list -> list.map { if (it.id == jobId) report else it } }
        messages.update {
            it + timelineMessage("subagent-report:$jobId", ArSubagentEvent.Reported(report))
        }
        true
    }

    private fun timelineMessage(id: String, event: ArSubagentEvent) = ArMessageItem(
        id = id,
        isUser = false,
        authorName = "Mederi",
        content = "",
        timestamp = "",
        subagentEvent = event,
    )
}
