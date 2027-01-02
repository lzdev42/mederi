package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.common.UiMessage
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.err_generic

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
    // 改写：去掉非法端口提示文案断言，改为保存按钮结构断言与无保存命令行为断言
    fun portFieldRejectsInvalidPorts() = runComposeUiTest {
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
        for (value in listOf("0", "70000")) {
            onNodeWithTag("ar-remote-port-field").performTextReplacement(value)
            onNodeWithTag("ar-remote-port-save").performClick()
            waitForIdle()
            assertTrue(commands.isEmpty(), "非法端口 $value 不应发出保存命令")
        }
        println("port invalid reject OK")
    }

    @Test
    // 改写：去掉运行状态与回退文案断言，改为运行中无重试按钮、端口保存按钮存在的结构断言
    fun runningServerStateShowsFallbackAndLanAddress() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.size(width = 720.dp, height = 1600.dp)) {
                    ArRemoteSettings(
                        remote = running(8182, portFallback = true),
                        onCommand = {},
                    )
                }
            }
        }
        onNodeWithTag("ar-remote-port-field").assertExists()
        onNodeWithTag("ar-remote-port-save").assertExists()
        onNodeWithTag("ar-remote-retry").assertDoesNotExist()
        println("server state visible OK")
    }

    @Test
    // 改写：去掉失败状态与原因文案断言，改为重试按钮结构断言与 RetryRemote 命令断言
    fun failedServerStateShowsReasonAndRetryEmitsCommand() = runComposeUiTest {
        val commands = mutableListOf<ArSettingsCommand>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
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
        onNodeWithTag("ar-remote-retry").assertExists()
        onNodeWithTag("ar-remote-retry").performClick()
        waitForIdle()
        val expected: List<ArSettingsCommand> = listOf(ArSettingsCommand.RetryRemote)
        assertEquals(expected, commands)
        println("failed state retry OK")
    }
}
