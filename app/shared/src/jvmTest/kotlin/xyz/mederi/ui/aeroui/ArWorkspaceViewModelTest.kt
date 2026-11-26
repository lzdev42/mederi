package xyz.mederi.ui.aeroui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.ui.aeroui.data.ArFakeRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArConversationArea
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArWorkspaceViewModelTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun overviewOperationsAndCompactionPreflightUseRepositorySsot() = runBlocking {
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = ArFakeRepository(repoScope)
        val vm = ArWorkspaceViewModel(repository)
        val collectedEffects = mutableListOf<ArWorkspaceEffect>()
        val collectJob = launch { vm.uiState.collect {} }
        val effectJob = launch { vm.effects.collect { collectedEffects.add(it) } }
        try {
            until { vm.uiState.value.sessions.isNotEmpty() && vm.uiState.value.mcps.isNotEmpty() }
            val s1 = vm.uiState.value.sessions.first()
            vm.processIntent(ArWorkspaceIntent.SelectSession(s1.id))
            until { vm.uiState.value.currentSession?.id == s1.id && vm.uiState.value.usedTokens == 184_200L }

            assertEquals(18, vm.uiState.value.requestCount)
            assertEquals(3, vm.uiState.value.mcps.size)
            assertEquals(3, vm.uiState.value.skills.size)

            // 1. 切换 MCP、卸载 Skill、停止后台任务、调整压缩阈值
            val firstMcpEnabled = vm.uiState.value.mcps.first().enabled
            vm.processIntent(ArWorkspaceIntent.ToggleMcp(0))
            until { vm.uiState.value.mcps.first().enabled == !firstMcpEnabled }

            val removedSkillName = vm.uiState.value.skills.first().name
            vm.processIntent(ArWorkspaceIntent.RemoveSkill(0))
            until { vm.uiState.value.skills.none { it.name == removedSkillName } }

            val runningBg = vm.uiState.value.bgTasks.first { it.status == "running" }
            vm.processIntent(ArWorkspaceIntent.StopBgTask(runningBg.id))
            until { vm.uiState.value.bgTasks.first { it.id == runningBg.id }.status == "stopped" }

            vm.processIntent(ArWorkspaceIntent.ChangeThresholdPercent(85))
            until { vm.uiState.value.thresholdPercent == 85 }

            // 2. 手动压缩：s1 条件满足应真实缩减 token 并新增 summary 原始消息
            vm.processIntent(ArWorkspaceIntent.ConfirmCompact)
            until {
                vm.uiState.value.usedTokens < 184_200L &&
                    collectedEffects.contains(ArWorkspaceEffect.ShowToast(ArWorkspaceEffect.COMPACT_DONE_KEY))
            }
            assertEquals("summary", vm.uiState.value.rawMessages.first().role)

            // 3. 空会话 s2 压缩应走跳过预检，不报错且弹跳过提示
            val s2 = vm.uiState.value.sessions[1]
            vm.processIntent(ArWorkspaceIntent.SelectSession(s2.id))
            until { vm.uiState.value.currentSession?.id == s2.id && vm.uiState.value.usedTokens == 0L }
            vm.processIntent(ArWorkspaceIntent.ConfirmCompact)
            until {
                collectedEffects.lastOrNull() ==
                    ArWorkspaceEffect.ShowToast(ArWorkspaceEffect.COMPACT_SKIPPED_TOO_FEW_KEY)
            }
        } finally {
            effectJob.cancel()
            collectJob.cancel()
            vm.viewModelScope.cancel()
            repoScope.cancel()
        }
    }

    @Test
    fun composerSelectorsDraftsAttachmentsAndOverviewPlanDocsWorkEndToEnd() = runBlocking {
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = ArFakeRepository(repoScope)
        val vm = ArWorkspaceViewModel(repository)
        val collectJob = launch { vm.uiState.collect {} }
        try {
            until { vm.uiState.value.sessions.size >= 2 && vm.uiState.value.settingsData.providers.isNotEmpty() }
            val s1 = vm.uiState.value.sessions.first()
            val s2 = vm.uiState.value.sessions[1]

            // 选择会话并改模型、推理档、API Key 与草稿
            vm.processIntent(ArWorkspaceIntent.SelectSession(s1.id))
            until { vm.uiState.value.currentSession?.id == s1.id }

            vm.processIntent(ArWorkspaceIntent.ChangeModel("gemini:gemini-4-neon"))
            vm.processIntent(ArWorkspaceIntent.ChangeReasoning("HIGH"))
            vm.processIntent(ArWorkspaceIntent.ChangeApiKey("gemini-backup"))
            vm.processIntent(ArWorkspaceIntent.UpdateComposerDraft("未发出的草稿内容"))
            until { vm.uiState.value.currentApiKey == "Backup" }
            delay(450)

            // 切到 s2 再切回 s1，验证会话级设置与草稿恢复
            vm.processIntent(ArWorkspaceIntent.SelectSession(s2.id))
            until { vm.uiState.value.currentSession?.id == s2.id }
            assertEquals("", vm.uiState.value.composerDraft)

            vm.processIntent(ArWorkspaceIntent.SelectSession(s1.id))
            until {
                vm.uiState.value.currentSession?.id == s1.id &&
                    vm.uiState.value.currentModel == "gemini:gemini-4-neon"
            }
            assertEquals("HIGH", vm.uiState.value.currentReasoning)
            assertEquals("gemini-backup", vm.uiState.value.currentApiKeyId)
            assertEquals("未发出的草稿内容", vm.uiState.value.composerDraft)

            // 添加附件并发送消息后，附件与草稿清空，概览请求数增长
            until { vm.uiState.value.requestCount == 18 && vm.uiState.value.plans.isNotEmpty() }
            val beforeReq = vm.uiState.value.requestCount ?: 0
            vm.processIntent(
                ArWorkspaceIntent.AddComposerAttachment(
                    FileAttachment("README.md", "text/plain", "hello".encodeToByteArray())
                )
            )
            until { vm.uiState.value.pendingAttachments.size == 1 }
            vm.processIntent(ArWorkspaceIntent.SendMessage("带着附件与模型发请求"))
            until {
                vm.uiState.value.pendingAttachments.isEmpty() &&
                    vm.uiState.value.composerDraft.isEmpty() &&
                    (vm.uiState.value.requestCount ?: 0) > beforeReq
            }

            // 概览计划：打开计划全文、子任务 Spec 与验收报告
            val plan = vm.uiState.value.plans.first()
            vm.processIntent(ArWorkspaceIntent.OpenOverviewPlanDocument(plan))
            until { vm.uiState.value.interactions.planDocument?.markdown != null }

            vm.processIntent(
                ArWorkspaceIntent.OpenOverviewPlanDocument(
                    plan = plan,
                    subtaskIndex = 0,
                    subtaskName = plan.subtasks.first().name,
                )
            )
            until { vm.uiState.value.interactions.planDocument?.markdown?.contains("Spec") == true }

            vm.processIntent(ArWorkspaceIntent.OpenOverviewPlanDocument(plan, isAcceptanceReport = true))
            until { vm.uiState.value.interactions.planDocument?.markdown?.contains("验收报告") == true }
            vm.processIntent(ArWorkspaceIntent.ClosePlanDocument)
            until { vm.uiState.value.interactions.planDocument == null }
        } finally {
            collectJob.cancel()
            vm.viewModelScope.cancel()
            repoScope.cancel()
        }
    }

    @Test
    fun workspaceSessionCrudRuntimeToolsAndUsageStatisticsFlowThroughViewModel() = runBlocking {
        val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = ArFakeRepository(repoScope)
        val vm = ArWorkspaceViewModel(repository)
        val collectJob = launch { vm.uiState.collect {} }
        try {
            until { vm.uiState.value.workspaces.isNotEmpty() }

            // 创建工作区、切分支、重命名、删除
            vm.processIntent(ArWorkspaceIntent.CreateWorkspace("Demo Lab", "~/Projects/demo-lab"))
            until { vm.uiState.value.currentWorkspace.name == "Demo Lab" }
            val createdWs = vm.uiState.value.currentWorkspace

            vm.processIntent(ArWorkspaceIntent.ChangeBranch("dev"))
            until { vm.uiState.value.currentBranch == "dev" }

            vm.processIntent(ArWorkspaceIntent.RenameWorkspace(createdWs.id, "Demo Lab v2"))
            until { vm.uiState.value.currentWorkspace.name == "Demo Lab v2" }

            // 会话重命名与删除
            val targetSession = repository.createSession(createdWs.id, "临时会话", ArSessionType.WORK).getOrThrow()
            until { vm.uiState.value.sessions.any { it.id == targetSession.id } }
            vm.processIntent(ArWorkspaceIntent.SelectSession(targetSession.id))
            until { vm.uiState.value.currentSession?.id == targetSession.id }
            vm.processIntent(ArWorkspaceIntent.RenameSession(targetSession.id, "新标题"))
            until { vm.uiState.value.currentSession?.title == "新标题" }

            vm.processIntent(ArWorkspaceIntent.DeleteSession(targetSession.id))
            until { vm.uiState.value.currentSession == null && vm.uiState.value.activeRoute == ArScreenRoute.HOME }

            vm.processIntent(ArWorkspaceIntent.DeleteWorkspace(createdWs.id))
            until { vm.uiState.value.workspaces.none { it.id == createdWs.id } }

            // 工作目录 + 累计用量 + 运行环境引导安装
            vm.processIntent(ArWorkspaceIntent.SetWorkingDirectory("~/MederiWorkspace"))
            until { vm.uiState.value.workingDirectory == "~/MederiWorkspace" }

            vm.processIntent(ArWorkspaceIntent.OpenSettings(ArSettingsTab.SYSTEM))
            until { (vm.uiState.value.usageStatistics?.totalRequests ?: 0) > 0 }

            vm.processIntent(ArWorkspaceIntent.CheckRuntimeEnvironment)
            until { vm.uiState.value.runtimeTools.any { it.status == ArToolInstallStatus.MISSING } }

            vm.processIntent(ArWorkspaceIntent.StartInstallTools)
            until {
                vm.uiState.value.installStage == ArInstallStage.READY &&
                    vm.uiState.value.runtimeTools.all { it.status == ArToolInstallStatus.READY }
            }
        } finally {
            collectJob.cancel()
            vm.viewModelScope.cancel()
            repoScope.cancel()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun topBarRuntimeWarningOpensWelcomeModalAndWorkspaceModalCreatesWorkspace() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val vm = ArWorkspaceViewModel()
        try {
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent { ArMainScreen(vm) }
                waitUntil(timeoutMillis = 5_000) { vm.uiState.value.runtimeTools.isNotEmpty() }

                // 顶栏缺失工具提示按钮打开欢迎引导弹窗
                onNode(hasContentDescription("环境工具未就绪（2）")).assertIsDisplayed().performClick()
                waitUntil(timeoutMillis = 5_000) { vm.uiState.value.isWelcomeModalOpen }
                onNode(hasText("Node.js", substring = true)).assertIsDisplayed()
                onNode(hasContentDescription("关闭") or hasText("跳过引导进入工作台")).performClick()
            }
        } finally {
            vm.viewModelScope.cancel()
            Locale.setDefault(locale)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun composerExpandKeepsBottomButtonsAnchoredWithoutDipping() {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val workspace = ArDemoFixtures.sampleWorkspaces.first()
        val attachmentsState = androidx.compose.runtime.mutableStateOf<List<FileAttachment>>(emptyList())
        try {
            runDesktopComposeUiTest(width = 1280, height = 800) {
                mainClock.autoAdvance = true
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArConversationArea(
                            workspace = workspace,
                            session = null,
                            timeline = emptyList(),
                            interactions = xyz.mederi.ui.aeroui.interaction.ArInteractionUiState(),
                            onInteraction = {},
                            currentBranch = workspace.branch,
                            currentSandbox = workspace.sandboxMode,
                            currentPlanApproval = workspace.planApprovalMode,
                            currentModel = workspace.model,
                            currentReasoning = workspace.reasoning,
                            onSendMessage = {},
                            onWorkspaceChipClick = {},
                            onSelectBranch = {},
                            onSelectSandbox = {},
                            onSelectApproval = {},
                            onSelectModel = {},
                            onSelectReasoning = {},
                            attachments = attachmentsState.value,
                            onAddAttachment = { attachmentsState.value = attachmentsState.value + it },
                            onRemoveAttachment = { idx ->
                                attachmentsState.value = attachmentsState.value.filterIndexed { i, _ -> i != idx }
                            },
                            modifier = Modifier.testTag("conversation-area"),
                        )
                    }
                }
                val initialTop = onNodeWithText(workspace.name).fetchSemanticsNode().boundsInRoot.top
                val initialBottom = onNodeWithText("展开").fetchSemanticsNode().boundsInRoot.bottom

                mainClock.autoAdvance = false
                onNodeWithText("展开").performClick()

                // 逐帧步进展开动画，验证底排按钮底边始终固定、顶部芯片向上推
                repeat(12) {
                    mainClock.advanceTimeByFrame()
                    val currentBottom = onNode(hasText("展开") or hasText("收起"))
                        .fetchSemanticsNode().boundsInRoot.bottom
                    assertTrue(
                        kotlin.math.abs(currentBottom - initialBottom) <= 1f,
                        "Bottom action dipped/shifted: expected ~$initialBottom, got $currentBottom",
                    )
                }
                mainClock.autoAdvance = true
                waitForIdle()
                val expandedTop = onNodeWithText(workspace.name).fetchSemanticsNode().boundsInRoot.top
                assertTrue(expandedTop < initialTop - 40f, "Expected composer top to grow upward")

                // 插入附件时同样保持底排按钮底边固定、仅向上生长
                mainClock.autoAdvance = false
                onNode(hasContentDescription("添加图片附件") or hasContentDescription("Attach image")).performClick()
                repeat(12) {
                    mainClock.advanceTimeByFrame()
                    val currentBottom = onNode(hasText("展开") or hasText("收起"))
                        .fetchSemanticsNode().boundsInRoot.bottom
                    assertTrue(
                        kotlin.math.abs(currentBottom - initialBottom) <= 1f,
                        "Bottom action dipped on attachment: expected ~$initialBottom, got $currentBottom",
                    )
                }
                mainClock.autoAdvance = true
                waitForIdle()
                onNodeWithText("screenshot-1.png").assertIsDisplayed()
                val afterAttachTop = onNodeWithText(workspace.name).fetchSemanticsNode().boundsInRoot.top
                assertTrue(afterAttachTop < expandedTop, "Expected attachment slot to push composer top upward")
            }
        } finally {
            Locale.setDefault(locale)
        }
    }
}
