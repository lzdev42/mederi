package xyz.mederi.tools.subagent

import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.SubagentModelConfig
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.provider.API_KEY_ROTATION_ID
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.store.InMemorySettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class SubagentConfigManagerTest {

    private fun model(id: String) = AIModel(id = id, providerModelId = id, name = "Model $id")

    @Test
    fun `default unconfigured returns inheriting config and resolves to fallback`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val providerManager = FakeProviderManager(mapOf("mdl_1" to model("mdl_1")))
        val manager = SubagentConfigManager(settingsStore, providerManager)

        val config = manager.get(SubagentRole.EXECUTOR)
        assertNull(config.modelId)
        assertNull(config.reasoningLevel)
        assertTrue(config.isInheriting)

        val fallbackModel = model("parent_model")
        val (resolvedModel, resolvedReasoning) = manager.resolve(
            role = SubagentRole.EXECUTOR,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.MEDIUM
        )
        assertEquals("parent_model", resolvedModel.id)
        assertEquals(ReasoningLevel.MEDIUM, resolvedReasoning)
    }

    @Test
    fun `configured valid model resolves to configured model and reasoning level`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val targetModel = model("mdl_custom")
        val providerManager = FakeProviderManager(mapOf("mdl_custom" to targetModel))
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(
            SubagentRole.EXECUTOR,
            SubagentModelConfig(modelId = "mdl_custom", reasoningLevel = ReasoningLevel.HIGH)
        )

        val fallbackModel = model("parent_model")
        val (resolvedModel, resolvedReasoning) = manager.resolve(
            role = SubagentRole.EXECUTOR,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.NONE
        )
        assertEquals("mdl_custom", resolvedModel.id)
        assertEquals(ReasoningLevel.HIGH, resolvedReasoning)
    }

    @Test
    fun `configured deleted or non-existent model falls back to parent model`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        // providerManager 没有 mdl_deleted
        val providerManager = FakeProviderManager(emptyMap())
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(
            SubagentRole.RESEARCHER,
            SubagentModelConfig(modelId = "mdl_deleted", reasoningLevel = ReasoningLevel.LOW)
        )

        val fallbackModel = model("parent_model")
        val (resolvedModel, resolvedReasoning) = manager.resolve(
            role = SubagentRole.RESEARCHER,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.HIGH
        )
        // 模型回退到父模型，但指定的 reasoningLevel 仍然生效（若配置了）
        assertEquals("parent_model", resolvedModel.id)
        assertEquals(ReasoningLevel.LOW, resolvedReasoning)
    }

    @Test
    fun `configuring only reasoningLevel uses parent model with configured reasoning level`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val providerManager = FakeProviderManager(emptyMap())
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(
            SubagentRole.EXECUTOR,
            SubagentModelConfig(modelId = null, reasoningLevel = ReasoningLevel.MAX)
        )

        val fallbackModel = model("parent_model")
        val (resolvedModel, resolvedReasoning) = manager.resolve(
            role = SubagentRole.EXECUTOR,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.NONE
        )
        assertEquals("parent_model", resolvedModel.id)
        assertEquals(ReasoningLevel.MAX, resolvedReasoning)
    }

    @Test
    fun `list returns all roles`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val providerManager = FakeProviderManager(emptyMap())
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(SubagentRole.EXECUTOR, SubagentModelConfig(modelId = "m1"))

        val list = manager.list()
        // 5 = EXECUTOR / RESEARCHER / WORKER / BROWSER_OPERATOR / BROWSER_BRAIN（WORKER 于助理模式 D3 加入角色表）
        assertEquals(5, list.size)
        assertEquals("m1", list[SubagentRole.EXECUTOR]?.modelId)
        assertNull(list[SubagentRole.RESEARCHER]?.modelId)
        assertNull(list[SubagentRole.WORKER]?.modelId)
    }

    @Test
    fun `browser roles resolve configured model and inherit when unconfigured`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val targetModel = model("mdl_browser")
        val providerManager = FakeProviderManager(mapOf("mdl_browser" to targetModel))
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(
            SubagentRole.BROWSER_OPERATOR,
            SubagentModelConfig(modelId = "mdl_browser", reasoningLevel = ReasoningLevel.MAX)
        )
        val fallbackModel = model("parent_model")
        val (opModel, opReasoning) = manager.resolve(
            role = SubagentRole.BROWSER_OPERATOR,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.NONE
        )
        assertEquals("mdl_browser", opModel.id)
        assertEquals(ReasoningLevel.MAX, opReasoning)

        val (brainModel, brainReasoning) = manager.resolve(
            role = SubagentRole.BROWSER_BRAIN,
            fallbackModel = fallbackModel,
            fallbackReasoning = ReasoningLevel.NONE
        )
        assertEquals("parent_model", brainModel.id)
        assertEquals(ReasoningLevel.NONE, brainReasoning)
    }

    @Test
    fun `clear restores inheriting state and deletes from settingsStore`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val providerManager = FakeProviderManager(emptyMap())
        val manager = SubagentConfigManager(settingsStore, providerManager)

        manager.set(SubagentRole.EXECUTOR, SubagentModelConfig(modelId = "m1"))
        assertEquals("m1", manager.get(SubagentRole.EXECUTOR).modelId)

        manager.clear(SubagentRole.EXECUTOR)
        assertTrue(manager.get(SubagentRole.EXECUTOR).isInheriting)
        assertNull(settingsStore.get("subagent.config.EXECUTOR"))
    }

    @Test
    fun `maxConcurrent defaults to 2 when unconfigured`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))
        assertEquals(2, manager.getMaxConcurrentSubagents())
    }

    @Test
    fun `maxConcurrent persists and reads back configured value`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))
        manager.setMaxConcurrentSubagents(5)
        assertEquals(5, manager.getMaxConcurrentSubagents())
        assertEquals("5", settingsStore.get(SubagentConfigManager.KEY_MAX_CONCURRENT))
    }

    @Test
    fun `maxConcurrent falls back to default for invalid stored values`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))
        // 非数字
        settingsStore.set(SubagentConfigManager.KEY_MAX_CONCURRENT, "abc")
        assertEquals(2, manager.getMaxConcurrentSubagents())
        // 小于 1（0 / 负数没有"派发能力"语义）
        settingsStore.set(SubagentConfigManager.KEY_MAX_CONCURRENT, "0")
        assertEquals(2, manager.getMaxConcurrentSubagents())
        settingsStore.set(SubagentConfigManager.KEY_MAX_CONCURRENT, "-3")
        assertEquals(2, manager.getMaxConcurrentSubagents())
    }

    @Test
    fun `setMaxConcurrent rejects sub-one values`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))
        try {
            manager.setMaxConcurrentSubagents(0)
            fail("expected IllegalArgumentException for 0")
        } catch (_: IllegalArgumentException) {
        }
        try {
            manager.setMaxConcurrentSubagents(-1)
            fail("expected IllegalArgumentException for -1")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun `configWithApiKeyIdIsPersisted`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))

        manager.set(
            SubagentRole.EXECUTOR,
            SubagentModelConfig(modelId = null, reasoningLevel = null, apiKeyId = "key_abc")
        )

        val config = manager.get(SubagentRole.EXECUTOR)
        assertEquals("key_abc", config.apiKeyId)
        // 只配 apiKeyId 不算"完全继承"，必须持久化
        assertFalse(config.isInheriting)
    }

    @Test
    fun `configWithApiKeyRotationSentinel`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))

        manager.set(
            SubagentRole.RESEARCHER,
            SubagentModelConfig(apiKeyId = API_KEY_ROTATION_ID)
        )

        val config = manager.get(SubagentRole.RESEARCHER)
        assertEquals(API_KEY_ROTATION_ID, config.apiKeyId)
        assertFalse(config.isInheriting)
    }

    @Test
    fun `isInheritingIncludesApiKeyId`() = runBlocking {
        val settingsStore = InMemorySettingsStore()
        val manager = SubagentConfigManager(settingsStore, FakeProviderManager(emptyMap()))
        // 直接构造（不经 set）验证 isInheriting 语义纳入 apiKeyId
        val config = SubagentModelConfig(modelId = null, reasoningLevel = null, apiKeyId = "some-key")
        assertFalse(config.isInheriting)

        // apiKeyId 为 null 时仍为完全继承
        val inheriting = SubagentModelConfig(modelId = null, reasoningLevel = null, apiKeyId = null)
        assertTrue(inheriting.isInheriting)

        // 经 set/get 往返后同样生效
        manager.set(SubagentRole.EXECUTOR, config)
        assertFalse(manager.get(SubagentRole.EXECUTOR).isInheriting)
    }
}
