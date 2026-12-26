package xyz.mederi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.*
import compose.icons.FeatherIcons
import compose.icons.feathericons.Terminal
import mederi.app.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.theme.*
import xyz.mederi.ui.components.*
import xyz.mederi.ui.components.atoms.*
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class WorkspaceSixthDeliveryTest {
    @Test
    fun confirmAndCancelRemainSeparateInSharedDialog() = runComposeUiTest {
        var confirms = 0; var cancels = 0
        setContent { AppTheme {
            ConfirmDialog("Stop this task?", "Other tasks can continue.", "Stop task", "Cancel",
                { confirms++ }, { cancels++ }, danger = true)
        } }
        onNodeWithText("Cancel").performClick()
        runOnIdle { assertEquals(1, cancels); assertEquals(0, confirms) }
        onNodeWithText("Stop task").performClick()
        runOnIdle { assertEquals(1, confirms); assertEquals(1, cancels) }
    }

    @Test
    fun inputBlankIsDisabledAndTypedValueIsPreserved() = runComposeUiTest {
        val values = mutableListOf<String>(); var dismisses = 0
        setContent { AppTheme {
            InputDialog("Rename conversation", "", "Save", "Cancel", "Name", { values += it }, { dismisses++ })
        } }
        onNodeWithText("Save").assertIsNotEnabled()
        onNode(hasSetTextAction()).performTextInput("  New name  ")
        onNodeWithText("Save").assertIsEnabled().performClick()
        runOnIdle { assertEquals(listOf("  New name  "), values); assertEquals(0, dismisses) }
        onNodeWithText("Cancel").performClick()
        runOnIdle { assertEquals(1, dismisses) }
    }

    @Test
    fun largeFontLongDialogKeepsBothActionsReachableByScrolling() = runComposeUiTest {
        var clicked = false
        setContent { AppTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                ConfirmDialog("Confirm this operation with a long descriptive title",
                    "A detailed explanation that wraps across several lines. ".repeat(12),
                    "Confirm the operation", "Keep working", { clicked = true }, {}, width = 280.dp)
            }
        } }
        onNodeWithText("Keep working").performScrollTo().assertIsDisplayed()
        onNodeWithText("Confirm the operation").performScrollTo().assertIsDisplayed().performClick()
        runOnIdle { assertTrue(clicked) }
    }

    @Test
    fun sharedMenuSelectionAndDismissAreIndependent() = runComposeUiTest {
        val selected = mutableStateOf("Alpha"); val open = mutableStateOf(true)
        var dismisses = 0
        setContent { AppTheme {
            Box {
                Text("Anchor")
                WorkspaceDropdownMenu(open.value, { open.value = false; dismisses++ }) {
                    listOf("Alpha", "Beta").forEach { value ->
                        WorkspaceMenuItem({ Text(value) }, { selected.value = value }, selected = selected.value == value)
                    }
                }
            }
        } }
        onNodeWithText("Alpha").assertIsSelected()
        onNodeWithText("Beta").performClick().assertIsSelected()
        runOnIdle { assertEquals("Beta", selected.value); assertEquals(0, dismisses) }
        // 平台弹层仍使用原生Escape dismiss。
        onNodeWithText("Beta").performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        onNodeWithText("Beta").performKeyInput { pressKey(Key.Escape) }
        runOnIdle { assertEquals(1, dismisses) }
        onNodeWithText("Beta").assertDoesNotExist()
    }

    @Test
    fun tooltipPositionStaysValidForWindowEdgesAndOversizedContent() {
        for (placement in WorkspaceTooltipPlacement.entries) for (direction in LayoutDirection.entries) {
            val provider = WorkspaceTooltipPositionProvider(8, placement)
            for (size in listOf(IntSize(160, 70), IntSize(900, 900))) {
                for (anchor in listOf(IntRect(0, 0, 30, 30), IntRect(270, 270, 300, 300))) {
                    val offset = provider.calculatePosition(anchor, IntSize(300, 300), direction, size)
                    assertTrue(offset.x in 0..(300 - size.width).coerceAtLeast(0))
                    assertTrue(offset.y in 0..(300 - size.height).coerceAtLeast(0))
                }
            }
        }
    }

}
