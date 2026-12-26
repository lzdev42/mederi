package xyz.mederi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.*
import kotlinx.coroutines.channels.Channel
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.SkillItem
import xyz.mederi.theme.*
import xyz.mederi.ui.components.*
import xyz.mederi.ui.components.atoms.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class WorkspaceManagementDialogsDeliveryTest {
    @Test
    fun narrowLargeFontFormKeepsErrorPickerAndActionsReachable() = runComposeUiTest {
        var picks = 0; var saves = 0; var cancels = 0; var cancel = ""
        setContent { AppTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                cancel = stringResource(Res.string.cancel)
                MederiDialogContent(width = 280.dp) {
                    TextSubmissionContent("Configure directory", "A helpful explanation. ".repeat(8), "/long/path/".repeat(10), {},
                        "Directory", "Save directory", "Saving", false, "A complete failure message. ".repeat(8),
                        { saves++ }, { cancels++ }, onPick = { picks++ }, pickLabel = "Choose directory")
                }
            }
        } }
        onNodeWithText("Choose directory").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText("Save directory").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText(cancel).performScrollTo().assertIsDisplayed().performClick()
        runOnIdle { assertEquals(1, picks); assertEquals(1, saves); assertEquals(1, cancels) }
    }

}
