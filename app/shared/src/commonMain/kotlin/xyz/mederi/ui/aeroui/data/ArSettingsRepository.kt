package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.*
import xyz.mederi.core.contract.models.*
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.theme.ArThemeMode

interface ArSettingsRepository {
    fun observeSettings(): Flow<ArSettingsData>
    suspend fun setTheme(theme: ArThemeMode): Result<Unit>
    suspend fun setLanguage(language: String): Result<Unit>
    suspend fun setReducedMotion(enabled: Boolean): Result<Unit>
    suspend fun createCustomProvider(input: CreateCustomProviderInput): Result<ProviderConfig>
    suspend fun addBuiltinProvider(name: String, apiKey: String): Result<ProviderConfig>
    suspend fun configureProvider(providerId: String, input: ProviderUpdateInput): Result<Unit>
    suspend fun deleteProvider(providerId: String): Result<Unit>
    suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?): Result<Unit>
    suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean = false): Result<ApiKeyOption>
    suspend fun deleteProviderApiKey(providerId: String, keyId: String): Result<Unit>
    suspend fun setDefaultProviderApiKey(providerId: String, keyId: String): Result<Unit>
    suspend fun addProviderModel(providerId: String, providerModelId: String, name: String, supportsThinking: Boolean = false, supportsImages: Boolean = false, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String> = emptyList(), isEnabled: Boolean = true): Result<Unit>
    suspend fun updateProviderModel(providerId: String, modelId: String, name: String? = null, supportsThinking: Boolean? = null, supportsImages: Boolean? = null, contextWindow: Int? = null, maxTokens: Int? = null, reasoningLevels: List<String>? = null, isEnabled: Boolean? = null, optimizeForRequestCount: Boolean? = null): Result<Unit>
    suspend fun deleteProviderModel(providerId: String, modelId: String): Result<Unit>
    suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean): Result<Unit>
    suspend fun refreshProviderModels(providerId: String): Result<List<String>>
    suspend fun autoSetupProviderModels(providerId: String): Result<Int>
    suspend fun startChatGptLogin(providerId: String? = null): Result<ChatGptAuthState>
    suspend fun disconnectChatGpt(providerId: String): Result<Unit>
    suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput): Result<Unit>
    suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput): Result<Unit>
    suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings): Result<SandboxSettings>
    suspend fun getSandboxStatus(projectId: String): Result<SandboxStatusInfo>
    suspend fun saveRemoteSettings(remote: ArRemoteSettingsData): Result<Unit>
    suspend fun dismissNotification(id: String): Result<Unit>
}
