package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArDemoFixtures
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArSubtaskOverview
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey

/**
 * 高仿真假数据仓库实现（按职责组合 Settings / Dock / Overview / Runtime 四个子仓储）
 */
class ArFakeRepository private constructor(
    playbackScope: CoroutineScope,
    private val overviewRepo: ArFakeOverviewRepository,
    private val runtimeRepo: ArFakeRuntimeRepository,
) : ArRepository,
    ArSettingsRepository by ArFakeSettingsRepository(),
    ArDockRepository by ArFakeDockRepository(),
    ArOverviewRepository by overviewRepo,
    ArRuntimeRepository by runtimeRepo {

    internal constructor(playbackScope: CoroutineScope) : this(
        playbackScope = playbackScope,
        overviewRepo = ArFakeOverviewRepository(),
        runtimeRepo = ArFakeRuntimeRepository(),
    )

    constructor() : this(CoroutineScope(Dispatchers.Default))

    private val workspacesFlow = MutableStateFlow(ArDemoFixtures.sampleWorkspaces)
    private val sessionsMap = mutableMapOf<String, MutableStateFlow<List<ArSessionItem>>>()
    private val messageFlows = MutableStateFlow<Map<String, MutableStateFlow<List<ArMessageItem>>>>(emptyMap())
    private val conversationRuns = MutableStateFlow<Map<String, ArFakeConversationRun>>(emptyMap())
    private val requirementsMap = mutableMapOf<String, MutableStateFlow<List<ArRequirementItem>>>()
    private val documentsMap = mutableMapOf<String, MutableStateFlow<List<ArDocumentItem>>>()
    private val subagentLifecycle = ArFakeSubagentLifecycle()
    private val agentJobsMap = mutableMapOf<String, MutableStateFlow<List<ArAgentJob>>>()
    private val assistantSessionsFlow = MutableStateFlow(ArDemoFixtures.sampleAssistantSessions)
    private val workingDirectoryFlow = MutableStateFlow("~")
    private val scope = playbackScope

    init {
        val defaultWorkspaceId = ArDemoFixtures.sampleWorkspaces.first().id
        val defaultSessionId = ArDemoFixtures.sampleSessions.first().id

        sessionsMap[defaultWorkspaceId] = MutableStateFlow(ArDemoFixtures.sampleSessions)
        val assistantId = ArDemoFixtures.sampleAssistantSessions.first().id
        messageFlows.value = mapOf(
            defaultSessionId to MutableStateFlow(
                ArDemoFixtures.sampleMessages +
                    ArExecutionApprovalFixtures.message(defaultSessionId) +
                    ArInteractionFixtures.workspacePlan(defaultSessionId),
            ),
            assistantId to MutableStateFlow(listOf(ArInteractionFixtures.assistantQuestion(assistantId))),
        )
        requirementsMap[defaultWorkspaceId] = MutableStateFlow(ArDemoFixtures.sampleRequirements)
        documentsMap[defaultWorkspaceId] = MutableStateFlow(ArDemoFixtures.sampleDocuments)
        agentJobsMap[defaultSessionId] = MutableStateFlow(ArDemoFixtures.sampleAgentJobs)
    }

    override fun observeWorkspaces(): Flow<List<ArWorkspaceItem>> = workspacesFlow.asStateFlow()

    override fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>> =
        sessionsMap.getOrPut(workspaceId) {
            MutableStateFlow(ArDemoFixtures.sampleSessions.map { it.copy(projectId = workspaceId) })
        }.asStateFlow()

    override fun observeAssistantSessions(): Flow<List<ArSessionItem>> = assistantSessionsFlow.asStateFlow()

    override fun observeWorkingDirectory(): Flow<String> = workingDirectoryFlow.asStateFlow()

    override fun observeMessages(sessionId: String): Flow<List<ArMessageItem>> =
        messages(sessionId, ArDemoFixtures.sampleMessages).asStateFlow()

    override fun observeConversationRun(conversationId: String): Flow<ArConversationRun> =
        conversationRun(conversationId).state

    private fun messages(
        conversationId: String,
        initial: List<ArMessageItem> = emptyList(),
    ): MutableStateFlow<List<ArMessageItem>> {
        messageFlows.update { flows ->
            if (conversationId in flows) flows else flows + (conversationId to MutableStateFlow(initial))
        }
        return messageFlows.value.getValue(conversationId)
    }

    private fun conversationRun(conversationId: String): ArFakeConversationRun {
        conversationRuns.update { runs ->
            if (conversationId in runs) runs else runs + (conversationId to ArFakeConversationRun(scope))
        }
        return conversationRuns.value.getValue(conversationId)
    }

    override fun observeRequirements(workspaceId: String): Flow<List<ArRequirementItem>> =
        requirementsMap.getOrPut(workspaceId) {
            MutableStateFlow(ArDemoFixtures.sampleRequirements.map { it.copy(projectId = workspaceId) })
        }.asStateFlow()

    override fun observeDocuments(workspaceId: String): Flow<List<ArDocumentItem>> =
        documentsMap.getOrPut(workspaceId) {
            MutableStateFlow(ArDemoFixtures.sampleDocuments)
        }.asStateFlow()

    override fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>> =
        agentJobsMap.getOrPut(sessionId) {
            MutableStateFlow(emptyList())
        }.asStateFlow()

    override suspend fun resolveQuestion(
        conversationId: String, questionId: String, answers: List<List<String>>,
    ): Result<Unit> = updateInteraction(ArInteractionKey(conversationId, questionId)) { interaction ->
        val question = interaction as ArConversationInteraction.Question
        check(question.answers == null && !question.declined)
        if (answers.isEmpty()) {
            question.copy(declined = true)
        } else {
            require(answers.size == question.request.questions.size)
            question.request.questions.zip(answers).forEach { (prompt, values) ->
                require(values.isNotEmpty() && values.none(String::isBlank))
                if (prompt.options.isEmpty()) {
                    require(values.size == 1)
                } else {
                    require(values.count { it !in prompt.options } <= 1)
                    require(prompt.multiSelect || values.size <= 2)
                }
            }
            question.copy(answers = answers.map { it.toList() })
        }
    }

    override suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean): Result<Unit> {
        val key = ArInteractionKey(conversationId, planId)
        val result = updateInteraction(key) { interaction ->
            val plan = interaction as ArConversationInteraction.Plan
            check(plan.request.status == "PENDING")
            plan.copy(request = plan.request.copy(status = if (approved) "APPROVED" else "REJECTED"))
        }
        if (result.isSuccess) {
            val messages = messageFlows.value.getValue(conversationId)
            val plan = messages.value.firstNotNullOf { message ->
                (message.interaction as? ArConversationInteraction.Plan)?.takeIf { it.key == key }
            }
            overviewRepo.recordPlanCreatedOrDecided(
                sessionId = conversationId,
                planId = plan.request.id,
                title = plan.request.title,
                status = if (approved) "in_progress" else "voided",
                subtasks = plan.request.subtasks.map {
                    ArSubtaskOverview(it.index, it.name, if (approved) "in_progress" else "voided", it.hasSpec)
                },
            )
            if (approved) {
                val jobs = agentJobsMap.getOrPut(conversationId) { MutableStateFlow(emptyList()) }
                subagentLifecycle.dispatch(plan.request, jobs, messages)
            }
        }
        return result
    }

    override suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int?): Result<String> =
        runCatching {
            val plan = messageFlows.value[conversationId]?.value.orEmpty().firstNotNullOfOrNull { message ->
                (message.interaction as? ArConversationInteraction.Plan)?.takeIf { it.request.id == planId }
            }
            if (plan != null) {
                if (subtaskIndex == null) {
                    ArInteractionFixtures.planDocument(planId)
                } else {
                    val sub = plan.request.subtasks.first { it.index == subtaskIndex }
                    "# Spec · ${sub.name}\n\n- 计划 ID：`$planId`\n- 子任务索引：#${sub.index + 1}\n- 当前状态：`${sub.status}`\n"
                }
            } else {
                val overviewPlan = overviewRepo.findPlan(conversationId, planId) ?: error("Plan not found")
                if (subtaskIndex == null) {
                    buildString {
                        appendLine("# ${overviewPlan.title}")
                        appendLine()
                        overviewPlan.subtasks.forEach { sub ->
                            appendLine("- **${sub.index + 1}. ${sub.name}** (`${sub.status}`)")
                        }
                    }
                } else {
                    val sub = overviewPlan.subtasks.first { it.index == subtaskIndex }
                    "# Spec · ${sub.name}\n\n- 计划 ID：`$planId`\n- 子任务索引：#${sub.index + 1}\n- 当前状态：`${sub.status}`\n"
                }
            }
        }

    private fun updateInteraction(
        key: ArInteractionKey,
        transform: (ArConversationInteraction) -> ArConversationInteraction,
    ): Result<Unit> = runCatching {
        val messages = messageFlows.value[key.conversationId] ?: error("Conversation not found")
        messages.update { current ->
            val index = current.indexOfFirst { it.interaction?.key == key }
            check(index >= 0)
            val message = current[index]
            val updated = message.copy(interaction = transform(checkNotNull(message.interaction)))
            current.toMutableList().apply { this[index] = updated }
        }
    }

    override suspend fun resolveExecutionApproval(
        conversationId: String,
        requestId: String,
        approved: Boolean,
    ): Result<Unit> = updateInteraction(ArInteractionKey(conversationId, requestId)) { interaction ->
        val execution = interaction as ArConversationInteraction.Execution
        check(execution.decision == null)
        execution.copy(decision = approved)
    }

    override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> {
        if (!hasConversation(conversationId)) return missingConversation()
        overviewRepo.recordUserPrompt(conversationId, input.model?.id, input.text)
        updateSessionMetadata(conversationId) { session ->
            session.copy(
                updatedAt = "刚刚",
                modelId = input.model?.id ?: session.modelId,
                thinkingLevel = input.thinkingLevel ?: session.thinkingLevel,
                apiKeyId = input.apiKeyId ?: session.apiKeyId,
                draftText = "",
            )
        }
        return conversationRun(conversationId).send(messages(conversationId), input)
    }

    override suspend fun rollbackAndSend(
        conversationId: String,
        targetMessageId: String,
        input: ChatPromptInput,
    ): Result<Unit> {
        if (!hasConversation(conversationId)) return missingConversation()
        val result = conversationRun(conversationId).rollbackAndSend(messages(conversationId), targetMessageId, input)
        if (result.isSuccess) {
            overviewRepo.recordUserPrompt(conversationId, input.model?.id, input.text)
        }
        return result
    }

    override suspend fun abort(conversationId: String): Result<Unit> {
        if (!hasConversation(conversationId)) return missingConversation()
        conversationRun(conversationId).abort(messages(conversationId))
        return Result.success(Unit)
    }

    override suspend fun dismissConversationFeedback(conversationId: String, feedbackId: String): Result<Unit> {
        if (!hasConversation(conversationId)) return missingConversation()
        return conversationRun(conversationId).dismiss(feedbackId)
    }

    override suspend fun updateConversationSettings(
        conversationId: String,
        input: UpdateConversationSettingsInput,
    ): Result<Unit> = runCatching {
        require(hasConversation(conversationId)) { "Conversation not found" }
        updateSessionMetadata(conversationId) { session ->
            session.copy(
                modelId = input.model?.id ?: input.model?.name,
                thinkingLevel = input.thinkingLevel,
                apiKeyId = input.apiKeyId,
                draftText = input.draftText,
            )
        }
    }

    override suspend fun updateSessionPlanApproval(conversationId: String, approvalMode: String): Result<Unit> =
        runCatching {
            require(hasConversation(conversationId)) { "Conversation not found" }
            updateSessionMetadata(conversationId) { it.copy(planApprovalMode = approvalMode) }
        }

    override suspend fun createProject(input: CreateProjectInput): Result<ArWorkspaceItem> = runCatching {
        val name = input.name.trim()
        val directory = input.directory.trim()
        require(name.isNotBlank() && directory.isNotBlank()) { "项目名称与目录不能为空" }
        val newWorkspace = ArWorkspaceItem(
            id = "ws-${currentTimeMillis()}",
            name = name,
            path = directory,
            hint = "新建工作区",
            branch = "main",
            branches = listOf("main", "dev"),
            sandboxMode = "controlled",
            planApprovalMode = "manual",
            apiKey = "default",
            model = "nex-n2.6",
            reasoning = "MEDIUM",
        )
        workspacesFlow.update { it + newWorkspace }
        sessionsMap[newWorkspace.id] = MutableStateFlow(emptyList())
        requirementsMap[newWorkspace.id] = MutableStateFlow(emptyList())
        documentsMap[newWorkspace.id] = MutableStateFlow(emptyList())
        newWorkspace
    }

    override suspend fun renameProject(projectId: String, name: String): Result<Unit> = runCatching {
        val trimmed = name.trim()
        require(trimmed.isNotBlank()) { "项目名称不能为空" }
        require(workspacesFlow.value.any { it.id == projectId }) { "Project not found" }
        workspacesFlow.update { list -> list.map { if (it.id == projectId) it.copy(name = trimmed) else it } }
    }

    override suspend fun deleteProject(projectId: String): Result<Unit> = runCatching {
        require(workspacesFlow.value.size > 1) { "至少保留一个工作区" }
        require(workspacesFlow.value.any { it.id == projectId }) { "Project not found" }
        val projectSessions = sessionsMap[projectId]?.value.orEmpty()
        projectSessions.forEach { deleteSession(it.id) }
        sessionsMap.remove(projectId)
        requirementsMap.remove(projectId)
        documentsMap.remove(projectId)
        workspacesFlow.update { list -> list.filterNot { it.id == projectId } }
    }

    override suspend fun switchWorkspaceBranch(workspaceId: String, branch: String): Result<Unit> = runCatching {
        val trimmed = branch.trim()
        require(trimmed.isNotBlank()) { "分支名不能为空" }
        require(workspacesFlow.value.any { it.id == workspaceId }) { "Workspace not found" }
        workspacesFlow.update { list ->
            list.map { ws ->
                if (ws.id != workspaceId) ws
                else ws.copy(
                    branch = trimmed,
                    branches = if (trimmed in ws.branches) ws.branches else ws.branches + trimmed,
                )
            }
        }
    }

    private fun updateSessionMetadata(conversationId: String, transform: (ArSessionItem) -> ArSessionItem) {
        assistantSessionsFlow.update { list ->
            list.map { if (it.id == conversationId) transform(it) else it }
        }
        sessionsMap.values.forEach { flow ->
            flow.update { list -> list.map { if (it.id == conversationId) transform(it) else it } }
        }
    }

    private fun hasConversation(conversationId: String): Boolean =
        assistantSessionsFlow.value.any { it.id == conversationId } ||
            sessionsMap.values.any { sessions -> sessions.value.any { it.id == conversationId } }

    private fun missingConversation(): Result<Unit> =
        Result.failure(IllegalArgumentException("Conversation not found"))

    override suspend fun updateRequirementStatus(requirementId: String, newStatus: ArRequirementStatus): Result<Unit> {
        requirementsMap.values.forEach { flow ->
            flow.update { list ->
                list.map { req ->
                    if (req.id == requirementId) req.copy(status = newStatus) else req
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun addRequirement(
        workspaceId: String,
        title: String,
        desc: String,
        status: ArRequirementStatus
    ): Result<ArRequirementItem> {
        val flow = requirementsMap.getOrPut(workspaceId) { MutableStateFlow(emptyList()) }
        val newItem = ArRequirementItem(
            id = "req-${currentTimeMillis()}",
            projectId = workspaceId,
            title = title,
            status = status,
            category = "方案",
            description = desc,
            updatedAt = "刚刚"
        )
        flow.update { it + newItem }
        return Result.success(newItem)
    }

    override suspend fun updateRequirement(requirement: ArRequirementItem): Result<Unit> {
        val flow = requirementsMap.getOrPut(requirement.projectId) { MutableStateFlow(emptyList()) }
        flow.update { list ->
            list.map { if (it.id == requirement.id) requirement else it }
        }
        return Result.success(Unit)
    }

    override suspend fun deleteRequirement(requirementId: String): Result<Unit> {
        requirementsMap.values.forEach { flow ->
            flow.update { list -> list.filterNot { it.id == requirementId } }
        }
        return Result.success(Unit)
    }

    override suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType): Result<ArSessionItem> {
        return when (type) {
            ArSessionType.WORK -> {
                val wsId = workspaceId ?: return Result.failure(IllegalArgumentException("工作会话必须挂载工作区"))
                val flow = sessionsMap.getOrPut(wsId) { MutableStateFlow(emptyList()) }
                val ws = workspacesFlow.value.firstOrNull { it.id == wsId }
                val newSession = ArSessionItem(
                    id = "s-${currentTimeMillis()}",
                    projectId = wsId,
                    title = title,
                    updatedAt = "刚刚",
                    statusText = "空闲",
                    isRunning = false,
                    tokenUsage = "0k",
                    maxTokens = "1.08M",
                    usedPercent = 0,
                    type = ArSessionType.WORK,
                    modelId = ws?.model,
                    thinkingLevel = ws?.reasoning,
                    planApprovalMode = ws?.planApprovalMode,
                )
                flow.update { listOf(newSession) + it }
                messageFlows.update { it + (newSession.id to MutableStateFlow(emptyList())) }
                Result.success(newSession)
            }
            ArSessionType.ASSISTANT_MAIN, ArSessionType.ASSISTANT_SIDE -> {
                val newSession = ArSessionItem(
                    id = "side-${currentTimeMillis()}",
                    projectId = "",
                    title = title,
                    updatedAt = "刚刚",
                    statusText = "空闲",
                    isRunning = false,
                    tokenUsage = "0k",
                    maxTokens = "1.08M",
                    usedPercent = 0,
                    type = type
                )
                assistantSessionsFlow.update { listOf(newSession) + it }
                messageFlows.update { it + (newSession.id to MutableStateFlow(emptyList())) }
                Result.success(newSession)
            }
        }
    }

    override suspend fun renameSession(sessionId: String, title: String): Result<Unit> = runCatching {
        val trimmed = title.trim()
        require(trimmed.isNotBlank()) { "会话名称不能为空" }
        require(hasConversation(sessionId)) { "Conversation not found" }
        updateSessionMetadata(sessionId) { it.copy(title = trimmed) }
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> = runCatching {
        require(hasConversation(sessionId)) { "Conversation not found" }
        val isMain = assistantSessionsFlow.value.any { it.id == sessionId && it.type == ArSessionType.ASSISTANT_MAIN }
        require(!isMain) { "不能删除主要聊天" }
        conversationRuns.value[sessionId]?.abort(messages(sessionId))
        assistantSessionsFlow.update { list -> list.filterNot { it.id == sessionId } }
        sessionsMap.values.forEach { flow -> flow.update { list -> list.filterNot { it.id == sessionId } } }
        messageFlows.update { it - sessionId }
        conversationRuns.update { it - sessionId }
        agentJobsMap.remove(sessionId)
        overviewRepo.removeSession(sessionId)
    }

    override suspend fun setWorkingDirectory(path: String): Result<Unit> = runCatching {
        val trimmed = path.trim()
        require(trimmed.isNotBlank()) { "工作目录不能为空" }
        workingDirectoryFlow.value = trimmed
    }

    override suspend fun cancelAgentJob(jobId: String): Result<Unit> {
        val (sessionId, jobs) = agentJobsMap.entries.firstOrNull { (_, jobs) -> jobs.value.any { it.id == jobId } }
            ?: return Result.failure(IllegalArgumentException("Agent job not found"))
        val messages = messages(sessionId)
        return subagentLifecycle.cancel(jobs, messages, jobId)
    }
}
