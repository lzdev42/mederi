package xyz.mederi.provider

import kotlinx.coroutines.runBlocking
import xyz.mederi.api.impl.ProviderApiImpl
import xyz.mederi.domain.model.ModelOrigin
import xyz.mederi.metadata.ModelCatalog
import xyz.mederi.provider.domain.model.Provider
import xyz.mederi.provider.domain.model.ProviderType
import xyz.mederi.provider.domain.model.RemoteModelInfo
import xyz.mederi.store.InMemoryApiKeyStore
import xyz.mederi.store.InMemoryProviderStore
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

    private fun remoteInfo(id: String) = RemoteModelInfo(providerModelId = id, name = id)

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
}
