package xyz.mederi.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.SandboxStatusInfo
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.theme.*
import xyz.mederi.ui.UiMessage
import xyz.mederi.ui.appstate.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class RemoteSettingsDeliveryTest {

    @Test
    fun managedTunnelResumesWithTheNewListenerPortAfterRemoteRestarts() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = InMemoryPreferencesStore()
        val app = AppState(MockAiCore(), prefs, scope)
        val ports = ArrayDeque(listOf(49321, 50713))
        val tunnelPorts = mutableListOf<Int>()
        app.installRemoteControl(object : RemoteControlHooks {
            override suspend fun start(port: Int, password: String?) = RemoteStartResult.Started(ports.removeFirst(), true)
            override fun stop() = Unit
            override val isRunning = true
            override val localAddress: String? = null
            override fun isCloudflaredInstalled() = true
            override suspend fun startTunnel(port: Int, token: String, domain: String?, apiToken: String?): TunnelStartResult {
                assertEquals("api-token", apiToken)
                assertEquals("m.example.com", domain)
                tunnelPorts += port
                return TunnelStartResult.Started("https://m.example.com")
            }
            override fun stopTunnel() = Unit
        })

        try {
            app.setTunnelApiToken("api-token")
            app.setTunnelDomain("m.example.com")
            app.setRemoteControl(true, null)
            withTimeout(3_000) { app.remoteServerState.first { it is RemoteServerUiState.Running } }
            app.startTunnel()
            withTimeout(3_000) { app.tunnelState.first { it is TunnelUiState.Running } }

            app.setRemoteControl(false, null)
            assertEquals(TunnelUiState.Idle, app.tunnelState.value)
            app.setRemoteControl(true, null)
            withTimeout(3_000) { app.tunnelState.first { it is TunnelUiState.Running } }
            assertEquals(listOf(49321, 50713), tunnelPorts)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun remotePortAndPasswordChangesHotRestartRunningServer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val app = AppState(MockAiCore(), InMemoryPreferencesStore(), scope)
        val ports = mutableListOf<Int>()
        val passwords = mutableListOf<String?>()
        var starts = 0
        var stops = 0
        app.installRemoteControl(object : RemoteControlHooks {
            override suspend fun start(port: Int, password: String?): RemoteStartResult {
                starts++
                ports += port
                passwords += password
                return RemoteStartResult.Started(port)
            }
            override fun stop() { stops++ }
            override val isRunning = true
            override val localAddress = "192.168.1.9"
            override fun isCloudflaredInstalled() = false
            override suspend fun startTunnel(port: Int, token: String, domain: String?, apiToken: String?) =
                TunnelStartResult.NotInstalled
            override fun stopTunnel() = Unit
        })
        suspend fun waitRunning() = withTimeout(3_000) {
            app.remoteServerState.first { it is RemoteServerUiState.Running }
        }

        try {
            app.setRemoteControl(true, "old")
            waitRunning()
            assertEquals(1, starts)
            assertEquals(listOf(8081), ports)

            // 运行中改端口：先 stop 再 start，新端口立刻生效
            app.setRemotePort(9000)
            waitRunning()
            assertEquals(1, stops)
            assertEquals(listOf(8081, 9000), ports)
            assertEquals(9000, app.remotePort.value)

            // 非法端口不落盘、不重启（不静默钳制成合法值）
            app.setRemotePort(0)
            app.setRemotePort(70000)
            delay(50)
            assertEquals(1, stops)
            assertEquals(9000, app.remotePort.value)
            assertEquals(listOf(8081, 9000), ports)

            // 运行中改密码：同样先 stop 再 start，新密码即时生效
            app.setRemoteControl(true, "newpw")
            waitRunning()
            assertEquals(2, stops)
            assertEquals(listOf(8081, 9000, 9000), ports)
            // 改端口热重启沿用旧密码；改密码热重启才用新密码
            assertEquals(listOf<String?>("old", "old", "newpw"), passwords)
            println("port hot OK")
        } finally {
            scope.cancel()
        }
    }

}
