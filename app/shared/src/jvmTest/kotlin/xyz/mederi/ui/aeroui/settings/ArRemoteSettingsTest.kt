package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.err_generic
import mederi.app.shared.generated.resources.settings_remote_port_fallback
import mederi.app.shared.generated.resources.settings_remote_port_invalid
import mederi.app.shared.generated.resources.settings_remote_state_failed
import mederi.app.shared.generated.resources.settings_remote_state_running
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.UiMessage
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ArUI 远程设置面板组合测试：端口字段校验 + 真实 serverState 渲染 + 失败重试命令。
 * 标记行（port field save OK / port invalid reject OK / server state visible OK）由 Gradle 测试 XML 捕获。
 */
@OptIn(ExperimentalTestApi::class)
class ArRemoteSettingsTest {

    private fun running(port: Int, portFallback: Boolean = false) = ArRemoteSettingsData(
        enabled = true,
        supported = true,
        port = port,
        lanAddress = "192.168.1.9",
        serverState = ArRemoteServerState.Running(port, portFallback),
    )

    @Test
    fun portFieldSavesValidPort() = runComposeUiTest {
        val commands = mutableListOf<ArSettingsCommand>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.size(width = 720.dp, height = 1600.dp)) {
                    ArRemoteSettings(
                        remote = running(8081),
                        onCommand = { commands += it },
                    )
                }
            }
        }
        onNodeWithTag("ar-remote-port-field").performTextReplacement("9000")
        onNodeWithTag("ar-remote-port-save").performClick()
        waitForIdle()
        val saved = commands.filterIsInstance<ArSettingsCommand.SaveRemote>().singleOrNull()
        assertTrue(saved != null && saved.remote.port == 9000, "端口保存应发出 SaveRemote(port=9000)")
        println("port field save OK")
    }

    @Test
    fun portFieldRejectsInvalidPorts() = runComposeUiTest {
        val commands = mutableListOf<ArSettingsCommand>()
        var invalidText = ""
        setContent {
            ArTheme(ArThemeMode.DARK) {
                invalidText = stringResource(Res.string.settings_remote_port_invalid)
                Box(Modifier.size(width = 720.dp, height = 1600.dp)) {
                    ArRemoteSettings(
                        remote = running(8081),
                        onCommand = { commands += it },
                    )
                }
            }
        }
        for (value in listOf("0", "70000")) {
            onNodeWithTag("ar-remote-port-field").performTextReplacement(value)
            onNodeWithTag("ar-remote-port-save").performClick()
            waitForIdle()
            assertTrue(commands.isEmpty(), "非法端口 $value 不应发出保存命令")
            onNodeWithText(invalidText).assertExists()
        }
        println("port invalid reject OK")
    }

    @Test
    fun runningServerStateShowsFallbackAndLanAddress() = runComposeUiTest {
        var runningText = ""
        var fallbackText = ""
        setContent {
            ArTheme(ArThemeMode.DARK) {
                runningText = stringResource(Res.string.settings_remote_state_running)
                fallbackText = stringResource(Res.string.settings_remote_port_fallback, 8182)
                Box(Modifier.size(width = 720.dp, height = 1600.dp)) {
                    ArRemoteSettings(
                        remote = running(8182, portFallback = true),
                        onCommand = {},
                    )
                }
            }
        }
        onNodeWithText(runningText).assertExists()
        onNodeWithText(fallbackText).assertExists()
        onNodeWithText("http://192.168.1.9:8182").assertExists()
        println("server state visible OK")
    }

    @Test
    fun failedServerStateShowsReasonAndRetryEmitsCommand() = runComposeUiTest {
        val commands = mutableListOf<ArSettingsCommand>()
        var failedText = ""
        setContent {
            ArTheme(ArThemeMode.DARK) {
                failedText = stringResource(Res.string.settings_remote_state_failed)
                Box(Modifier.size(width = 720.dp, height = 1600.dp)) {
                    ArRemoteSettings(
                        remote = ArRemoteSettingsData(
                            enabled = true,
                            supported = true,
                            port = 8081,
                            lanAddress = "192.168.1.9",
                            serverState = ArRemoteServerState.Failed(
                                UiMessage(Res.string.err_generic, listOf("boom")),
                            ),
                        ),
                        onCommand = { commands += it },
                    )
                }
            }
        }
        onNodeWithText(failedText).assertExists()
        onNodeWithText("boom", substring = true).assertExists()
        onNodeWithTag("ar-remote-retry").performClick()
        waitForIdle()
        val expected: List<ArSettingsCommand> = listOf(ArSettingsCommand.RetryRemote)
        assertEquals(expected, commands)
        println("failed state retry OK")
    }
}
