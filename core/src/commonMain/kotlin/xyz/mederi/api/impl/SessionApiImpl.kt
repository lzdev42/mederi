package xyz.mederi.api.impl

import kotlinx.coroutines.flow.Flow
import xyz.mederi.api.CreateSessionRequest
import xyz.mederi.api.RawMessageDto
import xyz.mederi.api.RenameSessionRequest
import xyz.mederi.api.SendMessageRequest
import xyz.mederi.api.SessionApi
import xyz.mederi.api.exception.mederiCall
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.FileDiff
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.ModelRequestRecord
import xyz.mederi.domain.model.Session
import xyz.mederi.question.PendingQuestion
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.session.SessionManager
import xyz.mederi.skills.domain.SkillInfo

/**
 * SessionApi 实现。
 */
class SessionApiImpl(private val sessionManager: SessionManager) : SessionApi {

    override suspend fun list(): List<Session> = mederiCall { sessionManager.list() }

    override suspend fun create(request: CreateSessionRequest): Session = mederiCall {
        sessionManager.create(
            agentConfig = request.agentConfig,
            projectId = request.projectId,
            title = request.title,
            env = request.env
        )
    }

    override suspend fun get(id: String): Session = mederiCall { sessionManager.require(id) }

    override suspend fun ensureMainAssistantConversation(): Session = mederiCall {
        sessionManager.ensureMainAssistantConversation()
    }

    override suspend fun createAssistantConversation(title: String): Session = mederiCall {
        sessionManager.createAssistantConversation(title)
    }

    override suspend fun rename(id: String, request: RenameSessionRequest): Session = mederiCall {
        sessionManager.rename(id, request.title)
    }

    override suspend fun delete(id: String) {
        mederiCall { sessionManager.delete(id) }
    }

    override suspend fun abort(id: String) {
        mederiCall { sessionManager.abort(id) }
    }

    override suspend fun abortAndJoin(id: String) {
        mederiCall { sessionManager.abortAndJoin(id) }
    }

    override suspend fun sendMessage(sessionId: String, request: SendMessageRequest) = mederiCall {
        sessionManager.sendMessage(sessionId, request)
    }

    override suspend fun steerMessage(sessionId: String, request: SendMessageRequest) = mederiCall {
        sessionManager.steerMessage(sessionId, request)
    }

    override suspend fun rollbackToMessage(sessionId: String, messageId: String) = mederiCall {
        sessionManager.rollbackToMessage(sessionId, messageId)
    }

    override suspend fun updateAgentConfig(
        sessionId: String,
        agentMode: AgentMode?,
        aiModel: AIModel?,
        reasoningLevel: ReasoningLevel?,
        apiKeyId: String?
    ) = mederiCall {
        sessionManager.updateAgentConfig(sessionId, agentMode, aiModel, reasoningLevel, apiKeyId)
    }

    override suspend fun updateComposeState(
        sessionId: String,
        agentMode: AgentMode,
        aiModel: AIModel?,
        reasoningLevel: ReasoningLevel?,
        apiKeyId: String?,
        draftText: String
    ) = mederiCall {
        sessionManager.updateComposeState(sessionId, agentMode, aiModel, reasoningLevel, apiKeyId, draftText)
    }

    override suspend fun resolveQuestion(
        sessionId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean,
        declineReason: String?
    ) = mederiCall {
        sessionManager.resolveQuestion(sessionId, questionId, answers, declined, declineReason)
    }

    override suspend fun getPendingQuestion(sessionId: String): PendingQuestion? = mederiCall {
        sessionManager.getPendingQuestion(sessionId)
    }

    override suspend fun isWaitingOnUser(sessionId: String): Boolean = mederiCall {
        sessionManager.isWaitingOnUser(sessionId)
    }

    override suspend fun getPlanAcceptanceReport(sessionId: String, planId: String): String =
        mederiCall { sessionManager.getPlanAcceptanceReport(sessionId, planId) }

