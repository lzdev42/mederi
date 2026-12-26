package xyz.mederi.ui.aeroui.viewmodel

import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.models.UpdateSubagentGlobalSettingsInput
import xyz.mederi.ui.aeroui.data.ArSettingsRepository
import xyz.mederi.ui.aeroui.settings.ArSettingsCommand

internal suspend fun ArSettingsRepository.executeSettingsCommand(command: ArSettingsCommand): Result<String?> = when (command) {
    is ArSettingsCommand.CreateProvider -> createCustomProvider(command.input).map { it.id }
    is ArSettingsCommand.AddBuiltinProvider -> addBuiltinProvider(command.name, command.apiKey).map { it.id }
    is ArSettingsCommand.SetChatGptConnected -> if (command.connected) {
        startChatGptLogin(command.providerId).map { it.providerId }
    } else {
        disconnectChatGpt(requireNotNull(command.providerId)).map { null }
    }
    else -> when (command) {
        is ArSettingsCommand.SetTheme -> setTheme(command.theme)
        is ArSettingsCommand.SetLanguage -> setLanguage(command.language)
        is ArSettingsCommand.SetReducedMotion -> setReducedMotion(command.enabled)
        is ArSettingsCommand.ConfigureProvider -> configureProvider(command.providerId, command.input)
        is ArSettingsCommand.DeleteProvider -> deleteProvider(command.providerId)
        is ArSettingsCommand.SetProviderRetry -> setProviderRetrySetting(
            command.providerId, command.input.autoRetryEnabled, command.input.retryMaxDelaySeconds,
        )
        is ArSettingsCommand.AddKey -> with(command.input) { addProviderApiKey(command.providerId, name, key, isDefault) }
        is ArSettingsCommand.DeleteKey -> deleteProviderApiKey(command.providerId, command.keyId)
        is ArSettingsCommand.SetDefaultKey -> setDefaultProviderApiKey(command.providerId, command.keyId)
        is ArSettingsCommand.AddModel -> with(command.input) {
            addProviderModel(command.providerId, providerModelId, name, supportsThinking, supportsImages,
                contextWindow, maxTokens, reasoningLevels, isEnabled)
        }
        is ArSettingsCommand.EditModel -> with(command.input) {
            updateProviderModel(command.providerId, command.modelId, name, supportsThinking, supportsImages,
                contextWindow, maxTokens, reasoningLevels, isEnabled, optimizeForRequestCount)
        }
        is ArSettingsCommand.DeleteModel -> deleteProviderModel(command.providerId, command.modelId)
        is ArSettingsCommand.SetModelsEnabled -> setProviderModelsEnabled(command.providerId, command.enabled)
        is ArSettingsCommand.SetMetadataOverridesManual -> configureProvider(
            command.providerId, ProviderUpdateInput(metadataOverridesManual = command.enabled),
        )
        is ArSettingsCommand.SyncModels -> if (command.autoSetup) autoSetupProviderModels(command.providerId)
            else refreshProviderModels(command.providerId)
        is ArSettingsCommand.SetAgent -> updateSubagentConfig(command.role, command.input)
        is ArSettingsCommand.SetAgentConcurrency -> updateSubagentGlobalSettings(UpdateSubagentGlobalSettingsInput(command.count))
        is ArSettingsCommand.SaveSandbox -> updateSandboxSettings(command.projectId, command.settings)
        is ArSettingsCommand.RefreshSandbox -> getSandboxStatus(command.projectId)
        is ArSettingsCommand.SaveRemote -> saveRemoteSettings(command.remote)
        is ArSettingsCommand.RetryRemote -> retryRemoteServer()
    }.map { null }
}
