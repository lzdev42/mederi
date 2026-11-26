package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.dto.ProviderUpdateInput
import xyz.mederi.core.contract.models.*
import xyz.mederi.ui.aeroui.ArDemoFixtures
import xyz.mederi.ui.aeroui.settings.ArRemoteSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsSystem
import xyz.mederi.ui.aeroui.settings.ArTopBarNotification
import xyz.mederi.ui.aeroui.settings.ArTopBarNotificationKind
import xyz.mederi.ui.aeroui.settings.toExecutionPermissionMode
import xyz.mederi.ui.aeroui.theme.ArThemeMode

internal class ArFakeSettingsRepository : ArSettingsRepository {
    private val presets = mapOf(
        "Google Gemini" to (ProtocolType.GOOGLE to "https://generativelanguage.googleapis.com/v1beta"),
        "OpenAI" to (ProtocolType.OPENAI_RESPONSES to "https://api.openai.com/v1"),
        "OpenRouter" to (ProtocolType.OPENAI_CHAT to "https://openrouter.ai/api/v1"),
        "DeepSeek" to (ProtocolType.OPENAI_CHAT to "https://api.deepseek.com/v1"),
        "Anthropic" to (ProtocolType.OPENAI_CHAT to "https://api.anthropic.com/v1"),
    )
    private val lock = Mutex()
    private var sequence = 0
    private val settings = MutableStateFlow(
        ArSettingsData(
            providers = listOf(
                provider("gemini", "Google Gemini", presets.getValue("Google Gemini").second, ProtocolType.GOOGLE, builtin = true,
                    keys = listOf(ApiKeyOption("gemini-main", "Development", "••••…8f2a", true),
                        ApiKeyOption("gemini-backup", "Backup", "••••…7c3e", false)),
                    models = listOf(model("gemini", "gemini-4-neon", "Gemini 4 Neon"),
                        model("gemini", "gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite"))),
                provider("chatgpt", "ChatGPT", null, ProtocolType.OPENAI_RESPONSES, builtin = true, oauth = true, connected = true,
                    models = listOf(model("chatgpt", "gpt-5", "GPT-5"))),
                provider("gateway", "Team Gateway", "https://gateway.example.com/v1", ProtocolType.OPENAI_CHAT,
                    keys = listOf(ApiKeyOption("gateway-main", "Workspace", "••••…4d50", true)),
                    models = listOf(model("gateway", "nex-n2.6", "nex-n2.6"))),
            ),
            builtinPresets = presets.keys.toList(),
            agents = listOf("EXECUTOR", "RESEARCHER", "BROWSER_OPERATOR", "BROWSER_BRAIN").map {
                SubagentConfigItem(it, it, "")
            },
            sandboxes = ArDemoFixtures.sampleWorkspaces.associate { workspace ->
                workspace.id to SandboxSettings(mode = workspace.sandboxMode.toExecutionPermissionMode())
            },
            remote = ArRemoteSettingsData(enabled = true, lanAddress = "http://192.0.2.10:8080"),
            system = ArSettingsSystem("0.1.0-alpha", "macOS · arm64", "Java 25", "~/.mederi", "~/.mederi/preferences.json",
                physicalMemoryRssMb = 732, jvmHeapUsedMb = 384, jvmHeapMaxMb = 4096),
        )
    )

    override fun observeSettings() = settings.asStateFlow()

    private fun newId(prefix: String) = "$prefix-${++sequence}"

    private suspend fun <T> edit(block: () -> T): Result<T> = lock.withLock { runCatching(block) }

    private fun updateProvider(providerId: String, transform: (ProviderConfig) -> ProviderConfig): ProviderConfig {
        val state = settings.value
        val updated = transform(state.providers.first { it.id == providerId })
        settings.value = state.copy(providers = state.providers.map { if (it.id == providerId) updated else it })
        return updated
    }

    override suspend fun setTheme(theme: ArThemeMode) = edit { settings.value = settings.value.copy(theme = theme) }
    override suspend fun setLanguage(language: String) = edit { settings.value = settings.value.copy(language = language) }
    override suspend fun setReducedMotion(enabled: Boolean) = edit {
        settings.value = settings.value.copy(reducedMotion = enabled)
    }

