package xyz.mederi.ui.aeroui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArDemoFixtures
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.data.ArCompactionOutcome
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.data.ArRepository
import xyz.mederi.ui.aeroui.data.ArRuntimeEnvironmentState
import xyz.mederi.ui.aeroui.data.ArSessionOverviewSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.mvi.ArSessionRun
import xyz.mederi.ui.aeroui.mvi.ArSessionTimeline
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.projectArConversationTimeline
import xyz.mederi.ui.aeroui.settings.ArSettingsCommand
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.settings.toArSandbox
import xyz.mederi.ui.aeroui.settings.toExecutionPermissionMode
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Aero UI 核心工作台 ViewModel
 *
 * 严格遵循 MVI 单向数据流：
 * 1. 上游 Repository 流经切片去重与 [combine] 纯响应式派生 [uiState]（[stateIn]）；
 * 2. 唯一意图分发入口 [processIntent]：纯状态转换委托 [ArWorkspaceReducer]，
 *    含 Repository 副作用的 Intent 按领域拆分并在 viewModelScope 中处理；
 * 3. 依赖契约 [ArRepository]，当前由 [ArFakeRepository] 提供真实状态驱动。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArWorkspaceViewModel(
    private val repository: ArRepository = ArFakeRepository()
) : ViewModel() {

    private val placeholderWorkspace = ArDemoFixtures.sampleWorkspaces.first()

    private val initialState = ArWorkspaceUiState(
        currentWorkspace = placeholderWorkspace,
        currentSession = null,
        activeRoute = ArScreenRoute.HOME,
        themeMode = ArThemeMode.DARK,
        appMode = ArAppMode.CHAT,
        currentBranch = placeholderWorkspace.branch,
        currentSandbox = placeholderWorkspace.sandboxMode,
        currentPlanApproval = placeholderWorkspace.planApprovalMode,
        currentModel = placeholderWorkspace.model,
        currentReasoning = placeholderWorkspace.reasoning,
        overviewExpandedRow = "subagent",
    )

    private val _localState = MutableStateFlow(initialState)

    private val workspaceIdFlow = _localState
        .map { it.currentWorkspace.id }
        .distinctUntilChanged()

    private val selectedSessionIdFlow = _localState
        .map { it.currentSession?.id }
        .distinctUntilChanged()

    private val workspaceSliceFlow = combine(
        repository.observeWorkspaces().distinctUntilChanged(),
        workspaceIdFlow.flatMapLatest { repository.observeWorkSessions(it) }.distinctUntilChanged(),
        repository.observeAssistantSessions().distinctUntilChanged(),
        workspaceIdFlow.flatMapLatest { repository.observeRequirements(it) }.distinctUntilChanged(),
        workspaceIdFlow.flatMapLatest { repository.observeDocuments(it) }.distinctUntilChanged(),
    ) { workspaces, workSessions, assistantSessions, requirements, documents ->
        WorkspaceSlice(workspaces, workSessions, assistantSessions, requirements, documents)
    }

    private val sessionSliceFlow = combine(
        workspaceIdFlow.flatMapLatest { id -> repository.observeDock(id).map { id to it } }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else repository.observeAgentJobs(id)
        }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repository.observeMessages(id)
                .map(::projectArConversationTimeline)
                .flowOn(Dispatchers.Default)
                .map { ArSessionTimeline(id, it) }
        }.distinctUntilChanged(),
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repository.observeConversationRun(id).map { ArSessionRun(id, it) }
        }.distinctUntilChanged(),
        repository.observeSettings().distinctUntilChanged(),
    ) { dockPair, agentJobs, timeline, run, settings ->
        SessionSlice(dockPair, agentJobs, timeline, run, settings)
    }

    private val overviewSliceFlow = combine(
        selectedSessionIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(ArSessionOverviewSnapshot())
            else repository.observeSessionOverview(id)
        }.distinctUntilChanged(),
        repository.observeCompactionThresholdPercent().distinctUntilChanged(),
        repository.observeMcpServers().distinctUntilChanged(),
        repository.observeSkills().distinctUntilChanged(),
        repository.observeSkillsRoot().distinctUntilChanged(),
    ) { overview, thresholdPercent, mcps, skills, skillsRoot ->
        OverviewSlice(overview, thresholdPercent, mcps, skills, skillsRoot)
    }

    private val environmentSliceFlow = combine(
        repository.observeRuntimeEnvironment().distinctUntilChanged(),
        repository.observeWorkingDirectory().distinctUntilChanged(),
    ) { runtime, workingDir ->
        EnvironmentSlice(runtime, workingDir)
    }

    val uiState: StateFlow<ArWorkspaceUiState> = combine(
        _localState,
        workspaceSliceFlow,
        sessionSliceFlow,
        overviewSliceFlow,
        environmentSliceFlow,
    ) { local, ws, sess, ov, env ->
        val syncedWorkspace = ws.workspaces.firstOrNull { it.id == local.currentWorkspace.id }
            ?: ws.workspaces.firstOrNull()
            ?: local.currentWorkspace
        val allSessions = ws.workSessions + ws.assistantSessions
        val syncedSession = local.currentSession?.let { cur ->
            allSessions.firstOrNull { it.id == cur.id } ?: cur
        }
        val activeSessionId = syncedSession?.id
        val activeRun = sess.run?.takeIf { it.sessionId == activeSessionId }
        val activeTimeline = sess.timeline?.takeIf { it.sessionId == activeSessionId }
        val activeDock = local.dock.let { dock ->
            if (sess.dockPair.first == syncedWorkspace.id) dock.copy(snapshot = sess.dockPair.second)
            else dock
        }
        val resolvedApiKeyLabel = local.currentApiKeyId?.let { keyId ->
            sess.settings.providers.firstNotNullOfOrNull { provider ->
                provider.apiKeys.firstOrNull { it.id == keyId }?.name
            }
        } ?: local.currentApiKey

        local.copy(
            currentWorkspace = syncedWorkspace,
            currentBranch = syncedWorkspace.branch,
            currentSession = syncedSession,
            workspaces = ws.workspaces,
            sessions = ws.workSessions,
            assistantSessions = ws.assistantSessions,
            requirements = ws.requirements,
            documents = ws.documents,
            dock = activeDock,
            agentJobs = sess.agentJobs,
            sessionTimeline = activeTimeline,
            sessionRun = activeRun,
            settingsData = sess.settings,
            themeMode = sess.settings.theme,
            currentSandbox = sess.settings.sandboxes[syncedWorkspace.id]?.mode?.toArSandbox()
                ?: local.currentSandbox,
            currentApiKey = resolvedApiKeyLabel,
            settingsProviderId = local.settingsProviderId?.takeIf { id ->
                sess.settings.providers.any { it.id == id }
            },
            openDiagnostic = local.openDiagnostic?.takeIf {
                it.conversationId == activeRun?.sessionId && it.requestId == activeRun.run.feedback?.id
            },
            usedTokens = ov.overview.usedTokens,
            maxTokens = ov.overview.maxTokens,
            thresholdPercent = ov.thresholdPercent,
            requestCount = ov.overview.requestCount,
            cacheHitPercent = ov.overview.cacheHitPercent,
            inputTokensSummary = ov.overview.inputTokensSummary,
            cacheHitSummary = ov.overview.cacheHitSummary,
            outputTokensSummary = ov.overview.outputTokensSummary,
            bgTasks = ov.overview.bgTasks,
            plans = ov.overview.plans,
            todos = ov.overview.todos,
            rawMessages = ov.overview.rawMessages,
            mcps = ov.mcps,
            skills = ov.skills,
            skillsRoot = ov.skillsRoot,
            runtimeTools = env.runtime.tools,
            installStage = env.runtime.installStage,
            terminalLogs = env.runtime.terminalLogs,
            isInstallingTools = env.runtime.isInstalling,
            workingDirectory = env.workingDirectory,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = initialState,
    )

    private val _effects = Channel<ArWorkspaceEffect>(Channel.BUFFERED)
    val effects: Flow<ArWorkspaceEffect> = _effects.receiveAsFlow()

    private var planDocumentJob: Job? = null
    private var draftPersistJob: Job? = null

    fun processIntent(intent: ArWorkspaceIntent) {
        val snapshot = uiState.value

        // 1) 纯状态转换：委托 Reducer（无副作用）
        _localState.update { local ->
            val merged = local.copy(
                currentWorkspace = snapshot.currentWorkspace,
                workspaces = snapshot.workspaces,
                sessions = snapshot.sessions,
                assistantSessions = snapshot.assistantSessions,
                sessionTimeline = snapshot.sessionTimeline,
                sessionRun = snapshot.sessionRun,
                settingsData = snapshot.settingsData,
                themeMode = snapshot.themeMode,
                mcps = snapshot.mcps,
                skills = snapshot.skills,
                bgTasks = snapshot.bgTasks,
            )
            ArWorkspaceReducer.reduce(merged, intent)
        }

        // 2) 含 Repository 副作用 / Effect 的 Intent 按领域分发
        when {
            handleConversationIntent(intent, snapshot) -> Unit
            handleInteractionIntent(intent) -> Unit
            handleWorkspaceAndSessionIntent(intent, snapshot) -> Unit
            handleOverviewIntent(intent, snapshot) -> Unit
            handleSettingsIntent(intent, snapshot) -> Unit
            handleDockIntent(intent) -> Unit
            handleBoardIntent(intent, snapshot) -> Unit
            handleRuntimeIntent(intent) -> Unit
        }
    }

    private fun handleConversationIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.SendMessage -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                val attachments = snapshot.pendingAttachments
                _localState.update {
                    it.copy(
                        pendingAttachments = emptyList(),
                        sessionDrafts = it.sessionDrafts - sessionId,
                    )
                }
                viewModelScope.launch {
                    sendConversationMessage(sessionId, intent.text, snapshot, attachments)
                }
            }
            is ArWorkspaceIntent.SendBoardMessage -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    sendConversationMessage(sessionId, intent.text, snapshot)
                }
            }
            is ArWorkspaceIntent.SubmitHomePrompt -> submitHomePrompt(intent.prompt, snapshot)
            is ArWorkspaceIntent.StopConversation -> {
                if (snapshot.currentSession?.id == intent.sessionId) {
                    launchWithFailureToast { repository.abort(intent.sessionId) }
                }
            }
            is ArWorkspaceIntent.DismissConversationFeedback -> {
                val key = intent.key
                launchWithFailureToast { repository.dismissConversationFeedback(key.conversationId, key.requestId) }
            }
            is ArWorkspaceIntent.ContinueConversation -> {
                val key = intent.key
                if (key.conversationId == snapshot.currentSession?.id && !snapshot.run.isRunning &&
                    snapshot.run.feedback?.let { it.id == key.requestId && it.isStreamInterrupted } == true &&
                    key !in snapshot.resuming
                ) {
                    _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ResumeStarted(key)) }
                    viewModelScope.launch {
                        try {
                            sendConversationMessage(key.conversationId, "Continue", snapshot)
                        } finally {
                            _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.ResumeFinished(key)) }
                        }
                    }
                }
            }
            is ArWorkspaceIntent.SubmitRollback -> submitRollback(intent.key)
            is ArWorkspaceIntent.UpdateComposerDraft -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                draftPersistJob?.cancel()
                draftPersistJob = viewModelScope.launch {
                    delay(350)
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData), intent.text)
                }
            }
            else -> return false
        }
        return true
    }

    private fun handleInteractionIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            is ArWorkspaceIntent.AnswerQuestion -> submitInteraction(intent.key) {
                repository.resolveQuestion(intent.key.conversationId, intent.key.requestId, intent.answers)
            }
            is ArWorkspaceIntent.DecidePlan -> submitInteraction(intent.key) {
                repository.resolvePlanApproval(intent.key.conversationId, intent.key.requestId, intent.approved)
            }
            is ArWorkspaceIntent.DecideExecution -> submitInteraction(intent.key) {
                repository.resolveExecutionApproval(intent.key.conversationId, intent.key.requestId, intent.approved)
            }
            is ArWorkspaceIntent.OpenPlanDocument -> {
                planDocumentJob?.cancel()
                val key = ArInteractionKey(intent.request.conversationId, intent.request.id)
                planDocumentJob = viewModelScope.launch {
                    val result = if (intent.isAcceptanceReport) {
                        repository.getPlanAcceptanceReport(key.conversationId, key.requestId)
                    } else {
                        repository.getPlanDocument(key.conversationId, key.requestId, intent.subtaskIndex)
                    }
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.PlanDocumentLoaded(key, result.getOrNull()))
                    }
                }
            }
            is ArWorkspaceIntent.OpenOverviewPlanDocument -> {
                val sessionId = uiState.value.currentSession?.id ?: return true
                planDocumentJob?.cancel()
                val key = ArInteractionKey(sessionId, intent.plan.id)
                planDocumentJob = viewModelScope.launch {
                    val result = if (intent.isAcceptanceReport) {
                        repository.getPlanAcceptanceReport(sessionId, intent.plan.id)
                    } else {
                        repository.getPlanDocument(sessionId, intent.plan.id, intent.subtaskIndex)
                    }
                    _localState.update {
                        ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.PlanDocumentLoaded(key, result.getOrNull()))
                    }
                }
            }
            ArWorkspaceIntent.ClosePlanDocument -> planDocumentJob?.cancel()
            else -> return false
        }
        return true
    }

    private fun handleWorkspaceAndSessionIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.SwitchAppMode -> {
                if (intent.mode == ArAppMode.AGENT && _localState.value.currentSession == null) {
                    val fallback = snapshot.sessions.firstOrNull()
                    if (fallback != null) {
                        _localState.update { hydrateFromSession(it, fallback, snapshot.currentWorkspace, snapshot.settingsData) }
                    }
                } else {
                    _localState.value.currentSession?.let { s ->
                        _localState.update { hydrateFromSession(it, s, snapshot.currentWorkspace, snapshot.settingsData) }
                    }
                }
            }
            is ArWorkspaceIntent.OpenChat -> {
                val session = snapshot.currentSession ?: snapshot.assistantSessions.firstOrNull()
                if (session != null) {
                    _localState.update {
                        hydrateFromSession(it.copy(currentSession = session), session, snapshot.currentWorkspace, snapshot.settingsData)
                    }
                }
            }
            is ArWorkspaceIntent.SelectWorkspace -> {
                val target = snapshot.workspaces.find { it.id == intent.workspaceId } ?: return true
                val isCurrentlyHome = snapshot.activeRoute == ArScreenRoute.HOME
                val nextSession = if (isCurrentlyHome) null else snapshot.sessions.firstOrNull { it.projectId == target.id }
                _localState.update { local ->
                    val base = local.copy(
                        currentWorkspace = target,
                        currentSession = nextSession,
                        currentBranch = target.branch,
                        currentSandbox = snapshot.settingsData.sandboxes[target.id]?.mode?.toArSandbox()
                            ?: target.sandboxMode,
                        currentPlanApproval = target.planApprovalMode,
                        currentModel = target.model,
                        currentReasoning = resolveReasoningForModel(target.model, target.reasoning, snapshot.settingsData.providers),
                        isWorkspaceModalOpen = false,
                        activeRoute = if (isCurrentlyHome) ArScreenRoute.HOME else ArScreenRoute.WORKSPACE,
                        appMode = ArAppMode.AGENT,
                        pendingAttachments = emptyList(),
                    )
                    if (nextSession != null) hydrateFromSession(base, nextSession, target, snapshot.settingsData) else base
                }
            }
            is ArWorkspaceIntent.CreateWorkspace -> {
                viewModelScope.launch {
                    repository.createProject(CreateProjectInput(intent.name, intent.directory))
                        .onSuccess { created ->
                            _localState.update {
                                it.copy(
                                    currentWorkspace = created,
                                    currentSession = null,
                                    currentBranch = created.branch,
                                    currentSandbox = created.sandboxMode,
                                    currentPlanApproval = created.planApprovalMode,
                                    currentModel = created.model,
                                    currentReasoning = created.reasoning,
                                    isWorkspaceModalOpen = false,
                                )
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.RenameWorkspace -> launchWithFailureToast {
                repository.renameProject(intent.workspaceId, intent.name)
            }
            is ArWorkspaceIntent.DeleteWorkspace -> {
                viewModelScope.launch {
                    repository.deleteProject(intent.workspaceId)
                        .onSuccess {
                            if (snapshot.currentWorkspace.id == intent.workspaceId) {
                                val next = snapshot.workspaces.firstOrNull { it.id != intent.workspaceId }
                                if (next != null) {
                                    _localState.update {
                                        it.copy(currentWorkspace = next, currentSession = null, activeRoute = ArScreenRoute.HOME)
                                    }
                                }
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.SelectSession -> {
                val isAssistant = snapshot.assistantSessions.any { it.id == intent.sessionId }
                val session = snapshot.assistantSessions.find { it.id == intent.sessionId }
                    ?: snapshot.sessions.find { it.id == intent.sessionId }
                    ?: return true
                _localState.update { state ->
                    val next = state.copy(
                        currentSession = session,
                        activeRoute = ArScreenRoute.WORKSPACE,
                        appMode = if (isAssistant) ArAppMode.CHAT else ArAppMode.AGENT,
                        pendingAttachments = emptyList(),
                    )
                    hydrateFromSession(next, session, snapshot.currentWorkspace, snapshot.settingsData)
                }
            }
            is ArWorkspaceIntent.RenameSession -> launchWithFailureToast {
                repository.renameSession(intent.sessionId, intent.title)
            }
            is ArWorkspaceIntent.DeleteSession -> {
                viewModelScope.launch {
                    repository.deleteSession(intent.sessionId)
                        .onSuccess {
                            if (snapshot.currentSession?.id == intent.sessionId) {
                                _localState.update {
                                    it.copy(
                                        currentSession = null,
                                        activeRoute = ArScreenRoute.HOME,
                                        sessionDrafts = it.sessionDrafts - intent.sessionId,
                                    )
                                }
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.ChangeBranch -> launchWithFailureToast {
                repository.switchWorkspaceBranch(snapshot.currentWorkspace.id, intent.branch)
            }
            is ArWorkspaceIntent.ChangeSandbox -> {
                val projectId = snapshot.currentWorkspace.id
                launchWithFailureToast {
                    val base = snapshot.settingsData.sandboxes[projectId] ?: SandboxSettings()
                    repository.updateSandboxSettings(projectId, base.copy(mode = intent.sandbox.toExecutionPermissionMode()))
                }
            }
            is ArWorkspaceIntent.ChangePlanApproval -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                launchWithFailureToast {
                    repository.updateSessionPlanApproval(sessionId, intent.approval)
                }
            }
            is ArWorkspaceIntent.ChangeModel -> {
                val resolvedLevel = resolveReasoningForModel(intent.model, _localState.value.currentReasoning, snapshot.settingsData.providers)
                _localState.update { it.copy(currentReasoning = resolvedLevel) }
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }
            is ArWorkspaceIntent.ChangeReasoning,
            is ArWorkspaceIntent.ChangeApiKey -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    persistConversationSettings(sessionId, _localState.value.copy(settingsData = snapshot.settingsData))
                }
            }
            else -> return false
        }
        return true
    }

    private fun handleOverviewIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.ChangeThresholdPercent -> launchWithFailureToast {
                repository.setCompactionThresholdPercent(intent.percent)
            }
            is ArWorkspaceIntent.ConfirmCompact -> {
                val sessionId = snapshot.currentSession?.id ?: return true
                viewModelScope.launch {
                    repository.compressHistory(sessionId)
                        .onSuccess { outcome ->
                            val key = when (outcome) {
                                ArCompactionOutcome.COMPACTED -> ArWorkspaceEffect.COMPACT_DONE_KEY
                                ArCompactionOutcome.SKIPPED_LOW_TOKENS -> ArWorkspaceEffect.COMPACT_SKIPPED_LOW_TOKENS_KEY
                                ArCompactionOutcome.SKIPPED_TOO_FEW -> ArWorkspaceEffect.COMPACT_SKIPPED_TOO_FEW_KEY
                            }
                            _effects.send(ArWorkspaceEffect.ShowToast(key))
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.ToggleMcp -> {
                val mcp = snapshot.mcps.getOrNull(intent.index) ?: return true
                launchWithFailureToast { repository.setMcpServerEnabled(mcp.name, !mcp.enabled) }
            }
            is ArWorkspaceIntent.RemoveSkill -> {
                val skill = snapshot.skills.getOrNull(intent.index) ?: return true
                launchWithFailureToast { repository.uninstallSkill(skill.name) }
            }
            is ArWorkspaceIntent.StopBgTask -> launchWithFailureToast {
                repository.stopBackgroundTask(intent.taskId)
            }
            is ArWorkspaceIntent.CancelAgentJob -> launchWithFailureToast {
                repository.cancelAgentJob(intent.jobId)
            }
            else -> return false
        }
        return true
    }

    private fun handleSettingsIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.OpenSettings -> {
                if (intent.tab == ArSettingsTab.SANDBOX) {
                    val projectId = snapshot.settingsSandboxProjectId ?: snapshot.currentWorkspace.id
                    launchWithFailureToast { repository.getSandboxStatus(projectId) }
                } else if (intent.tab == ArSettingsTab.SYSTEM) {
                    loadUsageStatistics()
                }
            }
            is ArWorkspaceIntent.SelectSettingsSandboxProject -> launchWithFailureToast {
                repository.getSandboxStatus(intent.projectId)
            }
            is ArWorkspaceIntent.ChangeSettings -> {
                viewModelScope.launch {
                    repository.executeSettingsCommand(intent.command)
                        .onSuccess { providerId ->
                            if (providerId != null && _localState.value.settingsTab == ArSettingsTab.PROVIDERS) {
                                _localState.update {
                                    ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.SelectSettingsProvider(providerId))
                                }
                            }
                        }
                        .onFailure {
                            _localState.update { state ->
                                ArWorkspaceReducer.reduce(state, ArWorkspaceIntent.SettingsSaveFailed)
                            }
                        }
                }
            }
            is ArWorkspaceIntent.DismissNotification -> launchWithFailureToast {
                repository.dismissNotification(intent.id)
            }
            ArWorkspaceIntent.ToggleTheme -> {
                val nextTheme = ArWorkspaceReducer.reduce(snapshot, ArWorkspaceIntent.ToggleTheme).themeMode
                launchWithFailureToast { repository.executeSettingsCommand(ArSettingsCommand.SetTheme(nextTheme)) }
            }
            ArWorkspaceIntent.LoadUsageStatistics -> loadUsageStatistics()
            is ArWorkspaceIntent.SetWorkingDirectory -> launchWithFailureToast {
                repository.setWorkingDirectory(intent.path)
            }
            else -> return false
        }
        return true
    }

    private fun handleDockIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            is ArWorkspaceIntent.SubmitDockCommand -> runDockAction { workspaceId -> submitDockCommand(workspaceId, intent.command) }
            is ArWorkspaceIntent.NavigateDockBrowser -> runDockAction { workspaceId -> navigateDockBrowser(workspaceId, intent.address) }
            ArWorkspaceIntent.BackDockBrowser -> runDockAction { backDockBrowser(it) }
            ArWorkspaceIntent.ForwardDockBrowser -> runDockAction { forwardDockBrowser(it) }
            ArWorkspaceIntent.ReloadDockBrowser -> runDockAction { reloadDockBrowser(it) }
            else -> return false
        }
        return true
    }

    private fun handleBoardIntent(intent: ArWorkspaceIntent, snapshot: ArWorkspaceUiState): Boolean {
        when (intent) {
            is ArWorkspaceIntent.ChangeRequirementStatus -> launchWithFailureToast {
                repository.updateRequirementStatus(intent.requirementId, intent.newStatus)
            }
            is ArWorkspaceIntent.AddNewRequirement -> launchWithFailureToast {
                repository.addRequirement(snapshot.currentWorkspace.id, intent.title, intent.desc, intent.status)
            }
            is ArWorkspaceIntent.UpdateRequirement -> {
                viewModelScope.launch {
                    repository.updateRequirement(intent.requirement)
                        .onSuccess {
                            _localState.update {
                                if (it.activeRequirementDrawer?.id == intent.requirement.id) {
                                    it.copy(activeRequirementDrawer = intent.requirement)
                                } else it
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            is ArWorkspaceIntent.DeleteRequirement -> {
                viewModelScope.launch {
                    repository.deleteRequirement(intent.requirementId)
                        .onSuccess {
                            _localState.update {
                                if (it.activeRequirementDrawer?.id == intent.requirementId) {
                                    it.copy(activeRequirementDrawer = null)
                                } else it
                            }
                        }
                        .onFailure { emitErrorToast(it) }
                }
            }
            else -> return false
        }
        return true
    }

    private fun handleRuntimeIntent(intent: ArWorkspaceIntent): Boolean {
        when (intent) {
            ArWorkspaceIntent.CheckRuntimeEnvironment -> launchWithFailureToast {
                repository.checkRuntimeEnvironment()
            }
            ArWorkspaceIntent.StartInstallTools -> launchWithFailureToast {
                repository.startInstallRuntimeTools()
            }
            ArWorkspaceIntent.RetryInstallTools -> launchWithFailureToast {
                repository.retryInstallRuntimeTools()
            }
            else -> return false
        }
        return true
    }

    private fun submitHomePrompt(prompt: String, snapshot: ArWorkspaceUiState) {
        val promptText = prompt.trim()
        if (promptText.isEmpty()) return
        val attachments = snapshot.pendingAttachments
        _localState.update { it.copy(homeDraft = "", pendingAttachments = emptyList()) }
        val appMode = snapshot.appMode
        if (appMode == ArAppMode.CHAT) {
            val title = promptText.take(18).ifBlank { snapshot.currentSession?.title.orEmpty() }
            viewModelScope.launch {
                repository.createSession(null, title, ArSessionType.ASSISTANT_SIDE)
                    .onSuccess { newSideChat ->
                        _localState.update {
                            it.copy(
                                currentSession = newSideChat,
                                activeRoute = ArScreenRoute.WORKSPACE,
                                appMode = ArAppMode.CHAT,
                            )
                        }
                        sendConversationMessage(newSideChat.id, promptText, snapshot, attachments)
                    }
                    .onFailure { emitErrorToast(it) }
            }
        } else {
            val currentWs = snapshot.currentWorkspace
            val title = promptText.take(18).ifBlank { currentWs.name }
            viewModelScope.launch {
                repository.createSession(currentWs.id, title, ArSessionType.WORK)
                    .onSuccess { newSession ->
                        _localState.update {
                            it.copy(
                                currentSession = newSession,
                                activeRoute = ArScreenRoute.WORKSPACE,
                                appMode = ArAppMode.AGENT,
                            )
                        }
                        sendConversationMessage(newSession.id, promptText, snapshot, attachments)
                    }
                    .onFailure { emitErrorToast(it) }
            }
        }
    }

    private fun loadUsageStatistics() {
        viewModelScope.launch {
            repository.getUsageStatistics()
                .onSuccess { stats -> _localState.update { it.copy(usageStatistics = stats) } }
                .onFailure { emitErrorToast(it) }
        }
    }

    private fun runDockAction(action: suspend ArRepository.(String) -> Unit) {
        val workspaceId = _localState.value.currentWorkspace.id
        viewModelScope.launch { repository.action(workspaceId) }
    }

    private suspend fun sendConversationMessage(
        conversationId: String,
        text: String,
        state: ArWorkspaceUiState,
        attachments: List<xyz.mederi.core.contract.dto.FileAttachment> = emptyList(),
        messageId: String? = null,
    ) {
        val input = text.trim()
        if (input.isEmpty() && attachments.isEmpty()) return
        val promptInput = buildPromptInput(input, state, attachments, messageId)
        repository.sendMessage(conversationId, promptInput).onFailure { emitErrorToast(it) }
    }

    private fun buildPromptInput(
        text: String,
        state: ArWorkspaceUiState,
        attachments: List<xyz.mederi.core.contract.dto.FileAttachment>,
        messageId: String?,
    ): ChatPromptInput {
        val modelOption = findModelOption(state.currentModel, state.settingsData.providers)
        val thinkingLevel = resolveReasoningForModel(state.currentModel, state.currentReasoning, state.settingsData.providers)
            .takeIf { it.isNotBlank() }
        return ChatPromptInput(
            text = text,
            model = modelOption,
            agent = null,
            thinkingLevel = thinkingLevel,
            attachments = attachments,
            apiKeyId = state.currentApiKeyId,
            messageId = messageId,
        )
    }

    private suspend fun persistConversationSettings(
        sessionId: String,
        state: ArWorkspaceUiState,
        draftTextOverride: String? = null,
    ) {
        val modelOption = findModelOption(state.currentModel, state.settingsData.providers)
        val draft = draftTextOverride ?: state.sessionDrafts[sessionId] ?: ""
        repository.updateConversationSettings(
            sessionId,
            UpdateConversationSettingsInput(
                model = modelOption,
                agent = null,
                apiKeyId = state.currentApiKeyId,
                thinkingLevel = state.currentReasoning.takeIf { it.isNotBlank() },
                draftText = draft,
            ),
        )
    }

    private fun hydrateFromSession(
        local: ArWorkspaceUiState,
        session: ArSessionItem,
        workspace: ArWorkspaceItem,
        settings: ArSettingsData,
    ): ArWorkspaceUiState {
        val model = session.modelId ?: local.currentModel.ifBlank { workspace.model }
        val reasoning = resolveReasoningForModel(
            modelId = model,
            memoryLevel = session.thinkingLevel ?: local.currentReasoning.ifBlank { workspace.reasoning },
            providers = settings.providers,
        )
        val keyId = session.apiKeyId ?: local.currentApiKeyId
        val nextDrafts = if (session.draftText.isNotEmpty() && session.id !in local.sessionDrafts) {
            local.sessionDrafts + (session.id to session.draftText)
        } else local.sessionDrafts
        return local.copy(
            currentModel = model,
            currentReasoning = reasoning,
            currentApiKeyId = keyId,
            currentPlanApproval = session.planApprovalMode ?: workspace.planApprovalMode,
            sessionDrafts = nextDrafts,
        )
    }

    private fun findModelOption(modelIdOrName: String, providers: List<ProviderConfig>): ModelOption? =
        providers.asSequence()
            .flatMap { it.models.asSequence() }
            .firstOrNull { it.id == modelIdOrName || it.providerModelId == modelIdOrName || it.name == modelIdOrName }

    private fun resolveReasoningForModel(
        modelId: String,
        memoryLevel: String?,
        providers: List<ProviderConfig>,
    ): String {
        val provider = providers.firstOrNull { p ->
            p.models.any { it.id == modelId || it.providerModelId == modelId || it.name == modelId }
        }
        val model = provider?.models?.firstOrNull {
            it.id == modelId || it.providerModelId == modelId || it.name == modelId
        }
        if (model == null) return memoryLevel ?: "MEDIUM"
        val providerLevels = provider.reasoningLevels.ifEmpty {
            model.reasoningLevels.associateWith { it.lowercase() }
        }
        val menu = ReasoningMenu.derive(providerLevels, model.reasoningLevels)
        return ReasoningMenu.resolve(memoryLevel, menu) ?: memoryLevel ?: "NONE"
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun submitRollback(key: ArInteractionKey) {
        val state = uiState.value
        val draft = state.rollbackDraft ?: return
        if (state.currentSession?.id != key.conversationId || draft.targetMessageId != key.requestId ||
            state.run.isRunning || draft.submitting || draft.text.isBlank()
        ) return
        val messageId = draft.inputMessageId ?: Uuid.random().toString()
        val started = ArWorkspaceIntent.RollbackStarted(key, messageId)
        _localState.update { ArWorkspaceReducer.reduce(it, started) }
        viewModelScope.launch {
            var accepted = false
            try {
                val input = buildPromptInput(draft.text.trim(), state, emptyList(), messageId)
                accepted = repository.rollbackAndSend(key.conversationId, key.requestId, input).isSuccess
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
            } finally {
                val finished = ArWorkspaceIntent.RollbackFinished(key, messageId, accepted)
                _localState.update { ArWorkspaceReducer.reduce(it, finished) }
            }
        }
    }

    private fun submitInteraction(key: ArInteractionKey, submit: suspend () -> Result<Unit>) {
        if (key in _localState.value.interactions.submitting) return
        _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionStarted(key)) }
        viewModelScope.launch {
            val success = submit().isSuccess
            _localState.update { ArWorkspaceReducer.reduce(it, ArWorkspaceIntent.InteractionFinished(key, success)) }
        }
    }

    private fun launchWithFailureToast(block: suspend () -> Result<*>) {
        viewModelScope.launch {
            block().onFailure { emitErrorToast(it) }
        }
    }

    private suspend fun emitErrorToast(error: Throwable) {
        _effects.send(ArWorkspaceEffect.ShowToast(error.message ?: "操作失败"))
    }
}

private data class WorkspaceSlice(
    val workspaces: List<ArWorkspaceItem>,
    val workSessions: List<ArSessionItem>,
    val assistantSessions: List<ArSessionItem>,
    val requirements: List<ArRequirementItem>,
    val documents: List<ArDocumentItem>,
)

private data class SessionSlice(
    val dockPair: Pair<String, ArDockSnapshot>,
    val agentJobs: List<ArAgentJob>,
    val timeline: ArSessionTimeline?,
    val run: ArSessionRun?,
    val settings: ArSettingsData,
)

private data class OverviewSlice(
    val overview: ArSessionOverviewSnapshot,
    val thresholdPercent: Int,
    val mcps: List<ArMcpItem>,
    val skills: List<ArSkillItem>,
    val skillsRoot: String,
)

private data class EnvironmentSlice(
    val runtime: ArRuntimeEnvironmentState,
    val workingDirectory: String,
)
