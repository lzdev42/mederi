package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.board.ArBoardView
import xyz.mederi.ui.aeroui.board.ArDocDrawer
import xyz.mederi.ui.aeroui.components.ArConversationFeedback
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsScreen
import xyz.mederi.ui.aeroui.settings.ArSettingsScreenState
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDockFile
import xyz.mederi.ui.aeroui.tools.ArDockFilePreview
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.welcome.ArWelcomeModal
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ArUiVisualVerifyTest {

    private val outputDir = File("build/outputs/ui-verify")

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-verify",
        name = "Mederi Platform",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSessions = listOf(
        ArSessionItem(
            id = "sess-1",
            projectId = sampleWorkspace.id,
            title = "Cross-platform layout audit & alignment",
            updatedAt = "2m ago",
            isRunning = true,
            type = ArSessionType.WORK,
        ),
        ArSessionItem(
            id = "sess-2",
            projectId = sampleWorkspace.id,
            title = "Compose Multiplatform theme consolidation",
            updatedAt = "1h ago",
            type = ArSessionType.WORK,
        ),
    )

    private val sampleAssistantSessions = listOf(
        ArSessionItem(
            id = "main_chat",
            projectId = "",
            title = "Main Assistant",
            updatedAt = "Now",
            type = ArSessionType.ASSISTANT_MAIN,
        ),
        ArSessionItem(
            id = "side-verify",
            projectId = "",
            title = "Verify wasmJs font fallback",
            updatedAt = "12m ago",
            type = ArSessionType.ASSISTANT_SIDE,
            hasUnread = true,
        ),
    )

    private val sampleMessages = listOf(
        ArMessageItem(
            id = "msg-1",
            isUser = true,
            authorName = "You",
            content = "Review the assistant pane centering across mobile and desktop viewports.",
            timestamp = "09:42",
        ),
        ArMessageItem(
            id = "msg-2",
            isUser = false,
            authorName = "Mederi",
            content = "Replaced symmetric horizontal padding with a custom Layout that centers at 1280dp and yields cleanly on narrow widths.",
            timestamp = "09:43",
            isFinalAnswer = true,
        ),
    )

    private val sampleRequirements = listOf(
        ArRequirementItem("r-1", sampleWorkspace.id, "Align MaterialTheme colorScheme", ArRequirementStatus.DONE, "Theme", "sess-2"),
        ArRequirementItem("r-2", sampleWorkspace.id, "Unify MVI state derivation", ArRequirementStatus.IN_PROGRESS, "MVI", "sess-1"),
        ArRequirementItem("r-3", sampleWorkspace.id, "Add mobile portrait screenshots", ArRequirementStatus.IN_REVIEW, "QA", "sess-1"),
        ArRequirementItem("r-4", sampleWorkspace.id, "Clean legacy compatibility wrappers", ArRequirementStatus.BACKLOG, "Cleanup", "sess-2"),
    )

    @Test
    fun captureHomeMobileAndDesktopStates() {
        withChineseLocale {
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("home-mobile-dark"),
                        ) {
                            ArHomeScreen(
                                appMode = ArAppMode.CHAT,
                                workspaces = listOf(sampleWorkspace),
                                currentWorkspace = sampleWorkspace,
                                assistantSessions = sampleAssistantSessions,
                                workSessions = sampleSessions,
                                currentBranch = sampleWorkspace.branch,
                                currentSandbox = sampleWorkspace.sandboxMode,
                                currentPlanApproval = sampleWorkspace.planApprovalMode,
                                currentModel = sampleWorkspace.model,
                                currentReasoning = sampleWorkspace.reasoning,
                                onSubmitPrompt = {},
                                onSelectSession = {},
                                onWorkspaceChipClick = {},
                                onSelectBranch = {},
                                onSelectSandbox = {},
                                onSelectApproval = {},
                                onSelectModel = {},
                                onSelectReasoning = {},
                            )
                        }
                    }
                }
                onNodeWithText("Main Assistant").assertIsDisplayed()
                savePng("home-mobile-dark", "home-390x844-dark-chat.png")
            }

            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("home-desktop-dark"),
                        ) {
                            ArHomeScreen(
                                appMode = ArAppMode.AGENT,
                                workspaces = listOf(sampleWorkspace),
                                currentWorkspace = sampleWorkspace,
                                assistantSessions = sampleAssistantSessions,
                                workSessions = sampleSessions,
                                currentBranch = sampleWorkspace.branch,
                                currentSandbox = sampleWorkspace.sandboxMode,
                                currentPlanApproval = sampleWorkspace.planApprovalMode,
                                currentModel = sampleWorkspace.model,
                                currentReasoning = sampleWorkspace.reasoning,
                                onSubmitPrompt = {},
                                onSelectSession = {},
                                onWorkspaceChipClick = {},
                                onSelectBranch = {},
                                onSelectSandbox = {},
                                onSelectApproval = {},
                                onSelectModel = {},
                                onSelectReasoning = {},
                            )
                        }
                    }
                }
                onNodeWithText("Cross-platform layout audit & alignment").assertIsDisplayed()
                savePng("home-desktop-dark", "home-1280x800-dark-work.png")
            }

            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.LIGHT) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("home-desktop-light"),
                        ) {
                            ArHomeScreen(
                                appMode = ArAppMode.CHAT,
                                workspaces = listOf(sampleWorkspace),
                                currentWorkspace = sampleWorkspace,
                                assistantSessions = sampleAssistantSessions,
                                workSessions = sampleSessions,
                                currentBranch = sampleWorkspace.branch,
                                currentSandbox = sampleWorkspace.sandboxMode,
                                currentPlanApproval = sampleWorkspace.planApprovalMode,
                                currentModel = sampleWorkspace.model,
                                currentReasoning = sampleWorkspace.reasoning,
                                onSubmitPrompt = {},
                                onSelectSession = {},
                                onWorkspaceChipClick = {},
                                onSelectBranch = {},
                                onSelectSandbox = {},
                                onSelectApproval = {},
                                onSelectModel = {},
                                onSelectReasoning = {},
                            )
                        }
                    }
                }
                onNodeWithText("Main Assistant").assertIsDisplayed()
                savePng("home-desktop-light", "home-1280x800-light-chat.png")
            }
        }
    }

    @Test
    fun captureWorkspaceMobileErrorAndDesktopDefault() {
        withChineseLocale {
            val errorRun = ArConversationRun(
                isRunning = false,
                feedback = ArConversationFeedback(
                    id = "err-1",
                    summary = "Stream closed before final delivery frame",
                    diagnostic = "HTTP 502 from upstream SSE gateway",
                    isStreamInterrupted = true,
                ),
            )
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("workspace-mobile-error"),
                        ) {
                            ArWorkspaceScreen(
                                currentWorkspace = sampleWorkspace,
                                currentSession = sampleAssistantSessions.first(),
                                requirements = sampleRequirements,
                                documents = emptyList(),
                                sessions = sampleSessions,
                                timeline = projectArConversationTimeline(sampleMessages),
                                dock = ArDockUiState(workspaceId = sampleWorkspace.id),
                                reducedMotion = true,
                                interactions = ArInteractionUiState(),
                                run = errorRun,
                                onIntent = {},
                                agentJobs = emptyList(),
                                isLeftPaneVisible = false,
                                isRightPaneVisible = false,
                                currentBranch = sampleWorkspace.branch,
                                currentSandbox = sampleWorkspace.sandboxMode,
                                currentPlanApproval = sampleWorkspace.planApprovalMode,
                                currentModel = sampleWorkspace.model,
                                currentReasoning = sampleWorkspace.reasoning,
                                overviewExpandedRow = "context",
                                usedTokens = 128000L,
                                maxTokens = 1000000L,
                                thresholdPercent = 75,
                                bgTasks = emptyList(),
                                plans = emptyList(),
                                todos = emptyList(),
                                mcps = emptyList(),
                                skills = emptyList(),
                                skillsRoot = "~/.mederi/skills",
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
                                appMode = ArAppMode.CHAT,
                                assistantSessions = sampleAssistantSessions,
                            )
                        }
                    }
                }
                onNodeWithText("Stream closed before final delivery frame").assertIsDisplayed()
                savePng("workspace-mobile-error", "workspace-390x844-dark-error.png")
            }

            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("workspace-desktop-dark"),
                        ) {
                            ArWorkspaceScreen(
                                currentWorkspace = sampleWorkspace,
                                currentSession = sampleSessions.first(),
                                requirements = sampleRequirements,
                                documents = emptyList(),
                                sessions = sampleSessions,
                                timeline = projectArConversationTimeline(sampleMessages),
                                dock = ArDockUiState(workspaceId = sampleWorkspace.id),
                                reducedMotion = true,
                                interactions = ArInteractionUiState(),
                                onIntent = {},
                                agentJobs = emptyList(),
                                isLeftPaneVisible = true,
                                isRightPaneVisible = true,
                                currentBranch = sampleWorkspace.branch,
                                currentSandbox = sampleWorkspace.sandboxMode,
                                currentPlanApproval = sampleWorkspace.planApprovalMode,
                                currentModel = sampleWorkspace.model,
                                currentReasoning = sampleWorkspace.reasoning,
                                overviewExpandedRow = "usage",
                                usedTokens = 128000L,
                                maxTokens = 1000000L,
                                thresholdPercent = 75,
                                bgTasks = emptyList(),
                                plans = emptyList(),
                                todos = emptyList(),
                                mcps = emptyList(),
                                skills = emptyList(),
                                skillsRoot = "~/.mederi/skills",
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
                                appMode = ArAppMode.AGENT,
                                assistantSessions = sampleAssistantSessions,
                            )
                        }
                    }
                }
                onNode(hasText("用量矩阵") or hasText("Usage matrix")).assertIsDisplayed()
                savePng("workspace-desktop-dark", "workspace-1280x800-dark-default.png")
            }
        }
    }

    @Test
    fun captureBoardSettingsAndWelcomeScreens() {
        withChineseLocale {
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("board-desktop-dark"),
                        ) {
                            ArBoardView(
                                workspace = sampleWorkspace,
                                requirements = sampleRequirements,
                                timeline = projectArConversationTimeline(sampleMessages),
                                sessionId = sampleSessions.first().id,
                                interactions = ArInteractionUiState(),
                                onInteraction = {},
                                onBackToChat = {},
                                onAddRequirement = {},
                                onStatusChange = { _, _ -> },
                                onOpenRequirementDetail = {},
                                onSendCompanionMessage = {},
                            )
                        }
                    }
                }
                onNodeWithText("Align MaterialTheme colorScheme").assertIsDisplayed()
                savePng("board-desktop-dark", "board-1280x800-dark-default.png")
            }

            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("settings-mobile-dark"),
                        ) {
                            ArSettingsScreen(
                                state = ArSettingsScreenState(
                                    tab = ArSettingsTab.GENERAL,
                                    data = ArSettingsData(theme = ArThemeMode.DARK),
                                    themeMode = ArThemeMode.DARK,
                                    workspaces = listOf(sampleWorkspace),
                                    currentWorkspace = sampleWorkspace,
                                    currentModel = sampleWorkspace.model,
                                ),
                                onIntent = {},
                            )
                        }
                    }
                }
                onNode(hasText("显示语言") or hasText("Display language")).assertIsDisplayed()
                saveDialogPng("settings-390x844-dark-default.png")
            }

            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.LIGHT) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("settings-desktop-light-error"),
                        ) {
                            ArSettingsScreen(
                                state = ArSettingsScreenState(
                                    tab = ArSettingsTab.GENERAL,
                                    data = ArSettingsData(theme = ArThemeMode.LIGHT),
                                    saveFailed = true,
                                    themeMode = ArThemeMode.LIGHT,
                                    workspaces = listOf(sampleWorkspace),
                                    currentWorkspace = sampleWorkspace,
                                    currentModel = sampleWorkspace.model,
                                ),
                                onIntent = {},
                            )
                        }
                    }
                }
                onNode(hasText("显示语言") or hasText("Display language")).assertIsDisplayed()
                saveDialogPng("settings-1280x800-light-error.png")
            }

            val tools = listOf(
                ArRuntimeToolItem("t1", "Git", "git", "Version control", "2.44.0", ArToolInstallStatus.READY),
                ArRuntimeToolItem("t2", "Node.js", "node", "MCP runtime", "22.11.0", ArToolInstallStatus.INSTALLING),
            )
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("welcome-desktop-dark"),
                        ) {
                            ArWelcomeModal(
                                runtimeTools = tools,
                                installStage = ArInstallStage.PERMISSION,
                                terminalLogs = listOf(
                                    ">>> Checking local toolchain...",
                                    "✔ Git 2.44.0 [PASS]",
                                    "Password: 请输入管理员密码完成授权",
                                ),
                                isInstalling = true,
                                onStartInstall = {},
                                onCheckEnvironment = {},
                                onClose = {},
                                onOpenWorkspace = {},
                            )
                        }
                    }
                }
                onNodeWithText("Git").assertIsDisplayed()
                savePng("welcome-desktop-dark", "welcome-1280x800-dark-permission.png")
            }
        }
    }

    @Test
    fun captureReaderDocumentAndCodeThemes() {
        val sampleDoc = ArDocumentItem(
            id = "doc-theme-verify",
            title = "主题与代码块渲染校验.md",
            category = ArDocCategory.SPEC,
            author = "Mederi",
            time = "Now",
            description = "验证文档正文、引用、表格、行内代码与围栏代码块在不同主题下的配色一致性。",
            content = """
                # 阅读器主题校验

                这里包含 `inlineCode()` 行内代码与 [链接样式](https://mederi.example)。

                > 引用块使用鼠尾草绿强调竖线与次级文本色。

                | 项 | 值 |
                | --- | --- |
                | 状态 | OK |

                ```kotlin
                fun renderReader(mode: ArThemeMode): String {
                    val badge = if (mode.isDark) "dark" else "light"
                    return "mode=${'$'}badge"
                }
                ```
            """.trimIndent(),
        )
        val sampleCodeFile = ArDockFile(
            path = "ui/ArTopBar.kt",
            content = """
                @Composable
                fun ArReaderSample(title: String, isDark: Boolean) {
                    val accent = if (isDark) "#7EA698" else "#5E8779"
                    Text(text = title, color = Color.Unspecified)
                }
            """.trimIndent(),
        )

        withChineseLocale {
            listOf(
                ArThemeMode.LIGHT to "reader-doc-1280x800-light.png",
                ArThemeMode.DARK to "reader-doc-1280x800-dark.png",
                ArThemeMode.BLACK to "reader-doc-1280x800-black.png",
            ).forEach { (mode, fileName) ->
                val tag = "reader-doc-${mode.name.lowercase()}"
                runDesktopComposeUiTest(width = 1280, height = 800) {
                    setContent {
                        ArTheme(mode) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(LocalArColors.current.bgBase)
                                    .testTag(tag),
                            ) {
                                ArDocDrawer(
                                    document = sampleDoc,
                                    onClose = {},
                                )
                            }
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithText("阅读器主题校验", substring = true).fetchSemanticsNodes().isNotEmpty()
                    }
                    waitForIdle()
                    savePng(tag, fileName)
                }
            }

            listOf(
                ArThemeMode.LIGHT to "reader-code-file-640x480-light.png",
                ArThemeMode.DARK to "reader-code-file-640x480-dark.png",
            ).forEach { (mode, fileName) ->
                val tag = "reader-code-${mode.name.lowercase()}"
                runDesktopComposeUiTest(width = 640, height = 480) {
                    setContent {
                        ArTheme(mode) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(LocalArColors.current.bgBase)
                                    .testTag(tag),
                            ) {
                                ArDockFilePreview(
                                    file = sampleCodeFile,
                                    showChanges = false,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    onNodeWithText("ui/ArTopBar.kt").assertIsDisplayed()
                    savePng(tag, fileName)
                }
            }

            val sampleMarkdownFile = ArDockFile(
                path = "docs/resources.md",
                content = """
                    # Resource Usage

                    Inline `RSS` metric with highlighted code:

                    ```kotlin
                    val limitMb = 4096
                    ```
                """.trimIndent(),
            )
            runDesktopComposeUiTest(width = 640, height = 480) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("reader-md-file-dark"),
                        ) {
                            ArDockFilePreview(
                                file = sampleMarkdownFile,
                                showChanges = false,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText("Resource Usage", substring = true).fetchSemanticsNodes().isNotEmpty()
                }
                waitForIdle()
                savePng("reader-md-file-dark", "reader-md-file-640x480-dark.png")
            }

            val sampleDiffFile = ArDockFile(
                path = "ui/ArTopBar.kt",
                content = "",
                diff = """
                    @@ -1,3 +1,4 @@
                     fun resourceSummary(rss: String, heap: String) {
                    -    showResource("Memory", heap)
                    +    showResource("Process memory", rss)
                    +    showResource("JVM heap", heap)
                     }
                """.trimIndent(),
            )
            listOf(
                ArThemeMode.DARK to "reader-diff-file-640x480-dark.png",
                ArThemeMode.LIGHT to "reader-diff-file-640x480-light.png",
            ).forEach { (mode, fileName) ->
                val tag = "reader-diff-file-${mode.name.lowercase()}"
                runDesktopComposeUiTest(width = 640, height = 480) {
                    setContent {
                        ArTheme(mode) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(LocalArColors.current.bgBase)
                                    .testTag(tag),
                            ) {
                                ArDockFilePreview(
                                    file = sampleDiffFile,
                                    showChanges = true,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    onNodeWithText("    showResource(\"Process memory\", rss)").assertIsDisplayed()
                    savePng(tag, fileName)
                }
            }
        }
    }

    private fun ComposeUiTest.savePng(tag: String, fileName: String) {
        outputDir.mkdirs()
        ImageIO.write(onNodeWithTag(tag).captureToImage().toAwtImage(), "png", File(outputDir, fileName))
    }

    private fun ComposeUiTest.saveDialogPng(fileName: String) {
        outputDir.mkdirs()
        ImageIO.write(
            onNode(isDialog()).captureToImage().toAwtImage(),
            "png",
            File(outputDir, fileName),
        )
    }

    private inline fun withChineseLocale(block: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }
}
