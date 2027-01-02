package xyz.mederi.tools

import ai.koog.agents.core.tools.ToolBase
import ai.koog.agents.core.tools.ToolRegistry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import xyz.mederi.browser.BrowserInfoTool
import xyz.mederi.browser.BrowserTaskService
import xyz.mederi.browser.BrowserTaskStatusTool
import xyz.mederi.browser.BrowserTool
import xyz.mederi.browser.OpenBrowserTool
import xyz.mederi.browser.RunBrowserTaskTool
import xyz.mederi.browser.StopBrowserTaskTool
import xyz.mederi.doccenter.ProjectDocStore
import xyz.mederi.office.OfficeTools
import xyz.mederi.domain.model.AIModel
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.plan.Notebook
import xyz.mederi.plan.PlanApprovalRequester
import xyz.mederi.plan.PlanStore
import xyz.mederi.provider.domain.model.ReasoningLevel
import xyz.mederi.shadow.ShadowRepoService
import xyz.mederi.skills.SkillManager
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.SessionStore
import xyz.mederi.tools.diff.TurnDiffTracker
import xyz.mederi.tools.subagent.SpawnAgentTool
import xyz.mederi.tools.subagent.SpawnResearcherTool
import xyz.mederi.tools.subagent.SubagentConfigManager
import xyz.mederi.tools.subagent.SubagentManager
import xyz.mederi.tools.subagent.SubagentTool
import java.util.concurrent.atomic.AtomicBoolean

object ToolFactory {

    // apply_patch 与其他文件写工具共用角色裁剪、沙盒路径边界和进程级写锁。
    val FS_TOOL_NAMES: List<ToolName> = listOf(
        ToolName.BATCH,
        ToolName.READ_FILE,
        ToolName.WRITE_FILE,
        ToolName.EDIT_FILE,
        ToolName.APPLY_PATCH,
        ToolName.LIST_DIRECTORY,
        ToolName.BASH
    )
    // get_context_remaining / new_context 未开放给 AI（AgentTools 实现保留），恢复时取消注释
    val AGENT_TOOL_NAMES: List<ToolName> = listOf(
        ToolName.UPDATE_TODO,
        ToolName.LOAD_SKILL,
        ToolName.UNLOAD_SKILL,
        // ToolName.GET_CONTEXT_REMAINING,
        // ToolName.NEW_CONTEXT,
        ToolName.ASK_USER
    )
    val PLAN_TOOL_NAMES: List<ToolName> = listOf(
        ToolName.WRITE_PLAN,
        ToolName.GENERATE_SPEC,
        ToolName.WRITE_LOG,
        ToolName.CONVERGE_PLAN,
        ToolName.VOID_PLAN,
        ToolName.QUERY_PLANS
    )
    // subagent 单一入口：封装原 spawn_agent/spawn_researcher/agent_status/stop_agent/wait_agent（action 分流）
    val SUBAGENT_TOOL_NAMES: List<ToolName> = listOf(ToolName.SUBAGENT)
    // browser 单一入口：封装原 run_browser_task/browser_task_status/stop_browser_task/browser_info（action 分流）
    val BROWSER_TASK_TOOL_NAMES: List<ToolName> = listOf(ToolName.BROWSER)
    val OFFICE_TOOL_NAMES: List<ToolName> = listOf(ToolName.OFFICE_READ, ToolName.OFFICE_WRITE)
    val VERIFY_TOOL_NAMES: List<ToolName> = listOf(ToolName.VERIFY_SUBTASK)
    val PROCESS_TOOL_NAMES: List<ToolName> = listOf(ToolName.LIST_PROCESSES, ToolName.STOP_PROCESS, ToolName.SET_TIMER)
    // web_search/web_fetch：主代理 + 研究员子代理可用（Bing 搜索 + URL 抓取，curl GET 只读）
    val WEB_TOOL_NAMES: List<ToolName> = listOf(ToolName.WEB_SEARCH, ToolName.WEB_FETCH)
    // 看板单一入口：kanban_tool（operation 分流 list/get/list_done/add/update，无 delete）
    val KANBAN_TOOL_NAMES: List<ToolName> = listOf(ToolName.KANBAN_TOOL)
    // 文档中心写入：write_document（projectId 隐式注入；研究员只读不给，无删除）
    val DOC_CENTER_TOOL_NAMES: List<ToolName> = listOf(ToolName.WRITE_DOCUMENT)
    // 影子仓库：主代理 + EXECUTOR 可用（researcher/助理纯聊天面排除）；projectId 隐式注入。
    val SHADOW_TOOL_NAMES: List<ToolName> = listOf(
        ToolName.SHADOW_STATUS,
        ToolName.SHADOW_LOG,
        ToolName.SHADOW_SHOW,
        ToolName.SHADOW_DIFF,
        ToolName.SHADOW_RESTORE,
        ToolName.SHADOW_RESET
    )
    // MCP 懒加载：目录常驻、工具 schema/连接按需，主代理 + EXECUTOR/RESEARCHER 一律挂（助理纯聊天面排除）。
    val MCP_TOOL_NAMES: List<ToolName> = listOf(ToolName.MCP_CATALOG, ToolName.MCP_CALL)
    val ALL_TOOL_NAMES: List<ToolName> = FS_TOOL_NAMES + AGENT_TOOL_NAMES + PLAN_TOOL_NAMES + VERIFY_TOOL_NAMES + SUBAGENT_TOOL_NAMES + BROWSER_TASK_TOOL_NAMES + OFFICE_TOOL_NAMES + PROCESS_TOOL_NAMES + WEB_TOOL_NAMES + KANBAN_TOOL_NAMES + DOC_CENTER_TOOL_NAMES + SHADOW_TOOL_NAMES + MCP_TOOL_NAMES

