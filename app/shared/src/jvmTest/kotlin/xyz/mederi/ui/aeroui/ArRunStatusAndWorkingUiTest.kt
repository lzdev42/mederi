package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.ConversationSnapshot
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.components.ArMessageStreamList
import xyz.mederi.ui.aeroui.data.ArCoreSessionRepository
import xyz.mederi.ui.aeroui.data.projectArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArConversationArea
import xyz.mederi.ui.aeroui.workspace.ArConversationRunFeedback
import xyz.mederi.ui.parseRetryHint
import xyz.mederi.currentTimeMillis
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST4 验收测试：
 * F1 重试横幅（statusHint 解析 → attempt + 供应商原因渲染）；
 * F2 会话流尾「工作中」指示（发送/等待在流尾，AI 流式开始后收起）；
 * F3 错误条 dismiss 即时生效（不等新快照）+ 4 组主题/尺寸视觉截图产物。
 */
@OptIn(ExperimentalTestApi::class)
class ArRunStatusAndWorkingUiTest {

    // ─────────────────────────── F1 重试横幅 ───────────────────────────

    @Test
    fun `retry status banner displays attempt and provider reason`() {
        val hint = "3/10|429 rate limit|${currentTimeMillis() + 8_000L}"
        val snapshot = ConversationSnapshot(
            conversation = Conversation(
                id = "c1",
                projectId = "p1",
                title = "限流重试",
                status = ConversationStatus.Working,
                createdAt = 0L,
                updatedAt = 0L,
            ),
            messages = emptyList(),
            statusHint = hint,
            tokenUsage = TokenUsage(),
            cost = CostSummary(),
        )
        val run = projectArConversationRun(snapshot)
        assertTrue(run.isRunning)
        assertEquals(hint, run.statusHint)
        val parsed = parseRetryHint(run.statusHint)

        runDesktopComposeUiTest {
            setContent {
                ArTheme(mode = ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase),
                    ) {
                        ArConversationRunFeedback(sessionId = "s1", run = run, onInteraction = {})
                    }
                }
            }
            val attemptNodes = onAllNodesWithText("3", substring = true).fetchSemanticsNodes()
            assertTrue(attemptNodes.isNotEmpty(), "attempt 次数节点缺失")
            val reasonNodes = onAllNodesWithText("429 rate limit").fetchSemanticsNodes()
            assertTrue(reasonNodes.isNotEmpty(), "供应商原因缺失")
        }
        println("ACCEPTANCE_JSON:{\"ac-f1-retry-banner\":\"attempt=${parsed?.attempt}|reason=${parsed?.serverMsg}\"}")
    }

    // ─────────────────────────── F2 流尾工作中指示 ───────────────────────────

    @Test
    fun `working indicator shown before reply and hidden when streaming`() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val userMsg = ArMessageItem(id = "u1", isUser = true, authorName = "你", content = "检查文档目录")
            val assistantMsg = ArMessageItem(id = "a1", isUser = false, authorName = "Mederi", content = "")
            runDesktopComposeUiTest {
                var timeline by mutableStateOf(listOf<ArTimelineItem>(ArTimelineItem.Message(userMsg)))
                setContent {
                    ArTheme(mode = ArThemeMode.DARK) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArMessageStreamList(
                                timeline = timeline,
                                listState = rememberLazyListState(),
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                isWorking = true,
                                reducedMotion = true,
                            )
                        }
                    }
                }
                val before = onAllNodesWithTag("ar-working-indicator").fetchSemanticsNodes().size
                assertEquals(1, before, "AI 无输出时应展示工作中指示")

                timeline = listOf(
                    ArTimelineItem.Message(userMsg),
                    ArTimelineItem.Message(assistantMsg.copy(isStreaming = true, content = "正在回复")),
                )
                runOnIdle { }
                val whileStreaming = onAllNodesWithTag("ar-working-indicator").fetchSemanticsNodes().size
                assertEquals(0, whileStreaming, "AI 流式开始后工作中指示应收起")
                println("ACCEPTANCE_JSON:{\"ac-f2-working-shimmer-lifecycle\":\"waiting=$before|streaming=$whileStreaming\"}")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }

    // ─────────────────────────── F3 错误条 dismiss 即时生效 + 视觉产物 ───────────────────────────

    @Test
    fun `error banner dismisses and captures visual artifacts`() = runTest {
        val core = MockAiCore(UnconfinedTestDispatcher(testScheduler))
        val repository = ArCoreSessionRepository(core)
        val conversation = core.createConversation("p1", null).getOrThrow()
        core.injectSnapshot(
            conversation.id,
            ConversationSnapshot(
                conversation = conversation.copy(status = ConversationStatus.Error),
                messages = emptyList(),
                tokenUsage = TokenUsage(),
                cost = CostSummary(),
                errorMessage = "Upstream 502 Bad Gateway",
                errorId = "err-502",
            ),
        )

        val errorShown = AtomicInteger(0)
        val dismissed = AtomicInteger(0)
        val sawNullAfterDismiss = AtomicBoolean(false)
        val phase = AtomicInteger(0)
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            var lastFeedback: xyz.mederi.ui.aeroui.components.ArConversationFeedback? = null
            repository.observeConversationRun(conversation.id).collect { run ->
                val feedback = run.feedback
                val previous = lastFeedback
                lastFeedback = feedback
                if (feedback != null) {
                    if (phase.get() == 0) {
                        // 按「出现」计数（null → 非 null 跳变）：上游初始快照可能重复投递，不算新错误条
                        if (previous == null) errorShown.incrementAndGet()
                    } else {
                        dismissed.incrementAndGet()
                    }
                } else if (phase.get() == 1) {
                    sawNullAfterDismiss.set(true)
                }
            }
        }
        withTimeout(5_000) {
            while (errorShown.get() < 1) delay(10L)
        }
        phase.set(1)
        // 关条后不等新快照，run 流立即重发 feedback == null（combine dismissed 流驱动）
        assertTrue(repository.dismissConversationFeedback(conversation.id, "err-502").isSuccess)
        withTimeout(5_000) {
            while (!sawNullAfterDismiss.get()) delay(10L)
        }
        collectJob.cancel()
        assertEquals(1, errorShown.get(), "错误条应出现一次")
        assertEquals(0, dismissed.get(), "关条后不应再有错误反馈重发")

        // 4 组视觉截图（reducedMotion=true 保证扫光不产生非确定性帧）
        val files = listOf(
            "ar-run-status-mobile-dark.png",
            "ar-run-status-mobile-light.png",
            "ar-run-status-desktop-dark.png",
            "ar-run-status-desktop-light.png",
        )
        runDesktopComposeUiTest(width = 390, height = 844) {
            captureRunStatusScene("ar-run-status-mobile-dark.png", ArThemeMode.DARK)
        }
        runDesktopComposeUiTest(width = 390, height = 844) {
            captureRunStatusScene("ar-run-status-mobile-light.png", ArThemeMode.LIGHT)
        }
        runDesktopComposeUiTest(width = 1280, height = 800) {
            captureRunStatusScene("ar-run-status-desktop-dark.png", ArThemeMode.DARK)
        }
        runDesktopComposeUiTest(width = 1280, height = 800) {
            captureRunStatusScene("ar-run-status-desktop-light.png", ArThemeMode.LIGHT)
        }
        val sizes = files.associateWith { name ->
            File(outputDir, name).let { f -> if (f.exists()) f.length() else 0L }
        }
        val screenshots = files.count { name ->
            File(outputDir, name).let { f -> f.exists() && f.length() > 0 }
        }
        files.forEach { name ->
            val file = File(outputDir, name)
            assertTrue(file.exists() && file.length() > 0, "截图缺失: $name")
        }
        println("ACCEPTANCE_JSON:{\"ac-f3-error-dismiss-and-screenshots\":\"errorShown=${errorShown.get()}|dismissed=${dismissed.get()}|screenshots=$screenshots\"}")
        println("SCREENSHOT_SIZES:" + sizes.entries.joinToString(",") { "${it.key}=${it.value}" })
    }

    private val outputDir: File
        get() {
            val dir = if (File("settings.gradle.kts").exists()) {
                File("build/outputs/ui-verify")
            } else {
                File("../../build/outputs/ui-verify")
            }
            dir.mkdirs()
            return dir
        }

    /** 场景：用户消息 + 流尾工作中指示（reducedMotion 静态）+ 重试横幅 + 502 错误条。 */
    private suspend fun ComposeUiTest.captureRunStatusScene(fileName: String, mode: ArThemeMode) {
        setContent {
            ArTheme(mode = mode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(LocalArColors.current.bgBase)
                        .testTag("run-status-root"),
                ) {
                    ArConversationArea(
                        workspace = ArWorkspaceItem(
                            id = "ws-1",
                            name = "Mederi Platform",
                            path = "~/Projects/mederi",
                            branch = "main",
                            sandboxMode = "controlled",
                            planApprovalMode = "auto",
                            apiKey = "default",
                            model = "nex-n2.6",
                            reasoning = "HIGH",
                        ),
                        session = ArSessionItem(
                            id = "s1",
                            projectId = "ws-1",
                            title = "检查文档目录",
                            updatedAt = "刚刚",
                            isRunning = true,
                            type = ArSessionType.WORK,
                        ),
                        timeline = listOf(
                            ArTimelineItem.Message(
                                ArMessageItem(id = "u1", isUser = true, authorName = "你", content = "检查文档目录"),
                            ),
                        ),
                        interactions = ArInteractionUiState(),
                        run = ArConversationRun(
                            isRunning = true,
                            isAwaitingResponse = true,
                            statusHint = "3/10|429 rate limit",
                            feedback = ArConversationFeedback(id = "err-502", summary = "Upstream 502 Bad Gateway"),
                        ),
                        onInteraction = {},
                        currentBranch = "main",
                        currentSandbox = "full",
                        currentPlanApproval = "auto",
                        currentModel = "nex-n2.6",
                        currentReasoning = "HIGH",
                        onSendMessage = {},
                        onWorkspaceChipClick = {},
                        onSelectBranch = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onSelectModel = {},
                        onSelectReasoning = {},
                        reducedMotion = true,
                    )
                }
            }
        }
        val image = onRoot().captureToImage().toAwtImage()
        ImageIO.write(image, "PNG", File(outputDir, fileName))
    }
}
