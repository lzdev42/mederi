package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import xyz.mederi.core.contract.ConversationStateReducer
import xyz.mederi.core.contract.dto.ConversationState
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.CoreEvent
import xyz.mederi.core.contract.models.CoreEventType
import xyz.mederi.core.contract.models.CostSummary
import xyz.mederi.core.contract.models.ChatBlock
import xyz.mederi.core.contract.models.ChatMessage
import xyz.mederi.core.contract.models.ChatRole
import xyz.mederi.core.contract.models.TokenUsage
import xyz.mederi.ui.aeroui.data.projectArMessages
import xyz.mederi.ui.aeroui.data.projectArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArConversationArea
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST2 端到端契约：真实 reducer 事件 → 真实投影 → Compose 渲染结果，观测流尾两态标签与概览按钮；
 * 断言失败即 Gradle 失败且不产生取证 JSON。观测值一律取自渲染节点计数，不手写进被测代码。
 */
@OptIn(ExperimentalTestApi::class)
class ArWorkingLabelPipelineTest {

    private fun baseState() = ConversationState(
        conversation = Conversation("s1", "p", "t", ConversationStatus.Idle, 0L, 0L),
        messages = listOf(
            ChatMessage("u1", "s1", ChatRole.User,
                listOf(ChatBlock.Text("ut", "你好")), 0L, 0L, null, null, null),
        ),
        tokenUsage = TokenUsage(),
        cost = CostSummary(),
    )

    private fun pipeline(vararg events: CoreEvent): Pair<ArConversationRun, List<ArTimelineItem>> {
        val snapshot = events.fold(baseState()) { acc, e -> ConversationStateReducer.apply(acc, e) }
        return projectArConversationRun(snapshot) to projectArConversationTimeline(projectArMessages(snapshot))
    }

    private fun ev(type: CoreEventType, messageId: String? = null, payload: Map<String, String> = emptyMap()) =
        CoreEvent(type = type, sessionId = "s1", messageId = messageId, payload = payload)

    private fun turnStarted() = ev(CoreEventType.SESSION_UPDATED, payload = mapOf("turnStarted" to "true"))

    private fun delta(type: String, messageId: String = "r1", content: String = "", name: String? = null) =
        ev(CoreEventType.MESSAGE_DELTA, messageId = messageId, payload = buildMap {
            put("type", type)
            put("content", content)
            if (name != null) put("name", name)
        })

    private fun toolCalled() = ev(
        CoreEventType.TOOL_CALLED,
        messageId = "r1",
        payload = mapOf("toolCallId" to "t1", "tool" to "read_file", "args" to "{}"),
    )

    private fun toolResult() = ev(
        CoreEventType.TOOL_RESULT,
        messageId = "r1",
        payload = mapOf("toolCallId" to "t1", "tool" to "read_file", "output" to "ok"),
    )

    private fun compaction(code: String) = ev(
        CoreEventType.STATUS,
        payload = mapOf("scope" to "compaction", "code" to code),
    )