    override suspend fun createCustomProvider(input: CreateCustomProviderInput) = edit {
        require(input.name.isNotBlank() && input.baseUrl.isNotBlank())
        val id = newId("provider")
        val created = provider(id, input.name.trim(), input.baseUrl.trim(), input.type,
            keys = input.apiKey?.takeIf(String::isNotBlank)?.let {
                listOf(apiKey("Default", it, true))
            }.orEmpty(),
            models = input.customModels.map {
                model(id, it.id, it.name).copy(origin = ModelOrigin.MANUAL, supportsThinking = it.supportsThinking,
                    supportsImages = it.supportsImages, contextWindow = it.contextWindow, maxTokens = it.maxTokens,
                    reasoningLevels = it.reasoningLevels, isEnabled = it.isEnabled)
            }, connected = true).copy(reasoningLevels = input.reasoningParameter?.levels.orEmpty(),
            responseSanitization = input.responseSanitization)
        settings.value = settings.value.copy(providers = settings.value.providers + created)
        created
    }

    override suspend fun addBuiltinProvider(name: String, apiKey: String) = edit {
        require(apiKey.isNotBlank())
        val (protocol, url) = presets.getValue(name)
        require(settings.value.providers.none { it.name == name && it.type == ProviderType.Builtin })
        val created = provider(newId("provider"), name, url, protocol, builtin = true,
            keys = listOf(apiKey("Default", apiKey, true)))
        settings.value = settings.value.copy(providers = settings.value.providers + created)
        created
    }

    override suspend fun configureProvider(providerId: String, input: ProviderUpdateInput) = edit {
        updateProvider(providerId) { provider ->
            val addedKey = input.apiKey?.takeIf(String::isNotBlank)?.let { apiKey("Default", it, provider.apiKeys.isEmpty()) }
            val nextName = input.name ?: provider.name
            provider.copy(
                name = nextName, baseUrl = input.baseUrl ?: provider.baseUrl, isConnected = input.enabled ?: provider.isConnected,
                apiKeys = provider.apiKeys + listOfNotNull(addedKey), models = provider.models.map { it.copy(provider = nextName) },
                reasoningLevels = input.reasoningParameter?.levels ?: provider.reasoningLevels,
            )
        }
        Unit
    }

    override suspend fun deleteProvider(providerId: String) = edit {
        require(settings.value.providers.any { it.id == providerId })
        settings.value = settings.value.copy(providers = settings.value.providers.filterNot { it.id == providerId })
    }

    override suspend fun setProviderRetrySetting(providerId: String, autoRetryEnabled: Boolean, retryMaxDelaySeconds: Int?) = edit {
        require(retryMaxDelaySeconds == null || retryMaxDelaySeconds >= 0)
        updateProvider(providerId) { it.copy(autoRetryEnabled = autoRetryEnabled, retryMaxDelaySeconds = retryMaxDelaySeconds) }
        Unit
    }

    override suspend fun addProviderApiKey(providerId: String, name: String, key: String, isDefault: Boolean) = edit {
        require(name.isNotBlank() && key.isNotBlank())
        var added: ApiKeyOption? = null
        updateProvider(providerId) { provider ->
            require(provider.supportsApiKey && provider.apiKeys.none { it.name.equals(name.trim(), ignoreCase = true) })
            val newKey = apiKey(name.trim(), key, isDefault || provider.apiKeys.isEmpty())
            added = newKey
            val existing = if (newKey.isDefault) provider.apiKeys.map { it.copy(isDefault = false) } else provider.apiKeys
            provider.copy(apiKeys = existing + newKey, isConnected = true)
        }
        checkNotNull(added)
    }

    override suspend fun deleteProviderApiKey(providerId: String, keyId: String) = edit {
        updateProvider(providerId) { provider ->
            require(provider.apiKeys.any { it.id == keyId })
            val remaining = provider.apiKeys.filterNot { it.id == keyId }
            provider.copy(apiKeys = if (remaining.none { it.isDefault }) {
                remaining.mapIndexed { index, key -> key.copy(isDefault = index == 0) }
            } else remaining, isConnected = provider.isConnected && (remaining.isNotEmpty() || provider.type == ProviderType.Custom))
        }
        Unit
    }

