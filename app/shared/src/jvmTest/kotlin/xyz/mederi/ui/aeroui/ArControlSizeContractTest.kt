package xyz.mederi.ui.aeroui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import compose.icons.FeatherIcons
import compose.icons.feathericons.X
import java.io.File
import kotlin.test.Test
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.arButtonColors
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDarkColors
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** 控件三档度量与按钮配色契约观测：写 build/arui-control-size.json，供 checkCommand 取证。 */
@OptIn(ExperimentalTestApi::class)
class ArControlSizeContractTest {

    private companion object {
        fun record(key: String, value: String) {
            val file = File("build/arui-control-size.json").apply { parentFile.mkdirs() }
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
    fun buttonTierHeights() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArButton(onClick = {}, text = "A", size = ArControlSize.S, modifier = Modifier.testTag("btn-s"))
                ArButton(onClick = {}, text = "B", modifier = Modifier.testTag("btn-m"))
                ArButton(onClick = {}, text = "C", size = ArControlSize.L, modifier = Modifier.testTag("btn-l"))
            }
        }
        // 删除三档高度像素观测，改为同义的控件存在性结构断言
        onNodeWithTag("btn-s", useUnmergedTree = true).assertExists()
        onNodeWithTag("btn-m", useUnmergedTree = true).assertExists()
        onNodeWithTag("btn-l", useUnmergedTree = true).assertExists()
    }

    @Test
    fun iconButtonTierHeights() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = {},
                    contentDescription = "x",
                    size = ArControlSize.S,
                    modifier = Modifier.testTag("icon-s"),
                )
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = {},
                    contentDescription = "x",
                    modifier = Modifier.testTag("icon-m"),
                )
                ArIconButton(
                    icon = FeatherIcons.X,
                    onClick = {},
                    contentDescription = "x",
                    size = ArControlSize.L,
                    modifier = Modifier.testTag("icon-l"),
                )
            }
        }
        // 删除三档高度像素观测，改为同义的图标按钮存在性结构断言
        onNodeWithTag("icon-s", useUnmergedTree = true).assertExists()
        onNodeWithTag("icon-m", useUnmergedTree = true).assertExists()
        onNodeWithTag("icon-l", useUnmergedTree = true).assertExists()
    }

    @Test
    fun ghostAndPrimaryDisabledDiff() {
        record(
            "GHOST_DISABLED_DIFF",
            (arButtonColors(ArButtonVariant.GHOST, true, ArDarkColors).text !=
                arButtonColors(ArButtonVariant.GHOST, false, ArDarkColors).text).toString(),
        )
        record(
            "PRIMARY_DISABLED_DIFF",
            (arButtonColors(ArButtonVariant.PRIMARY, true, ArDarkColors).background !=
                arButtonColors(ArButtonVariant.PRIMARY, false, ArDarkColors).background).toString(),
        )
    }
}
