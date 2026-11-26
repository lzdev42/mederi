package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.models.ExecutionPermissionMode
import xyz.mederi.core.contract.models.SandboxSettings
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.settings.ArProviderSettings
import xyz.mederi.ui.aeroui.settings.ArSettingsScreen
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.settings.ArTopBarNotification
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.topbar.ArTopBar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArSettingsTest {
    @Test
    fun storesMultipleKeysPerEndpointAndPreservesTheOtherEndpoints() = runBlocking {
        val repository = ArFakeRepository()
        val initial = repository.observeSettings().first()
        val gemini = initial.providers.first { it.id == "gemini" }
        val added = repository.addProviderApiKey(gemini.id, "Testing", "example-secret-8792").getOrThrow()
        repository.setDefaultProviderApiKey(gemini.id, added.id).getOrThrow()

        val providers = repository.observeSettings().first().providers
        assertEquals(3, providers.first { it.id == gemini.id }.apiKeys.size)
        assertEquals(added.id, providers.first { it.id == gemini.id }.apiKeys.single { it.isDefault }.id)
        assertEquals("••••…8792", added.maskedValue)
        assertEquals(initial.providers.filterNot { it.id == gemini.id }, providers.filterNot { it.id == gemini.id })

        repository.deleteProviderApiKey(gemini.id, added.id).getOrThrow()
        assertEquals(gemini.apiKeys, repository.observeSettings().first().providers.first { it.id == gemini.id }.apiKeys)
    }

    @Test
    fun settingsAndNotificationsDoNotChangeTheActiveWorkspaceRoute() = runBlocking {
        val repository = ArFakeRepository()
        val before = ArWorkspaceUiState(
            currentWorkspace = ArDemoFixtures.sampleWorkspaces.first(),
            activeRoute = ArScreenRoute.BOARD,
        )
        val opened = ArWorkspaceReducer.reduce(before, ArWorkspaceIntent.OpenSettings(ArSettingsTab.PROVIDERS))
        val detail = ArWorkspaceReducer.reduce(opened, ArWorkspaceIntent.SelectSettingsProvider("gemini"))
        assertEquals("gemini", detail.settingsProviderId)
        assertNull(repository.observeSettings().first().notification)
        repository.refreshProviderModels("gemini").getOrThrow()
        val withNotification = ArWorkspaceReducer.reduce(detail,
            ArWorkspaceIntent.SettingsReceived(repository.observeSettings().first()))
        val notification = requireNotNull(withNotification.settingsData.notification)
        repository.dismissNotification(notification.id).getOrThrow()
        assertNull(repository.observeSettings().first().notification)

        val closed = ArWorkspaceReducer.reduce(withNotification, ArWorkspaceIntent.CloseSettings)
        assertEquals(ArScreenRoute.BOARD, closed.activeRoute)
        assertNull(closed.settingsTab)
        assertNull(closed.settingsProviderId)
    }

    @Test
    fun sandboxSettingsBelongToTheSelectedProject() = runBlocking {
        val repository = ArFakeRepository()
        val project = "project-a"
        val change = repository.updateSandboxSettings(project, SandboxSettings(mode = ExecutionPermissionMode.FULL_ACCESS))
        assertTrue(change.isSuccess)
        val snapshot = repository.observeSettings().first()
        assertEquals(ExecutionPermissionMode.FULL_ACCESS, snapshot.sandboxes[project]?.mode)
        assertNull(snapshot.sandboxes["project-b"])
    }

    @Test
    fun providerListShowsOnlyRowsUntilAnEndpointIsSelected() = runComposeUiTest {
        val snapshot = runBlocking { ArFakeRepository().observeSettings().first() }
        setContent {
            ArTheme(mode = ArThemeMode.DARK) {
                var selected by remember { mutableStateOf<String?>(null) }
                Box(Modifier.width(364.dp)) {
                    ArProviderSettings(snapshot.providers, selected, { selected = it }, {}, snapshot.builtinPresets)
                }
            }
        }

        onNodeWithText("Development").assertDoesNotExist()
        onNodeWithText("Google Gemini").performClick()
        onNodeWithText("Development").assertExists()
        onNodeWithText("Backup").assertExists()
        onNodeWithText("Team Gateway").assertDoesNotExist()
    }

    @Test
    fun compactTopBarKeepsSettingsAndShowsOnlyPendingNotification() = runComposeUiTest {
        val snapshot = runBlocking { ArFakeRepository().observeSettings().first() }
        val project = ArDemoFixtures.sampleWorkspaces.first()
        val notification = mutableStateOf<ArTopBarNotification?>(null)
        var settingsOpened = false
        setContent {
            ArTheme(mode = ArThemeMode.DARK) {
                Box(Modifier.width(344.dp)) {
                    ArTopBar(
                        route = ArScreenRoute.WORKSPACE, appMode = ArAppMode.AGENT, themeMode = ArThemeMode.DARK,
                        currentWorkspace = project, workspaces = listOf(project),
                        currentSession = ArDemoFixtures.sampleSessions.first(), sessions = ArDemoFixtures.sampleSessions,
                        isLeftPaneVisible = true, isRightPaneVisible = true,
                        onNavigateHome = {}, onSwitchAppMode = {}, onThemeToggle = {},
                        onToggleLeftPane = {}, onToggleRightPane = {}, onSelectWorkspace = {},
                        onOpenWorkspaceModal = {}, onSelectSession = {}, onCreateSession = {},
                        system = snapshot.system, notification = notification.value,
                        onOpenSettings = { settingsOpened = true }, onOpenSystem = {},
                        onDismissNotification = { notification.value = null },
                    )
                }
            }
        }

        val bell = hasContentDescription("通知") or hasContentDescription("Notifications")
        onNode(bell).assertDoesNotExist()
        onNode(hasContentDescription("设置") or hasContentDescription("Settings")).performClick()
        runOnIdle {
            assertTrue(settingsOpened)
            notification.value = ArTopBarNotification("model-refresh", "Model refresh fixture")
        }
        onNode(bell).performClick()
        onNodeWithText("Model refresh fixture").assertIsDisplayed()
        onNode(hasText("关闭通知") or hasText("Dismiss notification")).performClick()
        onNode(bell).assertDoesNotExist()
    }

    @Test
    fun settingsDialogUsesDistinctRowLabelsAndKeepsTheSelectedCategoryReachable() = runComposeUiTest {
        val data = runBlocking { ArFakeRepository().observeSettings().first() }
        setContent {
            ArTheme(mode = ArThemeMode.DARK) {
                var state by remember {
                    mutableStateOf(ArWorkspaceUiState(
                        currentWorkspace = ArDemoFixtures.sampleWorkspaces.first(),
                        settingsData = data,
                        settingsTab = ArSettingsTab.GENERAL,
                    ))
                }
                ArSettingsScreen(state.toSettingsScreenState()) { state = ArWorkspaceReducer.reduce(state, it) }
            }
        }

        onAllNodes(hasText("界面动效") or hasText("Interface motion")).assertCountEquals(1)
        onNode(hasText("动效强度") or hasText("Motion level")).assertIsDisplayed()
        onNode(hasText("显示语言") or hasText("Display language")).assertIsDisplayed()
        val providers = (hasText("供应商与模型") or hasText("Providers and models")) and isSelectable()
        onNode(providers).performClick().assertIsSelected()
        onNodeWithText("Google Gemini").assertIsDisplayed()

        val system = (hasText("系统信息") or hasText("System")) and isSelectable()
        onNode(system).performClick().assertIsSelected()
        onNode(hasText("物理内存（RSS）") or hasText("Physical memory (RSS)")).assertIsDisplayed()
        onNodeWithText("732 MB").assertIsDisplayed()
        onNodeWithText("384 / 4096 MB").assertIsDisplayed()
    }
}
