package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Collections
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * UI 首帧契约：项目计划读取恒失败时，整页 uiState 仍须发出含真工作区的首值（计划为诚实空态），
 * 同时失败必须经既有 Toast 通道上浮——空态不是「读成功」的伪装。
 *
 * 观测写入 `app/shared/build/ui-state-emission-observations.json`：
 * `UI_STATE_EMITS_WITH_FAILING_PLANS=1`（5s 内发出）= 1，超时 = 0。
 */
class ArUiStateEmissionContractTest {

    private companion object {
        const val PLANS_ERROR = "contract plans unavailable"
        const val OBSERVATION_KEY = "UI_STATE_EMITS_WITH_FAILING_PLANS"
        val observationFile = File("build/ui-state-emission-observations.json")
        val json = Json { prettyPrint = true }

        fun record(observed: String) {
            val observations = linkedMapOf<String, String>()
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[OBSERVATION_KEY] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun uiStateEmitsWithFailingProjectPlans() = runBlocking {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "PlansFail", directory = "/tmp/plans-fail")).getOrThrow()
        val core = object : AiCore by mock {
            override suspend fun getProjectPlans(projectId: String): Result<List<ProjectPlanItem>> =
                Result.failure(IllegalStateException(PLANS_ERROR))
        }
        val vm = ArWorkspaceViewModel(ArCoreRepository(core, MemoryArPreferences()))
        // 跨线程写入统一用同步集合（VM 状态/副作用在 viewModelScope 内发出）
        val toasts = Collections.synchronizedList(mutableListOf<String>())
        var emittedWithWorkspace = 0
        val effectJob = launch {
            vm.effects.collect { effect ->
                if (effect is ArWorkspaceEffect.ShowToast) toasts.add(effect.message)
            }
        }
        val stateJob = launch {
            vm.uiState.collect { state ->
                if (state.workspaces.any { it.id == project.id }) {
                    emittedWithWorkspace++
                }
            }
        }
        try {
            withTimeout(5_000) {
                while (emittedWithWorkspace == 0 || toasts.none { it == PLANS_ERROR }) delay(10)
            }
            assertTrue(emittedWithWorkspace > 0, "项目计划读取失败时 uiState 仍须发出含工区的首值")
            assertTrue(toasts.any { it == PLANS_ERROR }, "项目计划读取失败必须经过既有 Toast 通道上浮")
            record("1")
        } catch (failure: TimeoutCancellationException) {
            record("0")
            throw failure
        } finally {
            stateJob.cancel()
            effectJob.cancel()
            vm.viewModelScope.cancel()
        }
    }
}