    override suspend fun setDefaultProviderApiKey(providerId: String, keyId: String) = edit {
        updateProvider(providerId) { provider ->
            require(provider.apiKeys.any { it.id == keyId })
            provider.copy(apiKeys = provider.apiKeys.map { it.copy(isDefault = it.id == keyId) })
        }
        Unit
    }

    override suspend fun addProviderModel(
        providerId: String, providerModelId: String, name: String, supportsThinking: Boolean, supportsImages: Boolean,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>, isEnabled: Boolean,
    ) = edit {
        require(providerModelId.isNotBlank() && name.isNotBlank())
        updateProvider(providerId) { provider ->
            require(provider.models.none { it.providerModelId == providerModelId })
            val added = ModelOption(newId("model"), name, provider.name, supportsThinking, supportsImages,
                reasoningLevels = reasoningLevels, providerModelId = providerModelId, origin = ModelOrigin.MANUAL,
                contextWindow = contextWindow, maxTokens = maxTokens, isEnabled = isEnabled)
            provider.copy(models = provider.models + added)
        }
        Unit
    }

    override suspend fun updateProviderModel(
        providerId: String, modelId: String, name: String?, supportsThinking: Boolean?, supportsImages: Boolean?,
        contextWindow: Int?, maxTokens: Int?, reasoningLevels: List<String>?, isEnabled: Boolean?, optimizeForRequestCount: Boolean?,
    ) = edit {
        updateProvider(providerId) { provider ->
            require(provider.models.any { it.id == modelId })
            provider.copy(models = provider.models.map { model ->
                if (model.id != modelId) model else model.copy(
                    name = name ?: model.name, supportsThinking = supportsThinking ?: model.supportsThinking,
                    supportsImages = supportsImages ?: model.supportsImages, contextWindow = contextWindow ?: model.contextWindow,
                    maxTokens = maxTokens ?: model.maxTokens, reasoningLevels = reasoningLevels ?: model.reasoningLevels,
                    isEnabled = isEnabled ?: model.isEnabled, optimizeForRequestCount = optimizeForRequestCount ?: model.optimizeForRequestCount,
                )
            })
        }
        Unit
    }

    override suspend fun deleteProviderModel(providerId: String, modelId: String) = edit {
        updateProvider(providerId) { it.copy(models = it.models.filterNot { model -> model.id == modelId }) }
        Unit
    }

    override suspend fun setProviderModelsEnabled(providerId: String, enabled: Boolean) = edit {
        updateProvider(providerId) { it.copy(models = it.models.map { model -> model.copy(isEnabled = enabled) }) }
        Unit
    }

    override suspend fun refreshProviderModels(providerId: String) = edit {
        val provider = settings.value.providers.first { it.id == providerId }
        settings.value = settings.value.copy(
            notification = ArTopBarNotification(newId("models"), provider.name, ArTopBarNotificationKind.MODELS_REFRESHED),
        )
        provider.models.map { it.providerModelId }
    }

    override suspend fun autoSetupProviderModels(providerId: String) = edit {
        val provider = settings.value.providers.first { it.id == providerId }
        val updated = updateProvider(providerId) { entry ->
            entry.copy(models = entry.models.map {
                if (it.origin == ModelOrigin.FETCHED && it.supportsThinking && it.reasoningLevels.isEmpty()) {
                    it.copy(reasoningLevels = listOf("LOW", "MEDIUM", "HIGH"))
                } else it
            })
        }
        provider.models.zip(updated.models).count { (before, after) -> before != after }
    }

