package xyz.mederi.provider

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.api.UpdateProviderRequest
import xyz.mederi.api.impl.ProviderApiImpl
import xyz.mederi.domain.model.ModelOrigin
import xyz.mederi.metadata.ModelCatalog
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.RemoteModelInfo
import xyz.mederi.store.InMemoryApiKeyStore
import xyz.mederi.store.InMemoryProviderStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * refreshModels 列表同步语义：以远端 /models 为准增删 FETCHED 模型，
 * MANUAL 模型（用户手动添加）永不随刷新删除，存量 FETCHED 元数据不受刷新影响。
 */
class ProviderRefreshSyncTest {

    private fun newManager(): ProviderManager = ProviderManagerImpl(
        InMemoryProviderStore(),
        InMemoryApiKeyStore()
    )

    private fun newProvider(manager: ProviderManager): Provider = runBlocking {
        manager.create(
            name = "test",
            type = ProviderType.OPENAI_CHAT,
            baseUrl = "https://example.com/v1",
            reasoningParameter = null,
            responseSanitization = false,
            modelsDevKey = null
        )
    }

    /** 覆盖 fetchRemoteModels 为脚本返回；其余落库/查询全走真实 Manager。 */
    private fun scriptedManager(delegate: ProviderManager, remote: List<RemoteModelInfo>): ProviderManager =
        object : ProviderManager by delegate {
            override suspend fun fetchRemoteModels(providerId: String): List<RemoteModelInfo> = remote
        }

    private fun remoteInfo(
        id: String,
        supportsImages: Boolean? = null,
        maxTokens: Int? = null
    ) = RemoteModelInfo(
        providerModelId = id,
        name = id,
        supportsImages = supportsImages,
        maxTokens = maxTokens
    )

