package xyz.mederi.ui.settings

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.models.*
import xyz.mederi.core.mock.MockAiCore
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ChatGptAuthorizationTest {
    @Test
    fun usageAndAuthWireModelsContainNoCredentialsAndRejectInvalidPercentages() {
        val json = Json.encodeToString(ChatGptAuthState("provider", "CONNECTED", email = "a@example.test"))
        assertFalse(json.contains("access_token"))
        assertFalse(json.contains("refresh_token"))
        assertFalse(json.contains("id_token"))
        assertNull(ChatGptUsageWindow(300, Double.NaN).remainingPercent)
        assertNull(ChatGptUsageWindow(300, -1.0).remainingPercent)
        assertNull(ChatGptUsageWindow(300, 101.0).remainingPercent)
        assertEquals(100.0, ChatGptUsageWindow(300, 0.0).remainingPercent)
        assertEquals(0.0, ChatGptUsageWindow(10080, 100.0).remainingPercent)
    }
}
