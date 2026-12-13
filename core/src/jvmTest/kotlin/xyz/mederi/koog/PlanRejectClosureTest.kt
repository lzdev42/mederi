package xyz.mederi.koog

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Project
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.testPlanStore
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.db.TestObservations
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST1 跨 turn 拒绝闭环（C4）：2026-12-12 用户拍板——拒绝=作废+终态事件。
 * 无存活 requester 时拒绝 PENDING_APPROVAL 计划：计划置 VOIDED、发终态事件、返回 true；
 * 重复拒绝 / 非待批 / 他会话 / 不存在 → no-op（false）。
 */
class PlanRejectClosureTest {

    private val tmpDir = File.createTempFile("mederi-cross-turn-reject", "").apply {
        delete(); mkdirs()
    }

    private object UnusedProviderManager : ProviderManager {
        private fun unused(): Nothing = throw UnsupportedOperationException("not used in this test")
        override suspend fun list() = unused()
        override suspend fun listWithoutKeys() = unused()
        override suspend fun get(id: String) = unused()
        override suspend fun require(id: String) = unused()
        override suspend fun create(name: String, type: xyz.mederi.provider.domain.model.ProviderType, baseUrl: String, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, responseSanitization: Boolean, modelsDevKey: String?) = unused()
        override suspend fun update(id: String, name: String?, baseUrl: String?, reasoningParameter: xyz.mederi.provider.domain.model.ReasoningParameter?, modelsDevKey: String?, type: xyz.mederi.provider.domain.model.ProviderType?) = unused()
        override suspend fun updateRetrySettings(id: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = unused()
        override suspend fun delete(id: String) = unused()
        override suspend fun listKeys(providerId: String) = unused()
        override suspend fun addKey(providerId: String, name: String, value: String, isDefault: Boolean) = unused()
        override suspend fun deleteKey(providerId: String, keyId: String) = unused()
        override suspend fun setDefaultKey(providerId: String, keyId: String) = unused()
        override suspend fun getDefaultKeyValue(providerId: String) = unused()
        override suspend fun getKeyValue(providerId: String, keyId: String) = unused()
        override suspend fun listModels(providerId: String) = unused()
        override suspend fun addModel(providerId: String, providerModelId: String, name: String, supportsReasoning: Boolean, reasoningLevel: ReasoningLevel, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean, reasoningLevels: List<ReasoningLevel>, isEnabled: Boolean, inputPricePerMillion: Double?, outputPricePerMillion: Double?) = unused()
        override suspend fun addFetchedModel(providerId: String, merged: AIModel, isEnabled: Boolean) = unused()
        override suspend fun applyRemoteMetadata(providerId: String, modelId: String, endpoint: xyz.mederi.provider.domain.model.RemoteModelInfo?, catalog: xyz.mederi.metadata.ModelMetadata?) = unused()
        override suspend fun updateUserModel(providerId: String, modelId: String, name: String?, supportsReasoning: Boolean?, reasoningLevel: ReasoningLevel?, contextWindow: Int?, maxTokens: Int?, supportsImages: Boolean?, reasoningLevels: List<ReasoningLevel>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?) = unused()
        override suspend fun deleteModel(providerId: String, modelId: String) = unused()
        override suspend fun getModel(modelId: String) = unused()
        override suspend fun listAllModels() = unused()
        override suspend fun fetchRemoteModels(providerId: String) = unused()
    }

    private class StubProjectManager(val project: Project) : ProjectManager {
        override suspend fun list(): List<Project> = listOf(project)
        override suspend fun get(id: String): Project? = if (id == project.id) project else null
        override suspend fun require(id: String): Project = project
        override suspend fun create(name: String, directory: String): Project = project
        override suspend fun delete(id: String) = Unit
        override suspend fun rename(id: String, name: String): Project = project
        override suspend fun getOrCreateAssistantProject(): Project? = null
        override suspend fun rebindAssistantProject(newWorkingDirectory: String): Project? = null
    }

    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 64, extraBufferCapacity = 64)
    private val planStore: PlanStore = testPlanStore(tmpDir)
    private val failures = mutableListOf<String>()

    private fun expect(condition: Boolean, message: String) {
        if (!condition) failures += message
    }

    private fun plan(sessionId: String, status: PlanStatus = PlanStatus.PENDING_APPROVAL): Plan =
        Plan(
            id = "plan_${UUID.randomUUID().toString().take(8)}",
            projectId = "test-proj",
            title = "Cross-turn rejection plan", summary = "sum", sessionId = sessionId,
            background = "b", problemAnalysis = "p", approach = "a", expectedOutcome = "e", testMethod = "t",
            status = status, createdAt = java.time.Instant.now().toString(),
            agentMode = AgentMode.APPROVAL, subtasks = emptyList()
        )

