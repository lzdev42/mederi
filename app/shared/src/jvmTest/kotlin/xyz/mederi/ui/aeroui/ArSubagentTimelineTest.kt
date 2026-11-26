package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.interaction.ArConversationInteraction
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArSubagentTimelineTest {
    @Test
    fun approvalDispatchesAndReportsEachJobOnceInTheSameSession() = runBlocking {
        val repository = ArFakeRepository()
        val owner = ArDemoFixtures.sampleSessions.first().id
        val other = ArDemoFixtures.sampleAssistantSessions.first().id
        val messages = repository.observeMessages(owner)
        val before = messages.first()
        val plan = before.last().interaction as ArConversationInteraction.Plan

        repository.resolvePlanApproval(owner, plan.request.id, true).getOrThrow()
        val dispatch = messages.first().drop(before.size).single().subagentEvent as ArSubagentEvent.Dispatched
        assertEquals(2, dispatch.agents.size)
        assertEquals(plan.request.subtasks.map { it.name }, dispatch.agents.map { it.name })

        val stopped = dispatch.agents.first().id
        repository.cancelAgentJob(stopped).getOrThrow()
        assertTrue(repository.cancelAgentJob(stopped).isFailure)
        val finished = withTimeout(6_000) {
            messages.first { entries ->
                entries.drop(before.size).count { it.subagentEvent is ArSubagentEvent.Reported } == dispatch.agents.size
            }
        }
        val reports = finished.drop(before.size).mapNotNull { it.subagentEvent as? ArSubagentEvent.Reported }
        assertEquals(dispatch.agents.map { it.id }.toSet(), reports.map { it.agent.id }.toSet())
        assertEquals(ArAgentStatus.CANCELLED, reports.single { it.agent.id == stopped }.agent.status)
        assertEquals(ArAgentStatus.SUCCESS, reports.single { it.agent.id != stopped }.agent.status)
        assertTrue(repository.observeMessages(other).first().none { it.subagentEvent != null })
        val overview = repository.observeAgentJobs(owner).first().associateBy { it.id }
        reports.forEach { assertEquals(it.agent, overview[it.agent.id]) }
    }

    @Test
    fun actualMessageStreamShowsDispatchAndDistinctReportStates() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val repository = ArFakeRepository()
            val session = ArDemoFixtures.sampleSessions.first().id
            val messages = runBlocking { repository.observeMessages(session).first().filter { it.subagentEvent != null } }
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 760.dp, height = 650.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-cards-preview")
                                .padding(24.dp),
                        ) {
                            ArMessageStreamList(
                                projectArConversationTimeline(messages), rememberLazyListState(), Modifier.fillMaxSize(),
                                interactions = ArInteractionUiState(), onInteraction = {},
                            )
                        }
                    }
                }
                onNodeWithText("已启动 4 个子 Agent", substring = true).assertIsDisplayed()
                onAllNodesWithText("Compose 事件映射分析", substring = true).assertCountEquals(2)
                onAllNodesWithText("Xvfb 测试环境启动检查", substring = true).assertCountEquals(2)
                onAllNodesWithText("清理旧版兼容层", substring = true).assertCountEquals(2)
                System.getenv("MEDERI_UI_PREVIEW_DIR")?.let { path ->
                    val directory = File(path).apply { mkdirs() }
                    ImageIO.write(
                        onNodeWithTag("ar-subagent-cards-preview").captureToImage().toAwtImage(),
                        "png", File(directory, "arui-subagent-cards.png"),
                    )
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