    fun build(
        executionPermissions: xyz.mederi.tools.sandbox.ExecutionPermissions? = null,
        toolNames: List<ToolName> = ALL_TOOL_NAMES,
        directories: List<String>,
        sessionId: String,
        historyStore: HistoryStore,
        eventBus: MutableSharedFlow<MederiEvent>,
        modelContextWindow: Int?,
        newContextWindowFlag: AtomicBoolean,
        diffTracker: TurnDiffTracker? = null,
        subagentManager: SubagentManager? = null,
        browserTaskService: BrowserTaskService? = null,
        aiModel: AIModel? = null,
        reasoningLevel: ReasoningLevel? = null,
        projectId: String? = null,
        questionRequester: xyz.mederi.question.QuestionRequester? = null,
        agentMode: AgentMode = AgentMode.AUTONOMOUS,
        subagentRole: SubagentRole? = null,
        /**
         * 助理会话（隐藏项目 assistant，助理模式设计 D2）：纯聊天工具面——最终只留
         * SUBAGENT + ASK_USER（无文件/命令/web/plan/verify/office/process/browser/todo/skill，
         * 无 batch 与 MCP/自定义工具）。与 subagentRole 正交（调用方保证只在 subagentRole==null 时传 true）。
         */
        isAssistantSession: Boolean = false,
        planApprovalRequester: PlanApprovalRequester? = null,
        planStore: PlanStore? = null,
        notebook: Notebook? = null,
        commandSandbox: xyz.mederi.tools.sandbox.CommandSandbox? = null,
        sessionStore: SessionStore? = null,
        /** MCP 懒加载后端（每 turn 一个实例，持按服务名缓存的按需连接）；null 时工具仍注册但如实报错。 */
        mcpLazyTools: McpLazyTools? = null,
        agentsDiscovery: AgentsSubtreeDiscovery? = null,
        apiKeyId: String? = null,
        /** 执行器子代理的文件写入回调（SubagentRunnerImpl 挂，收集 touched files）。 */
        onFileTouched: ((String) -> Unit)? = null,
        subagentConfigManager: SubagentConfigManager? = null,
        /** 自定义工具（CustomToolRegistry.buildAll() 收集）：旁路合并，不参与 toolNames 裁剪。 */
        customTools: List<ToolBase<*, *>> = emptyList(),
        skills: SkillManager? = null,
        backgroundTaskManager: xyz.mederi.tools.background.BackgroundTaskManager? = null,
        /** RF-07/R11: 工作区执行租约管理器，透传给 ShellTools 供后台命令持有进程生命周期租约。 */
        leaseManager: xyz.mederi.workspace.WorkspaceLeaseManager? = null,
        /** 需求看板 Manager（项目级 requirement/bug，含修订门禁）。null = kanban_tool 不注册。 */
        requirementManager: xyz.mederi.kanban.RequirementManager? = null,
        /** 影子仓库服务（零拷贝 turn 快照）。null = shadow_* 工具不注册。 */
        shadowRepoService: ShadowRepoService? = null,
        /** 文档中心 Store（项目 docs/ 目录即真理源）。null = write_document 不注册。 */
        projectDocStore: ProjectDocStore? = null,
        /** OPEN 事件落到的用户可见会话 ID（子代理触发时=父会话）；默认回落 [sessionId]。 */
        browserOpenDisplaySessionId: String? = null,
    ): ToolRegistry {
        val fsTools = FileSystemTools(directories, diffTracker, agentsDiscovery, onFileTouched, executionPermissions)
        val shellTools = ShellTools(directories, commandSandbox, backgroundTaskManager, sessionId, executionPermissions, leaseManager = leaseManager)
        val agentTools = AgentTools(sessionId, historyStore, sessionStore, eventBus, modelContextWindow, newContextWindowFlag, questionRequester, skills)

        // 主代理：全量工具（Triage Flow——是否建计划由 AI 判断，无代码门禁）。子代理按角色裁剪：
        // - EXECUTOR：执行计划内子任务——全量写/执行工具，但无 plan/spawn/verify/ask_user。
        // - RESEARCHER：只读调研——read_file/list_directory + web_search/web_fetch（无写、无命令、无计划工具）。
        val isSubagent = subagentRole != null
        val isResearcher = subagentRole == SubagentRole.RESEARCHER
        val canWrite = !isResearcher
        val canExecute = !isResearcher
        // 主代理计划能力仍需 planStore + planApprovalRequester + notebook。
        // 纯内存模式（planStore == null）仍保留计划工具面，但换成只返回诚实错误的替身，
        // 让模型/调用方明确知道"无项目数据根，计划不可用"，而不是静默缺工具或假成功。
        val planCapabilityRequested = !isSubagent && planApprovalRequester != null
        val canPlan = planCapabilityRequested && planStore != null && notebook != null
        val canSpawn = !isSubagent && subagentManager != null && aiModel != null && reasoningLevel != null && projectId != null
        val canAskUser = !isSubagent && questionRequester != null
        // todo 工具仅主代理：子代理的进度单是 spec 清单，不养第二份进度
        val canTodo = !isSubagent && sessionStore != null
        // skill 激活/卸载：主代理 + 执行器可用（执行器按需激活领域 skill；
        // 依赖 sessionStore 持久化 activeSkills + skills SkillManager）
        val canManageSkills = sessionStore != null && skills != null
        // 看板工具：仅主代理（EXECUTOR/RESEARCHER 子代理不用；助理会话纯聊天面排除）。
        // projectId 隐式注入（不向 AI 暴露），故需非 null。
        val canKanban = !isSubagent && !isAssistantSession && projectId != null && requirementManager != null
        // 只读项目计划查询：主工作代理（助理纯聊天面由 assistantKeep 统一裁掉）。
        // 不依赖审批请求器/notebook——查历史本身无副作用，内存模式仍注册替身返回诚实错误。
        val canQueryPlans = !isSubagent && !isAssistantSession
        // 影子仓库：主代理 + EXECUTOR 可用；RESEARCHER 与助理纯聊天面排除。
        // projectId/directories 从会话隐式注入，故 require projectId != null。
        val canShadow = shadowRepoService != null && !isResearcher && !isAssistantSession &&
            (subagentRole == SubagentRole.EXECUTOR || !isSubagent) && projectId != null
        // write_document：主代理 + 执行器可用；研究员只读不给；需 projectId 与 docs 存储齐备。
        val canWriteDocument = projectDocStore != null && !isResearcher && !isAssistantSession && projectId != null

        // 文件系统工具
        val fsToolMap = mutableMapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
            ToolName.READ_FILE to { fsTools.ReadFileTool() },
            ToolName.LIST_DIRECTORY to { fsTools.ListDirectoryTool() }
        )
        if (canWrite) {
            // 文件写操作由路径白名单和写锁约束，统一追踪 diff。
            fsToolMap[ToolName.WRITE_FILE] = { fsTools.WriteFileTool() }
            fsToolMap[ToolName.EDIT_FILE] = { fsTools.EditFileTool() }
            fsToolMap[ToolName.APPLY_PATCH] = { fsTools.ApplyPatchTool() }
        }
        if (canExecute) {
            // 非破坏命令自由执行；OS 沙箱（macOS Seatbelt / Linux bwrap）锁写白名单
            fsToolMap[ToolName.BASH] = { shellTools.BashTool() }
        }
        // web_search / web_fetch：主代理 + 研究员子代理（curl GET 只读网络搜索/抓取，复用 ShellTools.runCommand）
        if (isResearcher || !isSubagent) {
            fsToolMap[ToolName.WEB_SEARCH] = { shellTools.WebSearchTool() }
            fsToolMap[ToolName.WEB_FETCH] = { shellTools.WebFetchTool() }
        }

