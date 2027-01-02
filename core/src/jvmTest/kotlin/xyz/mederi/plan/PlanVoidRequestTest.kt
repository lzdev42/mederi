package xyz.mederi.plan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Project
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.infrastructure.koog.TurnExecutor
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.tools.PlanTools
import java.io.File
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** ST0 core：作废请求状态持久化（待批 / 已批准 / 已拒绝）契约用例。 */
class PlanVoidRequestTest {

    private companion object {
        /** 多个 case 共用此观测文件，写入必须读旧合并，禁止整文件覆盖。 */
        private val observationFile = File("build/plan-void-request-obs.json")
        private val observationJson = Json { prettyPrint = true; ignoreUnknownKeys = true }
        private val stringMapSerializer = MapSerializer(String.serializer(), String.serializer())

        @Synchronized
        private fun recordObservation(caseId: String, observed: String) {
            val previous = if (observationFile.isFile) {
                runCatching {
                    observationJson.decodeFromString(stringMapSerializer, observationFile.readText())
                }.getOrDefault(emptyMap())
            } else emptyMap()
            val merged = LinkedHashMap(previous)
            merged[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                observationJson.encodeToString(stringMapSerializer, merged),
                Charsets.UTF_8,
            )
        }
    }

    private val tmpDir = File.createTempFile("mederi-plan-void-request-test", "").apply {
        delete(); mkdirs()
    }

    private val planStore = testPlanStore(tmpDir)
    private val json = Json { ignoreUnknownKeys = true }
    private val eventBus = MutableSharedFlow<MederiEvent>(replay = 16)
    private val sessionId = "sess_test"
    private val projectId = "test-proj"

    private val sessionStore = InMemorySessionStore()

    private fun makePlan(status: PlanStatus = PlanStatus.IN_PROGRESS): Plan = Plan(
        id = "plan_${UUID.randomUUID().toString().take(8)}",
        projectId = projectId,
        title = "t", summary = "s", sessionId = sessionId, background = "b", problemAnalysis = "p",
        approach = "a", expectedOutcome = "e", testMethod = "t",
        status = status, createdAt = "2026-09-08T00:00:00Z", agentMode = AgentMode.APPROVAL,
        subtasks = emptyList(),
    )

    private fun decodePlan(file: File): Plan = json.decodeFromString(Plan.serializer(), file.readText())

    private fun activePlanFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans/$planId/plan.json")

    private fun voidedPlanFile(planId: String): File =
        File(testProjectPlansRoot(tmpDir), "plans-voided/$planId/plan.json")

    private fun planTools(agentMode: AgentMode) = PlanTools(
        sessionId = sessionId,
        agentMode = agentMode,
        planStore = planStore,
        planApprovalRequester = null,
        notebook = Notebook(listOf(tmpDir.absolutePath)),
        eventBus = eventBus,
    )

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
        override suspend fun getKeyValue(providerId: String, keyId: String): String? = unused()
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

    private suspend fun newExecutor() = TurnExecutor(
        sessionStore = sessionStore,
        historyStore = InMemoryHistoryStore(),
        eventBus = eventBus,
        providerManager = UnusedProviderManager,
        projectManager = StubProjectManager(Project(projectId, "p", tmpDir.absolutePath, "now", "now")),
        projectsDir = File(tmpDir, "projects"),
    ).also {
        val now = java.time.Instant.now().toString()
        sessionStore.insert(Session(
            id = sessionId, projectId = projectId, title = "t", status = SessionStatus.IDLE,
            agentMode = AgentMode.APPROVAL, aiModel = AIModel(id = "A", providerModelId = "A", name = "Model A"),
            reasoningLevel = ReasoningLevel.LOW, env = emptyMap(), createdAt = now, updatedAt = now
        ))
    }

    private suspend fun requestVoid(planId: String, reason: String): String =
        planTools(AgentMode.APPROVAL).VoidPlanTool().execute(
            PlanTools.VoidPlanArgs(planId = planId, reason = reason)
        )

    @AfterTest
    fun cleanup() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun st0_request_pending_written() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        val reason = "obsolete plan"

        val result = requestVoid(plan.id, reason)

        assertTrue(result.contains("awaiting user approval"), "expected pending approval reply, got $result")
        val persisted = decodePlan(activePlanFile(plan.id))
        assertEquals(PlanStatus.IN_PROGRESS, persisted.status)
        assertEquals(reason, persisted.voidReason)
        val observedStatus = persisted.voidRequestStatus
        assertEquals(VoidRequestStatus.PENDING, observedStatus)
        assertTrue(persisted.hasPendingVoidRequest, "待批派生属性必须以 PENDING 为唯一口径")
        recordObservation("st0_request_pending_written", observedStatus!!.name)
    }

    @Test
    fun st0_approve_marks_approved() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        requestVoid(plan.id, "obsolete plan")

        val resolved = newExecutor().resolveVoidRequest(sessionId, plan.id, approved = true)

        assertTrue(resolved, "批准待批作废请求应返回 true")
        val persisted = decodePlan(voidedPlanFile(plan.id))
        val observedRequestStatus = persisted.voidRequestStatus
        assertEquals(VoidRequestStatus.APPROVED, observedRequestStatus)
        val observedPlanStatus = persisted.status
        assertEquals(PlanStatus.VOIDED, observedPlanStatus)
        val observed = "${observedRequestStatus!!.name}:${observedPlanStatus.name}"
        assertEquals("APPROVED:VOIDED", observed)
        recordObservation("st0_approve_marks_approved", observed)
    }

    @Test
    fun st0_reject_marks_rejected() = runBlocking {
        val plan = makePlan(status = PlanStatus.IN_PROGRESS)
        planStore.save(plan)
        requestVoid(plan.id, "obsolete plan")

        val resolved = newExecutor().resolveVoidRequest(sessionId, plan.id, approved = false)

        assertTrue(resolved, "拒绝待批作废请求应返回 true")
        val persisted = decodePlan(activePlanFile(plan.id))
        val observedRequestStatus = persisted.voidRequestStatus
        assertEquals(VoidRequestStatus.REJECTED, observedRequestStatus)
        val observedPlanStatus = persisted.status
        assertEquals(PlanStatus.IN_PROGRESS, observedPlanStatus)
        val observedReason = persisted.voidReason
        assertEquals(null, observedReason, "拒绝后待批理由必须清空")
        val observed = "${observedRequestStatus!!.name}:${observedPlanStatus.name}:" +
            if (observedReason.isNullOrBlank()) "CLEARED" else "LEAKED"
        assertEquals("REJECTED:IN_PROGRESS:CLEARED", observed)
        recordObservation("st0_reject_marks_rejected", observed)
    }
}
