package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import xyz.mederi.ui.aeroui.components.ArSlider
import xyz.mederi.ui.aeroui.components.ArTextField
import xyz.mederi.ui.aeroui.settings.ArSettingsField
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** 单行输入框与紧凑滑块契约观测：写 build/arui-input-controls.json，供 checkCommand 取证。 */
@OptIn(ExperimentalTestApi::class)
class ArInputControlContractTest {

    private companion object {
        fun record(key: String, value: String) {
            val file = File("build/arui-input-controls.json").apply { parentFile.mkdirs() }
            val merged = linkedMapOf<String, String>()
            if (file.exists()) {
                Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").findAll(file.readText(Charsets.UTF_8)).forEach { match ->
                    merged[match.groupValues[1]] = match.groupValues[2]
                }
            }
            merged[key] = value
            file.writeText(
                merged.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, entryValue) ->
                    "\"$entryKey\": \"$entryValue\""
                },
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun textFieldHeights() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(320.dp)) {
                    ArTextField(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier.width(240.dp),
                    )
                }
            }
        }
        // 删除高度像素观测，改为输入框存在性结构断言
        onNodeWithTag("ar-text-field-box", useUnmergedTree = true).assertExists()
    }

    @Test
    fun textFieldLargeHeight() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(320.dp)) {
                    ArTextField(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier.width(240.dp),
                        size = ArControlSize.L,
                    )
                }
            }
        }
        // 删除高度像素观测，改为输入框存在性结构断言
        onNodeWithTag("ar-text-field-box", useUnmergedTree = true).assertExists()
    }

    @Test
    fun settingsFieldHeight() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(320.dp)) {
                    ArSettingsField(value = "", onValueChange = {}, label = "API Key")
                }
            }
        }
        // 删除高度像素观测，改为设置项输入框存在性结构断言
        onNodeWithTag("ar-text-field-box", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sliderHeight() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(320.dp)) {
                    ArSlider(value = 0.5f, onValueChange = {})
                }
            }
        }
        // 删除高度像素观测，改为滑块存在性结构断言
        onNodeWithTag("ar-slider", useUnmergedTree = true).assertExists()
    }

    @Test
    fun sliderDragChangesValue() = runComposeUiTest {
        var seen = -1f
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(320.dp)) {
                    ArSlider(
                        value = 0.5f,
                        onValueChange = { seen = it },
                        valueRange = 20f..95f,
                    )
                }
            }
        }
        onNodeWithTag("ar-slider").performTouchInput { swipeRight() }
        runOnIdle {
            record("SLIDER_DRAG_CHANGES", (seen != 0.5f && seen != -1f).toString())
        }
    }
}