    override suspend fun startChatGptLogin(providerId: String?) = edit {
        val existing = settings.value.providers.firstOrNull { it.isChatGptOAuth && (providerId == null || it.id == providerId) }
        val connected = if (existing != null) {
            updateProvider(existing.id) { it.copy(isConnected = true) }
        } else {
            val created = provider(newId("provider"), "ChatGPT", null, ProtocolType.OPENAI_RESPONSES,
                builtin = true, oauth = true, connected = true)
            settings.value = settings.value.copy(providers = settings.value.providers + created)
            created
        }
        ChatGptAuthState(connected.id, "connected", email = "demo@example.com")
    }

    override suspend fun disconnectChatGpt(providerId: String) = edit {
        updateProvider(providerId) { it.copy(isConnected = false) }
        Unit
    }

    override suspend fun updateSubagentConfig(role: String, input: UpdateSubagentConfigInput) = edit {
        val state = settings.value
        val model = state.providers.firstNotNullOfOrNull { provider -> provider.models.firstOrNull { it.id == input.modelId } }
        settings.value = state.copy(agents = state.agents.map {
            if (it.role == role) it.copy(modelId = input.modelId, modelName = model?.name, reasoningLevel = input.reasoningLevel,
                apiKeyId = input.apiKeyId, isInheriting = input.modelId == null) else it
        })
    }

    override suspend fun updateSubagentGlobalSettings(input: UpdateSubagentGlobalSettingsInput) = edit {
        require(input.maxConcurrentAgents in 1..32)
        settings.value = settings.value.copy(agentConcurrency = input.maxConcurrentAgents)
    }

    override suspend fun updateSandboxSettings(projectId: String, settings: SandboxSettings) = edit {
        val state = this.settings.value
        val currentVersion = state.sandboxes[projectId]?.version ?: 0L
        check(settings.version == currentVersion)
        val change = settings.copy(version = currentVersion + 1)
        this.settings.value = state.copy(sandboxes = state.sandboxes + (projectId to change))
        change
    }

    override suspend fun getSandboxStatus(projectId: String) = edit {
        val state = settings.value
        val status = SandboxStatusInfo("Seatbelt", true, "/bin/zsh", "")
        settings.value = state.copy(sandboxStatuses = state.sandboxStatuses + (projectId to status))
        status
    }

    override suspend fun saveRemoteSettings(remote: ArRemoteSettingsData) = edit {
        val running = remote.enabled && remote.tunnelRunning
        require(!running || remote.tunnelToken.isNotBlank() || (remote.apiToken.isNotBlank() && remote.domain.isNotBlank()))
        settings.value = settings.value.copy(remote = remote.copy(
            tunnelRunning = running,
            lanAddress = if (remote.enabled) "http://192.0.2.10:8080" else null,
            publicUrl = remote.domain.trim().takeIf { running && it.isNotBlank() }?.let { "https://$it" },
        ))
    }

    override suspend fun dismissNotification(id: String) = edit {
        val state = settings.value
        if (state.notification?.id == id) settings.value = state.copy(notification = null)
    }

    private fun apiKey(name: String, value: String, isDefault: Boolean) =
        ApiKeyOption(newId("key"), name, if (value.length > 4) "••••…${value.takeLast(4)}" else "••••", isDefault)

    private fun provider(
        id: String, name: String, url: String?, protocol: ProtocolType, builtin: Boolean = false, oauth: Boolean = false,
        keys: List<ApiKeyOption> = emptyList(), models: List<ModelOption> = emptyList(), connected: Boolean = keys.isNotEmpty(),
    ) = ProviderConfig(id, name, if (builtin) ProviderType.Builtin else ProviderType.Custom, url, connected,
        models = models.map { it.copy(provider = name) }, supportsApiKey = !oauth, supportsBaseUrl = !builtin,
        protocolType = protocol, apiKeys = keys, isChatGptOAuth = oauth,
        reasoningLevels = mapOf("NONE" to "none", "LOW" to "low", "MEDIUM" to "medium", "HIGH" to "high", "MAX" to "max"))

    private fun model(provider: String, id: String, name: String) = ModelOption(
        "$provider:$id", name, provider, true, supportsImages = true, providerModelId = id,
        reasoningLevels = listOf("LOW", "MEDIUM", "HIGH", "MAX"), contextWindow = 128_000, maxTokens = 16_384,
    )
}
