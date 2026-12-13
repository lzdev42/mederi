package xyz.mederi.plan

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import java.time.Instant
import xyz.mederi.debug.DebugLog

data class PlanApprovalResult(
    val approved: Boolean,
    val superseded: Boolean = false,
    /** 等待已解除，但批准未提交成功（草案在请求后被改写），工具需重读当前版本。 */
    val failed: Boolean = false
)

class PlanApprovalRequester(
    private val sessionId: String,
    private val eventBus: MutableSharedFlow<MederiEvent>
) {
    private class Pending(
        val id: String,
        val version: Int,
        val commitApproval: () -> Boolean,
        val result: CompletableDeferred<PlanApprovalResult> = CompletableDeferred(),
    )

    private val lock = Any()
    private var pending: Pending? = null

    suspend fun request(
        planId: String,
        planPath: String,
        title: String,
        summary: String = "",
        subtaskCount: Int,
        subtasksJson: String = "",
        version: Int = 1,
        commitApproval: () -> Boolean,
    ): PlanApprovalResult {
        val request = Pending(planId, version, commitApproval)
        synchronized(lock) {
            pending?.result?.complete(PlanApprovalResult(approved = false, superseded = true))
            pending = request
        }

        DebugLog.data(
            "PlanApprovalRequester",
            "emitting PLAN_APPROVAL_REQUESTED",
            "planId=$planId, title='$title', summary='$summary', path='$planPath'"
        )

        val payloadMap = mutableMapOf(
            "planId" to planId,
            "planPath" to planPath,
            "title" to title,
            "summary" to summary,
            "subtaskCount" to subtaskCount.toString(),
            "version" to version.toString(),
        )
        if (subtasksJson.isNotBlank()) {
            payloadMap["subtasks"] = subtasksJson
        }

        return try {
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_APPROVAL_REQUESTED,
                sessionId = sessionId,
                payload = payloadMap,
                timestamp = Instant.now().toString()
            ))
            request.result.await()
        } finally {
            synchronized(lock) { if (pending === request) pending = null }
        }
    }

    suspend fun resolve(planId: String, approved: Boolean): Boolean {
        val (request, failed) = synchronized(lock) {
            val request = pending?.takeIf { it.id == planId } ?: return false
            // 草案在等待期间被改写时 approveDraft 返回 null：仍须解除等待，让工具重读当前版本。
            val failed = approved && !request.commitApproval()
            pending = null
            request to failed
        }
        try {
            eventBus.emit(MederiEvent(
                type = EventType.PLAN_APPROVAL_RESOLVED,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to planId,
                    "approved" to (approved && !failed).toString(),
                    "version" to request.version.toString(),
                ),
                timestamp = Instant.now().toString()
            ))
        } finally {
            request.result.complete(
                if (failed) PlanApprovalResult(approved = false, failed = true)
                else PlanApprovalResult(approved = approved)
            )
        }
        return true
    }

    fun hasPending(): Boolean = synchronized(lock) { pending?.result?.isActive == true }

    fun cancelAll() = synchronized(lock) {
        val request = pending ?: return@synchronized
        pending = null
        // 中断/回滚同样要发终态事件，否则 UI 的 pendingPlanApproval 卡无终态。
        try {
            eventBus.tryEmit(MederiEvent(
                type = EventType.PLAN_APPROVAL_RESOLVED,
                sessionId = sessionId,
                payload = mapOf(
                    "planId" to request.id,
                    "approved" to "false",
                    "version" to request.version.toString(),
                ),
                timestamp = Instant.now().toString()
            ))
        } finally {
            request.result.complete(PlanApprovalResult(approved = false, superseded = true))
        }
    }
}
