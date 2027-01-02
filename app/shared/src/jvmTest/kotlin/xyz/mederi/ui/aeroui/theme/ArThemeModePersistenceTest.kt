package xyz.mederi.ui.aeroui.theme

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.theme.AppThemeMode
import xyz.mederi.ui.aeroui.data.AppStateArPreferencesSource
import xyz.mederi.ui.appstate.AppState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 纯黑（关灯档）必须真的存得下、读得回：
 * 选它有效果（AppState 主题翻到 BLACK）、偏好落盘为 "BLACK"、重启 hydrate 后仍是 BLACK。
 */
class ArThemeModePersistenceTest {

    @Test
    fun blackThemeRoundTripsThroughAppStatePreferences() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = InMemoryPreferencesStore()
        try {
            val app = AppState(MockAiCore(), prefs, scope)
            val source = AppStateArPreferencesSource(app)

            source.setTheme(ArThemeMode.BLACK)

            assertEquals(AppThemeMode.BLACK, app.theme.value)
            app.flushPreferences()
            assertEquals("BLACK", prefs.getString("app.theme"))
            withTimeout(3_000) { source.theme.first { it == ArThemeMode.BLACK } }

            val restarted = AppState(MockAiCore(), prefs, scope)
            restarted.hydrate()
            assertEquals(AppThemeMode.BLACK, restarted.theme.value)
            assertEquals(ArThemeMode.BLACK, AppStateArPreferencesSource(restarted).theme.value)
        } finally {
            scope.cancel()
        }
    }
}