    override suspend fun resolvePlanApproval(
        sessionId: String,
        planId: String,
        approved: Boolean
    ) = mederiCall {
        sessionManager.resolvePlanApproval(sessionId, planId, approved)
    }

    override suspend fun resolvePlanVoidRequest(
        sessionId: String,
        planId: String,
        approved: Boolean
    ) = mederiCall {
        sessionManager.resolvePlanVoidRequest(sessionId, planId, approved)
    }

    override suspend fun compressHistory(sessionId: String) = mederiCall {
        sessionManager.compressHistory(sessionId)
    }

    override suspend fun listMessages(sessionId: String): List<Message> = mederiCall {
        sessionManager.listMessages(sessionId)
    }

    override suspend fun listModelRequests(sessionId: String): List<ModelRequestRecord> = mederiCall {
        sessionManager.listModelRequests(sessionId)
    }

    override suspend fun listAllModelRequests(): List<ModelRequestRecord> = mederiCall {
        sessionManager.listAllModelRequests()
    }

    override suspend fun getMessage(sessionId: String, messageId: String): Message = mederiCall {
        sessionManager.getMessage(sessionId, messageId)
    }

    override suspend fun contextUsedTokens(sessionId: String): Int = mederiCall {
        sessionManager.contextUsedTokens(sessionId)
    }

    override suspend fun listRawMessages(sessionId: String): List<RawMessageDto> = mederiCall {
        sessionManager.listRawMessages(sessionId).map {
            RawMessageDto(
                seq = it.seq,
                messageId = it.messageId,
                role = it.role,
                payload = it.payload,
                createdAt = it.createdAt,
                // 4 诊断列：从 RawMessageRecord（HistoryStore 已抽取落库）同名透传
                modelId = it.modelId,
                durationMs = it.durationMs,
                finishReason = it.finishReason,
                status = it.status
            )
        }
    }

    override suspend fun getSubagentReport(agentId: String): xyz.mederi.tools.subagent.SubagentManager.SubagentReportData? = mederiCall {
        sessionManager.getSubagentReport(agentId)
    }

    override suspend fun listSubagentsForSession(sessionId: String): List<xyz.mederi.tools.subagent.SubagentManager.BackgroundAgent> = mederiCall {
        sessionManager.listSubagentsForSession(sessionId)
    }

    override suspend fun stopSubagent(agentId: String) = mederiCall {
        sessionManager.stopSubagent(agentId)
        Unit
    }

    override suspend fun listBackgroundTasksForSession(sessionId: String): List<xyz.mederi.tools.background.BackgroundTaskManager.BackgroundTaskEntry> = mederiCall {
        sessionManager.listBackgroundTasksForSession(sessionId)
    }

    override suspend fun stopBackgroundTask(taskId: String): String? = mederiCall {
        sessionManager.stopBackgroundTask(taskId)
    }

    override suspend fun stopBrowserTask(taskId: String): String? = mederiCall {
        sessionManager.stopBrowserTask(taskId)
    }

    override suspend fun listActiveSkills(sessionId: String): List<SkillInfo> =
        mederiCall { sessionManager.listActiveSkills(sessionId) }

    override suspend fun activateSkill(sessionId: String, skillName: String): SkillInfo =
        mederiCall { sessionManager.activateSkill(sessionId, skillName) }

    override suspend fun deactivateSkill(sessionId: String, skillName: String) {
        mederiCall { sessionManager.deactivateSkill(sessionId, skillName) }
    }

    override suspend fun getFileDiffs(sessionId: String, messageId: String?): List<FileDiff> = mederiCall {
        sessionManager.getFileDiffs(sessionId, messageId)
    }

    override fun events(sessionId: String): Flow<MederiEvent> =
        sessionManager.events(sessionId)

    override fun events(): Flow<MederiEvent> = sessionManager.events()
}
