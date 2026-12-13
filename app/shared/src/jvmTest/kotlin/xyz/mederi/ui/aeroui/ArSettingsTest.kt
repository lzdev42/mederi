package xyz.mederi.ui.aeroui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.dto.CreateCustomProviderInput
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 设置域行为验证，宿主为真实 MederiAiCore（供应商 API Key 与项目沙盒设置均落 core DB）。
 * 仅依赖演示数据快照的 UI 用例随 Fake 退役。
 */
class ArSettingsTest {

    @Test
    fun storesMultipleKeysPerEndpointAndPreservesTheOtherEndpoints() = runBlocking {
        withArRealHost { host ->
            val created = host.core.createCustomProvider(
                CreateCustomProviderInput(
                    name = "Testing Gateway",
                    baseUrl = "http://127.0.0.1:1/v1",
                    apiKey = "initial-secret-1234",
                ),
            ).getOrThrow()
            val other = host.core.createCustomProvider(
                CreateCustomProviderInput(
                    name = "Other Gateway",
                    baseUrl = "http://127.0.0.1:2/v1",
                    apiKey = "other-secret-9876",
                ),
            ).getOrThrow()
            val repository = host.repository()
            val initial = repository.observeSettings().first()
            assertTrue(initial.providers.any { it.id == created.id && it.id != other.id })
            val initialKeys = initial.providers.first { it.id == created.id }.apiKeys
            // 真 core 在 >1 个真实 key 时追加不可编辑的 "__rotate__" 虚拟条目，计数按真实 key 比较。
            fun realKeys(list: List<xyz.mederi.core.contract.models.ApiKeyOption>) =
                list.filter { it.id != "__rotate__" }

            val added = repository.addProviderApiKey(created.id, "Testing", "example-secret-8792").getOrThrow()
            val second = repository.addProviderApiKey(created.id, "Backup", "another-secret-2468").getOrThrow()
            repository.setDefaultProviderApiKey(created.id, added.id).getOrThrow()

            val providers = repository.observeSettings().first().providers
            val endpoint = providers.first { it.id == created.id }
            assertEquals(realKeys(initialKeys).size + 2, realKeys(endpoint.apiKeys).size)
            assertTrue(realKeys(initialKeys).all { key -> endpoint.apiKeys.any { it.id == key.id } }, "原有 Key 不得被覆盖")
            assertEquals(added.id, endpoint.apiKeys.single { it.isDefault }.id)
            assertTrue(second.id != added.id)
            assertTrue(added.maskedValue.endsWith("8792"), "脱敏值保留尾号便于识别")
            assertFalse(added.maskedValue.contains("example-secret-8792"), "脱敏值不得泄漏完整密钥")
            assertEquals(
                initial.providers.filterNot { it.id == created.id },
                providers.filterNot { it.id == created.id },
                "另一个供应商端点不得被本次写入改变",
            )

            repository.deleteProviderApiKey(created.id, added.id).getOrThrow()
            val afterDelete = repository.observeSettings().first().providers.first { it.id == created.id }
            assertEquals(realKeys(initialKeys).size + 1, realKeys(afterDelete.apiKeys).size)
            assertTrue(afterDelete.apiKeys.none { it.id == added.id })
        }
    }

    @Test
    fun settingsAndNotificationsDoNotChangeTheActiveWorkspaceRoute() = runBlocking {
        withArRealHost { host ->
            val repository = host.repository()
            val before = ArWorkspaceUiState(
                currentWorkspace = ArWorkspaceItem(id = "ws", name = "Demo", path = "/tmp/demo"),
                activeRoute = ArScreenRoute.BOARD,
            )
            val opened = ArWorkspaceReducer.reduce(before, ArWorkspaceIntent.OpenSettings(ArSettingsTab.PROVIDERS))
            val detail = ArWorkspaceReducer.reduce(opened, ArWorkspaceIntent.SelectSettingsProvider("provider"))
            assertEquals("provider", detail.settingsProviderId)

            val settings = repository.observeSettings().first()
            assertNull(settings.notification, "真 core 设置流不带演示通知")
            val withSettings = ArWorkspaceReducer.reduce(detail, ArWorkspaceIntent.SettingsReceived(settings))
            assertEquals(ArScreenRoute.BOARD, withSettings.activeRoute)

            val closed = ArWorkspaceReducer.reduce(withSettings, ArWorkspaceIntent.CloseSettings)
            assertEquals(ArScreenRoute.BOARD, closed.activeRoute)
            assertNull(closed.settingsTab)
            assertNull(closed.settingsProviderId)
        }
    }

    @Test
    fun sandboxSettingsBelongToTheSelectedProject() = runBlocking {
        withArRealHost { host ->
            val projectA = host.createProject("project-a")
            val projectB = host.createProject("project-b")
            val repository = host.repository()

            val saved = repository.updateSandboxSettings(
                projectA,
                SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS),
            ).getOrThrow()
            assertEquals(ExecutionPermissionMode.FULL_ACCESS, saved.mode)

            val snapshot = repository.observeSettings().first()
            assertEquals(ExecutionPermissionMode.FULL_ACCESS, snapshot.sandboxes[projectA]?.mode)
            assertNull(snapshot.sandboxes[projectB], "沙盒设置必须按项目隔离")
        }
    }
}
