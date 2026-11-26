package xyz.mederi.ui.aeroui.mvi

import androidx.compose.runtime.Immutable
import xyz.mederi.core.contract.dto.FileAttachment
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.ArBgTaskItem
import xyz.mederi.ui.aeroui.ArChatItem
import xyz.mederi.ui.aeroui.ArDocumentItem
import xyz.mederi.ui.aeroui.ArInstallStage
import xyz.mederi.ui.aeroui.ArMcpItem
import xyz.mederi.ui.aeroui.ArPlanOverviewItem
import xyz.mederi.ui.aeroui.ArRawMessageItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArRuntimeToolItem
import xyz.mederi.ui.aeroui.ArScreenRoute
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSkillItem
import xyz.mederi.ui.aeroui.ArTimelineItem
import xyz.mederi.ui.aeroui.ArTodoItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.interaction.ArRollbackDraft
import xyz.mederi.ui.aeroui.settings.ArSettingsCommand
import xyz.mederi.ui.aeroui.settings.ArSettingsData
import xyz.mederi.ui.aeroui.settings.ArSettingsScreenState
import xyz.mederi.ui.aeroui.settings.ArSettingsTab
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockUiState

/**
 * Aero UI 宏观工作台不可变业务状态（单一真理源）
 *
 * 严格遵循 MVI 范式：纯数据载体，所有字段均为不可变 val。
 * 业务变更只能由 Reducer 基于原状态 copy 出全新状态，或由 Repository 上游 Flow 驱动派生。
 */
