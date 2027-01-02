package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.ChatPromptInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.dto.UpdateConversationSettingsInput
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ProviderConfig
import xyz.mederi.core.contract.models.ProviderType
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** 生效模型在 uiState / send / persist 三处同源接线的 VM 级契约。 */
class ArDefaultModelWiringContractTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    private fun obs(v: String?): String = if (v.isNullOrBlank()) "EMPTY" else v!!

    @Test
    fun contract() = runBlocking {
        val fixtureProviders = listOf(
            ProviderConfig(
                id = "pX", name = "Provider X", type = ProviderType.Custom, baseUrl = null,
                isConnected = true,
                models = listOf(
                    ModelOption(id = "mdl_x1", name = "X One", provider = "pX", supportsThinking = false, providerModelId = "x-1", isEnabled = false),
                    ModelOption(id = "mdl_x2", name = "X Two", provider = "pX", supportsThinking = false, providerModelId = "x-2", isEnabled = true),
                ),
                supportsApiKey = true, supportsBaseUrl = true,
            ),
        )
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "P2", directory = "/tmp/ar-default-model")).getOrThrow()
        val conversation = mock.createConversation(project.id, null).getOrThrow()

        var capturing = false
        val sentModelIds = mutableListOf<String?>()
        val persistedModelIds = mutableListOf<String?>()
        val core = object : AiCore by mock {
            override val providers: StateFlow<List<ProviderConfig>> = MutableStateFlow(fixtureProviders).asStateFlow()
            override suspend fun sendMessage(conversationId: String, input: ChatPromptInput): Result<Unit> {
                if (capturing) sentModelIds.add(input.model?.id)
                return Result.success(Unit)
            }
            override suspend fun updateConversationSettings(conversationId: String, input: UpdateConversationSettingsInput): Result<Unit> {
                if (capturing) persistedModelIds.add(input.model?.id)
                return Result.success(Unit)
            }
        }
        val vm = ArWorkspaceViewModel(ArCoreRepository(core, MemoryArPreferences()))
        val collectJob = launch { vm.uiState.collect {} }
        var uiStateModel: String? = null
        var sendModelId: String? = null
        var persistModelId: String? = null
        try {
            until { vm.uiState.value.workspaces.any { it.id == project.id } }
            vm.processIntent(ArWorkspaceIntent.SelectWorkspace(project.id))
            until { vm.uiState.value.sessions.any { it.id == conversation.id } }
            vm.processIntent(ArWorkspaceIntent.SelectSession(conversation.id))
            until { vm.uiState.value.currentSession?.id == conversation.id }

            until { vm.uiState.value.currentModel == "mdl_x2" }
            uiStateModel = vm.uiState.value.currentModel

            capturing = true
            vm.processIntent(ArWorkspaceIntent.SendMessage("hello"))
            until { sentModelIds.isNotEmpty() && persistedModelIds.isNotEmpty() }
            sendModelId = sentModelIds.first()
            persistModelId = persistedModelIds.first()
        } finally {
            collectJob.cancel()
            vm.viewModelScope.cancel()
        }

        val observations = linkedMapOf(
            "ui_state_current_model" to obs(uiStateModel),
            "send_model_id" to obs(sendModelId),
            "persist_model_id" to obs(persistModelId),
        )
        val file = File("build/arui-default-model-wiring.json")
        file.parentFile?.mkdirs()
        file.writeText(
            Json { prettyPrint = true }.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                observations,
            ),
            Charsets.UTF_8,
        )
        assertEquals("mdl_x2", observations["ui_state_current_model"], "ui_state_current_model 实际值 ${observations["ui_state_current_model"]}")
        assertEquals("mdl_x2", observations["send_model_id"], "send_model_id 实际值 ${observations["send_model_id"]}")
        assertEquals("mdl_x2", observations["persist_model_id"], "persist_model_id 实际值 ${observations["persist_model_id"]}")
    }
}
