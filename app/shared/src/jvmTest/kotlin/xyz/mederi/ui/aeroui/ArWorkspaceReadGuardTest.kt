package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.api.exception.MederiInternalException
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.*
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.data.ArCompactionOutcome
import xyz.mederi.ui.aeroui.data.ArRepository
import xyz.mederi.ui.aeroui.data.ArSessionOverviewSnapshot
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * ST9 读取路径守卫契约：仓储流上游抛异常不得杀死 VM 收集器（上浮 Toast + 重订阅），
 * 既有沙盒读失败 Toast 分支不得回归。
 *
 * 测试替身只在 jvmTest 内实现 [ArRepository] 契约（生产实现仍为唯一真仓储）；
 * 观测写入 `app/shared/build/arui-read-guard-observations.json`（UTF-8、键值全字符串）。
 */
class ArWorkspaceReadGuardTest {

    companion object {
        private const val FLOW_ERROR = "assistant stream failed"
        private const val SANDBOX_ERROR = "sandbox read failed"
        private val observationFile = File("build/arui-read-guard-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun flowThrowSurvivesAndToasts() = runBlocking {
        val repository = GuardStubRepository()
        val vm = ArWorkspaceViewModel(repository)
        val toasts = mutableListOf<String>()
        val effectJob = launch {
            vm.effects.collect { effect ->
                if (effect is ArWorkspaceEffect.ShowToast) toasts.add(effect.message)
            }
        }
        val stateJob = launch { vm.uiState.collect {} }
        try {
            until { vm.uiState.value.assistantSessions.any { it.id == GuardStubRepository.ASSISTANT_SESSION_ID } }
            until { toasts.any { it == FLOW_ERROR } }
            until { repository.assistantSubscriptionCount >= 3 }
            val survived = vm.uiState.value.assistantSessions.any { it.id == GuardStubRepository.ASSISTANT_SESSION_ID } &&
                toasts.any { it == FLOW_ERROR }
            assertTrue(survived, "上游抛错后重订阅应回填会话且错误应上浮 Toast")
            assertTrue(
                repository.assistantSubscriptionCount >= 3,
                "两处消费者中至少一个首订阅失败后必须重订阅（累计订阅应 >= 3，实际 ${repository.assistantSubscriptionCount}）",
            )
            record("FLOW_THROW_SURVIVED", if (survived) "survived" else "dead")
        } finally {
            stateJob.cancel()
            effectJob.cancel()
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun sandboxReadFailureStillToasts() = runBlocking {
        val vm = ArWorkspaceViewModel(GuardStubRepository())
        val toasts = mutableListOf<String>()
        val effectJob = launch {
            vm.effects.collect { effect ->
                if (effect is ArWorkspaceEffect.ShowToast) toasts.add(effect.message)
            }
        }
        val stateJob = launch { vm.uiState.collect {} }
        try {
            vm.processIntent(ArWorkspaceIntent.OpenSettings(ArSettingsTab.SANDBOX))
            until { toasts.any { it == SANDBOX_ERROR } }
            val toasted = toasts.any { it == SANDBOX_ERROR }
            assertTrue(toasted, "OpenSettings(SANDBOX) 读失败必须走既有 launchWithFailureToast 通道")
            record("SANDBOX_READ_TOAST", if (toasted) "toasted" else "silent")
        } finally {
            stateJob.cancel()
            effectJob.cancel()
            vm.viewModelScope.cancel()
        }
    }
}

/** 契约测试替身：仅这两个场景用到的成员有真行为，其余一律显式失败，防止测试偷用未覆盖路径。 */
private class GuardStubRepository : ArRepository {
    companion object {
        const val ASSISTANT_SESSION_ID = "guard-assistant-main"
    }

    private var subscriptionAttempts = 0
    val assistantSubscriptionCount: Int get() = subscriptionAttempts

    override fun observeWorkspaces(): Flow<List<ArWorkspaceItem>> = flowOf(emptyList())
    override fun observeWorkSessions(workspaceId: String): Flow<List<ArSessionItem>> = flowOf(emptyList())
    override fun observeAllWorkSessions(): Flow<List<ArSessionItem>> = flowOf(emptyList())
    override fun observeLastProjectId(): Flow<String?> = flowOf(null)
    override suspend fun setLastProjectId(projectId: String?) = Unit

    /** 首订阅抛 Mederi 异常，重订阅后回填真实助理会话——钉住「收集器不随上游异常死亡」。 */
    override fun observeAssistantSessions(): Flow<List<ArSessionItem>> = flow {
        if (++subscriptionAttempts == 1) {
            throw MederiInternalException("assistant stream failed")
        }
        emit(
            listOf(
                ArSessionItem(
                    id = ASSISTANT_SESSION_ID,
                    projectId = "",
                    title = "主聊",
                    updatedAt = "",
                    type = ArSessionType.ASSISTANT_MAIN,
                ),
            ),
        )
    }

    override fun observeMessages(sessionId: String): Flow<List<ArMessageItem>> = flowOf(emptyList())
    override fun observeConversationRun(conversationId: String): Flow<ArConversationRun> = flowOf(ArConversationRun())
    override fun observeRequirements(workspaceId: String): Flow<List<ArRequirementItem>> = flowOf(emptyList())
    override fun observeProjectPlans(projectId: String): Flow<List<ProjectPlanItem>> = flowOf(emptyList())
    override fun observeAgentJobs(sessionId: String): Flow<List<ArAgentJob>> = flowOf(emptyList())
    override fun observeSubagent(sessionId: String, agentId: String): Flow<SubagentState?> = flowOf(null)

    override suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo> =
        Result.failure(MederiInternalException("sandbox read failed"))

    override fun observeSettings(): Flow<ArSettingsData> = flowOf(ArSettingsData())
    override fun observeWorkingDirectory(): Flow<String?> = flowOf(null)
    override suspend fun legacyDataDirectoryHint(): Boolean = false

    override fun observeSessionOverview(sessionId: String): Flow<ArSessionOverviewSnapshot> =
        flowOf(ArSessionOverviewSnapshot())
    override fun observeCompactionThresholdPercent(): Flow<Int> = flowOf(75)
    override fun observeMcpServers(projectId: String?): Flow<List<ArMcpItem>> = flowOf(emptyList())
    override suspend fun installMcpServer(json: String) = unused<Unit>()
    override suspend fun getMcpServerJson(name: String) = unused<String>()
    override suspend fun updateMcpServer(name: String, json: String) = unused<Unit>()
    override suspend fun deleteMcpServer(name: String) = unused<Unit>()
    override suspend fun verifyMcpServer(name: String) = unused<Unit>()
    override fun refreshMcpServers() {
        error("unused in guard test")
    }
    override fun observeSkills(): Flow<List<ArSkillItem>> = flowOf(emptyList())

    // 未使用成员：留显式失败，误调用立即暴露（而非静默伪造成功）。
    override suspend fun resolveQuestion(
        conversationId: String,
        questionId: String,
        answers: List<List<String>>,
        declined: Boolean,
        declineReason: String?,
    ) = unused<Unit>()
    override suspend fun resolvePlanApproval(conversationId: String, planId: String, approved: Boolean) = unused<Unit>()
    override suspend fun resolveExecutionApproval(conversationId: String, requestId: String, approved: Boolean) = unused<Unit>()
    override suspend fun getPlanDocument(conversationId: String, planId: String, subtaskIndex: Int?) = unused<String>()
    override suspend fun sendMessage(conversationId: String, input: ChatPromptInput) = unused<Unit>()
    override suspend fun rollbackAndSend(conversationId: String, targetMessageId: String, input: ChatPromptInput) = unused<Unit>()
    override suspend fun abort(conversationId: String) = unused<Unit>()
    override suspend fun dismissConversationFeedback(conversationId: String, feedbackId: String) = unused<Unit>()
    override suspend fun updateConversationSettings(conversationId: String, input: UpdateConversationSettingsInput) = unused<Unit>()
    override suspend fun updateSessionPlanApproval(conversationId: String, approvalMode: String) = unused<Unit>()
    override suspend fun createProject(input: CreateProjectInput) = unused<ArWorkspaceItem>()
    override suspend fun renameProject(projectId: String, name: String) = unused<Unit>()
    override suspend fun deleteProject(projectId: String) = unused<Unit>()
    override suspend fun updateRequirementStatus(
        requirementId: String,
        newStatus: ArRequirementStatus,
        revisionNote: String,
    ) = unused<Unit>()
    override suspend fun addRequirement(
        workspaceId: String,
        title: String,
        summary: String,
        detail: String,
        status: ArRequirementStatus,
        type: ArRequirementType,
    ) = unused<ArRequirementItem>()
    override suspend fun updateRequirement(requirement: ArRequirementItem, revisionNote: String) = unused<Unit>()
    override suspend fun deleteRequirement(requirementId: String) = unused<Unit>()
    override suspend fun getRequirementDetail(requirementId: String) = unused<ArRequirementItem>()
    override suspend fun listDoneRequirements(workspaceId: String, page: Int, pageSize: Int) = unused<List<ArRequirementItem>>()
    override suspend fun formatOpenKanbanPrompt(workspaceId: String) = unused<String>()
    override suspend fun createSession(workspaceId: String?, title: String, type: ArSessionType) = unused<ArSessionItem>()
    override suspend fun renameSession(sessionId: String, title: String) = unused<Unit>()
    override suspend fun deleteSession(sessionId: String) = unused<Unit>()
    override suspend fun cancelAgentJob(jobId: String) = unused<Unit>()

    override suspend fun setWorkingDirectory(path: String) = unused<Unit>()
    override suspend fun setTheme(theme: ArThemeMode) = unused<Unit>()
    override suspend fun setLanguage(language: String) = unused<Unit>()
    override suspend fun createCustomProvider(input: CreateCustomProviderInput) = unused<ProviderConfig>()
    override suspend fun addBuiltinProvider(name: String, apiKey: String) = unused<ProviderConfig>()
    override suspend fun configureProvider(providerId: String, input: ProviderUpdateInput) = unused<Unit>()
    override suspend fun deleteProvider(providerId: String) = unused<Unit>()
    override suspend fun setProviderRetrySetting(
        providerId: String,
        autoRetryEnabled: Boolean,
        retryMaxDelaySeconds: Int?,
    ) = unused<Unit>()
    override suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean) = unused<ApiKeyOption>()
    override suspend fun deleteProviderApiKey(providerId: String, keyId: String) = unused<Unit>()
    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String) = unused<Unit>()
    override suspend fun addProviderModel(
        providerId: String,
        providerModelId: String,
        name: String,
        supportsThinking: Boolean,
        supportsImages: Boolean,
        contextWindow: Int?,
        maxTokens: Int?,
        reasoningLevels: List<String>,
        isEnabled: Boolean,
    ) = unused<Unit>()
    override suspend fun updateProviderModel(
        providerId: String,
        modelId: String,
        name: String?,
        supportsThinking: Boolean?,
        supportsImages: Boolean?,
        contextWindow: Int?,
        maxTokens: Int?,
        reasoningLevels: List<String>?,
        isEnabled: Boolean?,
        optimizeForRequestCount: Boolean?,
    ) = unused<Unit>()
    override suspend fun deleteProviderModel(providerId: String, modelId: String) = unused<Unit>()
    override suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean) = unused<Unit>()
    override suspend fun refreshProviderModels(providerId: String) = unused<List<String>>()
    override suspend fun autoSetupProviderModels(providerId: String) = unused<Int>()
    override suspend fun startChatGptLogin(providerId: String?) = unused<ChatGptAuthState>()
    override suspend fun disconnectChatGpt(providerId: String) = unused<Unit>()
    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput) = unused<Unit>()
    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput) = unused<Unit>()
    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings) = unused<SandboxSettings>()
    override suspend fun getSandboxSettings(projectId: String) = unused<SandboxSettings>()
    override suspend fun saveRemoteSettings(remote: ArRemoteSettingsData) = unused<Unit>()
    override suspend fun dismissNotification(id: String) = unused<Unit>()

    override suspend fun setCompactionThresholdPercent(percent: Int) = unused<Unit>()
    override suspend fun compressHistory(conversationId: String) = unused<ArCompactionOutcome>()
    override suspend fun setMcpServerEnabled(projectId: String, name: String, enabled: Boolean) = unused<Unit>()
    override suspend fun uninstallSkill(name: String) = unused<Unit>()
    override suspend fun setSkillEnabled(name: String, enabled: Boolean) = unused<Unit>()
    override suspend fun installSkill(url: String) = unused<Unit>()
    override fun refreshSkills() = Unit
    override suspend fun stopBackgroundTask(taskId: String) = unused<Unit>()
    override suspend fun getPlanAcceptanceReport(conversationId: String, planId: String) = unused<String>()
    override suspend fun getUsageStatistics() = unused<UsageStatistics>()
}

private fun <T> unused(): Result<T> = error("unused in guard test")