@Immutable
data class ArWorkspaceUiState(
    /** 当前激活的工作区（项目） */
    val currentWorkspace: ArWorkspaceItem,
    /** 可选工作区列表 */
    val workspaces: List<ArWorkspaceItem> = emptyList(),
    /** 当前激活的会话 */
    val currentSession: ArSessionItem? = null,
    /** 当前工作区下的会话列表 */
    val sessions: List<ArSessionItem> = emptyList(),
    val sessionTimeline: ArSessionTimeline? = null,
    val rollbackDrafts: Map<String, ArRollbackDraft> = emptyMap(),
    val dock: ArDockUiState = ArDockUiState(),
    val interactions: ArInteractionUiState = ArInteractionUiState(),
    /** 当前工作区需求看板项列表 */
    val requirements: List<ArRequirementItem> = emptyList(),
    /** 当前工作区沉淀的文档中心资产 */
    val documents: List<ArDocumentItem> = emptyList(),
    /** 当前会话的子代理任务列表 */
    val agentJobs: List<ArAgentJob> = emptyList(),
    /** 助理模式会话列表（主聊与旁聊），由 observeAssistantSessions collector 填充 */
    val assistantSessions: List<ArSessionItem> = emptyList(),
    /** 软件级工作目录（对话内容/skills/会话记录保存于此；与 `~/.mederi` 配置、项目级 `./mederi` 分层） */
    val workingDirectory: String = "~",
    /** 首页独立对话列表（保留向后兼容字段） */
    val chats: List<ArChatItem> = emptyList(),

    /** 顶栏交互模式：CHAT 对话 vs AGENT 任务工程 */
    val appMode: ArAppMode = ArAppMode.CHAT,
    /** 当前屏幕主路由 (HOME / WORKSPACE / BOARD) */
    val activeRoute: ArScreenRoute = ArScreenRoute.HOME,
    /** 全局色彩模式 (LIGHT / DARK / BLACK，默认深色鼠尾草绿) */
    val themeMode: ArThemeMode = ArThemeMode.DARK,
    val settingsData: ArSettingsData = ArSettingsData(),
    val settingsTab: ArSettingsTab? = null,
    val settingsProviderId: String? = null,
    val settingsSandboxProjectId: String? = null,
    val settingsSaveFailed: Boolean = false,
    val usageStatistics: UsageStatistics? = null,

    /** 工作台左右栏折叠状态 */
    val isLeftPaneVisible: Boolean = true,
    val isRightPaneVisible: Boolean = true,

    /** 工作台当前代码与执行配置 */
    val currentBranch: String = "main",
    val currentSandbox: String = "full",
    val currentPlanApproval: String = "auto",
    val currentApiKey: String = "default",
    val currentApiKeyId: String? = null,
    val currentModel: String = "nex-n2.6",
    val currentReasoning: String = "HIGH",
    val pendingAttachments: List<FileAttachment> = emptyList(),
    val sessionDrafts: Map<String, String> = emptyMap(),
    val homeDraft: String = "",

    /** 右侧会话概览 10 项手风琴数据与激活项（由 ArOverviewRepository Flow 驱动） */
    val overviewExpandedRow: String = "context",
    val usedTokens: Long = 0L,
    val maxTokens: Long = 0L,
    val thresholdPercent: Int = 75,
    val requestCount: Int? = null,
    val cacheHitPercent: Int? = null,
    val inputTokensSummary: String? = null,
    val cacheHitSummary: String? = null,
    val outputTokensSummary: String? = null,
    val bgTasks: List<ArBgTaskItem> = emptyList(),
    val plans: List<ArPlanOverviewItem> = emptyList(),
    val todos: List<ArTodoItem> = emptyList(),
    val mcps: List<ArMcpItem> = emptyList(),
    val skillsRoot: String = "~/.mederi/skills",
    val skills: List<ArSkillItem> = emptyList(),
    val rawMessages: List<ArRawMessageItem> = emptyList(),
    val expandedRawSeqs: Set<Int> = emptySet(),

    /** 弹窗开合状态 */
    val isWorkspaceModalOpen: Boolean = false,
    val isAddTaskModalOpen: Boolean = false,
    val isCompactModalOpen: Boolean = false,

    /** 当前右侧滑出的抽屉目标（null 表示收起） */
    val activeDocDrawer: ArDocumentItem? = null,
    val activeRequirementDrawer: ArRequirementItem? = null,

    val sessionRun: ArSessionRun? = null,
    val openDiagnostic: ArInteractionKey? = null,
    val resuming: Set<ArInteractionKey> = emptySet(),

    /** 运行时工具链与环境安装状态（由 ArRuntimeRepository Flow 驱动） */
    val runtimeTools: List<ArRuntimeToolItem> = emptyList(),
    val installStage: ArInstallStage = ArInstallStage.IDLE,
    val terminalLogs: List<String> = emptyList(),
    val isInstallingTools: Boolean = false,
    val isWelcomeModalOpen: Boolean = false
) {
    val timeline: List<ArTimelineItem>
        get() = sessionTimeline?.takeIf { it.sessionId == currentSession?.id }?.items.orEmpty()
    val rollbackDraft: ArRollbackDraft?
        get() = currentSession?.id?.let(rollbackDrafts::get)
    val run: ArConversationRun
        get() = sessionRun?.takeIf { it.sessionId == currentSession?.id }?.run ?: ArConversationRun()
    val composerDraft: String
        get() = currentSession?.id?.let(sessionDrafts::get) ?: homeDraft

    fun toSettingsScreenState(): ArSettingsScreenState = ArSettingsScreenState(
        tab = settingsTab,
        data = settingsData,
        providerId = settingsProviderId,
        sandboxProjectId = settingsSandboxProjectId,
        saveFailed = settingsSaveFailed,
        themeMode = themeMode,
        workspaces = workspaces,
        currentWorkspace = currentWorkspace,
        currentModel = currentModel,
        workingDirectory = workingDirectory,
        usageStatistics = usageStatistics,
    )
}

@Immutable
data class ArSessionRun(val sessionId: String, val run: ArConversationRun)

@Immutable
data class ArSessionTimeline(val sessionId: String, val items: List<ArTimelineItem>)

/**
 * Aero UI 密封意图接口（MVI Intent / Action）
 *
 * 穷举所有由 View、系统事件或计时器发出的操作意图。
 * View 层只负责分发 Intent，不直接执行业务逻辑。
 */