    /** 断言改为结构：流尾工作中指示节点数与语义文本，替代等待/压缩文案匹配器。 */
    private fun ComposeUiTest.workingIndicatorCount(): Int =
        onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.workingIndicatorText(): String {
        fun SemanticsNode.texts(): List<String> = buildList {
            config.getOrNull(SemanticsProperties.Text)?.forEach { add(it.text) }
            children.forEach { addAll(it.texts()) }
        }
        return onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true)
            .fetchSemanticsNodes().firstOrNull()?.texts()?.joinToString("").orEmpty()
    }

    /** 每次调用都是独立 runDesktopComposeUiTest；run / timeline 来自真实管线。 */
    private fun renderConversationArea(
        run: ArConversationRun,
        timeline: List<ArTimelineItem>,
        body: ComposeUiTest.() -> Unit,
    ) {
        runDesktopComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.fillMaxSize().background(LocalArColors.current.bgBase)) {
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
                                isRunning = run.isRunning,
                                type = ArSessionType.WORK,
                            ),
                            timeline = timeline,
                            interactions = ArInteractionUiState(),
                            run = run,
                            onInteraction = {},
                            currentBranch = "main",
                            currentSandbox = "full",
                            currentPlanApproval = "auto",
                            currentModel = "nex-n2.6",
                            currentReasoning = "HIGH",
                            onSendMessage = {},
                            onWorkspaceChipClick = {},
                            onBranchChipClick = {},
                            onSelectSandbox = {},
                            onSelectApproval = {},
                            onConfirmModelReasoning = { _, _ -> },
                        )
                    }
                }
            }
            body()
        }
    }

    private fun renderOverview(isCompacting: Boolean, body: ComposeUiTest.() -> Unit) {
        runDesktopComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.fillMaxSize().background(LocalArColors.current.bgBase)) {
                        ArSessionOverviewPane(
                            session = null,
                            agentJobs = emptyList(),
                            expandedRowId = "context",
                            usedTokens = 1200,
                            maxTokens = 100000,
                            thresholdPercent = 75,
                            bgTasks = emptyList(),
                            documents = emptyList(),
                            todos = emptyList(),
                            mcps = emptyList(),
                            skills = emptyList(),
                            rawMessages = emptyList(),
                            expandedRawSeqs = emptySet(),
                            onToggleRow = {},
                            onChangeThreshold = {},
                            onOpenCompact = {},
                            onToggleMcp = {},
                            onRemoveSkill = {},
                            onToggleRaw = {},
                            onStopBgTask = {},
                            onCancelAgentJob = {},
                            onSelectDoc = {},
                            onCollapse = {},
                            isCompacting = isCompacting,
                        )
                    }
                }
            }
            body()
        }
    }

    @Test
    fun recordsWorkingLabelPipelineCases() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val cases = linkedMapOf<String, String>()
            var awaitingIndicatorText = ""

            val awaiting = pipeline(turnStarted())
            renderConversationArea(awaiting.first, awaiting.second) {
                // 断言改为结构：以工作中指示 tag 替代等待文案匹配器，记录语义文本供后续状态对比
                val count = workingIndicatorCount()
                awaitingIndicatorText = workingIndicatorText()
                assertTrue(count == 1, "PIPELINE_LABEL_ON_AWAITING")
                cases["PIPELINE_LABEL_ON_AWAITING"] = count.toString()
            }

            val afterText = pipeline(turnStarted(), delta("response_started"), delta("text", content = "hi"))
            renderConversationArea(afterText.first, afterText.second) {
                // 断言改为结构：首段正文到达后流尾指示节点消失
                val count = workingIndicatorCount()
                assertTrue(count == 0, "PIPELINE_LABEL_OFF_AFTER_TEXT")
                cases["PIPELINE_LABEL_OFF_AFTER_TEXT"] = count.toString()
            }

            val duringTool = pipeline(
                turnStarted(), delta("response_started"),
                delta("tool_call", name = "read_file", content = "{}"), toolCalled(),
            )
            renderConversationArea(duringTool.first, duringTool.second) {
                // 断言改为结构：工具在途时流尾指示节点消失
                val count = workingIndicatorCount()
                assertTrue(count == 0, "PIPELINE_LABEL_OFF_DURING_TOOL")
                cases["PIPELINE_LABEL_OFF_DURING_TOOL"] = count.toString()
            }

            val nextRequest = pipeline(
                turnStarted(), delta("response_started"),
                delta("tool_call", name = "read_file", content = "{}"), toolCalled(),
                toolResult(), delta("response_started", messageId = "r2"),
            )
            renderConversationArea(nextRequest.first, nextRequest.second) {
                // 断言改为结构：下一条请求时恢复流尾指示且标签与首次等待态一致
                val count = workingIndicatorCount()
                assertTrue(workingIndicatorText() == awaitingIndicatorText, "恢复的等待标签应与首次一致")
                assertTrue(count == 1, "PIPELINE_LABEL_BACK_ON_NEXT_REQUEST")
                cases["PIPELINE_LABEL_BACK_ON_NEXT_REQUEST"] = count.toString()
            }

            val compact = pipeline(compaction("RUNNING"))
            renderConversationArea(compact.first, compact.second) {
                // 断言改为结构：压缩态指示节点存在但语义文本与等待态不同，不依赖具体文案
                val compactText = workingIndicatorText()
                val value = "${if (compactText.isNotBlank() && compactText != awaitingIndicatorText) 1 else 0}|" +
                    "${if (compactText == awaitingIndicatorText) 1 else 0}"
                assertEquals("1|0", value, "PIPELINE_COMPACT_TEXT_ONLY")
                cases["PIPELINE_COMPACT_TEXT_ONLY"] = value
            }

            val compactIdle = pipeline(compaction("RUNNING"), compaction("IDLE"))
            renderConversationArea(compactIdle.first, compactIdle.second) {
                // 断言改为结构：压缩结束后流尾指示节点消失
                val count = workingIndicatorCount()
                assertTrue(count == 0, "PIPELINE_COMPACT_OFF_AFTER_IDLE")
                cases["PIPELINE_COMPACT_OFF_AFTER_IDLE"] = count.toString()
            }

            renderOverview(isCompacting = true) {
                onNodeWithTag("ar-overview-compact", useUnmergedTree = true).assertIsNotEnabled()
                cases["OVERVIEW_COMPACT_BUTTON_DISABLED"] = "1"
            }
            renderOverview(isCompacting = false) {
                onNodeWithTag("ar-overview-compact", useUnmergedTree = true).assertIsEnabled()
                cases["OVERVIEW_COMPACT_BUTTON_ENABLED"] = "1"
            }

            val json = cases.entries.joinToString(separator = ",", prefix = "{", postfix = "}") {
                "\"${it.key}\":\"${it.value}\""
            }
            var root = File(".").absoluteFile
            while (!File(root, "settings.gradle.kts").exists()) {
                root = root.parentFile ?: error("settings.gradle.kts not found from ${File(".").absoluteFile}")
            }
            val out = File(root, "app/shared/build/verify/ar-working-label-pipeline-cases.json")
            out.parentFile.mkdirs()
            out.writeText(json + "\n")
        } finally {
            Locale.setDefault(locale)
        }
    }
}