        // 进程管理：只对能执行命令的角色开放（主代理 + EXECUTOR）。
        // 宿主侧按 ProcessRegistry 回收 mederi 自己启动的进程组（沙箱内无法互杀，见 sandbox-plan.md）
        val processTools = ProcessTools()
        val processToolMap = if (canExecute) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.LIST_PROCESSES to { processTools.ListProcessesTool() },
                ToolName.STOP_PROCESS to { processTools.StopProcessTool() }
            )
        } else emptyMap()

        // 后台任务工具：set_timer（依赖 BackgroundTaskManager，未注入时不注册）
        val backgroundTaskTools = backgroundTaskManager?.let { xyz.mederi.tools.background.BackgroundTaskTools(it, sessionId) }
        val backgroundToolMap = if (canExecute && backgroundTaskTools != null) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.SET_TIMER to { backgroundTaskTools.SetTimerTool() }
            )
        } else emptyMap()

        val agentToolMap = if (canTodo) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.UPDATE_TODO to { agentTools.UpdateTodoTool() }
            )
        } else {
            // 未开放给 AI：AgentTools 实现保留，恢复时取消注释
            // ToolName.GET_CONTEXT_REMAINING to { agentTools.GetContextRemainingTool() },
            // ToolName.NEW_CONTEXT to { agentTools.NewContextWindowTool() },
            emptyMap()
        }

        val skillToolMap = if (canManageSkills) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.LOAD_SKILL to { agentTools.LoadSkillTool() },
                ToolName.UNLOAD_SKILL to { agentTools.UnloadSkillTool() }
            )
        } else {
            emptyMap()
        }

        val askUserToolMap = if (canAskUser) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.ASK_USER to { agentTools.AskUserTool() }
            )
        } else emptyMap()

        // write_plan 的 kanbanCardId 由真实 RequirementManager 校验；无看板能力时 PlanTools 默认拒绝绑定。
        val planTools = if (canPlan) {
            PlanTools(
                sessionId, agentMode, planStore!!, planApprovalRequester, notebook!!, eventBus,
                cardExists = { cardId -> requirementManager?.getDetail(cardId) != null },
                sessionStore = sessionStore,
            )
        } else null
        val planToolMap = when {
            planTools != null -> {
                mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                    ToolName.WRITE_PLAN to { planTools.WritePlanTool() },
                    ToolName.GENERATE_SPEC to { planTools.GenerateSpecTool() },
                    ToolName.WRITE_LOG to { planTools.WriteLogTool() },
                    ToolName.CONVERGE_PLAN to { planTools.ConvergePlanTool() },
                    ToolName.VOID_PLAN to { planTools.VoidPlanTool() }
                )
            }
            // 存储不可用但角色本应有计划能力：保留工具名/schema，执行一律返回错误结果。
            planCapabilityRequested -> unavailablePlanToolMap()
            else -> emptyMap()
        }
        val queryPlansToolMap = when {
            !canQueryPlans -> emptyMap()
            planStore != null && projectId != null -> mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.QUERY_PLANS to { QueryPlansTool(projectId!!, planStore!!) }
            )
            else -> mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.QUERY_PLANS to { UnavailableQueryPlansTool() }
            )
        }

        val verifyTools = if (canPlan) {
            VerifyTools(sessionId, planStore!!, eventBus, shellTools)
        } else null
        val verifyToolMap = when {
            verifyTools != null -> mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.VERIFY_SUBTASK to { verifyTools.VerifySubtaskTool() }
            )
            planCapabilityRequested -> unavailableVerifyToolMap()
            else -> emptyMap()
        }

        val subagentToolMap = if (canSpawn) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.SUBAGENT to {
                    val mgr = subagentManager!!
                    SubagentTool(
                        spawnExecutor = SpawnAgentTool(
                            mgr, directories, aiModel!!, reasoningLevel!!, projectId!!,
                            sessionId, planStore, eventBus, apiKeyId, sessionStore,
                            subagentConfigManager = subagentConfigManager
                        ),
                        spawnResearcher = SpawnResearcherTool(
                            mgr, directories, aiModel!!, reasoningLevel!!, projectId!!,
                            sessionId, apiKeyId, sessionStore,
                            subagentConfigManager = subagentConfigManager,
                            planStore = planStore
                        ),
                        manager = mgr,
                        parentSessionId = sessionId,
                    )
                }
            )
        } else emptyMap()

        // 浏览器工具：主代理 + EXECUTOR（EXECUTOR 仅 OPEN，自动化轨道不可用）；RESEARCHER/助理排除。
        val browserTaskToolMap =
            if ((subagentRole == SubagentRole.EXECUTOR || !isSubagent) && !isAssistantSession && browserTaskService != null) {
                mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                    ToolName.BROWSER to {
                        val svc = browserTaskService!!
                        val isExecutor = subagentRole == SubagentRole.EXECUTOR
                        val taskDepsReady = aiModel != null && reasoningLevel != null && projectId != null &&
                            svc.availableBrowsers().isNotEmpty()
                        BrowserTool(
                            open = OpenBrowserTool(eventBus, browserOpenDisplaySessionId ?: sessionId),
                            run = if (taskDepsReady) RunBrowserTaskTool(svc, aiModel!!, reasoningLevel!!, projectId!!, sessionId, apiKeyId) else null,
                            status = if (taskDepsReady) BrowserTaskStatusTool(svc) else null,
                            stop = if (taskDepsReady) StopBrowserTaskTool(svc) else null,
                            info = if (taskDepsReady) BrowserInfoTool(svc, sessionId) else null,
                            allowTaskActions = !isExecutor,
                            service = svc,
                        )
                    }
                )
            } else emptyMap()

        // Office 文档工具（主代理 + EXECUTOR 可用，RESEARCHER 只读）
        val officeTools = OfficeTools(directories, executionPermissions)
        val officeToolMap = if (canWrite) {
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.OFFICE_READ to { officeTools.OfficeReadTool() },
                ToolName.OFFICE_WRITE to { officeTools.OfficeWriteTool() }
            )
        } else if (!isResearcher) {
            // EXECUTOR 可读不可写？实际上 EXECUTOR canWrite=true。此处保守留空。
            mapOf<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>>(
                ToolName.OFFICE_READ to { officeTools.OfficeReadTool() }
            )
        } else {
            emptyMap()
        }

        // 看板工具：projectId 从当前 session 隐式注入（build 的 projectId 参数），无 delete 操作
        val kanbanToolMap = if (canKanban) {
            val kanbanTools = KanbanTools(projectId!!, requirementManager!!)
            mapOf(ToolName.KANBAN_TOOL to { kanbanTools.KanbanTool() })
        } else emptyMap()

        // 文档中心写入：projectId 隐式注入，修订说明必填由 Store + 工具双层门禁。
        val docCenterToolMap = if (canWriteDocument) {
            val docCenterTools = DocCenterTools(projectId!!, projectDocStore!!)
            mapOf(ToolName.WRITE_DOCUMENT to { docCenterTools.WriteDocumentTool() })
        } else emptyMap()

        // 影子仓库工具：查询/回滚按项目目录执行，projectId 不向模型暴露。
        val shadowToolMap = if (canShadow) {
            val shadowTools = ShadowTools(shadowRepoService!!, projectId!!, directories)
            mapOf(
                ToolName.SHADOW_STATUS to { shadowTools.StatusTool() },
                ToolName.SHADOW_LOG to { shadowTools.LogTool() },
                ToolName.SHADOW_SHOW to { shadowTools.ShowTool() },
                ToolName.SHADOW_DIFF to { shadowTools.DiffTool() },
                ToolName.SHADOW_RESTORE to { shadowTools.RestoreTool() },
                ToolName.SHADOW_RESET to { shadowTools.ResetTool() }
            )
        } else emptyMap()

        // MCP 懒加载面：所有工作角色（主代理/EXECUTOR/RESEARCHER）都挂；助理主代理纯聊天面排除。
        // 所有工作角色统一挂懒加载工具，MCP schema 不再整包并入注册表。
        val mcpBackend = mcpLazyTools ?: McpLazyTools(null)
        val mcpToolMap: Map<ToolName, () -> ai.koog.agents.core.tools.ToolBase<*, *>> = if (isAssistantSession) {
            emptyMap()
        } else {
            mapOf(
                ToolName.MCP_CATALOG to { McpLazyTools.McpCatalogTool(mcpBackend) },
                ToolName.MCP_CALL to { McpLazyTools.McpCallTool(mcpBackend) },
            )
        }

        val allAvailableMaps = fsToolMap + agentToolMap + skillToolMap + askUserToolMap + planToolMap + queryPlansToolMap + verifyToolMap + subagentToolMap + browserTaskToolMap + officeToolMap + processToolMap + backgroundToolMap + kanbanToolMap + docCenterToolMap + shadowToolMap + mcpToolMap
        val requested = if (toolNames.isEmpty()) allAvailableMaps.keys.toList() else toolNames

        // 批量入口只包装本角色、本次 toolNames 实际开放的成员，不能借此扩大权限。
        val batchOperations = mutableMapOf<String, suspend (JsonObject) -> String>()
        if (ToolName.READ_FILE in requested) {
            batchOperations[ToolName.READ_FILE.value] = { parameters ->
                boundedToolResult(fsTools.ReadFileTool().execute(Json.decodeFromJsonElement<FileSystemTools.ReadFileArgs>(parameters)))
            }
        }
        if (ToolName.LIST_DIRECTORY in requested) {
            batchOperations[ToolName.LIST_DIRECTORY.value] = { parameters ->
                boundedToolResult(fsTools.ListDirectoryTool().execute(Json.decodeFromJsonElement<FileSystemTools.ListDirectoryArgs>(parameters)))
            }
        }
        if (canExecute && ToolName.BASH in requested) {
            batchOperations[ToolName.BASH.value] = { parameters ->
                val args = Json.decodeFromJsonElement<ShellTools.BashArgs>(parameters)
                require(!args.background) { "batch requires foreground commands; use bash separately for background work" }
                boundedToolResult(shellTools.BashTool().execute(args))
            }
        }

        // 助理会话（助理模式 D2）：纯聊天工具面——只留 SUBAGENT + ASK_USER。
        // 对既有角色零影响：isAssistantSession=false 时以下判定全部退化为原逻辑。
        val assistantKeep: (ToolName) -> Boolean = { toolName ->
            !isAssistantSession || toolName == ToolName.SUBAGENT || toolName == ToolName.ASK_USER
        }

        val built = ToolRegistry {
            requested.forEach { toolName ->
                if (!assistantKeep(toolName)) return@forEach
                allAvailableMaps[toolName]?.let { tool(it()) }
            }
            if (!isAssistantSession && (toolNames.isEmpty() || ToolName.BATCH in requested) && batchOperations.isNotEmpty()) {
                tool(BatchTool(batchOperations))
            }
        }

        // 自定义工具（CustomToolRegistry）旁路合并，不参与 toolNames 裁剪；MCP 已改为内置懒加载工具。
        // 助理会话是纯聊天面——不合并任何外部工具（无 web/文件/命令能力）。
        val externalTools = if (isAssistantSession) emptyList() else customTools
        return if (externalTools.isEmpty()) {
            built
        } else {
            built + ToolRegistry { externalTools.forEach { tool(it) } }
        }
    }
}