    private fun newExecutor(store: InMemorySessionStore, projectManager: ProjectManager) = TurnExecutor(
        sessionStore = store,
        historyStore = InMemoryHistoryStore(),
        eventBus = eventBus,
        providerManager = UnusedProviderManager,
        projectManager = projectManager,
        projectsDir = File(tmpDir, "projects")
    )

    private suspend fun insertSession(store: InMemorySessionStore, sessionId: String, projectId: String): String {
        val now = java.time.Instant.now().toString()
        store.insert(Session(
            id = sessionId, projectId = projectId, title = "t", status = SessionStatus.IDLE,
            agentMode = AgentMode.APPROVAL, aiModel = AIModel(id = "A", providerModelId = "A", name = "Model A"),
            reasoningLevel = ReasoningLevel.LOW, env = emptyMap(), createdAt = now, updatedAt = now
        ))
        return sessionId
    }

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `ST1_reject_voids_plan`() = runBlocking {
        val projectId = "test-proj"
        val project = Project(projectId, "p", tmpDir.absolutePath, "now", "now")
        val store = InMemorySessionStore()
        val sessionId = insertSession(store, "sess_reject", projectId)
        val executor = newExecutor(store, StubProjectManager(project))

        val pending = plan(sessionId)
        planStore.save(pending)

        val resolved = executor.resolvePlanApproval(sessionId, pending.id, approved = false)
        val voided = planStore.load(pending.id)
        val events = eventBus.replayCache
        expect(resolved, "待批计划跨 turn 拒绝应返回 true")
        expect(voided?.status == PlanStatus.VOIDED, "拒绝后计划应置 VOIDED，实际=${voided?.status}")
        expect(voided?.voidReason == "用户跨 turn 拒绝：计划未获批准", "拒绝作废必须留痕原因，实际=${voided?.voidReason}")
        expect(!voided?.voidedAt.isNullOrBlank(), "拒绝作废必须留痕时间")
        expect(voided?.version == pending.version, "拒绝不递增版本，实际=${voided?.version}")
        expect(events.any {
            it.type == EventType.PLAN_APPROVAL_RESOLVED && it.sessionId == sessionId &&
                it.payload["planId"] == pending.id && it.payload["approved"] == "false" &&
                it.payload["version"] == pending.version.toString()
        }, "应发 PLAN_APPROVAL_RESOLVED(approved=false, version=${pending.version})，实际=$events")
        expect(events.any {
            it.type == EventType.PLAN_PROGRESS && it.sessionId == sessionId &&
                it.payload["planId"] == pending.id && it.payload["action"] == "voided"
        }, "应发 PLAN_PROGRESS(action=voided)，实际=$events")

        // 幂等：VOIDED 不是 PENDING_APPROVAL，二次拒绝 no-op，状态与事件均不变
        expect(!executor.resolvePlanApproval(sessionId, pending.id, approved = false), "重复拒绝应返回 false")
        expect(planStore.load(pending.id)?.status == PlanStatus.VOIDED, "重复拒绝后状态应保持 VOIDED")
        expect(eventBus.replayCache.count {
            it.type == EventType.PLAN_APPROVAL_RESOLVED && it.payload["planId"] == pending.id
        } == 1, "重复拒绝不应再发 PLAN_APPROVAL_RESOLVED")
        expect(eventBus.replayCache.count {
            it.type == EventType.PLAN_PROGRESS && it.payload["action"] == "voided" && it.payload["planId"] == pending.id
        } == 1, "重复拒绝不应再发 PLAN_PROGRESS(voided)")

        // 非待批 / 不存在 / 他会话计划：no-op
        val approved = plan(sessionId, PlanStatus.APPROVED)
        planStore.save(approved)
        expect(!executor.resolvePlanApproval(sessionId, approved.id, approved = false), "APPROVED 计划拒绝应返回 false")
        expect(planStore.load(approved.id)?.status == PlanStatus.APPROVED, "APPROVED 计划状态不应被拒绝改写")

        expect(!executor.resolvePlanApproval(sessionId, "plan_missing", approved = false), "不存在计划拒绝应返回 false")

        val foreign = plan("other_session")
        planStore.save(foreign)
        expect(!executor.resolvePlanApproval(sessionId, foreign.id, approved = false), "他会话计划拒绝应返回 false")
        expect(planStore.load(foreign.id)?.status == PlanStatus.PENDING_APPROVAL, "他会话计划状态不应改变")

        // 先落观测再断言：失败时仍能看到实际失败数（父代理 checkCommand 读取 core/build/test-obs.json）
        TestObservations.record("ST1_reject_voids_plan", failures.size.toString())
        assertEquals(emptyList<String>(), failures, failures.joinToString("; "))
    }
}
