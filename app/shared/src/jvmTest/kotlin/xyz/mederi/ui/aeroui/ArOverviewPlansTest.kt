package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArOverviewPlans
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArOverviewPlansTest {
    @Test
    fun plansStartCollapsedAndRemainIndependentInNewestFirstOrder() = runComposeUiTest {
        val plans = listOf(
            plan("Unknown date", null),
            plan("Older plan", 10),
            plan("Newest plan", 30),
        )
        val sessionId = mutableStateOf("session-1")
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.size(300.dp, 460.dp)) {
                    ArOverviewPlans(sessionId.value, plans, isExpanded = true, onToggle = {})
                }
            }
        }

        val positions = listOf("Newest plan", "Older plan", "Unknown date").map { name ->
            onNodeWithText(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(positions.zipWithNext().all { (above, below) -> above < below })
        onNodeWithText("Newest plan step", substring = true).assertDoesNotExist()
        onNodeWithText("Older plan step", substring = true).assertDoesNotExist()

        onNodeWithText("Newest plan").performClick()
        onNodeWithText("Newest plan step", substring = true).assertIsDisplayed()
        onNodeWithText("Older plan step", substring = true).assertDoesNotExist()
        onNodeWithText("Older plan").performClick()
        onNodeWithText("Newest plan step", substring = true).assertIsDisplayed()
        onNodeWithText("Older plan step", substring = true).assertIsDisplayed()

        runOnIdle { sessionId.value = "session-2" }
        onNodeWithText("Newest plan step", substring = true).assertDoesNotExist()
        onNodeWithText("Older plan step", substring = true).assertDoesNotExist()
    }

    private fun plan(title: String, createdAt: Long?) = ArPlanOverviewItem(
        id = title,
        title = title,
        subtasks = listOf(ArSubtaskOverview(0, "$title step")),
        createdAt = createdAt,
    )
}