sealed interface ArWorkspaceIntent {
    data class BeginRollback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class EditRollbackDraft(val key: ArInteractionKey, val text: String) : ArWorkspaceIntent
    data class CancelRollback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class SubmitRollback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class RollbackStarted(val key: ArInteractionKey, val inputMessageId: String) : ArWorkspaceIntent
    data class RollbackFinished(val key: ArInteractionKey, val inputMessageId: String, val success: Boolean) : ArWorkspaceIntent
    data class ConversationRunReceived(val snapshot: ArSessionRun) : ArWorkspaceIntent
    data class ShowConversationDiagnostic(val key: ArInteractionKey) : ArWorkspaceIntent
    object CloseConversationDiagnostic : ArWorkspaceIntent
    data class DismissConversationFeedback(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ContinueConversation(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ResumeStarted(val key: ArInteractionKey) : ArWorkspaceIntent
    data class ResumeFinished(val key: ArInteractionKey) : ArWorkspaceIntent
    data class StopConversation(val sessionId: String) : ArWorkspaceIntent
    data class DecideExecution(val key: ArInteractionKey, val approved: Boolean) : ArWorkspaceIntent
    data class DockReceived(val workspaceId: String, val snapshot: ArDockSnapshot) : ArWorkspaceIntent
    object ToggleDockExplorer : ArWorkspaceIntent
    object ToggleDockBrowser : ArWorkspaceIntent
    object CloseDockTool : ArWorkspaceIntent
    object ToggleDockTerminal : ArWorkspaceIntent
    data class SelectDockFile(val path: String) : ArWorkspaceIntent
    data class ShowDockChanges(val show: Boolean) : ArWorkspaceIntent
    data class OpenDockDiff(val paths: List<String>, val selectedPath: String? = paths.firstOrNull()) : ArWorkspaceIntent
    data class SubmitDockCommand(val command: String) : ArWorkspaceIntent
    data class NavigateDockBrowser(val address: String) : ArWorkspaceIntent
    object BackDockBrowser : ArWorkspaceIntent
    object ForwardDockBrowser : ArWorkspaceIntent
    object ReloadDockBrowser : ArWorkspaceIntent
    data class TimelineReceived(val timeline: ArSessionTimeline) : ArWorkspaceIntent
    data class AnswerQuestion(val key: ArInteractionKey, val answers: List<List<String>>) : ArWorkspaceIntent
    data class DecidePlan(val key: ArInteractionKey, val approved: Boolean) : ArWorkspaceIntent
    data class OpenPlanDocument(
        val request: PlanApprovalRequest,
        val subtaskIndex: Int? = null,
        val isAcceptanceReport: Boolean = false,
        val displayTitle: String = request.title,
    ) : ArWorkspaceIntent
    data class OpenOverviewPlanDocument(
        val plan: ArPlanOverviewItem,
        val subtaskIndex: Int? = null,
        val subtaskName: String? = null,
        val isAcceptanceReport: Boolean = false,
    ) : ArWorkspaceIntent
    object ClosePlanDocument : ArWorkspaceIntent
    data class InteractionStarted(val key: ArInteractionKey) : ArWorkspaceIntent
    data class InteractionFinished(val key: ArInteractionKey, val success: Boolean) : ArWorkspaceIntent
    data class PlanDocumentLoaded(val key: ArInteractionKey, val markdown: String?) : ArWorkspaceIntent

    data class OpenSettings(val tab: ArSettingsTab = ArSettingsTab.GENERAL) : ArWorkspaceIntent
    object CloseSettings : ArWorkspaceIntent
    data class SelectSettingsProvider(val providerId: String?) : ArWorkspaceIntent
    data class SelectSettingsSandboxProject(val projectId: String) : ArWorkspaceIntent
    data class ChangeSettings(val command: ArSettingsCommand) : ArWorkspaceIntent
    data class DismissNotification(val id: String) : ArWorkspaceIntent
    data class SettingsReceived(val data: ArSettingsData) : ArWorkspaceIntent
    object SettingsSaveFailed : ArWorkspaceIntent
    object LoadUsageStatistics : ArWorkspaceIntent
    data class SetWorkingDirectory(val path: String) : ArWorkspaceIntent

    // 1. 路由与视图导航
    data class NavigateTo(val route: ArScreenRoute) : ArWorkspaceIntent
    data class SwitchAppMode(val mode: ArAppMode) : ArWorkspaceIntent
    object ToggleTheme : ArWorkspaceIntent
    object ToggleLeftPane : ArWorkspaceIntent
    object ToggleRightPane : ArWorkspaceIntent

    // 2. 工作区与配置管理
    data class SelectWorkspace(val workspaceId: String) : ArWorkspaceIntent
    data class CreateWorkspace(val name: String, val directory: String) : ArWorkspaceIntent
    data class RenameWorkspace(val workspaceId: String, val name: String) : ArWorkspaceIntent
    data class DeleteWorkspace(val workspaceId: String) : ArWorkspaceIntent
    object OpenWorkspaceModal : ArWorkspaceIntent
    object CloseWorkspaceModal : ArWorkspaceIntent
    data class ChangeBranch(val branch: String) : ArWorkspaceIntent
    data class ChangeSandbox(val sandbox: String) : ArWorkspaceIntent
    data class ChangePlanApproval(val approval: String) : ArWorkspaceIntent
    data class ChangeApiKey(val apiKeyId: String?) : ArWorkspaceIntent
    data class ChangeModel(val model: String) : ArWorkspaceIntent
    data class ChangeReasoning(val reasoning: String) : ArWorkspaceIntent
    data class UpdateComposerDraft(val text: String) : ArWorkspaceIntent
    data class AddComposerAttachment(val attachment: FileAttachment) : ArWorkspaceIntent
    data class RemoveComposerAttachment(val index: Int) : ArWorkspaceIntent
    object ClearComposerAttachments : ArWorkspaceIntent
    data class InsertSkillCommand(val skillName: String) : ArWorkspaceIntent

    // 3. 会话管理
    data class SelectSession(val sessionId: String) : ArWorkspaceIntent
    data class CreateSession(val title: String = "新会话") : ArWorkspaceIntent
    data class RenameSession(val sessionId: String, val title: String) : ArWorkspaceIntent
    data class DeleteSession(val sessionId: String) : ArWorkspaceIntent
    data class OpenChat(val chatId: String) : ArWorkspaceIntent

    // 4. 消息交互
    data class SendMessage(val text: String) : ArWorkspaceIntent
    data class SubmitHomePrompt(val prompt: String) : ArWorkspaceIntent
    data class SendBoardMessage(val text: String) : ArWorkspaceIntent

    // 5. 需求看板交互
    object OpenBoard : ArWorkspaceIntent
    object CloseBoard : ArWorkspaceIntent
    data class ChangeRequirementStatus(val requirementId: String, val newStatus: ArRequirementStatus) : ArWorkspaceIntent
    data class OpenRequirementDetail(val requirement: ArRequirementItem) : ArWorkspaceIntent
    object CloseRequirementDetail : ArWorkspaceIntent
    object OpenAddTaskModal : ArWorkspaceIntent
    object CloseAddTaskModal : ArWorkspaceIntent
    data class AddNewRequirement(val title: String, val desc: String, val status: ArRequirementStatus) : ArWorkspaceIntent
    data class UpdateRequirement(val requirement: ArRequirementItem) : ArWorkspaceIntent
    data class DeleteRequirement(val requirementId: String) : ArWorkspaceIntent

    // 6. 文档中心交互
    data class OpenDocDetail(val doc: ArDocumentItem) : ArWorkspaceIntent
    object CloseDocDetail : ArWorkspaceIntent

    // 7. 会话概览手风琴与上下文压缩
    data class ToggleOverviewRow(val rowId: String) : ArWorkspaceIntent
    data class ChangeThresholdPercent(val percent: Int) : ArWorkspaceIntent
    object OpenCompactModal : ArWorkspaceIntent
    object CloseCompactModal : ArWorkspaceIntent
    object ConfirmCompact : ArWorkspaceIntent
    data class ToggleMcp(val index: Int) : ArWorkspaceIntent
    data class RemoveSkill(val index: Int) : ArWorkspaceIntent
    data class ToggleRawMessage(val seq: Int) : ArWorkspaceIntent
    data class StopBgTask(val taskId: String) : ArWorkspaceIntent
    data class CancelAgentJob(val jobId: String) : ArWorkspaceIntent

    // 8. 引导/欢迎页环境安装交互
    object OpenWelcomeModal : ArWorkspaceIntent
    object CloseWelcomeModal : ArWorkspaceIntent
    object StartInstallTools : ArWorkspaceIntent
    object CheckRuntimeEnvironment : ArWorkspaceIntent
    object SkipInstallAndProceed : ArWorkspaceIntent
    object RetryInstallTools : ArWorkspaceIntent
}

/**
 * Aero UI 单次副作用事件。
 */
sealed interface ArWorkspaceEffect {
    data class ShowToast(val message: String) : ArWorkspaceEffect
    companion object {
        const val COMPACT_DONE_KEY = "compact_done"
        const val COMPACT_SKIPPED_LOW_TOKENS_KEY = "compact_skipped_low_tokens"
        const val COMPACT_SKIPPED_TOO_FEW_KEY = "compact_skipped_too_few"
    }
}