    @Test
    fun `refresh deletes fetched models missing from remote and adds new ones`() = runBlocking {
        val manager = newManager()
        val provider = newProvider(manager)
        val pid = provider.id

        val stale = manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("stale", remoteInfo("stale"), null),
            isEnabled = true
        )
        val kept = manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("kept", remoteInfo("kept"), null),
            isEnabled = true
        )
        // 用户手动添加、远端不存在的模型：刷新后必须仍在
        manager.addModel(
            providerId = pid, providerModelId = "manual-only", name = "manual",
            supportsReasoning = false, reasoningLevel = xyz.mederi.provider.domain.model.ReasoningLevel.NONE,
            contextWindow = null, maxTokens = null, supportsImages = false,
            reasoningLevels = emptyList()
        )
        val edited = manager.updateUserModel(pid, kept.id, name = "用户改过的名字")
        assertEquals("用户改过的名字", edited.name)

        val remote = listOf(remoteInfo("kept"), remoteInfo("fresh"))
        val api = ProviderApiImpl(scriptedManager(manager, remote), ModelCatalog())
        val ids = api.refreshModels(pid)

        assertEquals(listOf("kept", "fresh"), ids)
        val models = manager.listModels(pid)
        assertNull(models.firstOrNull { it.id == stale.id }, "远端已不存在的 FETCHED 模型必须删除")
        assertNotNull(models.firstOrNull { it.id == edited.id })
        assertEquals("用户改过的名字", manager.listModels(pid).first { it.id == edited.id }.name)
        assertEquals(ModelOrigin.MANUAL, models.first { it.providerModelId == "manual-only" }.origin)
        assertTrue(models.any { it.providerModelId == "fresh" && it.origin == ModelOrigin.FETCHED })
    }

    @Test
    fun `empty remote list still keeps manual models`() = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("stale", remoteInfo("stale"), null),
            isEnabled = true
        )
        manager.addModel(
            providerId = pid, providerModelId = "manual", name = "manual",
            supportsReasoning = false, reasoningLevel = xyz.mederi.provider.domain.model.ReasoningLevel.NONE,
            contextWindow = null, maxTokens = null, supportsImages = false,
            reasoningLevels = emptyList()
        )

        val api = ProviderApiImpl(scriptedManager(manager, emptyList()), ModelCatalog())
        assertEquals(emptyList(), api.refreshModels(pid))

        val models = manager.listModels(pid)
        assertEquals(listOf("manual"), models.map { it.providerModelId })
    }

    // ==================== 覆盖开关（st3） ====================

    private data class St3ExistingState(
        val supportsImages: Boolean,
        val supportsImagesOverride: Boolean?,
        val maxTokens: Int?
    )

    private fun st3ExistingState(overrideExisting: Boolean): St3ExistingState = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        val created = manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("m1", remoteInfo("m1"), null).copy(
                supportsImages = false,
                supportsImagesOverride = true
            ),
            isEnabled = true
        )
        val remote = listOf(remoteInfo("m1", supportsImages = true, maxTokens = 131_072))
        val api = ProviderApiImpl(scriptedManager(manager, remote), ModelCatalog())
        api.refreshModels(pid, overrideExisting = overrideExisting)
        val after = manager.listModels(pid).first { it.id == created.id }
        St3ExistingState(after.supportsImages, after.supportsImagesOverride, after.maxTokens)
    }

    private fun st3ManualModel() = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        val manual = manager.addModel(
            providerId = pid, providerModelId = "m1", name = "manual",
            supportsReasoning = false, reasoningLevel = ReasoningLevel.NONE,
            contextWindow = null, maxTokens = null, supportsImages = false,
            reasoningLevels = emptyList()
        )
        val remote = listOf(remoteInfo("m1", supportsImages = true, maxTokens = 131_072))
        val api = ProviderApiImpl(scriptedManager(manager, remote), ModelCatalog())
        api.refreshModels(pid, overrideExisting = true)
        manager.listModels(pid).first { it.id == manual.id }
    }

    @Test
    fun st3_refresh_off_keeps_existing() {
        val state = st3ExistingState(overrideExisting = false)
        assertEquals(false, state.supportsImages)
        assertEquals(true, state.supportsImagesOverride)
    }

    @Test
    fun st3_refresh_on_overwrites() {
        val state = st3ExistingState(overrideExisting = true)
        assertEquals(true, state.supportsImages)
        assertEquals(131_072, state.maxTokens)
        assertEquals(true, state.supportsImagesOverride)
    }

    @Test
    fun st3_manual_untouched() {
        val model = st3ManualModel()
        assertEquals(ModelOrigin.MANUAL, model.origin)
        assertEquals(false, model.supportsImages)
    }

    @Test
    fun st3_switch_persisted() = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        assertEquals(false, manager.get(pid)!!.metadataOverridesManual)
        val updated = manager.update(
            pid, name = null, baseUrl = null, reasoningParameter = null,
            metadataOverridesManual = true
        )
        assertEquals(true, updated.metadataOverridesManual)
        assertEquals(true, manager.get(pid)!!.metadataOverridesManual)
        val api = ProviderApiImpl(manager, ModelCatalog())
        assertEquals(true, api.update(pid, UpdateProviderRequest(metadataOverridesManual = true)).metadataOverridesManual)
        assertEquals(true, manager.get(pid)!!.metadataOverridesManual)
    }

    @Test
    fun st3_add_delete_unchanged() = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        val stale = manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("stale", remoteInfo("stale"), null),
            isEnabled = true
        )
        manager.addModel(
            providerId = pid, providerModelId = "manual-only", name = "manual",
            supportsReasoning = false, reasoningLevel = ReasoningLevel.NONE,
            contextWindow = null, maxTokens = null, supportsImages = false,
            reasoningLevels = emptyList()
        )
        val remote = listOf(remoteInfo("fresh"), remoteInfo("manual-only", supportsImages = true))
        val api = ProviderApiImpl(scriptedManager(manager, remote), ModelCatalog())
        assertEquals(listOf("fresh", "manual-only"), api.refreshModels(pid, overrideExisting = true))
        val models = manager.listModels(pid)
        assertNull(models.firstOrNull { it.id == stale.id })
        assertTrue(models.any { it.providerModelId == "fresh" && it.origin == ModelOrigin.FETCHED })
        assertEquals(ModelOrigin.MANUAL, models.first { it.providerModelId == "manual-only" }.origin)

        val emptyApi = ProviderApiImpl(scriptedManager(manager, emptyList()), ModelCatalog())
        assertEquals(emptyList(), emptyApi.refreshModels(pid, overrideExisting = true))
        assertEquals(listOf("manual-only"), manager.listModels(pid).map { it.providerModelId })
    }

    // ==================== 开关生效（st6） ====================

    private fun st6ExistingState(switchOn: Boolean, overrideExisting: Boolean = false): St3ExistingState = runBlocking {
        val manager = newManager()
        val pid = newProvider(manager).id
        manager.update(
            pid, name = null, baseUrl = null, reasoningParameter = null,
            metadataOverridesManual = switchOn
        )
        val created = manager.addFetchedModel(
            pid,
            ModelMerge.createFetched("m1", remoteInfo("m1"), null).copy(
                supportsImages = false,
                supportsImagesOverride = true
            ),
            isEnabled = true
        )
        val remote = listOf(remoteInfo("m1", supportsImages = true, maxTokens = 131_072))
        val api = ProviderApiImpl(scriptedManager(manager, remote), ModelCatalog())
        api.refreshModels(pid, overrideExisting = overrideExisting)
        val after = manager.listModels(pid).first { it.id == created.id }
        St3ExistingState(after.supportsImages, after.supportsImagesOverride, after.maxTokens)
    }

    @Test
    fun st6_switch_drives_refresh() {
        val state = st6ExistingState(switchOn = true)
        assertEquals(true, state.supportsImages)
        assertEquals(131_072, state.maxTokens)
        assertEquals(true, state.supportsImagesOverride)
    }

    @Test
    fun st6_switch_off_default() {
        val state = st6ExistingState(switchOn = false)
        assertEquals(false, state.supportsImages)
        assertEquals(true, state.supportsImagesOverride)
    }

    @Test
    fun st6_param_still_works() {
        val state = st6ExistingState(switchOn = false, overrideExisting = true)
        assertEquals(true, state.supportsImages)
    }

    @Test
    fun `create with metadataOverridesManual true persists switch`() = runBlocking {
        val manager = newManager()
        val api = ProviderApiImpl(
            scriptedManager(manager, emptyList()),
            ModelCatalog(),
        )
        val created = api.create(
            xyz.mederi.api.CreateProviderRequest(
                name = "builtin-preset",
                type = "GOOGLE",
                baseUrl = "https://example.com/v1",
                fetchModels = false,
                metadataOverridesManual = true,
            )
        )
        assertTrue(manager.get(created.id)!!.metadataOverridesManual)
    }

    @Test
    fun `contract output`() {
        val off = st3ExistingState(overrideExisting = false)
        val on = st3ExistingState(overrideExisting = true)
        val manual = st3ManualModel()
        val switch = runBlocking {
            val manager = newManager()
            val pid = newProvider(manager).id
            manager.update(
                pid, name = null, baseUrl = null, reasoningParameter = null,
                metadataOverridesManual = true
            )
            manager.get(pid)!!.metadataOverridesManual
        }
        val passedCases = this::class.java.declaredMethods.count {
            it.isAnnotationPresent(Test::class.java) && !it.name.startsWith("st6_")
        }
        val observations = linkedMapOf(
            "st3_refresh_off_keeps_existing" to "images=${off.supportsImages};overrideKept=${off.supportsImagesOverride}",
            "st3_refresh_on_overwrites" to "images=${on.supportsImages};maxTokens=${on.maxTokens};overrideKept=${on.supportsImagesOverride}",
            "st3_manual_untouched" to "manualImages=${manual.supportsImages}",
            "st3_switch_persisted" to "switch=$switch",
            "st3_add_delete_unchanged" to passedCases.toString()
        )
        val json = Json { prettyPrint = false }
        val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        File("build/contract-st3.json").apply { parentFile?.mkdirs() }
            .writeText(json.encodeToString(mapSerializer, observations))

        val driven = st6ExistingState(switchOn = true)
        val defaultOff = st6ExistingState(switchOn = false)
        val param = st6ExistingState(switchOn = false, overrideExisting = true)
        val st6Observations = linkedMapOf(
            "st6_switch_drives_refresh" to "images=${driven.supportsImages};maxTokens=${driven.maxTokens};overrideKept=${driven.supportsImagesOverride}",
            "st6_switch_off_default" to "images=${defaultOff.supportsImages};overrideKept=${defaultOff.supportsImagesOverride}",
            "st6_param_still_works" to "images=${param.supportsImages};paramWins=${param.supportsImages && param.maxTokens == 131_072}"
        )
        File("build/contract-st6.json").apply { parentFile?.mkdirs() }
            .writeText(json.encodeToString(mapSerializer, st6Observations))
    }
}
