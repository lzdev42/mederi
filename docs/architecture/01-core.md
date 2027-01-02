# 01 · core 模块（领域核心，:core，当前仅 JVM 目标）

> 路径约定：`…/` = `core/src/commonMain/kotlin/xyz/mederi/`。
> 注意：`model/`、`koog/` 等目录下文件的 `package` 声明可能是 `xyz.mederi.domain.model`、`xyz.mederi.infrastructure.koog` 等，与目录名不完全一致——以文件内 package 为准。

## 1. DI 装配（`…/Mederi.kt`）

`Mederi` 私有构造，3 个工厂入口：`local(config: String)`、`backend(historyStore, sessionStore, apiKeyStore, providerStore, projectStore)`、`create(block: MederiConfig.() -> Unit)`（前两者最终都调 create）。

**create() 装配顺序**：

1. `MederiConfig().apply(block)` → configDir 展开 `~`；`MederiHttpClientFactory.userAgent = config.userAgent`（出站 HTTP 身份头统一注入）。**config.db 先行**：先建 configRoot 并打开 config.db driver（`MederiPaths.configDatabaseFile`，`MederiConfigDatabase.Schema.create`），才能解析存在其中的工作目录键。
2. 工作目录解析：`config.workingDirectory`（显式覆盖）> config.db `settings` 的 `app.workingDirectory` > `<user.home>/Mederi`（`MederiPaths.defaultWorkingRoot()`，产品名经 `MederiIdentity` 派生）。键原本未设置时自动落位：建目录 + 写回 settings。随后构造 `MederiPaths(configRoot, workingRoot)`，`ensureDirectories()` 建 configRoot 与全部 core 自管槽位（data/skills/auth/debug/plan-evidence/projects/worktrees/workspace-snapshots），**不建应用层 browser/mermaid 槽位**；`DebugLog.logDirectory = paths.debugDir` 单点注入诊断落盘。纯内存模式（无 configDir）paths 为 null，不注入落盘目录。
3. `handleLegacyFiles(paths, config.configMigrationRequester)`——检测 JSON 时代遗留文件（`config/providers/`、`config/projects.json`、`config/mcp-servers.json`、`config/providers.json`、`data/mederi.db(-wal/-shm)`），**必须经用户批准才删**；无审批器只打日志保留。
4. data.db：`createDriver(paths.dataDatabaseFile)` = `JdbcSqliteDriver`（WAL + foreign_keys + busy_timeout=5000 跨进程兜底），经 `MederiDataDatabase.Schema.create` + `migrateDataDb` 版本迁移建表；**driver 随后收口进 `DatabaseManager`（B）**——所有 data.db 写操作经其单写队列串行（进程内写竞争在构造上消失，SQLITE_BUSY 根治），`drainAndClose` 供关闭路径排干，`Mederi.dataDatabaseManager` 暴露给 AiCore 层关闭钩子。config.db 低频写保留独立 store（仅共享 busy_timeout）。**约定：一个 data.db 一个写进程**（desktop 与独立 server 双进程同指一个 data.db 时各持独立写队列，靠 busy_timeout 兜底，不做自动协调）。
5. Store 选择（优先级：**显式注入 > Sqlite(经 B) > InMemory**）：
   - config.db 侧：`apiKeyStore` / `providerStore` / `projectStore` / `mcpServerStore` / `settingsStore`
   - data.db 侧：`historyStore` / `sessionStore` / `diffStore`
6. `ModelCatalog()`（内存索引，需外部调 `start()`）。
7. Manager 装配：`ProviderManagerImpl(providerStore, apiKeyStore)`；`ProjectManagerImpl(projectStore, sessionStore, historyStore, diffStore, settingsStore?)`（settingsStore 供隐藏助理项目惰性读工作目录，见 §3.2；创建项目不再建 `.mederi/plans`）；`McpServerManagerImpl(mcpServerStore, mcpConnector)`；`McpMarketManagerImpl(OfficialRegistrySource())`；`SkillManagerImpl(settingsStore, defaultSkillsRoot=<workingRoot>/skills)`（根目录每次现读 settings `app.workingDirectory` 动态解析、切工作目录立即跟随；兜底参数仅当该键未设置时生效；须先于 SessionManager 构造就绪——系统提示词注入依赖它）；`SubagentConfigManager(settingsStore, providerManager, sessionStore)`（见 §3.5）；`SessionManagerImpl(..., projectsDir=paths.projectsDir)`（项目计划根经 SessionManagerImpl→TurnExecutor→PlanStore 下沉，UI 链 MederiAiCore 取同一 `paths.projectPlansRoot(session.projectId)`）；`WorkspaceManager(..., worktreesRoot=paths.worktreesDir, snapshotsRoot=paths.workspaceSnapshotsDir)`；`ChatGptOAuthManager(paths.authDir)`；`McpConnector(mcpServerStore)`（引擎，manager 与 TurnExecutor 共享）。
8. API 装配：`ProviderApiImpl(providerManager, modelCatalog)`、`ModelApiImpl(providerManager)`、`ProjectApiImpl(projectManager)`、`SessionApiImpl(sessionManager)`、`SandboxApiImpl(sandboxManager)`、`McpServerApiImpl(mcpServerManager)`、`McpMarketApiImpl(mcpMarketManager)`、`SkillApiImpl(skillManager)`、`SubagentConfigApiImpl(subagentConfigManager)`、`WorkspaceApiImpl(workspaceManager)`。

`Mederi` 公开成员：`paths: MederiPaths?`（双根注册表，纯内存模式为 null）、`sandbox: SandboxApi`、`sandboxManager: SandboxManager`、`historyStore: HistoryStore?`、`providers: ProviderApi`、`projects: ProjectApi`、`providerManager`、`projectManager`、`sessionManager`、`sessions: SessionApi`、`models: ModelApi`、`mcpMarket: McpMarketApi`、`mcpServers: McpServerApi`、`skills: SkillApi`、`subagentConfigs: SubagentConfigApi`、`modelCatalog: ModelCatalog`、`workspaces: WorkspaceApi`、`workspaceManager: WorkspaceManager`、`kanban: RequirementManager?`（data.db 项目级需求看板 Manager，纯内存模式为 null，见 §3.7）、`documentStore: DocumentStore?`、`documentFileStore: DocumentFileStore?`、`projectDocStore: ProjectDocStore?`（后三者 data.db / docs/ 齐备时装配，纯内存为 null）。

### config 包

- `MederiConfig`（`…/config/MederiConfig.kt`）：可注入容器。`configDir: String?`（config.db 所在配置根）、`workingDirectory: String?`（软件工作目录显式覆盖，优先级最高）、`configMigrationRequester: ConfigMigrationRequester?`、`providerStore/projectStore/historyStore/apiKeyStore/sessionStore/diffStore/mcpServerStore/settingsStore`（全部可空 = 默认推导链生效）、`userAgent: String`（出站 HTTP User-Agent，装配层注入，默认 `Mederi/dev`）。
- `MederiPaths`（`…/config/MederiPaths.kt`）：双根路径注册表 `MederiPaths(configRoot: File, workingRoot: File)`。configRoot 槽位 = `configDatabaseFile = configRoot/config.db`（静态入口 `configDatabaseFile(configRoot)` 供先行开库）；workingRoot core 自管槽位 = `dataDir/data.db`、`skillsDir`、`authDir`、`debugDir`、`planEvidenceDir`、`projectsDir`、`worktreesDir`、`workspaceSnapshotsDir`（`ensureDirectories()` 创建）；应用层槽位 = `browserDir`、`mermaidCacheDir`（= `<workingRoot>/cache/mermaid`，仅路径值，core 永不创建/写入，由宿主自理）。计划唯一落盘根 = `projectsDir/projectId/`（其下 plans / plans-done / plans-voided），由 `projectPlansRoot(projectId)` 统一解析，执行链与 UI 链共用；plan-evidence 双写已退役。`ensureCoreDirectories()` 只建 core 骨架（切换工作目录用）。`defaultWorkingRoot()` = `<user.home>/Mederi`。`Mederi.paths: MederiPaths?` 对外可读（纯内存模式为 null）。**注册名常量（core 其余代码的唯一分配点）**：`DEBUG_DIR_NAME = "debug"` / `PLAN_EVIDENCE_DIR_NAME = "plan-evidence"` / `PROJECTS_DIR_NAME = "projects"` / `WORKSPACE_SNAPSHOTS_DIR_NAME = "workspace-snapshots"` / `DOC_CENTER_DIR_NAME = "docs"`（新增子目录名先在此登记，不得散拼字面量）。**文档中心根**：`projectDocCenterRoot(projectId)` / 静态 `projectDocCenterRoot(projectsDir, projectId)` = `<projectsDir>/<projectId>/docs`（与 artifact 的 `projectDocumentsRoot` 并存）；`plans` 分类由 `plans/` 注册表投影，不在 docs 物理目录。**守卫测试**：`MederiPathsGuardTest`（`core/src/jvmTest/kotlin/xyz/mederi/config/MederiPathsGuardTest.kt`）扫描 core 生产源码（commonMain + jvmMain），拦截带引号的注册目录名字面量散拼（`MederiPaths.kt` 自身与 `exemptedOccurrences` 非路径用途豁免清单除外），命中或豁免条目失效即失败，观测落 `core/build/paths-guard-observations.json`；两权分离硬规矩见 AGENTS.md §5.7。
- `MederiIdentity`（`…/config/MederiIdentity.kt`，2026-11）：产品名唯一真理源——`PRODUCT_NAME = "mederi"`（改名唯一改动点），派生 `displayName`（"Mederi"，标签/User-Agent 用）、`projectWorkdirName`（".mederi"，项目内工作目录，全部工作产物必须落其下）、`homeConfigRootName`（"~/.mederi" 配置根）、`configDirEnvVar`（MEDERI_CONFIG_DIR）。core/app/shared/server 生产源码中的产品名字面量（目录名、`.mederi-patch-`/`.mederi-write-` 临时前缀、mederi.db、mederi-worktrees、线程名/策略名/clientName、User-Agent 等 ~70 处）已全部改为派生引用，值逐字节不变。app/shared commonMain 无法依赖 core：镜像常量 `xyz.mederi.util.MederiProductNames` + jvmTest 契约测试逐字节锁定一致（PromptComposer 镜像模式）；core jvmTest `MederiIdentityGuardTest` 扫描 main sources 拦截 `".mederi`/`"~/.mederi`/`"mederi`/`"Mederi` 前缀字面量回归（MederiIdentity.kt 与 4 条类名自引用豁免，豁免条目失效即失败）。用户可见 UI 品牌文案（i18n strings.xml）与 mock 示例数据不在派生范围。
- `ConfigMigrationRequester`（接口，`…/config/ConfigMigrationRequester.kt`）：`suspend fun requestDeletion(legacyFiles: List<String>): Boolean`。
- 根目录杂项：`GreetingUtil.kt`（`…/GreetingUtil.kt`）：`sayHello(to): String` 问候示例工具（无任何业务依赖）。

## 2. 领域模型（`…/model/`，package 实为 `xyz.mederi.domain.model`）

### 2.1 类图（模型关系）

```mermaid
classDiagram
    class Project { +id +name +directory +createdAt +updatedAt }
    class Session {
        +id +projectId +title +status: SessionStatus
        +agentMode: AgentMode
        +aiModel: AIModel? +reasoningLevel: ReasoningLevel? +apiKeyId: String?
        +draftText: String?
        +subagentConfigs: Map~SubagentRole, SubagentModelConfig~
        +subagentMaxConcurrent: Int?
        +env: Map +todos: List~TodoItem~ +createdAt +updatedAt
    }
    class AIModel {
        +id +providerModelId +name
        +supportsReasoning +reasoningLevel +reasoningLevels
        +contextWindow +maxTokens +supportsImages +supportsImagesOverride
        +origin: ModelOrigin +isEnabled
        +inputPricePerMillion +outputPricePerMillion
    }
    class Message {
        +id? +sessionId +role: MessageRole
        +parts: List~MessagePart~ +status: MessageStatus
        +createdAt +finishReason
        +totalTokens +inputTokens +outputTokens +cachedTokens +cacheWriteTokens +providerEndpoint +providerModelId +modelRequestCompleted +apiKeyId
        +providerId +modelId +modelName +reasoningLevel +agentMode +projectId +durationMs
        +turnDiffSummary?: TurnDiffSummary  % 最后一条 assistant 消息携带本 turn 文件变更摘要
    }
    class MessagePart {
        <<sealed>>
        Text / Image / File
        ToolCall / ToolResult / Reasoning
    }
    class TodoItem { +content +status: TodoStatus +detail: TodoDetail? }
    class TodoDetail { +background? +requirement? +approach? +scope? +done? +notes? +attempts? }
    class Plan {
        +id +title +summary +sessionId
        +kanbanCardId: String?  % KD0 绑定看板卡（一卡多计划；旧 plan.json 解码为 null）
        +background +problemAnalysis +approach +expectedOutcome +testMethod +keyDecisions +changes +risks +successCriteria
        +userReviewRequired: List~String~（停用） +openQuestions: List~String~ +researchNotes: String
        +architecture(Mermaid) +subtasks: List~Subtask~
        +baselines: Map~String, BaselineRecord~
        +status: PlanStatus +agentMode +version: Int（同 ID 修订递增）
    }
    class Subtask {
        +index +name +status +planDetail(brief恒不变)
        +spec(generate_spec写入) +specChanges: List~SpecChange~
        +targetFiles +decisions
        +verification(LEGACY 只读) +cases: List~ContractCase~ +check: CheckSpec? +verificationResult?
        +acceptanceRuns: List~AcceptanceRun~ +dependsOn +parallelizable
        +executorTouchedFiles: List~String~ +executorProgress?
    }
    class SpecChange { +oldSpec? +newSpec +reason +timestamp }
    class TurnDiff { +sessionId +messageId? +changes: List~FileChange~ +unifiedDiff +createdAt }
    class MederiEvent { +type: EventType +sessionId +messageId? +payload +timestamp }

    Project "1" --> "*" Session : projectId
    Session --> AIModel : aiModel(JSON)
    Session "1" --> "*" TodoItem
    Message "1" --> "*" MessagePart
    Plan "1" --> "*" Subtask
    Subtask --> SpecChange : specChanges(append-only)
    TurnDiff "1" --> "*" FileChange
```

### 2.2 枚举一览

| 枚举 | 值 | 语义 |
|---|---|---|
| `SessionStatus` | `IDLE, RUNNING, ERROR` | 会话运行状态 |
| `MessageRole` | `SYSTEM, USER, ASSISTANT, SUMMARY` | SUMMARY=压缩标记消息（UI 可见，prompt 压缩节点） |
| `MessageStatus` | `PROCESSING, COMPLETED, ERROR` | 消息状态 |
| `AgentMode` | `APPROVAL, AUTONOMOUS` | 工具集完全一致，唯一区别=计划批准者 |
| `SubagentRole` | `EXECUTOR, RESEARCHER, BROWSER_OPERATOR, BROWSER_BRAIN` | EXECUTOR=执行型（全量文件/命令工具，无 plan/spawn/verify/converge/ask_user/todo；只读调研另走 RESEARCHER；MCP 走懒加载工具面）；RESEARCHER=只读调研（read_file/list_directory + web_search/web_fetch，无写/命令/计划工具）；**BROWSER_OPERATOR/BROWSER_BRAIN=浏览器操作配置专属角色（2026-09-23）**：仅用于设置页为其配独立模型/推理档，BrowserTaskManager 后台派发时按角色解析；实际执行走 BrowserTaskManager 后台，不经 turn 子代理路径（`SystemPrompts.forSubagent` 对这两角色抛 IllegalStateException）。**WORKER 已于 2026-12 v1 重构删除**（不再有任务级主 agent 化身角色与 SPAWN_WORKER 派发）；工具面与状态段注入范围改由装配点按角色直接判定，见 §13 状态注入矩阵。 |
| `AgentCapabilities`（**已删除**） | — | 中心化布尔能力表（`inheritMcp`/`injectSkillCatalog`）已退役删除；MCP 改为目录常驻 + 工具/连接懒加载（`tools/McpLazyTools`），skills 目录清单对全部工作角色常驻、助理纯聊天面排除，判定逻辑收敛在 `SystemPrompts.withSkillsForRole` / `mcpCatalogSuffix` 与 ToolFactory 角色裁剪，不再有中心表。 |
| `ModelOrigin` | `FETCHED, MANUAL` | FETCHED=端点拉取；MANUAL=手动添加；两者均允许用户编辑 |
| `TodoStatus` | `PENDING, IN_PROGRESS, COMPLETED, CANCELLED, FAILED`（wire 小写；update_todo 允许 FAILED 状态用于纠错 todo 模式：当任务无法按计划完成时标记 FAILED，随后新建纠错 todo 继续推进） | |
| `PlanStatus` | `PENDING_APPROVAL, APPROVED, IN_PROGRESS, COMPLETED, VOIDED` | VOIDED = 作废（voidActivePlans，双文件移入 plans-voided/）；终态 = COMPLETED 或 VOIDED。**作废留痕（2026-12-12）**：Plan.voidedAt/voidReason 随作废写入 plan.json（新建取代点名新计划 id、approveDraft 取代点名批准计划、跨 turn 拒绝点名用户拒绝；旧 plan.json 解码为 null 不造默认值）——「何时、被什么作废」永久可查。**对标量作废（2026-12-30）**：`PlanStore.voidPlanById(planId, reason)` 供 `void_plan` 工具逐计划作废（非终态校验 + updatePlan 置 VOIDED/voidedAt/voidReason + 移入 plans-voided/，终态或不存在返回 null） |
| `VoidRequestStatus` | `PENDING, APPROVED, REJECTED`（可空） | APPROVAL 模式下 `void_plan` 挂起请求的显式状态（2026-12-30）：`Plan.voidRequestStatus` 带默认值 null（旧 plan.json 解码兼容）；`Plan.hasPendingVoidRequest` 是「当前是否待批作废请求」的**唯一口径**（= PENDING）。三处落状态：PlanTools APPROVAL 分支挂起写 PENDING（同一次 updatePlan）、`voidPlanById` 作废成功写 APPROVED、`TurnExecutor.resolveVoidRequest(approved=false)` 写 REJECTED 并清 voidReason（计划 status 不变）。AUTONOMOUS 作废与批量/手工作废不写 APPROVED（它们不是作废请求的结果）。「已失效」不落盘——由上游按「status 仍是 PENDING 但计划已不在待批集合」判出 |
| `SubtaskStatus` | `PENDING, IN_PROGRESS, COMPLETED, FAILED, REMEDIATED` | REMEDIATED = 被补救子任务覆盖的 FAILED（2026-12）：verify PASS 时在 updatePlan 原子块内把 `remediates` 指向的 FAILED 子任务置 REMEDIATED（幂等、保留 verificationResult 留痕），`isAllCompleted` 视其为已闭环，修复「FAILED 子任务令计划永不归档」缺陷 |
| `VerifyStatus` | `PASS, PARTIAL, FAIL` | |
| `RootCause` | `IMPLEMENTATION, PLAN` | verify 根因轴（2026-09-24，替代旧现象轴）：IMPLEMENTATION = spec 说得清楚、执行没做到 → 按原 cases 修实现后重试（`converge_plan` 可直接追加补救子任务——契约计划与 legacy 均开放，2026-12-09）；PLAN = 实现照 spec 做到、计划本身（用例/预期/取证命令逻辑）站不住 → `write_plan` 提交新版 I/O 契约 / `generate_spec` reason= 改 spec。判定顺序硬性：先核实现、实现无误再核计划 |
| `ProjectContextType` | `GREENFIELD, BROWNFIELD` | |
| `FileChangeStatus` | `ADDED, MODIFIED, DELETED` | diff 用 |
| `ProviderType` | `OPENAI_CHAT, OPENAI_RESPONSES, GOOGLE` | |
| `ProviderAuthentication` | `API_KEY, CHATGPT_OAUTH` | 认证方式与协议独立；旧 Provider payload 缺失时为 API_KEY |
| `ReasoningLevel` | `NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX` | |
| `ToolName` | `READ_FILE, WRITE_FILE, EDIT_FILE, LIST_DIRECTORY, APPLY_PATCH, BASH, WEB_SEARCH, WEB_FETCH, UPDATE_TODO, ASK_USER, GET_CONTEXT_REMAINING, NEW_CONTEXT, WRITE_PLAN, GENERATE_SPEC, WRITE_LOG, CONVERGE_PLAN, QUERY_PLANS, **VOID_PLAN**（2026-12-30：作废非终态计划；AUTONOMOUS 立即生效留痕、APPROVAL 挂起待批）, VERIFY_SUBTASK, SUBAGENT, SPAWN_AGENT, SPAWN_RESEARCHER, AGENT_STATUS, STOP_AGENT, BROWSER, RUN_BROWSER_TASK, BROWSER_TASK_STATUS, STOP_BROWSER_TASK, BROWSER_INFO, OFFICE_READ, OFFICE_WRITE, LIST_PROCESSES, STOP_PROCESS, KANBAN_TOOL（2026-12 看板，operation 分流 list/get/list_done/add/update/report，无 delete）, WRITE_DOCUMENT（2026-12 文档中心写入，新建/修订，修订说明必填，无删除）, SET_TIMER, SHADOW_STATUS/SHADOW_LOG/SHADOW_SHOW/SHADOW_DIFF/SHADOW_RESTORE, MCP_CATALOG, MCP_CALL（2026-12 v1：MCP 懒加载固定工具面）` | 内置工具名称字符串枚举（`@Serializable`，wire 对应小写蛇形字符串，含 `val value: String` 与伴生 `fromValue(value)`）；`CREATE_PLAN` / `UPDATE_VERIFICATION` / `UPDATE_VERIFY` 已删 |

### 2.3 关键 data class 字段（穷尽）

- **`MessagePart`（sealed，`…/model/Message.kt`）**：
  - `Text(text)`；`Image(url, mimeType?)`；`File(path, name?, mimeType?)`
  - `ToolCall(id?, tool, args)`；`ToolResult(id?, tool, output, isError=false, status?, durationMs?, error?)`；同文件顶层常量 `EMPTY_TOOL_OUTPUT_PLACEHOLDER = "(no output)"`——工具零输出统一占位文本（对齐 opencode；部分 Responses 端点把空串 `output` 判为缺少必填参数 400）
  - `Reasoning(content: List<String>, summary?, encrypted?, id?)`
- **`Message`**：新增 `turnId: String?=null`（工作归属）、`isFinalAnswer: Boolean?=null`（Core 确认本轮正式回复，null 为旧历史）、`pendingSteering: Boolean=false`（接收即落库、尚未消费的用户输入）、`workStartedAt: Long?=null` / `workCompletedAt: Long?=null`（工作墙钟起终点，epoch ms）、`hiddenFromUi: Boolean=false`（内部系统触发消息，存库并在 AI 视图中可见，UI 不渲染）。见类图。输入 token 使用包含缓存读写的总量。缓存读取 `cachedTokens` 和写入 `cacheWriteTokens` 随 message_history 的 Message JSON 持久化，未上报为 null，旧记录无需 schema 迁移。前台请求记录当时的供应商 ID、去除认证与查询信息的 `providerEndpoint`、上游 `providerModelId`、推理档位及实际解析使用的 API Key ID（`apiKeyId: String?` = `ApiKeyResolver.resolve` 结果；`"__rotate__"`=轮询，null=未记录或默认 key）——跨会话累计统计按 供应商+API Key+模型 分桶依赖它。 `modelRequestCompleted=false` 标记异常中断保存的部分输出，统计排除该记录。`turnDiffSummary: TurnDiffSummary?`（`…/tools/diff/TurnDiff.kt`：`files: List<FileDiffSummary>` + totalAdditions/totalDeletions）——一个 turn 的**最后一条 assistant 消息**携带本 turn 的文件变更摘要（runTurn 收尾经 historyStore.updateMessage 原子回写该消息，其余消息为 null；MESSAGE_COMPLETED payload 同步带出，见 §11）。
- **`Provider`（`…/provider/domain/model/Provider.kt`）**：`id, name, type: ProviderType, baseUrl, reasoningParameter: ReasoningParameter?, models: List<AIModel>, responseSanitization: Boolean=false, modelsDevKey: String?, autoRetryEnabled: Boolean=true（false=临时故障立即上抛不重试）, retryMaxDelaySeconds: Int?=null`（null=全局默认区间；0=无延迟立即重试；N≥1=随机 1~N 秒；服务端 Retry-After 优先）, @Transient apiKeys: List<ProviderApiKey>`（apiKeys 读时合并、写时剥离）；新增 `authentication: ProviderAuthentication=API_KEY`、`@Transient accessTokenProvider: (suspend () -> String)?=null`（OAuth 运行时按请求获取有效凭据，不持久化/不跨 AiCore）；派生 `defaultApiKey`、`supportsReasoning`。
- **`ProviderApiKey`**：`id, name, @Contextual maskedValue, isDefault`；companion `mask()`（前3+"..."+后4，≤7 返回 "***"）。
- **`ReasoningParameter`**：`levels: Map<ReasoningLevel, String?>, parameterName: String="", customRequestBody: Map<String,String>`。核心思想：**不对供应商参数做语义解释**，每档对应用户编写的请求体 JSON 片段，发送时根级合并。方法 `resolve(level)` / `supportsLevel` / `availableLevels` / `validate()`；companion `forOpenAIChat()/forOpenAIResponses()/forGoogle()/forType(type)`。
- **`RemoteModelInfo`（`…/provider/domain/model/RemoteModelInfo.kt`）**：`providerModelId, name, contextWindow?, maxTokens?, supportsReasoning?, inputPricePerMillion?, outputPricePerMillion?, supportsImages?, reasoningLevels`（不落库的远端中间结构，可空=远端未提供）。
- **`TodoItem`（`…/model/Todo.kt`）**：`content, status, detail: TodoDetail?`；`TodoDetail` 提供可选 7 字段工作记忆（`background`, `requirement`, `approach`, `scope`, `done`, `notes`, `attempts`，UI 不展示，IN_PROGRESS 项回注入给 AI）；扩展 `List<TodoItem>.encodeTodos(): String` / `decodeTodos(raw): List<TodoItem>?`（唯一 Json 配置，支持旧格式兼容反序列化；损坏 JSON 返回 null 且 `DebugLog.error` 留痕——2026-11 有声降级，不再无声变空）。
- **`FileDiff`（`…/model/FileDiff.kt`）**：`filePath, before, after, additions, deletions`（UI DTO）。
- **`MederiEvent`（`…/model/MederiEvent.kt`）**：`type: EventType, sessionId, messageId?, payload: Map<String,String>, timestamp`。

## 3. Manager 层（唯一真理源）

**会话用量**（`…/model/SessionUsage.kt`）：`SessionUsage.fromMessages(messages, records)` 产出总量、路由分组、已完成请求、当前上下文最近请求及按本地模型与供应商查找的最近请求。输入包含缓存读写。缓存率样本只使用有效且有读取报告的请求，记录包含写入的输入总量、样本数和单次命中率范围。明确中断的部分回复不计入统计，旧记录保留兼容行为。消息持久化保存请求时的供应商名称和 models.dev 目录键。模型目录 `ModelCatalog.referencePricing(modelId, providerKey?, baseUrl?)` 从已加载索引返回每百万 token 的普通输入、输出及可选缓存读写单价。索引（`CatalogIndex`，`…/metadata/ModelCatalogParser.kt`）= `byApi`（normalizeBaseUrl → modelId）/ `byKey`（供应商 key → modelId）/ `byCanonical`（canonical_model_id → OpenRouter 供应商下该条目）/ `byModelId`（裸 modelId → 任一非 OpenRouter 供应商的同名条目，优先首个 canonicalModelId 非空者）。查价优先级（`…/metadata/ModelCatalog.kt` 的 `CatalogIndex.referencePricing`，2026-11）：① 标准 ID 直查 OpenRouter（modelId / 该模型 canonicalModelId / openai|google 官方命名空间补全）+ ② 供应商自身收录条目的价格（优先于 OR 参考价）→ ③ 自身条目的 canonical 反查 OpenRouter → ④ 全局同名兜底（`byModelId` 条目的 canonical 反查 OR，或该条目自身价格）→ ⑤ 全落空返回 null（UI 显示 —，不伪造 0）。

**请求账本**（`ModelRequestRecord` / `ModelRequestStore`）：`data.db` v6 的 `model_requests` 按归属会话、请求 ID 唯一，按插入顺序读取。保存执行会话、发起时间及可选用量 JSON，不保存模型正文。主代理与子代理 TurnExecutor 共享记录器，子代理临时历史清理不影响父会话用量。删除归属会话清理账本，历史回退保留已发出的请求。读取入口：单会话 `ModelRequestStore.list(ownerSessionId)` / `SessionManager.listModelRequests(id)` / `SessionApi.listModelRequests(sessionId)`；跨会话全库 `ModelRequestStore.listAll()`（`SqliteModelRequestStore` → `DataDatabase.sq` 的 `listAllModelRequests`：`SELECT request_id, owner_session_id, execution_session_id, started_at, usage_payload FROM model_requests ORDER BY sequence ASC`，无 owner 过滤；`InMemoryModelRequestStore` 同签名）+ `SessionManager.listAllModelRequests()` / `SessionApi.listAllModelRequests()`——`AiCore.getUsageStatistics` 跨会话累计统计的数据源。

**项目级读取门面（`Mederi.kt`，2026-12）**：`suspend fun listProjectDocuments(projectId): List<ProjectDocumentSummary>`（`…/artifact/ProjectDocumentSummary.kt`，由 `DocumentStore.listByProject` 直查 SQL 投影出 docId/title/status/mimeType/sizeBytes/lineCount/charCount/createdAt，显式排除正文与内部 path/contentHash；纯内存模式无 documents Store → 空列表，IO 走 `withContext(Dispatchers.IO)`）；`suspend fun listModelRequestsForProject(projectId): List<ModelRequestRecord>`（`sessionManager.listByProject(projectId)` 取会话 ID 集 → `sessions.listAllModelRequests()` 按 `ownerSessionId` 过滤，子代理请求归父会话；只做筛选，不在 core 估价）。两个入口都由 `MederiAiCore` 在 IO 上转调：文档概要映射到 AiCore 契约同名 DTO，账本记录交给与 `getUsageStatistics` 完全相同的 `toCumulativeUsageStatistics` + referencePricing/providerPricing 双价 + `joinApiKeyNames` 管线（不得另写估价）。core → app:shared 单向依赖，故 core 投影类型是独立同名类，桥层负责跨模块映射。
**文档中心门面（2026-12，同一文件）**：`listProjectDocCenter(projectId): List<ProjectDocCenterItem>`（扫描 `docs/` 出最新版元数据 + 已读投影 `read_at < 更新时间`，`ProjectDocCenterItem`/`ProjectDocCenterDoc` 在 `…/doccenter/ProjectDocCenterModels.kt`）/ `readProjectDocCenterDoc(projectId, docId): ProjectDocCenterDoc`（正文 + meta 修订记录）/ `markProjectDocRead(projectId, docId)` / `markSessionRead(conversationId)`；全部 suspend + IO，纯内存模式列表空、写侧抛 `MederiStateException`；已读落 data.db（`doc_center_reads` / `sessions.last_read_at`），不进 meta.json。

### 3.1 SessionManager（`…/session/SessionManager.kt` / `SessionManagerImpl.kt`）

```kotlin
suspend fun list(): List<Session>
suspend fun listByProject(projectId: String): List<Session>
suspend fun get(id: String): Session?
suspend fun require(id: String): Session
suspend fun create(agentConfig: AgentConfig, projectId: String, title: String, env: Map<String,String>): Session
suspend fun ensureMainAssistantConversation(): Session   // 幂等获取/创建助理主聊（挂隐藏项目 assistant，sessionType=ASSISTANT_MAIN，title="主要聊天"，AUTONOMOUS，aiModel 可空）；工作目录未设置抛 MederiStateException
suspend fun createAssistantConversation(title: String): Session   // 创建助理旁聊（sessionType=ASSISTANT_SIDE，projectId=assistant）；工作目录未设置抛 MederiStateException
% 二者创建前 projectManager.getOrCreateAssistantProject()；复用既有 sess_xxx 生成 + 落库 + SESSION_CREATED 事件模式
suspend fun rename(id: String, title: String): Session
suspend fun delete(id: String)          // turnExecutor.abortAndJoin → 级联删 session/history/diff
suspend fun abort(id: String)
% turnExecutor.abort：cancel turn job → stopAllForSession 级联收割本会话 RUNNING 子代理 → 取消
% question/planApproval requesters → 异步写 IDLE + MESSAGE_ERROR(用户中止)；无活跃 turn 整体 no-op
suspend fun abortAndJoin(id: String)    // turnExecutor.abortAndJoin：cancel+join + stopAllForSession + 对残留 RUNNING 兜底复位 IDLE（cleanupStaleRunningSessions 启动清理用）
suspend fun sendMessage(id: String, request: SendMessageRequest)
suspend fun steerMessage(id: String, request: SendMessageRequest)   // Steering（turn 运行时插话引导，见 §6.2）：
% 兼容别名→统一sendMessage；Core接纳持久化后决定启动/安全边界消费
suspend fun rollbackToMessage(id: String, messageId: String)   // abortAndJoin 后 historyStore.replace(截断)
suspend fun updateComposeState(id: String, agentMode: AgentMode, aiModel: AIModel?, reasoningLevel: ReasoningLevel?, apiKeyId: String?, draftText: String)
% 全量覆盖写会话 compose state（非 COALESCE：null 写 null，清空语义），用于输入框设置统一保存
suspend fun resolveQuestion(id: String, questionId: String, answers: List<List<String>>, declined: Boolean = false, declineReason: String? = null)
suspend fun resolvePlanApproval(id: String, planId: String, approved: Boolean)
% 计划审批仅批准技术方案，绝不修改会话模型与推理档位（session.aiModel / reasoningLevel 保持不变）
% 跨 turn 批准路径（requester 已随旧 turn 消亡/进程重启，见 §6.2）：批准且计划仍 PENDING_APPROVAL 非终态时
% 落盘 APPROVED + PLAN_APPROVAL_RESOLVED + 一条 UI 隐藏内部消息（hiddenFromUi=true）启动新 turn，
% AI 读到 Active Plan=APPROVED 自行走执行链；拒绝 → 直接 false，计划保持 PENDING_APPROVAL
suspend fun resolvePlanVoidRequest(id: String, planId: String, approved: Boolean)
% 作废请求的批准/拒绝（2026-12-30）：转调 TurnExecutor.resolveVoidRequest；无待批作废请求时抛
% MederiStateException（不静默伪装成功）。批准 → 计划 VOIDED + voidRequestStatus=APPROVED + PLAN_PROGRESS(voided)；
% 拒绝 → 清 voidReason + voidRequestStatus=REJECTED + PLAN_APPROVAL_RESOLVED(approved=false, requestKind=void, version)
fun getSubagentReport(agentId: String): SubagentReportData?   // 子代理汇报直读（优先落盘文件，供 Server/UI）
fun listSubagentsForSession(sessionId: String): List<BackgroundAgent>  // 会话全部子代理（RUNNING + 未丢弃终态，按 startedAt 排序）；getSnapshot 水合 subagents 用
fun listBackgroundTasksForSession(sessionId: String): List<BackgroundTaskEntry>  // 会话全部后台任务（Command / Timer，按 startedAt 倒序；TurnExecutor → BackgroundTaskManager.listForSession）
fun stopBackgroundTask(taskId: String): String?  // 停止指定后台任务（先置 STOPPED 再取消协程/杀进程组）；taskId 不存在返回 null
fun stopBrowserTask(taskId: String): String?  // 停止浏览器任务并关闭其浏览器（终态返回真实状态；taskId 不存在返回 null；取消协程后在 NonCancellable 上下文里 control.close()）
suspend fun compressHistory(id: String)
suspend fun contextUsedTokens(id: String): Int   // 当前上下文占用唯一入口 = aiViewContextUsedTokens(historyStore, id, session.aiModel?.supportsImages ?: true)
% UI 概览 / getSnapshot / listMessagesPage / GetContextRemainingTool 取「当前上下文占用」统一走这里；SessionApi 同名方法转发（SessionApiImpl → sessionManager.contextUsedTokens）
suspend fun listMessages(id: String): List<Message>
suspend fun getMessage(id: String, messageId: String): Message
suspend fun listRawMessages(id: String): List<RawMessageRecord>  // payload 原文直读，调试用
suspend fun getFileDiffs(id: String, messageId: String? = null): List<FileDiff>
fun events(sessionId: String): Flow<MederiEvent>
fun events(): Flow<MederiEvent>          // 全局事件总线（MutableSharedFlow replay=0, buffer=256, DROP_OLDEST）
```

Impl 构造参数 = `(sessionStore, historyStore, projectManager, providerManager, diffStore?, eventBus?, mcpConnector?, skills?, subagentConfigManager?)`，内部据此创建 `TurnExecutor`（完整 ctor：`..., diffStore?, mcpConnector?, skills?, scope, onFileTouched?, onTurnDiff?, subagentConfigManager?, rotationSessionId?`——`onFileTouched`/`onTurnDiff` 两个回调主路径不挂、由 `SubagentRunnerImpl` 派子代理 turn 时挂上以收集子代理文件改动并合并进父 turn；`rotationSessionId` 轮询计数器作用域：主代理不传（null→用自身 sessionId），子代理传 `parentSessionId` 与父共享轮询计数器）。`create` 生成 `sess_xxxxxxxx` 并发 SESSION_CREATED。

### 3.2 ProjectManager（`…/project/`）

```kotlin
suspend fun list(): List<Project>
suspend fun get(id: String): Project?;  suspend fun require(id: String): Project
suspend fun create(name: String, directory: String): Project   // 只确保项目目录可用，不建 .mederi/plans
suspend fun delete(id: String)          // 级联删 Session+History+Diff
suspend fun rename(id, name): Project
suspend fun getOrCreateAssistantProject(): Project?   // 惰性获取/创建隐藏系统项目：id 固定 "assistant"（不走 proj_ 随机 ID，幂等靠 ID 查重），name="助理"，directory=<工作目录>/assistant/（工作目录 = settings "app.workingDirectory"，未设置返回 null 不抛不建）；mkdirs，不建 .mederi；已存在但 directory 漂移则对齐
suspend fun rebindAssistantProject(newWorkingDirectory: String): Project?   // 工作目录变更时更新既有 assistant 行 directory（ID/会话 projectId 不动）；无行 no-op 返回 null
% companion：WORKING_DIRECTORY_KEY="app.workingDirectory" / ASSISTANT_PROJECT_ID="assistant" / ASSISTANT_PROJECT_DIR_NAME="assistant"
% `Mederi.setWorkingDirectory(path)` 门面：建新工作根 + core 自管骨架 + assistant/，settings 写 key + rebindAssistantProject；不搬移/不删存量数据，运行中的 DB 句柄不迁移，新写入下次重启生效；目标不可写抛 MederiValidationException。`mederi.projects.getOrCreateAssistantProject()` 经 ProjectApiImpl 暴露
```

**项目目录模型（单目录）**：项目恰好绑定一个目录 `directory`（绝对路径，非空），承载 `.mederi/`、shell cwd、相对路径解析。引擎内部工具/沙箱仍以 `List<String>`（containment 白名单）接收，调用侧统一 `listOf(project.directory)`。
**旧数据迁移**：`SqliteProjectStore` 读取旧版 `directories: List<String>` payload 时取第一个目录迁移为单目录（内存态生效，下次保存回写新形状）。

### 3.3 ProviderManager（`…/provider/`）

Provider 组：`list()`（读时合并 keys）/ `listWithoutKeys()` / `get/require` / `create(name,type,baseUrl,reasoningParameter?,responseSanitization,modelsDevKey?)` / `update(id,name?,baseUrl?,reasoningParameter?,modelsDevKey?,type?)` / `delete`（级联删 keys）/ `updateRetrySettings(id, autoRetryEnabled, retryMaxDelaySeconds)`（replace 写入：自动重试开关 + 秒数；null 清回全局默认区间；0=无延迟立即重试；负数拒绝）。`UpdateProviderRequest.type` 可选。API Key 供应商切换协议时，协议与推理参数一起保存，未显式传入推理参数时取新协议的默认值。ChatGPT OAuth 协议固定为 `OPENAI_RESPONSES`。

**ChatGPT OAuth（2026-11-05）**：`createChatGptProvider(): Provider` 创建独立供应商（协议 `OPENAI_RESPONSES`、认证 `CHATGPT_OAUTH`、固定 `https://api.openai.com/v1`）。`ProviderManagerImpl(providerStore,apiKeyStore,chatGptAuth: ChatGptOAuthManager?=null)` 的 get/list/listWithoutKeys 对 OAuth 附加请求级 `accessTokenProvider`；OAuth 不合并 API keys、不参与 key 轮询，拒绝 key 管理及端点修改。`getDefaultKeyValue` 仅在宿主返回有效 OAuth token；`ApiKeyResolver.resolve` 的 OAuth 分支先于普通 key 记忆链，不缓存 token。删除该供应商清理其授权生命周期及凭据。

`Mederi.chatGptAuth: ChatGptOAuthManager` 由 `Mederi.create` 构建并注入 ProviderManager；有 configDir 时凭据在软件工作目录的 `auth/`（来自 `MederiPaths.authDir`），纯内存模式不写默认 home。

| 类 / 文件（`core/src/commonMain/kotlin/xyz/mederi/provider/oauth/`） | 字段与方法 |
| --- | --- |
| `ChatGptOAuthManager.kt` | `start(providerId): ChatGptAuthState` / `state(providerId): ChatGptAuthState` / `cancel(providerId)` / `disconnect(providerId)` / `delete(providerId)` / `accessToken(providerId): String`（均 suspend）；`isConnected(providerId): Boolean`；`close()` |
| `ChatGptOAuthModels.kt` | 公开状态 `ChatGptAuthState(providerId,status,authUrl?,email?,error?)`；内部凭据 `ChatGptCredential(clientId,subject,email?,accessToken?,refreshToken?,idToken?,expiresAt,scopes)`、稳定宿主 `ChatGptHost(hostId)`；OIDC/token/JWKS DTO 使用 kotlinx.serialization，不出宿主 |
| `ChatGptCredentialStore.kt` | 账号凭据及稳定 host ID；POSIX owner-only 权限或 Windows owner-only ACL（提权进程产生组所有者时通过 `jdk.security.auth` 解析当前账号）；临时文件先限制权限再写入并同目录原子替换；拒绝符号链接，文件锁串行 rotating refresh；无目录时内存保存 |
| `ChatGptOAuthTransport.kt` | 内部 `ChatGptOAuthTransport.get(url)/postForm(url,fields)`；`OpenAiOAuthTransport` 使用有界非流式 HTTPS auth.openai.com 请求、禁重定向、统一 UA；错误不附 token 响应体 |
| `ChatGptIdTokenVerifier.kt` | `verify(token,jwks,issuer,clientId,nonce,nowSeconds)`：RS256/JWKS 签名、issuer、audience、expiry、nonce 验证；通过后才使用身份 |

本机 `127.0.0.1` 回调仅处理授权 code；新注册保存 issued client_id，后续复用。state/nonce/PKCE 每次新建。凭据从不加入公开 Provider payload 或 AiCore DTO。新 SIWC 与 Codex 内置登录认证不同，未确认官方直接读取订阅额度的 API；外部状态明确 unavailable，并提供官方 Usage 设置链接。

模型与请求适配：`RemoteModelParsing.kt.parseChatGptModelsResponse(raw)` 只接受账号目录 `models[]`，筛 `visibility=list`，映射 `slug/display_name` 并保持远端顺序；普通 key 继续解析 `data[].id`。`ProviderManagerImpl.fetchOpenAIModels(...,chatGptPlan=false)` 按认证方式选择解析器，元数据落库仍走 ModelMerge。`KoogClientFactory` 对 OAuth 再次校验官方固定端点与 Responses 协议。`MederiOpenAILLMClient` 增加 `chatGptPlan=false`、`accessTokenProvider?`，OAuth 每次 flow 收集/重试读取有效 token 覆盖 Authorization；请求 `store=false/stream=true`，工具声明放 `mederi` namespace，历史工具调用保留 namespace/ID，普通 key 请求结构不变。OAuth 的非流式 `execute` 在内部聚合完整 SSE（正文、推理、工具及 usage），截断不能冒充完整响应。

Key 组：`listKeys` / `addKey(providerId,name,value,isDefault)` / `deleteKey` / `setDefaultKey` / `getDefaultKeyValue(providerId): String?`（明文）/ `getKeyValue(providerId, keyId): String?`（按 id 取明文，keyId 不属于该 provider 返回 null，key 选择器/选定项取值用）。
Model 组：

```kotlin
suspend fun listModels(providerId): List<AIModel>
suspend fun addModel(providerId, ..., ): AIModel          // MANUAL 模型，用户权威
suspend fun addFetchedModel(providerId, merged: AIModel, isEnabled): AIModel  // FETCHED 落库通道
suspend fun applyRemoteMetadata(providerId, modelId, endpoint: RemoteModelInfo?, catalog: ModelMetadata?): AIModel
        // 远端合并落库入口（普通列表刷新不修改存量）；显式自动设置 endpoint=null，窗口/输出上限补空，其余按 ModelMerge
suspend fun updateUserModel(providerId, modelId, ...全可空, optimizeForRequestCount?=null): AIModel
        // 两种来源均可编辑现有字段；null 保留现值，FETCHED 图片同时写用户覆盖
suspend fun deleteModel(providerId, modelId)
suspend fun getModel(modelId): AIModel?;  suspend fun listAllModels(): List<AIModel>   // 跨供应商
suspend fun fetchRemoteModels(providerId): List<RemoteModelInfo>  // OPENAI_* Bearer / GOOGLE x-goog-api-key，Google 分页 pageSize=1000
suspend fun fetchRemoteModelIds(providerId): List<String>
```

Impl 规则：写前 `validateReasoningParameter`（`{` 开头必须是合法 JSON 对象）；HTTP 解析抽在 `RemoteModelParsing.kt`（`parseOpenAIModelsResponse` 带 vLLM 别名 / `parseGoogleModelsResponse` 分页）。**Hetzner HF 精确校验（2026-12）**：`fetchRemoteModels` 对 Hetzner 端点（`HuggingFaceModelFilter.isHetznerEndpoint` 按 baseUrl host 识别，自定义供应商指向同 host 同样生效）在解析后逐模型顺序 GET `https://huggingface.co/api/models/<模型名>`，仅 200 且响应 id 与查询名逐字符一致（区分大小写）才保留——去重大小写不一的重复名；401/403/404/3xx 过滤，网络异常/超时/429/5xx/解析不出 id 则 fail-open 保留（宁可漏过滤不误杀）；非 owner/repo 格式直接过滤；被过滤清单记 DebugLog（ProviderMgr tag）。判定纯函数与 URL 规则在 `HuggingFaceModelFilter.kt`（commonTest 有实测样本回归）。

### 3.4 SkillManager（`…/skills/SkillManager.kt` / `SkillManagerImpl.kt`）

Skill 管理（UI 薄触发，文件操作全在 core）。**发现/解析兼容层（2026-09）**：Koog `discoverSkills` 的 frontmatter 解析是简化行解析，不支持 YAML 块标量（`description: >` 解析成字面 ">"）与空值+缩进块（整个 skill 被忽略）——Mederi 侧自研超集解析器兼容，不改 Koog、不改第三方 skill：

- `SkillFrontmatterParser`（`…/skills/SkillFrontmatterParser.kt`，纯 Kotlin）：状态机解析 `---` frontmatter，支持块标量 `>`/`|` 及 chomping（`>-`/`|+`）、空值+缩进块、引号、`metadata:` 子键、注释/空行；输出 `ParsedFrontmatter(name, description, license, compatibility, metadata, allowedTools, isValid)`
- `SkillDiscovery`（`…/skills/SkillDiscovery.kt`）：BFS 扫描根目录找 SKILL.md（maxDepth=4、maxDirectories=2000、跳过 `.git`/`node_modules`、按 name LAST_FOUND 去重），`SkillFrontmatterParser.parse` 解析，仅 name+description 非空产出 `SkillInfo`
- `SkillManagerImpl.list()`：`SkillDiscovery.discover(root)` 为主 + Koog `discoverSkills` union 兜底（`linkedMapOf` + `putIfAbsent`，Mederi 优先覆盖同名字段、保持发现顺序）
- `SkillManagerImpl.install()`：zip 解压后同样用 `SkillDiscovery.discover(tempDir)` 验证内容

```kotlin
suspend fun list(onlyEnabled: Boolean = false): List<SkillInfo> // false=管理界面列出全部（含禁用项可恢复）；true=提示词目录/load_skill 只要启用项
suspend fun install(url: String): SkillInfo            // Ktor 下载 zip → ZipInputStream 解压到临时目录 → SkillDiscovery 验证 → 移入根目录（同名先删再装）
suspend fun setEnabled(name: String, enabled: Boolean) // 设备级启停：读写 settings 键 skills.disabled（JSON 名称数组，按 skills 根统一生效，不为每个目录各存一份）
suspend fun uninstall(name: String)                    // 删除根目录下对应目录（名称需匹配 ^[a-zA-Z0-9_-]+$）
```

`SkillInfo`（`…/skills/domain/SkillInfo.kt`）：`name, description, location, license?, compatibility?, allowedTools?`——与 Koog `ai.koog.skills.model.Skill` 同构（SkillFrontmatterParser 解析 SKILL.md frontmatter 产出）。zip slip 防护：解压路径必须落在临时目录内。已存在同名 skill → 先删再装（install 幂等）。

`list()` 在发现结果上叠加两个标记：`enabled = name ∉ skills.disabled`（设备级禁用集合，禁用项照常返回仅标 false，UI 可恢复；`onlyEnabled=true` 才过滤掉）；`builtin = name ∈ BuiltinSkills.NAMES`（`core/src/commonMain/kotlin/xyz/mederi/skills/BuiltinSkills.kt` 中写死的内置技能清单，唯一真理源，与来源仓库/更新通道无关；含 compose skill、swiftui skill 与 5 个写作技能；内置技能用户不可卸载、只可禁用）。`<skills 根>/.official-state.json` 仍按 skills 根保存官方同步状态 `repos[slug] → {ref, skills[]}`（ref 去重、仓库移除技能时删目录仍用它），但不再决定内置与否。`setEnabled` 校验名称（`^[a-zA-Z0-9_-]+$`）、要求技能存在，再整表回写排序后的禁用集合；不删除技能文件，不影响 `.official-state.json`。

**官方技能启动同步（`OfficialSkillSync.kt`，`Mederi.create` 装配）**：有配置根时按来源清单在启动时逐仓库同步——先解析最新 tag/commit，引用未变且已记录技能目录仍存在则跳过，变化才下载 zip、解压验证、替换目录并原子写回 `.official-state.json`；每个来源独立失败隔离，下载/解析/写盘失败只报 `FAILED`/`SKIPPED` 并保留本地已有技能与旧状态文件，绝不因失败删用户技能。`MederiAiCore.initialize` 启动该同步但不阻塞 readiness（最多等 3s，超时后任务在后台继续）；测试传 `officialSkillSources = emptyList()` 关闭出站同步。

**CDN 逐文件条件 GET 同步（`CdnSkillFileSync.kt`，2026-12-19）**：官方流程 skill（prd/plan/spec/test-engineering/verification 五技能，`DEFAULT_SKILL_NAMES` 硬编码）走 jsDelivr 逐文件同步而非 archive——URL `cdn.jsdelivr.net/gh/<owner>/mederi-skills@main/<skill>/SKILL.md`，请求带本地 `.etag` 边车（`If-None-Match`）：304=SKIPPED 不落盘；200 且 frontmatter（`SkillFrontmatterParser`）合法=原子覆盖 SKILL.md 与 `.etag`；200 但非法=FAILED 保留本地；网络异常=FAILED 静默。与 archive 同步并行、独立失败隔离，同样不阻塞启动。装配点 `MederiConfig.cdnSkillFetcher` 可注入（测试用假 fetcher）。**计划工具门禁（`PlanTools.requirePlanSkill`）**：write_plan/converge_plan 需会话激活 plan-writing、generate_spec 需 spec-writing（读 `Session.activeSkills`，与 load_skill 同源），未激活抛 `MederiValidationException` 指路 `load_skill` 后重新提交，拒绝发生在落库前零副作用。**PRD 五章校验（`PrdSectionValidator` + `RequirementManager.validatePrdSections`）**：REQUIREMENT 卡 create 与 detail 变更的 update 必须含五章（问题定义/范围边界/需求与场景/规则模型/验收标准，标题 `#{1,6}` 完全相等匹配），缺章一次报全并附 prd-writing 指路；BUG 卡豁免、仅改 status/title 不触发。

**中途装卸即时生效（2027-01 方案 A，`TurnExecutor` + `MederiAgentStrategies`）**：`load_skill`/`unload_skill` 只写 `Session.activeSkills`；TurnExecutor 装配段把「按当前激活列表装配 skills 段」抽成 `assembleBase` 闭包（AGENTS.md 指令链 turn 边界加载一次、其余段落静态捕获），`refreshSystemPrompt` 闭包经 `runTurn` → `buildTurnAgent` → `mederiSingleRunStrategy(refreshSystemPrompt=...)` 贯穿到 `collectAndPersistStreamingResponse`——**每次向 LLM 发请求前**重算激活名单，与上次注入名单（`lastInjectedSkillNames`，非 turn 初始名单——load→unload 回到初始态时仍需重建）不同才重写 system 消息；未装卸时字节级等同（前缀缓存不变量）。主代理与子代理同时受益：子代理自加载场景由此打通（子代理一 turn 即死，装了用到死）；主代理已激活段带卸载纪律（`withSkillsAndActive(isSubagent)` 控制：工作彻底完成才卸、装卸各重建一次 prompt cache）。落库诊断快照随每次重建更新（`TurnIncrementalPersister.updateActiveSkills`）。契约测试 `core/src/jvmTest/kotlin/xyz/mederi/skills/SkillMidTurnRefreshTest.kt`（脚本化客户端捕获逐请求 system 验证装/卸下一请求生效 + 缓存一致性）。

**统一异常（`…/api/exception/MederiException.kt`）**：抽象基类 `MederiException`，子类 `MederiNotFoundException / MederiValidationException / MederiStateException / MederiInternalException`；`mederiCall(block)` 映射 `NoSuchElementException→NotFound`、`IllegalArgumentException→Validation`、`IllegalStateException→State`、其他→Internal。

| API | 方法（Impl 全部薄转调 + mederiCall） | 特别逻辑 |
|---|---|---|
| `SessionApi` | list / create(CreateSessionRequest) / get / rename / delete / abort / abortAndJoin / sendMessage(SendMessageRequest) / steerMessage(SendMessageRequest) / getSubagentReport(agentId)(→SubagentReportData?) / listSubagentsForSession(sessionId)(→List<BackgroundAgent>) / stopSubagent(agentId) / **listBackgroundTasksForSession(sessionId)(→List<BackgroundTaskEntry>)** / **stopBackgroundTask(taskId)(→String?)** / **stopBrowserTask(taskId)(→String?)** / rollbackToMessage / resolveQuestion / resolvePlanApproval / **resolvePlanVoidRequest** / compressHistory / listMessages / getMessage / listRawMessages(→RawMessageDto) / getFileDiffs / events | RawMessageRecord→Dto 转换 |
| `SessionApi`（续，输入框设置 + 会话控制） | updateAgentConfig(sessionId, agentMode?, aiModel?, reasoningLevel?, apiKeyId?)（COALESCE：null 不改） / **updateComposeState(sessionId, agentMode, aiModel?, reasoningLevel?, apiKeyId?, draftText)**（全量覆盖写含 draftText，非 COALESCE） / contextUsedTokens(sessionId) / stopSubagent(agentId) | 输入框设置统一保存；updateComposeState 为全量 SET 语义（null 写 null、清空） |
| `ProjectApi` | list / create / get / delete / rename / addDirectory / removeDirectory | |
| `SandboxApi`（`api/SandboxApi.kt`；实现 `api/impl/SandboxApiImpl.kt`） | `suspend getSettings(projectId): SandboxSettings` / `updateSettings(projectId, settings): SandboxSettings` / `getStatus(projectId): SandboxStatus` / `resolveExecutionApproval(conversationId, requestId, approved): Unit`；`fun pendingApprovals(conversationId): List<ExecutionApprovalRequest>` | 复用唯一 `SandboxManager`，不持缓存；所有方法通过 `mederiCall` 转换异常，取消透传；getStatus 在 Dispatchers.IO 用实际额外路径及 manager.protectedDirectories 探测后端 |
| `ProviderApi` | list / create / get / update / delete / addKey / listKeys / deleteKey / setDefaultKey / listModels / addModel / updateModel / deleteModel / **refreshModels** / **autoSetupModels** / **setRetrySettings** | refresh 以远端为准增删 FETCHED 模型（新增带元数据落库+DEFAULT_VISIBLE_MODEL_LIMIT=10 补足启用；远端已不存在的删除；MANUAL 保留），不碰存量元数据；autoSetupModels=目录元数据进存量 FETCHED 模型唯一通道；type 字符串解析失败抛 Validation |
| `ModelApi` | list / get（跨供应商聚合） | |
| `McpServerApi` | install(mcpServersJson) / list / getJson / update / setProjectEnabled(projectId, name, enabled) / listProjectDisabled(projectId) / delete / **discover(name)** / verify / **verifyAll** / verifyConfig | 无 DTO 转换；list 返回带缓存 status 与 unavailable 的 McpServerInfo |
| `McpMarketApi` | search(query,cursor,pageSize) / detail(id) / installOptions(detail) / installConfig(detail,...) / installConfig(id,...) | |
| `SkillApi` | list(onlyEnabled?) / install(url) / setEnabled(name, enabled) / uninstall(name) | UI 薄触发；下载/解压/删除与设备级启停全在 core（`SkillManagerImpl`）；根目录固定 = `<当前工作目录>/skills`（无读写端点） |
| `SubagentConfigApi` | list(sessionId?) / get(role,sessionId?) → SubagentRoleConfigDto / update(role, request,sessionId?) / getGlobalSettings(sessionId?) / updateGlobalSettings(request,sessionId?) / clear(role,sessionId) / clearGlobalSettings(sessionId) | 系统设置提供默认值；EXECUTOR/RESEARCHER 支持会话覆盖与恢复默认（§3.5）；API list() 的 UI 角色清单仍只含 EXECUTOR/RESEARCHER。角色 DTO 包含 role/displayName/description/modelId?/modelName?/reasoningLevel?/apiKeyId?/isInheriting/usesDefault；全局 DTO 包含 maxConcurrentAgents/usesDefault；usesDefault 表示会话无覆盖。browser 角色保留系统配置。 |

SessionApi 同文件 DTO：`AgentConfig(agentMode, aiModel=null, reasoningLevel=null)`、`CreateSessionRequest(agentConfig, projectId, title="", env)`、`RenameSessionRequest(title)`、`SendMessageRequest(agentConfig, parts: List<MessagePart>, apiKeyId: String?=null, messageId: String?=null)`——`apiKeyId` 为本次消息携带的选定 key ID（null=未指定）；user/steer/rollback 轮显式携带并写入 `ApiKeyResolver` 进程级记忆，内部消息轮（计划批准执行/事件唤醒续轮）经 `apiKeyResolver.currentKeyId(providerId)` 从记忆取回；统一由 `ApiKeyResolver.resolve(providerId, apiKeyId)` 解析（显式归属通过→记忆→默认 key），消费端拿 `ResolvedApiKey.value`（详见本节 ApiKeyResolver 段）；`RawMessageRecord(seq, messageId?, role, payload, createdAt, modelId?, durationMs?, finishReason?, status?)`、`MessageSummary(seq, messageId?, role, content, createdAt)`（HistoryStore.kt 内）。

### 3.5 SubagentConfigManager（`…/tools/subagent/SubagentConfigManager.kt` / `…/model/SubagentModelConfig.kt`）

**`SubagentModelConfig`**（`…/model/SubagentModelConfig.kt`，package 实为 `xyz.mederi.domain.model`）：`modelId: String?`（null=继承父会话模型）、`reasoningLevel: ReasoningLevel?`（null=继承父档位）、`apiKeyId: String?`（子代理 API Key 策略：null=继承父会话选定 key；具体 keyId=指定 key；`API_KEY_ROTATION_ID`（`xyz.mederi.provider`，值 `"__rotate__"`）=轮询）、派生值 `isInheriting`（三者均 null）。

**`SubagentConfigManager(settingsStore, providerManager, sessionStore)`**：
- `get(role, sessionId: String?=null)` / `list(sessionId: String?=null)`：无会话时读系统默认；有会话时仅 EXECUTOR/RESEARCHER 允许覆盖。角色无覆盖 entry 时动态读取系统默认，有 entry 时完整使用该配置（null 字段继承父会话，不再次合并系统默认）。浏览器角色始终使用系统设置，不参与会话覆盖。配置 JSON 损坏时抛 `MederiValidationException`（cause 为原始解析异常，镜像 SandboxManager；2026-11 起不再静默回默认配置）。
- `set(role, config, sessionId: String?=null)` / `clear(role, sessionId: String?=null)`：全局完全继承配置删除 settings key；会话 set 即使三字段为 null 仍保留 entry（显式继承父会话），clear 才删除 entry 恢复系统默认。会话读改写由 Mutex 串行，独立 Store 写入不覆盖 compose state。会话配置 browser 角色写入/清除抛 MederiValidationException；不存在会话抛 MederiNotFoundException。
- `resolve(role, fallbackModel, fallbackReasoning, sessionId: String?=null): (AIModel, ReasoningLevel)`：会话覆盖 > 系统默认 > 父会话；选定模型通过 ProviderManager 查询，模型被删时回落父模型。
- `getMaxConcurrentSubagents(sessionId: String?=null)` / `setMaxConcurrentSubagents(count, sessionId: String?=null)` / `clearMaxConcurrentSubagents(sessionId)`：会话可空值覆盖系统默认，clear 恢复默认；count 必须 >=1。无系统值时内置默认 2。
- `usesDefault(role, sessionId)` / `usesDefaultConcurrency(sessionId)`：会话是否缺少对应覆盖，供 API 的 usesDefault 展示；与 isInheriting（是否继承父会话）分离。
- `SubagentConfigApi.list/get/update/getGlobalSettings/updateGlobalSettings` 同步增加尾部可选 sessionId；新增 `clear(role, sessionId)` / `clearGlobalSettings(sessionId)`。角色/global DTO 增加 `usesDefault: Boolean=true`；所有 API 异常经 mederiCall 转为 MederiException。
- 常量 `KEY_PREFIX = "subagent.config."`、`KEY_MAX_CONCURRENT = "subagent.maxConcurrent"`、`DEFAULT_MAX_CONCURRENT = 2`（settings 表 keys，见 §5）。会话只存覆盖，不把全局默认复制进会话。

`Session` 新增 `subagentConfigs: Map<SubagentRole, SubagentModelConfig>=emptyMap()`、`subagentMaxConcurrent: Int?=null`；data.db v5 增量 ALTER 两列，保留已有会话/消息，旧会话不回填角色配置、自动继承当前系统默认。

**SubagentManager 并发门禁（2026-09 代码级硬限制）**：
- 构造参数 `maxConcurrentProvider: (suspend () -> Int)?` 保留兼容；TurnExecutor 注入 `sessionMaxConcurrentProvider: (suspend (String) -> Int)?`，每次 spawn 按 parentSessionId 读取会话生效上限，改配置即时生效；
- `spawn()` 入口处通过 `spawnLock` 互斥原子检查：统计同父会话当前 `status == RUNNING` 的子代理数。达上限时抛出 `SubagentLimitReachedException(running, limit)`；
- `SpawnAgentTool` 与 `SpawnResearcherTool` 捕获该异常，直接将 `modelGuidance` 作为工具 Error 返回给模型（指导模型停止派发并结束 turn，等后台运行完成自动唤醒后再派发剩余任务）；
- **与子代理类型无关**（EXECUTOR 与 RESEARCHER 共享同一限额池）；
- **浏览器任务排除在外**：浏览器任务由 `BrowserTaskManager` 驱动，天然不走 `SubagentManager`；`SubagentRole.BROWSER_OPERATOR` / `BROWSER_BRAIN` 即使经 `spawn()` 也显式豁免不设限。

消费方：`SpawnAgentTool`/`SpawnResearcherTool` 的 spawn 模型解析（独立配置优先于父会话现值，未配置=继承）、`BrowserTaskManager` 按 BROWSER_OPERATOR/BROWSER_BRAIN 解析浏览器双角色模型（§7.3）。**apiKeyId 同策略（2026-10）**：spawn 时 `config.apiKeyId` 非 null 覆盖父会话 apiKeyId 透传 `subagentManager.spawn(apiKeyId=…)`（null=继承父；`API_KEY_ROTATION_ID` 哨兵原样透传，由下游 ApiKeyResolver/RotatingLLMClient 解释）。

### 3.6 WorkspaceManager（`…/workspace/WorkspaceManager.kt`）

负责 Git Worktree 与工作区全生命周期管理：
- 生产装配的 `worktreesRoot` / `snapshotsRoot` 均来自 `MederiPaths`（软件工作目录 `worktrees/` 与 `workspace-snapshots/`）；`WorkspaceManager.defaultSnapshotsRoot(worktreesRoot)` 仅供未注入注册表的测试/嵌入路径兜底（与 worktrees 根同级）。
- `createWorkspace(projectId, sourceRepoRoot, selection, sessionId)`：验证或分配工作区，建立 REQUESTED 状态及关联会话。
- `acceptUserMessage(sessionId, messageId, parts, selection, sourceRepoRoot)`：Durable-first 接纳首条或后续用户消息，防止网络重试或断线丢失，确保消息在工作区未就绪时不丢失且仅接纳一次。
- `prepareWorkspace(workspaceId, sourceRepoRoot, requestId, permissions)`：六阶段工作流（VALIDATE → QUIESCE/SNAPSHOT → CREATE_CHECKOUT → COPY_CONTENT → SETUP → COMMIT_BINDING），包含环境变量复制、包含规则应用、状态幂等去重与准备门禁。
- `isModelExecutable(sessionId)`：工作区执行门禁，仅当工作区达到 READY 状态时放行，未就绪时硬阻断且绝不隐式降级。
- 配套服务：`GitWorkspaceDriver`、`WorkspaceLeaseManager`、`WorkspaceSnapshotService`、`WorkspaceIncludeService`、`WorkspaceEnvironmentService`。
- `ExecutionWorkspaceResolver(workspaceStore, projectStore, sessionStore, gitDriver)`：执行工作区不可变解析器，解析会话绑定的 managed 工作区 → `ExecutionWorkspace(projectId, workspaceId, checkoutRoot, workingDirectory, artifactDirectory, gitCommonDirectory, generation)`（不可变快照；managed 工作区非 READY/缺失时硬阻断，绝不隐式回退 Local）。供 `TurnExecutor`、子代理继承和门禁检查统一使用。

**生产装配与执行接线（RF-02/RF-07，2026-11-02 整改）**：
- `Mederi.create` 装配唯一 `ExecutionWorkspaceResolver`（`workspaceStore/projectStore/sessionStore/gitDriver`），经 `SessionManagerImpl`→`TurnExecutor` 注入；`llmClientFactory`（`(Provider, String) -> LLMClient`，默认 `KoogClientFactory::create`）同样经 `SessionManagerImpl`→`TurnExecutor`→`SubagentRunnerImpl` 透传——子代理 TurnExecutor 构造时自带独立 `workspaceResolver` + `inheritedWorkspace`（父会话解析结果）+ `leaseManager`，共享同一解析与租约协调。
- `TurnExecutor.sendMessageInternal` 准备门禁：resolve 命中 `WORKSPACE_BUSY` 时，先按稳定 ID 将用户输入和 `Message.pendingWorkspaceInput: PendingWorkspaceInput?` 存入同一条历史记录，再由 `WorkspaceManager.prepareSessionWorkspace` 准备。待执行字段包含工作区 ID、Agent 模式、模型、推理档和选中的密钥 ID。历史回写保留待执行记录，模型历史在消费前排除该记录。准备失败保留消息和原发送配置。`WorkspaceApiImpl.retryWorkspacePreparation` 成功后通过 `SessionManager.resumeWorkspaceInput(id, workspaceId)` 在同一接纳锁内恢复原消息，启动 turn 时清除待执行字段。同一重试请求再次返回成功时不另启 turn。
- 工作区 READY 后，从解析出的 `ExecutionWorkspace` 构建 `VerifiedWorkspaceRoot` 凭证（`buildVerifiedWorkspaceRoot`），经 `ExecutionPermissions.verifiedWorkspaceRootProvider` 注入 `ShellTools`/`CommandSandbox`。每个 grant 重新校验 checkout/generation，Handoff 后旧工作区授权失效。

**第四轮工作区约束与补修**：
- **权限纯内存投影（N01）**：`buildWorkspacePermissions` 彻底移除 `manager.updateSettings` 写回，黑名单重映射由 `VerifiedWorkspaceRoot` 配合 `SandboxPaths` 纯内存自动推导；`remapDeniedForRoot` 统一辅助 `enforceReadPolicy` 与 `listWorkspaceFiles`，原项目 `config.db` 黑名单与版本永不被污染。
- **后台租约先于进程启动（N02）**：`ShellTools.startBackgroundCommand` 调整执行顺序，`acquireExecutionLease` 先于 `processBuilder.start()`，租约被拒（`WORKSPACE_BUSY`）时进程绝不启动；进程生命周期绑定租约释放，快速退出与收割均保证租约清零。
- **管理所有权与 Permit（N02）**：`ManagementPermit` 由 `withManagementIntent` 创建，离开临界区后立即失效。内部 `POST_SETUP` 凭 permit 执行。取消请求先停止并等待登记的管理或脚本协程，再在相关目录的管理意图下重读日志并恢复。仍存在的归档目录在取消时保留。
- **归档前像完整覆盖与安全原语（N03）**：`WorkspaceSnapshotService.computeFingerprint` 读取 HEAD、ref、index 摘要，并以 NOFOLLOW 遍历采集备份范围内的目录、文件摘要、执行位和符号链接目标。此范围含 ignored 与 `assume-unchanged` 条目，排除 Git 元数据及既定 D09 产物。发布 PREIMAGE 前，用已捕获条目与 index 副本计算相同指纹，与一次重新读取的工作区指纹比较，不一致则保留 checkout、拒绝发布。删除前在管理意图内再次核验，读取失败同样保留 checkout。旧格式指纹不能授权强制删除。`safeMaterializeFile`、`safeMaterializeSymlink`、`safeDeleteEntry` 统一处理 FILE/DIR/SYMLINK 转换，并检查父级链接。
- **成功历史不重放与崩溃边界（N04）**：`scanAndRecoverPendingOperations` 删除遍历已成功 Handoff 的回放逻辑，最新绑定与 generation 不受旧历史干扰；Handoff 恢复要求完整阶段记录（`CLEAN_SOURCE` / `COMMIT_BINDING`）齐备才允许判定成功；`verifyRestoreCompleteness` 核验 detached HEAD、index、墓碑及原仓库 common-dir。
- **审批归属与重试门禁（N04/N05）**：`WorkspaceActionInput.conversationId` 可显式携带发起会话，Manager 校验项目与绑定。旧调用方只在绑定唯一时推导会话，`ExecutionPermissions` 在需要审批且无会话时直接报错。准备重试验证失败的 CREATE 属于当前绑定，setup 仅在 `SUCCEEDED` 时放行 READY 门禁。
- **设置持久化与分支管理意图（N06）**：挂起的 `getWorktreeSettings` / `updateWorktreeSettings` 通过同一互斥区读取、校验版本并提交 `workspace.settings`。拒绝文件系统根、源码和快照目录的重叠路径，配置写入失败向调用方报错。建分支在管理意图内核对 Git HEAD。
- 执行租约（RF-07）：`WorkspaceLeaseManager.acquireExecutionLease(checkoutRoot)` 的生产调用方 = `TurnExecutor.runTurn`——整个 turn 持执行租约，`executionLease?.close()` 在 finally 释放（不早于工具/子代理/收尾清理）；`leaseManager` 参数经 `Mederi.kt`→`SessionManagerImpl`→`TurnExecutor`→`SubagentRunnerImpl` 串接。归档/配额经 `withManagementIntent` **实际等待**活跃执行租约归零后再快照（快照因此包含等待期间的 late writes；超时抛 `WORKSPACE_BUSY`）。
- `setConversationArchived(sessionId, archived, requestId): Unit`（2026-12 归档链路重构）：纯 Session 生命周期——只写 `session.archivedAt`，不写 `workspace_operations` 假流水；仅当会话独占 `MANAGED_WORKTREE`（归档时无其他活跃会话引用）才级联 `archiveWorkspace` / `restoreWorkspace`；`LOCAL` 共享工作区一律不碰工作区状态（另经 `healArchivedLocalWorkspaceIfNeeded` 自愈）。
- `archiveWorkspace` / `restoreWorkspace` / `recoverSingleOperation` 不再反向写 `session.archivedAt`；`enforceQuota` 回收超额受管副本只动 worktree 磁盘与状态，绑定对话不随之归档（不隐藏对话），用户重新发消息时由解析器的 READY 检查引导恢复。
- `WorkspaceIds.localId(projectId) = "ws_local_$projectId"`（`…/workspace/WorkspaceIds.kt`）是 `ws_local_` ID 的唯一分配点，全 `projectId` 口径不截断；`WorkspaceManager` 与 `ExecutionWorkspaceResolver` 均改调它派生。
- `archiveWorkspace`（RF-04 日志）：managed 工作区在第一个 git 副作用（快照/remove）前持久化 RUNNING 操作 + 完整 `ArchivePlan`（phase=SNAPSHOT）→ 捕获 PREIMAGE 快照后回填 `snapshotId`（phase=CLEAN_SOURCE）→ `git worktree remove --force` → remove 后、数据库提交 ARCHIVED 前先持久 COMPLETE 阶段日志 → 提交 `ARCHIVED`（generation+1）+ `SUCCEEDED` 收尾。
- `executeHandoff`（RF-04 日志）：进入 `withManagementIntent` 后先持久 RUNNING + 完整 `HandoffPlan`（phase=SNAPSHOT），快照后回填 `sourceTransferSnapshotId/sourcePreimageSnapshotId/targetPreimageSnapshotId`（phase=SWITCH_TARGET），目标核验通过、CLEAN_SOURCE 完成后持久 phase=COMMIT_BINDING，最终 `SUCCEEDED`。
- `restoreWorkspace`（RF-04/RF-06）：持久 RUNNING + `RestorePlan`（phase=CREATE_CHECKOUT）后调用 `WorkspaceSnapshotService.restoreToLinkedWorktree`（原仓库 common-dir 注册 detached worktree，非独立 `git init`），成功后 `READY`（generation+1）+ `SUCCEEDED`；无 `gitCommonDirectory` 记录抛 WORKSPACE_MISSING。
- `recoverSingleOperation`（RF-04 恢复处理器）：**ARCHIVE**——checkout 已删 + snapshot → 幂等完成归档；checkout 仍在 + snapshot → 重试 remove；无 snapshot → 安全回滚 READY（零破坏性副作用）；其余 → RECOVERY_REQUIRED。**RESTORE**——目标为有效 git 仓库（`rev-parse --is-inside-work-tree` 成功）→ 完成恢复（READY+SUCCEEDED，幂等）；否则 → RECOVERY_REQUIRED。

### 3.7 RequirementManager（`…/kanban/RequirementManager.kt`，2026-12 需求看板）

`RequirementManager(store: RequirementStore, eventBus: MutableSharedFlow<MederiEvent>, sessionStore: SessionStore? = null, clock: () -> Long = System::currentTimeMillis)`——项目级需求看板（data.db v8 的 `requirements`/`requirement_revisions`）的业务门禁与编排；`SqliteRequirementStore` 只做持久化。`sessionStore` 仅用于会话标题快照（可空，退化为 sessionId）；`Mederi.create` 在 data.db 存在时装配（`kanban`，纯内存为 null）。

- **修订记录强制门禁**：一切 update（含 `updateStatus`）必须带 `revisionNote`（把什么改为什么、为什么改），空白/缺失抛 `MederiStateException` 拒绝（代码层强制，AI/UI 同门禁）。修订行由 Manager 自动 append（AI 只提供 note 内容，不手写结构）。
- **changedFields 自动派生**：比对旧/新的 `title/summary/detail/status/type` 五字段 + review/reports；空（无实际变更）拒绝，防无意义修订刷屏。
- **会话痕迹（2026-12 ST1 core）**：`RequirementStatus` 尾部追加 `NONE("无状态")`（存量按枚举名解码零迁移；与 KD1 的 review.status=NONE 字符串无关）；`Requirement.sessionRecords: List<RequirementSessionRecord>`（sessionId/title/roles/updatedAt，旧 payload 无键解码为空列表）；`SessionRole { MAINTAINED_INFO, PROCESSED_TASK }`（维护过信息=改卡片内容、处理过任务=推进状态/留汇报/认领计划——认领挂点属后续计划；「正在处理」为运行态派生，不持久化）。Manager 的 `create`/`update` 记 MAINTAINED_INFO、`updateStatus`/`addReport` 记 PROCESSED_TASK，`mergeSessionRecord` 按 sessionId 合并角色并刷新标题快照与 updatedAt（空白 sessionId 不记），approve/reject/delete 不记；changedFields 增 `sessionRecords`，`formatOpenKanbanPrompt` 对痕迹条目行尾附 `[最近处理: <title>]`；open 条目行格式 `-[类型] 标题(id) | 状态 | 摘要`（2026-12-15 翻转为名字在前、ID 括号随附，裸 ID 对模型回溯用户语境无信息量）（NONE 的 label 即「无状态」）。契约观测 `core/src/jvmTest/kotlin/xyz/mederi/kanban/RequirementSessionRecordTest.kt` → `core/build/kanban-session-records-observations.json`。
- **概要/详情分层**：`listSummaries`/`listDoneSummaries` 给 `RequirementSummary`（标题/状态/创建/修改日期）；`getDetail(id)` 取全量（含 summary/detail）；修订记录 `listRevisions(id)` 独立查（createdAt 升序）。
- 方法：`create` / `update(requirement, revisionNote, sessionId)` / `updateStatus(id, newStatus, revisionNote, sessionId)` / `delete(id, sessionId)`（连带删修订行，仅供 UI 契约——AI kanban_tool 枚举不含 delete）/ `listSummaries` / `listDoneSummaries(projectId, page, pageSize)` / `getDetail` / `listRevisions` / `formatOpenKanbanPrompt(projectId)`（非 DONE 一行摘要 + DONE 计数 footer，格式对齐 ArUI 看板契约——历史对齐 ArUI Fake，Fake 已退役；detail 永不入提示词）。
- 每次写后发 `EventType.REQUIREMENTS_CHANGED`（sessionId=当前会话或空串，payload=`projectId`，tryEmit）。
- **卡片汇报（2026-12 KD0）**：`Requirement.reports: List<RequirementReportEntry>`（title/content/createdAt/sessionId?，旧 payload 无 reports 键解码为空列表，append-only）；Manager `addReport(cardId, title, content, sessionId?)` 对空白 title/content 硬拒绝、追加修订行（note `report added: <title>`，changedFields=["reports"]）并发 `REQUIREMENTS_CHANGED`；`kanban_tool` 新增 report 操作（cardId/title/content，sessionId 可选）——无计划的直接改动完成后必须留汇报。
- **人工验收（2026-12 KD1）**：`Requirement.review: RequirementReview?`（`status` = NONE/APPROVED/REJECTED 字符串、`reviewer`、`reviewedAt` ISO 串、`rejectionReason?`；null = 未审批，旧 payload 无键解码为 null，不新增 RequirementStatus 值）；`RequirementSummary` 同步带 review 投影。Manager 新增 `approveRequirement(id, reviewer)`（仅 DONE 可裁决，落 APPROVED + 修订行 note `human review approved`）与 `rejectRequirement(id, reviewer, reason)`（原因空白抛 `MederiValidationException` 且零写入，状态回 BACKLOG + review=REJECTED，原因原文进 review 与修订行 note `human review rejected: <reason>`）；两条进 DONE 写路径（AI `update` / UI `updateStatus`）统一在 Manager 清空 review，改动后必须重新验收。全部经 `insertRevision` 留痕、发 `REQUIREMENTS_CHANGED`。**验收=用户裁决，不进 AI 工具面**：`KanbanTools` 只在 list/get 只读输出 review 状态（list 中文标签未审批/已审批/已驳回 + 原因首行，get 带原因原文），operation 枚举仍无 approve/reject；通过/驳回只经契约/AiCore 桥。
- **AI 暴露（2026-12 子任务 1）**：`KanbanTools(projectId, manager)`（`…/tools/KanbanTools.kt`）→ 单一 `kanban_tool`（operation 分流 list/get/list_done/add/update/report，**无 delete**——删除仅 UI 人工）；projectId 由 ToolFactory 从当前 session 隐式注入；输出 JSON（@Serializable DTO）；list 只出概要（不含 summary/detail），get 出全量+修订记录；update 的 revisionNote 缺失/空白时工具层返回错误说明不落库。门禁面 canKanban = 主代理（`!isSubagent && !isAssistantSession && projectId != null && requirementManager != null`）。尾部注入：`SystemPrompts.composeSystemPrompt(base, kanbanSuffix, envSuffix, planTodoSuffix, planLast = subagentRole != null, activePlans = ActivePlansSuffix.forProject(planStore), mcpCatalog = mcpCatalogSuffix)`，kanbanSuffix = `formatOpenKanbanPrompt(session.projectId)`（仅工作主代理 subagentRole==null && sessionType==WORK 且 manager 非空；compose 统一加 `"\n\n# Open Kanban Items\n\n"` 前缀解决粘连，非空才拼，生成失败空串不阻塞；不注入活跃对话/会话列表）。装配链 Mederi.create(`kanban`) → SessionManagerImpl(`requirementManager`) → TurnExecutor → ToolFactory。
 - **文档中心 AI 工具（2026-12）**：`DocCenterTools(projectId, store)`（`…/tools/DocCenterTools.kt`）→ `write_document`（category 四物理类，plans 明确拒绝并指向 write_plan；docId 空=create、非空=revise 且 revisionNote 必填否则返回错误说明不落盘；无删除；返回 docId + 相对落盘路径）；projectId 由 ToolFactory 隐式注入，主代理 + EXECUTOR 可用、RESEARCHER 只读不给、助理纯聊天面排除；`ProjectDocStore` 由 TurnExecutor 从 `projectsDir` 懒构造后传 ToolFactory（子代理同链）。ToolName 常量 `WRITE_DOCUMENT("write_document")`。
- **kanban_tool 状态枚举契约（2026-12 ST1 子任务 1；VOIDED 2026-12-20 增补）**：`add` 的 `status` **必填**——null/空白返回错误说明并列出八个枚举名，不再静默缺省 BACKLOG；`update` 的 status 仍可选（null=不改），非法值一律报错。`parseStatus`/`validateStatus` 共用 `RequirementStatus.entries`，`NONE` 在工具面合法；`DetailOutput` 直接嵌 `Requirement`，get 详情自动带 `sessionRecords`。契约观测 `core/src/jvmTest/kotlin/xyz/mederi/tools/KanbanToolEnumContractTest.kt` → `core/build/kanban-tool-enum-observations.json`。
- **作废终态（2026-12-20）**：`RequirementStatus.VOIDED("作废")` 追加在 DONE 之后、NONE 之前（NONE 保持尾部）——终态、不可逆（已 VOIDED 的卡任何 updateStatus 抛 `MederiStateException`「作废是终态，不可流转；需要重开请新建卡」），作废原因复用 updateStatus 既有 revisionNote 必填门禁留痕进修订历史，语义与计划体系 `PlanStatus.VOIDED` 对齐；`formatOpenKanbanPrompt` 的 open 过滤排除 DONE 与 VOIDED（作废卡不是待办，尾部提示不列；doneCount 仍只数 DONE）。AI 可作废不可删（销声匿迹必须留痕），删除仍仅用户 UI。契约观测 `core/src/jvmTest/kotlin/xyz/mederi/tools/KanbanVoidedStatusTest.kt`。

**跨会话可见（2026-12 ST3）**：`…/prompt/ActivePlansSuffix.kt` 每 turn 从 `PlanStore.allPlans()` 重读项目内 `PENDING_APPROVAL/APPROVED/IN_PROGRESS` 计划，逐行 `<title> (#<id>) | <status> | <one-line summary>`（2026-12-15 起名字在前、ID 括号随附），经 `SystemPrompts.activePlansSuffix` 以 `composeSystemPrompt(activePlans=...)` 拼在看板之后、环境之前（子代理仍以 Spec/Active Plan 末位），空列表与内存模式均不输出。`…/tools/QueryPlansTool.kt` 的只读 `query_plans`（projectId 由 ToolFactory 隐式注入）经 `allPlansIncludingArchived()` 返回全部状态（含归档/作废）的行 `标题 (#id) | 状态 | vN | 摘要`（2026-12-15 起名字在前、ID 括号随附）；write_plan 不另加防重复检查。契约观测 `core/src/jvmTest/kotlin/xyz/mederi/koog/ActivePlanSuffixContractTest.kt` → `core/build/plan-suffix-observations.json`。

## 5. Store 层（`…/store/`）

| Store 接口 | 方法 | Sqlite 实现 → 表（库） |
|---|---|---|
| `SessionStore` | list / get / insert / update(id, status?, title?) / updateAgentConfig(id, agentMode?, aiModel?, reasoningLevel?, apiKeyId?)（COALESCE）/ updateComposeState(id, agentMode, aiModel?, reasoningLevel?, apiKeyId?, draftText)（全量覆盖 SET，null 写 null）/ updateTodos / updateSubagentConfigs(id, Map<SubagentRole,SubagentModelConfig>) / updateSubagentMaxConcurrent(id, Int?) / markRead(id, readAt) / lastReadAt(id) / delete | `SqliteSessionStore` → **sessions**（data.db）——损坏语义（2026-11）：`subagentConfigs`/`env`/`activeSkills` 列 JSON 损坏时 `DebugLog.error`（带 sessionId + 字段名 + 原始异常）后按空集合读（列表聚合路径有声降级，一行损坏不毒死会话列表；`todos` 经 `decodeTodos` 同样有声降级为 null）；其余列损坏如实抛错 |
| `HistoryStore` | load(sessionId) / append / updateHistory(sessionId, transform) / updateMessage(sessionId, messageId, transform) / replace(sessionId, messages) / delete(sessionId) / rollbackTo(sessionId, seq) / listSummary / listRaw | `SqliteHistoryStore` → **message_history**（data.db） |
| `ProjectStore` | list / get / save(upsert) / delete | `SqliteProjectStore` → **projects**（config.db） |
| `ProviderStore` | list（不含 keys）/ get / save / delete | `SqliteProviderStore` → **providers**（config.db） |
| `ApiKeyStore` | listByProvider（脱敏）/ add / delete / setDefault / getDefaultValue（明文）/ getValue(providerId,keyId)（按 id 取明文，归属校验） | `SqliteApiKeyStore` → **api_keys**（config.db） |
| `DiffStore` | save(TurnDiff) / list(sessionId) / get(sessionId, messageId?)(null=最近) / delete | `SqliteDiffStore` → **diffs**（data.db） |
| `RequirementStore` | listByProject(projectId) / listDone(projectId, page, pageSize) / get(id) / insert / update / delete（连带删修订行）/ deleteByProject / insertRevision(requirementId, revision) / listRevisions(requirementId) | `SqliteRequirementStore`（`…/store/RequirementStore.kt`，接口+实现同文件）→ **requirements** + **requirement_revisions**（data.db v8）——项目级需求看板；业务门禁（修订记录强制）在 §3.7 `RequirementManager`，本接口只做持久化 |
| `McpServersStore` | list / get(name) / save / saveAll（单次写盘）/ delete(name) / listProjectDisabled(projectId) / setProjectEnabled(projectId, name, enabled) / deleteProjectDisabledFor(name) / migrateGlobalEnabledToProjects | `SqliteMcpServersStore` → **mcp_servers** + **mcp_project_disabled**（config.db；enabled 列仅兼容旧库不再读写，unavailable 布尔存 payload） |

**文档中心 Store（`…/doccenter/ProjectDocStore.kt`，2026-12，非 SQL Store）**：目录即真理源、无 DB 索引——`<projectsDir>/<projectId>/docs/<category>/<docId>/` 下 `meta.json`（@Serializable DTO：docId/title/category/description/currentVersion/revisions[]，每条修订=version/time/author 字符串快照/note）+ `v1.md v2.md ...` 全量快照。四物理分类 `guideline/spec/deliverable/log`（plans 由 plans/ 投影，不在物理目录）；docId = `YYYY-MM-DD-短名`（重复追加 `-2`）；`create` / `revise`（revisionNote 空白抛错不落盘）/ `list`（含无 meta.json 的散置 `.md` 只读项）/ `read`；无删除 API。写盘同目录临时文件 + fd.sync + 原子 move，路径 canonical 校验防逃逸；suspend + `Dispatchers.IO`；配置 DTO 与正文分离，展示层拼接。
**已读 Store 方法**：`DocumentStore.markRead(docId, readAt)` → `documents.read_at`（artifact 文档）；`DocumentStore.markProjectDocRead(projectId, docId, readAt)` / `projectDocReadAt(...)` → `doc_center_reads`（文档中心，upsert 幂等）；`SessionStore.markRead(id, readAt)` / `lastReadAt(id)` → `sessions.last_read_at`（列表 hasUnread 投影用，isRunning 除外；InMemory 后端内存表，`EphemeralSessionStore` 由委托自动继承）。


每接口都有 `InMemory*Store` 实现（测试注入/纯内存模式兜底/**ephemeral 内存后端**）。统一模式：**payload 列存领域对象完整 JSON（存储即真相），常用查询字段提升独立列**。

### DatabaseManager——进程内真理源（store/db/，2026-11 存储层重构）

`DatabaseManager`（`…/store/db/DatabaseManager.kt`）持有 data.db driver：`write(block)` 单写队列（专用单线程 dispatcher，BUSY 有界重试 5 次兜底跨进程）；`drainAndClose(timeoutMs)` 幂等关闭（等待在飞写归零 → 关写线程 → 后续写抛 IllegalStateException）。四个 data store 均经 B 构造，全部写操作走 `db.write{}`；读保持并发（WAL 读写不互斥）。

- **SqliteHistoryStore = 内存真理源**：per-session 不可变 `List<Message>` 缓存（写穿透——commit 成功后原子换引用，失败内存不动）；`load` 命中内存直接返回、未命中经 `Dispatchers.IO` 直接全量读+解码（**冷读并发化**：不排进单写队列，冷读不阻塞写、写不阻塞其它未命中读；per-session single-flight 锁只合并重复解码），并发正确性锚点是 `cache.computeIfAbsent` 不覆盖已有条目 + 单写线程串行（详见类 KDoc 竞态分析）；seq 密集不变量（seq=列表位置，append 的 seq=list.size）；**定向写**——`updateHistory` 只写差异（公共前缀/后缀不动 + 中段范围删 `deleteRegion` + 尾部两阶段负偏移平移 `shiftToNegative`/`shiftFromNegative` + 中段插入，单事务），纯追加 O(1)、pending 前插入 = 插入+平移两操作；`updateMessage` 单条 UPDATE；`writeOpLog`（internal）为定向写逻辑操作的测试观测钩子。
- **LRU 容量淘汰**：缓存为 accessOrder `LinkedHashMap`（构造参数 `capacity`，默认 8 个会话，测试注入小容量）；每次插入后 size 超容量即从最久未访问开始迭代淘汰（无常驻协程/定时器；淘汰仅丢内存工作集、DB 是 checkpoint 零数据丢失，重读即完整重水合）。
- **无持久化会话模式**（`…/store/db/EphemeralStores.kt`）：`EphemeralHistoryStore`/`EphemeralSessionStore` 装饰器——`registerEphemeral`（HistoryStore/SessionStore 接口默认方法，默认 no-op）登记的会话路由内嵌 InMemory 后端（永不落 DB），其余转发共享存储；`list()` 不含 ephemeral 会话（隔离语义）。子代理 turn 经 TurnExecutor 包装注入 SubagentRunnerImpl（业务代码零自建内存存储），turn 结束 finally `delete` 清理（overlay 回收+登记注销，对齐旧 GC 生命周期）。

### 数据库表结构（`core/src/commonMain/sqldelight/`）

**config.db**（`config/xyz/mederi/db/config/ConfigDatabase.sq`）：

```sql
providers(id PK, name, type, payload)                       -- Provider 聚合根整行 JSON，apiKeys @Transient 不入 payload
api_keys(id PK, provider_id IDX, name, key_value, is_default, created_at)
projects(id PK, name, payload, created_at)                  -- 按 created_at DESC, name ASC 排序（最新项目在最前）
mcp_servers(name PK, enabled, payload)                      -- McpServerConfig 整行 JSON（含 unavailable 布尔）；enabled 列退役恒写 1
mcp_project_disabled(project_id, server_name, PK(project_id, server_name))  -- 行存在=该项目关掉，无行=开（新项目默认全开）；存量 enabled=0 一次性搬运为全项目关闭
settings(key PK, value)                                     -- 通用 key-value（app.workingDirectory 等零散配置项）
```

**data.db**（`data/xyz/mederi/db/data/DataDatabase.sq`，DATA_DB_VERSION = 10）：v10 = 文档中心已读状态——`documents.read_at` / `sessions.last_read_at`（epoch 毫秒，DEFAULT 0）+ 新表 **doc_center_reads**（`(project_id, doc_id)` 复合 PK，`read_at`），三条幂等 ALTER/CREATE 追加在迁移 map（append-only，不动 v1–v9）；v9 = 新增 **documents**（artifact 物化后的项目文档索引 + 正文备份，见 §文档物化）；v8 = 新增 **requirements** + **requirement_revisions** 两表（项目级需求看板，`RequirementType { REQUIREMENT, BUG }` / `RequirementStatus { BACKLOG, IN_PROGRESS, IN_REVIEW, BLOCKED, FAILED, DONE, VOIDED, NONE }`（NONE 为 2026-12 ST1 尾部追加的「无状态」；VOIDED 为 2026-12-20 追加的作废终态，见 §kanban_tool 状态枚举契约），见 §3.7）；v7 = `sessions.session_type TEXT NOT NULL DEFAULT 'WORK'`（`SessionType { WORK, ASSISTANT_MAIN, ASSISTANT_SIDE }`，助理会话显式类型；存量会话迁移默认 WORK）。

```sql
sessions(id PK, project_id IDX, title, status DEFAULT 'IDLE',
         agent_mode DEFAULT 'AUTONOMOUS',
         ai_model(JSON), reasoning_level, api_key_id, env DEFAULT '{}', todos DEFAULT '[]', active_skills DEFAULT '[]',
         draft_text, created_at, updated_at,
         workspace_id, associated_worktree_id, archived_at, pinned DEFAULT 0,
         subagent_configs(JSON map DEFAULT '{}'), subagent_max_concurrent NULL,
         last_read_at INTEGER DEFAULT 0)       -- 最后已读消息时间（epoch 毫秒；hasUnread 投影）
message_history(session_id+seq 复合PK, message_id, role, content,
         payload(消息 JSON 真相), created_at,
         model_id, duration_ms, finish_reason, status)      -- 诊断列直查；按 seq ASC
model_requests(sequence INTEGER PK, owner_session_id FK→sessions ON DELETE CASCADE, request_id, execution_session_id,
         started_at, usage_payload, completed INTEGER DEFAULT 0, UNIQUE(owner_session_id, request_id))
         -- 请求账本（不存正文）；idx_model_requests_owner_sequence；queries=listModelRequests（按 owner 过滤）/ listAllModelRequests（全库，跨会话累计统计）
diffs(id AUTOINCREMENT PK, session_id IDX, message_id IDX, changes_json, unified_diff, created_at,
      workspace_id, checkout_root_at_creation, project_relative_path_at_creation, workspace_generation)
workspaces(id PK, project_id IDX, kind, state, associated_session_id IDX, updated_at, payload(完整 JSON))
workspace_operations(id PK, idempotency_key UNIQUE, project_id IDX, workspace_id IDX, state, updated_at, payload(完整 JSON))
requirements(id PK, project_id IDX, type, title, status, created_at, updated_at, payload(Requirement 完整 JSON))
         -- 项目级需求看板条目（键控 project_id）；时间列 TEXT 存 epoch 毫秒字符串（等长串字典序 == 数值序）；
         -- summary/detail 只在 payload（详情按 id 取）；idx_requirements_project
requirement_revisions(requirement_id IDX, revision_note, created_at, payload(RequirementRevision 完整 JSON))
         -- 修订记录（审计追踪）；一切 update 强制 append（revisionNote 必填），changedFields 由 Manager 比对旧/新派生；
         -- idx_requirement_revisions_req
documents(doc_id PK, project_id IDX, session_id IDX, message_id IDX, block_index,
          title, path, mime_type, content_hash, size_bytes, line_count, char_count,
          status, content_md, created_at, read_at INTEGER DEFAULT 0, UNIQUE(message_id, block_index))
          -- artifact 物化索引：path 指向 projects/<projectId>/documents/<year>/<docId>.md；
          -- content_md 是正文备份（文件缺失可重建）；用途=文档正文存档 + 按 (projectId, docId) 的 HTTP / reader 读取兼容
          -- （GET /v1/projects/{projectId}/documents/{docId}）；idx_documents_project_doc/session/message
doc_center_reads(project_id, doc_id, read_at DEFAULT 0, PRIMARY KEY(project_id, doc_id))
          -- 文档中心已读状态（项目键控，与磁盘 docs/ 解耦；meta.json 不存消费状态）
```

**文档物化与旧信封迁移（2026-12）**：`ArtifactScanner` 把 COMPLETED assistant 消息文本切成 `Text` / `Artifact` / `Reference` 段：开闭标签齐全的正文块是 `ArtifactSegment.Artifact`（title/type/body），已落盘的自描述紧凑标签是 `ArtifactSegment.Reference`（title/docId/url/lines/chars，无正文无闭标签），未闭合只留原文 `Text`；物化器只处理 Artifact 段，重跑不会把 Reference 段误当新文档。`ArtifactMaterializer` 在 turn 收尾、`MESSAGE_COMPLETED` 前按 turn 扫描全部 assistant 消息，先由 `DocumentFileStore` 原子写 `projects/<projectId>/documents/<year>/<docId>.md`，再写 `documents` 行，全部成功后用 `HistoryStore.updateMessage` 做文本级替换——把正文块换成 `ArtifactReferenceTag.format(...)` 生成的自描述紧凑标签 `<mederi artifact ... docId="..." url="..." lines="..." chars="..."/>`（保留标签前后 Text）；失败保留原文，启动时 `reconcileCompleted()` 幂等补做。**启动迁移**：`ArtifactEnvelopeRestore.restoreAll()`（`…/artifact/ArtifactEnvelopeRestore.kt`，`Mederi.artifactEnvelopeRestore` 与物化器同源 Store）在 `MederiAiCore.initialize()` 后台对账前执行，跨会话把存量 `MessagePart.DocumentRef` 按 `(session.projectId, docId)` 从 `documents` 索引取元数据换成同款紧凑标签并删除紧邻的空白 Text 改写残留；索引行缺失或 `contentMd` 空白时原样保留 DocumentRef，删空消息的情形也保留，单条失败只记日志，重跑幂等。**读取是纯读**：`MederiAiCore.listMessages/listMessagesPage` 不再在返回前调用 `materializeSession`（旧 `materializeSessionArtifactsBeforeRead` 兜底已删除）；`documents` 表只承担正文存档和 HTTP / reader 按 docId 读取兼容，不构成读取前的物化钩子；`DocumentRef` 类型与多态注册保留供存量/兼容路径使用。`SqliteHistoryStore.delete/rollbackTo` 通过可选 `DocumentCascade` 在同一事务删 documents 行、提交后删文件，文档生命周期跟随消息（项目可见、消息所有，不做修订）。

**引用存在性守卫（2026-12）**：`ArtifactReferenceGuard`（`…/artifact/ArtifactReferenceGuard.kt`，由 `Mederi.create` 与物化器同源装配并注入 `SessionManagerImpl`）用与 `Mederi.readProjectDocument` 完全一致的判据校验紧凑标签：`findByProjectDoc(projectId, docId) ?: findByDoc(docId)` 有行，且 `contentMd` 非空或索引 path 指向的项目文档文件可读，才算真实文档；否则视为悬空引用，就地降级为普通文字 `{title}（文档未生成）`（按 `ArtifactScanner` 给的 rawStart/rawEnd 切片，从后往前替换，不用正则）。**持久清理**：`ArtifactMaterializer.materializeMessage` 在同一 replacements 列表里同时处理 Artifact 落盘与悬空 Reference 降级，changed 即 `HistoryStore.updateMessage` 写回，`MaterializeResult.degradedReferences` 计降级数；turn 收尾物化与启动 `reconcileCompleted()` 都清存量，降级后文本不再含 `<mederi artifact`，二次对账幂等（有效引用保留时不产生替换也不写回）。**读取仅内存降级**：`SessionManagerImpl.listMessages/getMessage` 在 guard 非 null、会话 projectId 非空时对 assistant 消息的 Text parts 调 `sanitizeAssistantMessage`，只改返回值实例，绝不调用 `updateMessage`；有效引用与真实文档行为不变。

**汇报文档归档进文档中心 log（2026-12）**：`ArtifactMaterializer` 构造注入可选 `ProjectDocStore`（`Mederi.create` 传入与 DocCenterTools/PlanRegistry 同源的实例，纯内存/测试省略时为 null 即只走旧链路）。每篇 Artifact 在 documents 文件 + 索引写完后，**附加**调 `ProjectDocStore.create(category="log", title=artifact.title, content=artifact.body, author=会话标题字符串快照)` 落到 `projects/<projectId>/docs/log/<docId>/meta.json + v1.md`；这不是迁移，旧 `documents/` 哈希文件名与 `documents` 表（消息↔文档引用索引、`getProjectDocument` 旧路径）全部保持。docId 是 Store 的人类可读 `YYYY-MM-DD-标题短名-<8位消息身份hex>`（不复用哈希 docId）；重复物化先按身份后缀 `ProjectDocStore.list` 查重命中即复用，避免 Store 的递增后缀造成重复条目。归档失败只 `DebugLog.error` 一行、不回滚 documents 主链路；成功路径三处写盘齐全。UI 文档中心入口由后续子任务接入。

## 6. Koog 执行引擎（`…/koog/`，package 实为 `xyz.mederi.infrastructure.koog`）

### 6.1 类图

```mermaid
classDiagram
    class SessionManagerImpl {
        -eventBus: MutableSharedFlow~MederiEvent~
        -turnExecutor: TurnExecutor
        +sendMessage(id, request)
        +resolveQuestion(id, qid, answers, declined, declineReason)
        +resolvePlanApproval(id, planId, approved)
        +compressHistory(id)
        +contextUsedTokens(id) Int   % 当前上下文占用唯一入口(aiViewContextUsedTokens,与压缩判定同源)
        +events() Flow
    }
    class TurnExecutor {
        -activeJobs: ConcurrentHashMap
        -questionRequesters / planApprovalRequesters
        -subagentRunner: SubagentRunnerImpl
        -subagentManager: SubagentManager   % 异步子代理生命周期管理（spawn 返回 agentId 不阻塞）
        -backgroundTaskManager: BackgroundTaskManager  % 后台任务（Command / Timer）生命周期管理：终态经 eventBus → handleBackgroundTaskTerminalEvent 组装 <event_message> 唤醒父 turn；abort/abortAndJoin/rollbackAndJoin 级联 stopAllForSession
        -apiKeyResolver: ApiKeyResolver     % API Key 统一真理源解析器（进程级共享记忆）
        -browserTaskManager: BrowserTaskService?  % 浏览器任务管理（持有 BrowserRegistry）
        -onTurnDiff: ((TurnDiff) -> Unit)?  % turn 结束 diff 回调（子代理用此把改动合并进父 turn）
        -pendingEventMessages / pendingSteerings  % 子代理终态 <event_message> 队列 / Steering 插话队列（按会话）
        +sendMessage(sessionId, request, subagentRole?)
        +steerMessage(sessionId, request) +pollSteering(sessionId) SteeringItem?  % Steering 工具边界注入（见 §6.2）
        +getSubagentReport(agentId) SubagentReportData?
        +listBackgroundTasksForSession(sessionId) List<BackgroundTaskEntry>  % 后台任务直读（→ BackgroundTaskManager.listForSession）
        +stopBackgroundTask(taskId) String?  % 后台任务主动停止（→ BackgroundTaskManager.stop）
        -sendMessageInternal(sessionId, inputLock, request, ...)   % 持有会话输入锁，落库后启动 job；收尾沿用同一把锁
        -runTurn()               % preflight 压缩 → ToolFactory → buildTurnAgent → agent.run
        -buildTurnAgent()        % KoogClientFactory/ModelBuilder/ParamsBuilder + Strategy + ChatMemory
        -buildUserMessage()      % 构建用户消息（原文落库，支持 hiddenFromUi 标记）
        -launchStreamConsumer()  % StreamFrame → MESSAGE_DELTA
        -preflightCompressionIfNeeded()  % >可配置阈值（默认 20%）窗口先压缩
        +abort(id) +abortAndJoin(id)
        +resolveQuestion(..., declined, declineReason) +resolvePlanApproval(...)
        +compressHistory(id) -compressOnce()
        -retryWrapped(client)
    }
    class HistoryStoreChatHistoryProvider {
        +ctor(historyStore, diagnostics, toolTimings, includeImages=true)
        % includeImages=false = AI 视图剔除用户图片（按模型图片能力过滤）
        +load(conversationId) List~KoogMessage~    % aiViewWindow 窗口 → toKoogMessages(window, includeImages)
        +store(conversationId, messages)           % 按 id 过滤回显 → 指纹 reconcile + SUMMARY 插入
        {static} +aiViewWindow(historyStore, sessionId)
        {static} +insertMarker(historyStore, sessionId, note)
        {static} TLDR_PREFIX = "TLDR:"
    }
    class KoogMessageMapper {
        <<object>>
        +toKoogMessages/toKoogMessage(Mederi→Koog, includeImages=true)
        % includeImages=false 剔除用户 Image part（AI 视图层按模型图片能力过滤，历史存储不受影响）
        +fromKoogMessage/fromKoogUserMessage(Koog→Mederi)
        +createUserMessage(parts)
    }
    class MederiAgentStrategies {
        {static} MEDERI_INPUT_PERSISTED 哨兵输入
        +mederiSingleRunStrategy(persister?)
        +mederiSingleRunStrategyWithCompression(config, persister?)
        +compressOnlyStrategy(strategy)
    }
    class MederiCompressionStrategy(contextWindow, keepLastMessages?, autoRecentKeepRatio?) {
        +compress(llmSession, memoryMessages)
        % token 预算驱动：自动保留段=窗口×min(30%, 阈值/2, 4%)（默认 4%，压缩后总占用<5%）、旧消息按窗口×0.5 分批压缩、单条超窗口×0.9 最旧优先 head-trim、多批合并单条 TLDR；无可用旧内容时静默跳过，不发 RUNNING/IDLE
        % keepLastMessages 非 null = 手动模式（recent = 最后 K 条，其余全压）；null = 自动模式（预算切分）
    }
    class CompressionPlanner {
        +planCompression(messages, contextWindow, keepLastMessages?, recentKeepRatio?) CompressionPlan
        +compactionSkipReason(messages, contextWindow, recentKeepRatio?) String?
        +manualCompactionSkipReason(messages, contextWindow) String?
        +combineBatchSummaries(summaries) String
        % 常量 COMPRESS_BATCH_BUDGET_RATIO=0.5 / RECENT_KEEP_BUDGET_RATIO=0.3 / AUTO_COMPACT_TARGET_RATIO=0.04 / COMPRESS_HARD_CAP_RATIO=0.9 / MIN_COMPRESSIBLE_TOKENS=16_000 / MANUAL_KEEP_LAST_MESSAGES=3
    }
    class TurnIncrementalPersister {
        +ctor(sessionId, historyStore, diagnostics, eventBus?, toolTimings?, turnId?, includeImages=true, workStartedAt?, ...)
        +persistAssistant(response)          % turn 内增量落库防崩丢；带 MessageDiagnostics + withAssistantDuration
        +persistToolResults(results, id?)    % 可选共用 id 与 Prompt 一致，按 id 去重不重复；落库即回填 withToolTimings
    }
    class SubagentRunnerImpl {
        +run(task, briefing, plan?, role, directories, aiModel, reasoningLevel, projectId, parentSessionId, apiKeyId?, planId?, executorSubtaskIndex?, planStore?) String
        % 内存 InMemory store + 独立 TurnExecutor，等终态事件取最后 ASSISTANT
        % 注入 mcpConnector + skills（父 TurnExecutor 透传）；MCP 走 McpLazyTools 懒加载，skills 目录按角色判定
        % 子代理 TurnExecutor 构造时设 onTurnDiff 回调：结束时把 TurnDiff 经 ParentDiffRegistry.mergeInto 合并进父 turn 的 diffTracker
        % executorPlanId/subtaskIndex 非 null 时把 touched files flush 到 Subtask.executorTouchedFiles
        % 传入 scope=继承调用方协程上下文（CoroutineScope(coroutineContext + SupervisorJob())）——
        % 外部取消能级联取消内部 turn；CancellationException 重新抛出不吞
    }
    class SubagentManager {
        +spawn(...) String agentId   % 后台协程跑 SubagentRunner.run，立即返回 agentId
        +status(agentId) String      % RUNNING/COMPLETED/ERROR/STOPPED/NOT_FOUND + modelName/reasoningLevel 元数据
        +stop(agentId) String        % cancel job + 部分结果
        +getReport(agentId) SubagentReportData?  % 汇报直读（已落盘读文件，未落盘回内存完整 result；NOT_FOUND 经 retired 恢复记录）
        +stopAllForSession(parentSessionId) Int  % abort/abortAndJoin 级联收割本会话 RUNNING 子代理（幂等，返回取消数）
        +runningCountForSession(parentSessionId) Int  % 查询父会话 RUNNING 子代理数（纯读；STATUS 拦截/SPAWN runningCount/事件冲刷延后共用）
        % agents: ConcurrentHashMap<agentId, BackgroundAgent>；全状态收敛在此表
        % BackgroundAgent 记录 parentSessionId/aiModel/reasoningLevel/task/briefing（元数据）
        % eventBus 可选注入：spawn 发 SUBAGENT_STARTED（全量元数据），终态发 COMPLETED/ERROR/STOPPED
        % （NonCancellable 包裹 emit——STOPPED 处于取消路径，裸 emit 会被吞）；sessionId=父会话
    }
    class SubagentAsyncTools {
        % agent_status / stop_agent 两个工具，仅主代理可调（wait_agent 已删 2026-09-25）
    }
    class RetryableLLMClient {
        +execute/executeStreaming/executeMultipleChoices
        % 只重试临时故障；首帧后不重试；CancellationException 永不
        {static} +isTransientError(e)
    }
    TurnExecutor --> HistoryStoreChatHistoryProvider : ChatMemory 桥
    TurnExecutor --> MederiAgentStrategies : graphStrategy
    TurnExecutor --> TurnIncrementalPersister
    TurnExecutor --> SubagentRunnerImpl
    TurnExecutor --> SubagentManager
    SubagentManager --> SubagentRunnerImpl
    TurnExecutor --> RetryableLLMClient : retryWrapped
    TurnExecutor --> ToolFactory
    MederiAgentStrategies --> MederiCompressionStrategy
    HistoryStoreChatHistoryProvider --> KoogMessageMapper
    TurnIncrementalPersister --> KoogMessageMapper
    SessionManagerImpl --> TurnExecutor
```

### 6.2 TurnExecutor 关键语义（`…/koog/TurnExecutor.kt`）

- **sendMessage 流程**：`sendMessage` → 失败置 ERROR + 经 `ErrorCollector.collect` 收集（分类/堆栈/cause 链/诊断报告入内存历史 + DebugLog）→ 发 MESSAGE_ERROR（rich payload）再上抛 → `sendMessageInternal`：
  1. RUNNING 校验 → 读 project → `planStoreForProjectOrNull(session.projectId)`（`projectsDir == null` 的纯内存模式返回 null，不抛）/ `Notebook(listOf(project.directory))` → `planStore?.loadBySession(sessionId)` 组装 activePlanContent（null → 整段跳过，对话与子代理照常；`Current: Subtask N` 指针 + Progress；**spec 只挂活跃子任务**：IN_PROGRESS 优先否则 nextPending）
  2. activeTodoContent（仅无活跃 Plan 时，互斥防两份进度真理源；`renderTodoContent(todos)` 为初装与请求前刷新共用的唯一渲染；空列表 → null 不挂段）
  2b. `refreshSystemPrompt` 闭包（对工作主代理恒存在，skills 为 null 也在）每次 LLM 请求前重算两处：skills 名单变化，或主代理 `# Current Todo` 列表渲染结果变化（`runCatching { sessionStore.get(sessionId)?.todos }` 读最新值，读失败按空列表处理）——任一变化即整份重建 system（`composeSystemPrompt`），都不变返回 null 不重建（前缀缓存字节级不变）；有活跃计划（turn 开始 `loadBySession` 非空）时 todo 段恒不挂，刷新不改这一判据。另构造 `todoReminder` 闭包（仅 `isWorkingMain` 传入）：每次发请求前调用 `TodoReminder.count(prompt.messages)` 从尾部扫描两个计数（距最近一条含 `update_todo` 工具调用的助理消息、距最近一条文本含 `Todo reminder:` 的用户消息；该锚点本身不计，只含推理块的助理消息跳过），`turnsSinceWrite >= 10 && turnsSinceReminder >= 10` 且无活跃计划时返回 `TodoReminderInjection`（id `msg_<uuid>` + 文案含当前列表渲染）——策略层 `collectAndPersistStreamingResponse` 追加为 user 消息并调 `TurnIncrementalPersister.persistHiddenUserMessage` 以 `hiddenFromUi = true` 落库（失败只记日志、不抛）；契约测试 `core/src/jvmTest/kotlin/xyz/mederi/koog/TodoMidTurnRefreshTest.kt` 与 `TodoReminderContractTest.kt`。
   3. `SystemPrompts.build(...)` / `SystemPrompts.forSubagent(...)` / `SystemPrompts.forAssistantMain()` 渲染 profile 静态骨架 → `SystemPrompts.withSkillsForRole(base, skills.list(), activeFullTexts, isAssistantMain)`：工作主代理 / EXECUTOR / RESEARCHER 常驻 skills 目录清单，助理纯聊天面排除；已激活 skill 全文对所有角色一律注入 → 仅工作主代理（sessionType==WORK）经 `SystemPrompts.withProjectRules(prompt, agentsFileLoader.loadInstructionChain(project.directory))` 追加 AGENTS.md 指令链段（助理主代理是纯聊天面；子代理由任务/spec 携带约束；读取失败不阻塞 turn，见 §7.4）
  4. 解析 effectiveModel/effectiveReasoningLevel + activeApiKeyId（= `request.apiKeyId`）→ 回写 `sessionStore.updateAgentConfig`（含会话级 apiKeyId，null = 该供应商默认 key）
  5. **durable-first**：`buildUserMessage`（原文入库，不附带文本隐藏标记；环境与时间信息在系统提示词 `EnvironmentInfoProvider`）→ `historyStore.append`（用户消息先落库）
  6. 置 RUNNING → PlanApprovalRequester 入 map → `scope.launch { runTurn(...) }`
- **runTurn**：按会话复用当前工作轮次的 `TurnDiffTracker`（`turnDiffTrackers`，同一轮内的断流续写 / 子代理唤醒续跑继续累计此前的文件改动；仅在 `activeTurnIds` 真正结束——无待续子代理交付 / 中止 / 异常收尾——时 `clearTurnDiffTracking` 移除并注销）→ `ParentDiffRegistry.register(sessionId, diffTracker)`（注册同时把父 turn 缺席期间暂存的子代理改动并进 tracker）→ `preflightCompressionIfNeeded`（`aiViewContextUsedTokens` > 可配置阈值（默认 20%）窗口先 compressOnce，与 UI 显示同源；失败不阻塞但原因回灌 streamWarning → MESSAGE_COMPLETED/MESSAGE_ERROR 的 warning 字段对用户可见）→ 建 QuestionRequester → 组装 `AgentsSubtreeDiscovery`（AgentsFileLoader.discoverSubtree + 会话级去重 registry `agentsDiscovered[sessionId]`，v1 内存态）→ `ToolFactory.build`（透传 agentsDiscovery 给 FileSystemTools 做 AGENTS.md 子树懒发现，见 §7.4）→ **llmClient 统一构建（2026-10 轮询）**：`apiKeyResolver.resolve(provider.id, apiKeyId)` 后检测 `resolvedKey.keyId == API_KEY_ROTATION_ID`（轮询哨兵）→ 全量 key 明文建 `RotatingLLMClient`（计数器 `RotatingLLMClient.getCounter(resolveRotationSessionId(sessionId))`——子代理 turn 传 `rotationSessionId` 时与父共享轮询序）再 `retryWrapped` 包 `RetryableLLMClient`（**settingsProvider 每次重试决策实时读唯一真理源 ProviderManager 的 `autoRetryEnabled+retryMaxDelaySeconds` 双字段解析**：autoRetryEnabled=false=不重试、临时故障立即上抛；null=全局默认 `LlmRetryConfig` 区间；0=无延迟立即重试；N≥1=随机 1~N 秒；服务端 Retry-After 建议仍优先（开关关闭时忽略）；turn 运行中改设置立即生效，供应商被删/读取失败回退 turn 启动快照）；未命中 → 单 key client 包 `RetryableLLMClient`；`compressOnce` 同源检测（resolve 后命中哨兵同样 RotatingLLMClient+RetryableLLMClient，与 runTurn 共用同一计数器——压缩也轮换 key）→ `buildTurnAgent(llmClient=…)` → `agent.run(MEDIERI_INPUT_PERSISTED, sessionId)`（哨兵输入：用户消息已落库，LLM 节点不再追加）→ newContextFlag 消费（insertMarker）→ 完整交付置 IDLE + MESSAGE_COMPLETED；断流先有限续写，耗尽或无完整交付发 MESSAGE_ERROR（带 ErrorRecord payload：`error/errorId/fullDiagnostic/errorSeverity=WARNING` → 客户端 ErrorBoard 展示+可展开详细报告，另带 `warning` 人类提示文本；HTTP 状态码/网络异常/提前关闭+已收帧数字符数）→ diffTracker.captureSnapshot + diffStore.save（tracker 注册不再在 runTurn finally 注销，保留到工作轮次真正结束；若构造时传入 `onTurnDiff` 回调，则把最终 TurnDiff 经回调上交——子代理 turn 用此机制把改动合并进父 turn 的 diffTracker，修复"turn 改动摘要不含子代理改动"）。错误分类：`RetryableLLMClient.isTransientError` 或 `record.severity == ErrorSeverity.RECOVERABLE`（含限流/网络中断/HTTP2流重置） → IDLE + MESSAGE_ERROR（环境态可恢复，不标 ERROR）；否则 ERROR + MESSAGE_ERROR。所有错误路径统一经 `ErrorCollector.collect` 生成 MESSAGE_ERROR 的 rich payload（见 §11 事件表）。
- **buildTurnAgent**：`llmClient`（runTurn 构建传入，见上；哨兵命中=RotatingLLMClient+RetryableLLMClient，否则单 key + RetryableLLMClient）→ `KoogModelBuilder.build` → `KoogParamsBuilder.build` → `prompt(sessionId, params){ system(...) }` → AIAgentConfig（maxAgentIterations=3000 + KotlinxSerializer ignoreUnknownKeys/explicitNulls=false，无 coerceInputValues——非法枚举/null 抛 kotlinx 原始错误回喂模型自纠）→ 安装 ChatMemory.Feature（HistoryStoreChatHistoryProvider + system 前置 PreProcessor 保缓存）与 EventHandler.Feature（onLLMStreamingFrameReceived→frameChannel；TurnIncrementalPersister 在对话与压缩请求发起、End 到达时写账本并发用量事件；onToolCallStarting/Completed/Failed→TOOL_CALLED/TOOL_RESULT + toolTimings）→ graphStrategy：有 contextWindow 时 `mederiSingleRunStrategyWithCompression(HistoryCompressionConfig(isHistoryTooBig = used > threshold（默认 20%）, MederiCompressionStrategy(contextWindow, autoRecentKeepRatio = autoRecentKeepRatio(threshold))), incrementalPersister, pollSteering)`，否则 `mederiSingleRunStrategy(incrementalPersister, pollSteering)`（pollSteering = 工具边界 Steering 注入钩子，传 `{ pollSteering(sessionId) }`，见下）。
- **abort**：cancel job、cancelAll requester、置 IDLE、经 `ErrorCollector.collect(CancellationException)` 发 MESSAGE_ERROR（分类 CANCELLED / 严重级 WARNING）。**abortAndJoin**：cancelAndJoin 等旧 turn 死透（rollback 必须用，防收尾落库复活已删消息）；同时 `stopAllForSession` 级联收割子代理 + 清掉本会话的 `pendingEventMessages` / `pendingSteerings` 队列。
- **统一输入与插话（2026-10）**：`sendMessage(sessionId, request)` 按会话串行接纳，`SendMessageRequest.messageId: String?=null` 稳定 ID 去重；运行中输入先以完整 parts 落库为 `pendingSteering=true`，安全边界消费后原子改为 false。`steerMessage` 仅兼容别名。`SteeringItem` 保留完整 parts/稳定消息 ID，不再只注入 Text。等待 question/plan 走中性解除挂起，输入调度归 Core；取消/异常不静默删除持久化输入。详见 04-flows §2.1。
- **resolveQuestion（跨 turn 收答案）**：同 turn 有存活 requester 时仍走内存 CompletableDeferred 唤醒，id 不匹配且仍有挂起如实返回 false；requester 已亡故（旧 turn 结束/进程重启）时按本会话最新一条无 ToolResult 的 `ask_user` 调用，从真实工具入参解码问题并映射答案，补写 ToolResult、发 QUESTION_RESOLVED，再以 `hiddenFromUi=true` 的内部消息启动新 turn 让模型续跑；无挂起调用返回 false（不伪造成功）。答案落库即成功，续跑失败只记日志。**拒绝语义**：`declined=true` 时走 `QuestionRequester.reject(questionId, reason)`（`QuestionResult.reason` 携带原因），同 turn 与跨轮补交分支都把工具结果写成结构化 `AskUserResult` JSON（`{"answers":[],"declined":true,"declineReason":"…"}`；原因空白则为 null）；`declined=false` 且 answers 为空的老路径仍写旧拒绝句 `User declined to answer the questions.`。
- **跨 turn 计划批准**（`resolvePlanApproval`）：同 turn 批准经内存 CompletableDeferred 唤醒挂起的 write_plan 协程（不落内部消息）；requester 已消亡（旧 turn 结束/进程重启）时只有"批准"有意义——校验计划仍 PENDING_APPROVAL 且会话匹配、非终态 → `updatePlan` 落盘 APPROVED + 发 PLAN_APPROVAL_RESOLVED → 经 `sendMessageInternal` 发一条 `hiddenFromUi=true` 的**内部消息**（UI 不渲染、AI 可见的完整执行指令）启动新 turn，AI 读到 Active Plan=APPROVED 后自行走 execute 链（generate_spec → spawn → verify）；拒绝（approved=false）→ `rejectPendingPlan`：校验 PENDING_APPROVAL + 会话匹配 → `PlanStore.voidPlan(draft, "用户跨 turn 拒绝：计划未获批准")` 置 VOIDED 原地留痕 → 发 PLAN_PROGRESS(voided) + PLAN_APPROVAL_RESOLVED(approved=false) → 返回 true（2026-12-12 C4 闭环：拒绝有终局、审批卡随事件消失、可幂等重试）。
- **`injectNeutralPlanToolResult`**：计划待批准时用户直接继续对话（sendMessageInternal 检测到 hasPendingPlanApproval）——abortAndJoin 旧 turn 前，主动给悬空的 write_plan 工具调用补写一条**中性 ToolResult** 落库（`PlanTools.USER_REPLIED_NEUTRAL` 语料：非批准/非拒绝/非作废）——下一轮 AI 视图无悬空 tool call，且语义中立，绝不会被误读成"拒绝"（abort 取消的 plan 协程其真实返回不落盘，此主动落库是中性结果的唯一权威写入）。
- **launchStreamConsumer**：StreamFrame → MESSAGE_DELTA（text/reasoning/tool_call 帧；空名续片过滤；**事件发射统一过 `SubagentProgressBatch`（默认 120ms）**：text/reasoning delta 同 messageId/sessionId/type 合并、其余事件为屏障先冲刷 pending 再原样直发（与子代理流同语义，防每帧直发打满下游观察管道），流结束/异常/取消在 finally `flushNow` 冲刷尾部；StreamTimingLog/StreamTrace 采样仍在合并前逐帧；**End 无 finishReason 置断流警告——经 `ErrorCollector.collectWarning`（phase=streaming）生成 WARNING 级 ErrorRecord**（`服务器关闭连接但未发送结束标记（已收 N 帧/N 字符）`），**ErrorContext 含 providerId/providerName/modelId/modelName**（由 runTurn 传入），`failureMode=PREMATURE_CLOSE`（责任方=服务端/代理），`detail` 拼入 `StreamCloseDiagnostics.summary()`（流关闭模式/责任方判定/已收行数字节数/持续时间/最大间隔/最后 5 条原始 SSE 行/非 data: 错误信号行）——诊断来自 `MederiOpenAILLMClient.lastStreamDiagnostics`（onCompletion 写入），记录在恢复耗尽时随 MESSAGE_ERROR 的 ErrorRecord payload 传给 UI 统一错误出口（ErrorBoard）；流消费异常经 `ErrorCollector.collect`（phase=streaming，含 provider/model 上下文）统一提取 HTTP 状态码/网络异常类型后置警告，警告文案 = `流式中断：<ErrorRecord.formatShortMessage()>（已收 N 帧/N 字符）`，ErrorCollector 内部完成日志+入历史）。
- 内部 `TrackingHistoryProvider`：包装 HistoryStoreChatHistoryProvider 记录 storeCalled 观测回写时机。

### 6.3 HistoryStoreChatHistoryProvider 核心设计

**对话历史只有一套（全量保存 UI 可见），AI 视图是它的窗口**：
- `load` = `aiViewWindow(historyStore, sessionId)`（最后一条 SUMMARY 及其后的消息）→ `KoogMessageMapper.toKoogMessages(window, includeImages)`。`includeImages` 为构造参数（默认 true）；`false` 时剔除用户 Image part——AI 视图按当前模型图片能力过滤。回放同时略过空白正文及映射后没有内容的消息，历史存储不受影响。
- `store` = Koog 消息映射回 Mederi Message（withDiagnostics/withAssistantDuration/withToolTimings 补诊断）→ **先按 id 过滤**：已在库中的消息（AI 视图回显）直接剔除——库是含图片等全量字段的真理源，无图 AI 视图回显不得覆盖带图历史；id 过滤后 freshIncoming 与 existing 无交集，兜底 replace 用 `existing + freshIncoming` 无重复 → **reconcile 回写**：压缩场景（首条 TLDR 未落库）按内容指纹 `signature(message)`（含 ToolCall/ToolResult 的 `id` 即 `toolCallId`）对齐、**插入** SUMMARY 标记（不删已有消息）；常规场景对齐后只 append 新消息；对齐失败退回整体 `replace(existing + freshIncoming)`。
- `insertMarker(historyStore, sessionId, note)`：new_context 标记。

### 6.4 MederiAgentStrategies（graph 节点）

- 哨兵 `MEDERI_INPUT_PERSISTED = "\u0000mederi_input_persisted\u0000"`。
- `mederiSingleRunStrategy(persister?, pollSteering?)`：统一由私有 `buildMederiSingleRunStrategy` 构建，包含：`call_llm_streaming`（`collectAndPersistStreamingResponse` → `toAssistantMessagePrepared` 合并续片后经 `prepareInboundToolArguments(toolName, arguments, descriptor?)` 仅做纯 JSON 符号笔误修复与 schema 引导的类型外壳矫正再严格校验；不可修复的非法 JSON 工具调用以占位 JSON `{"_invalid_json_syntax":true}` 存入 prompt 并在 `filter_valid_tool_calls` → `nodeExecuteTools` / `empty_tool_results` → `merge_malformed_tool_results` 旁路生成 `ToolResultKind.ValidationError` 回喂模型——回喂内容为 Harness 通知 `formatMalformedToolArgumentsNotice`（首行 `[Harness notice — not a message from the user]`，带 `briefProblem(exact=true)` 的精确行列/字符/原因，要求模型本轮不再调用该工具、改用文字向用户说明并请用户在下条消息回答），不发射 `MESSAGE_ERROR`、不中断 turn；同一轮响应仍继续执行其他正常工具调用。容忍轮数 `MAX_CONSECUTIVE_MALFORMED_TOOL_JSON_ROUNDS = 1`：下一轮仍出坏参数即按脱敏 `JsonRecordException` 失败（保留已生成正文/推理），不再消耗轮次自纠；忽略合并后的空白正文）→ `send_tool_results`（先 `withNonEmptyToolOutputs()` 把所有工具的零输出/纯空白输出统一为占位文本 `(no output)`——对齐 opencode，严格 Responses 端点把 `"output": ""` 判为缺少必填参数 400；再生成稳定 `toolResultId`，先 `persistToolResults(results, id)` 再将同 ID `Message.User` 注入 prompt；**工具边界 Steering 检查**——`pollSteering()` 有插话队列项时包 `<user_intervention>` user 消息注入并落库）；**有 Tool.Call 走工具节点，其余响应走 Steering 检查及结束节点**（包括空响应、纯推理；保留 TurnExecutor 对未交付响应的判断和恢复）。私有 `mergeFragmentedToolCalls` 合并 deepseek 型分片工具调用续片。`SteeringItem(sessionId, text, request, timestamp)` 为同文件顶层 data class。
- `mederiSingleRunStrategyWithCompression(config, persister?, pollSteering?)`：同上 + `nodeCompressHistory`（Koog 原版，条件 isHistoryTooBig），压缩后进入共用的 `send_tool_results`。
- 普通对话的三个流式请求节点共用私有 `AIAgentLLMWriteSession.requestTurnStreaming(): Flow<StreamFrame>`。内部 `Prompt.withCompactionContinuation(): Prompt` 仅在开头为 TLDR 摘要且缺少普通用户内容时返回带 `user` 续跑指令的请求副本，原 Prompt 用于 ChatMemory 回写。
- `compressOnlyStrategy`：单节点压缩（手动压缩 mini agent 用，maxAgentIterations=10）；`compressOnce` 构造策略时同样传入 `model.contextWindow`。

### 6.5 压缩（MederiCompressionStrategy，`…/koog/MederiCompressionStrategy.kt`）

`compress(llmSession, memoryMessages)`：压缩源 = `llmSession.prompt.messages`（ChatMemory preprocessor 在 compress 节点前已把 load 的历史装进 prompt；`memoryMessages` 参数在该 Koog 版本实测为空，不可用作压缩源）。构造函数接收 `contextWindow`、`keepLastMessages` 与 `autoRecentKeepRatio`——token 预算的唯一真理源，与 UI 上下文概览同源；`contextWindow` 为 null 时由规划器用防御性默认窗口兜底；`keepLastMessages` 为 null 是自动压缩模式（预算切分），非 null 是手动压缩模式（按条数切分，见下段），自动模式把保留比例作为 `recentKeepRatio` 透传给 `planCompression`，手动模式只按条数切分。压缩由 `CompressionPlanner`（`…/koog/CompressionPlanner.kt`）规划：`planCompression(messages, contextWindow, keepLastMessages?, recentKeepRatio?)` 按预算切分——自动保留原文 ≤ 窗口×min(30%, 阈值/2, 4%)（默认 4%，给摘要留余量使压缩后总占用低于窗口 5%；至少 1 条）、更早消息按窗口×0.5 的批预算分批、单条超窗口×0.9 最旧优先丢弃（head-trim，仅影响 AI 视图，HistoryStore 全量历史不删）。逐批 `requestLLMWithoutTools()` 生成小结（批内 prompt 换为该批 + SUMMARY_PROMPT），`combineBatchSummaries(summaries)` 合并为一条以 `TLDR:` 开头的总结（多条用 `---` 分隔并剥掉重复前缀，维持单 SUMMARY 标记语义）；结果 = `system + TLDR + recent`。SUMMARY_PROMPT 要求首行 `TLDR:`，五节：关键决策/用户讨论情况/未完成讨论/当前阶段/关键记忆。预算判定与 UI 显示共用的 token 口径由 §6.6 `aiViewContextUsedTokens` 给出（内部按窗口首条是否 SUMMARY 在 `estimateTokens` / `contextUsedTokens` 间二选一）。策略先规划再发 STATUS：`olderBatches` 为空或旧消息少于 2 条时静默返回，不触发 `onCompactionStart`/`RUNNING` 或 `IDLE`。

`planCompression(messages, contextWindow, keepLastMessages = null, recentKeepRatio = 0.3)` 两种切分模式：`keepLastMessages == null`（自动压缩）按 token 预算从尾部累积保留段 ≤ 窗口×min(30%, 阈值/2, 4%)（默认 4%）；非 null（手动压缩）**按条数**切分——recent = 最后 K 条原文、其余全压，不再看自动保留预算。两种模式共用工具配对守卫（recent 首条不得是孤立 tool result）、older 按窗口×0.5 分批、单条超窗口×0.9 head-trim。

两个预检纯函数（供调用方在发起压缩前判定是否空转）：`compactionSkipReason(messages, contextWindow, recentKeepRatio?)`（自动路径，保留比例需与实际压缩一致，older 为空 → `low_tokens`、older < 2 条 → `too_few`）；`manualCompactionSkipReason(messages, contextWindow)`（手动路径，额外先过与窗口无关的**绝对门槛** `MIN_COMPRESSIBLE_TOKENS=16_000`：总量低于它一律 `low_tokens`，"高于 16k 即可压"；再以 `MANUAL_KEEP_LAST_MESSAGES=3` 跑 keepLast 模式规划，`low_tokens` / `too_few` 判定同自动路径——`too_few` 防止可压缩旧内容仅剩 1 条时压完反而变大）。

### 6.6 TokenEstimator（`…/tools/TokenEstimator.kt`）

token 估算统一入口（真实值优先，估算兜底）：`estimateTokens/contextUsedTokens`（domain 消息与 Koog 消息双重载）；`weightedTokens`：ASCII 4 字符/token、CJK 1.1 字/token、图 2000、其他 50。

**`aiViewContextUsedTokens`（`…/koog/ContextUsage.kt`，package `xyz.mederi.infrastructure.koog`）=「当前上下文占用」唯一真理源**：读 `HistoryStoreChatHistoryProvider.aiViewWindow`（最后一条 SUMMARY 及其后）→ 窗口首条是 SUMMARY（已压缩）时走 `estimateTokens` 按窗口实际内容加权估算（压缩后 Assistant 消息的 inputTokens 反映的是压缩前的大上下文，拿它当基线会严重高估占用）；否则走 `contextUsedTokens`（最近一条 Assistant 的 API 报告真值）；空窗口返回 0。**压缩判定（`preflightCompressionIfNeeded`）与 UI 上下文显示（`SessionManager.contextUsedTokens`）共用这一个函数，不得另写一份**——这正是本次修复的根因（原先显示侧取全量历史最后一条 Assistant 的旧 inputTokens，压缩后不更新）。

## 7. 工具系统（`…/tools/`）

### 7.1 ToolFactory（object，`…/tools/ToolFactory.kt`）

> **工具名强类型枚举（2026-10）**：内置工具名称收敛至 `ToolName` 字符串枚举（`…/tools/ToolName.kt`），`ToolFactory.*_TOOL_NAMES` 列表与 `build` 入参 `toolNames` 均为 `List<ToolName>`。各工具实现构造时传 `ToolName.XXX.value`。

```text
FS_TOOL_NAMES      = [READ_FILE, WRITE_FILE, EDIT_FILE, APPLY_PATCH, LIST_DIRECTORY, BASH]   # 主代理/EXECUTOR 可写；RESEARCHER 无 apply_patch
AGENT_TOOL_NAMES   = [UPDATE_TODO, ASK_USER]          # get_context_remaining / new_context 已实现未开放
PLAN_TOOL_NAMES    = [WRITE_PLAN, GENERATE_SPEC, WRITE_LOG, CONVERGE_PLAN, QUERY_PLANS]   # 2026-12 ST3 加只读 query_plans（仅主代理；内存模式替身返回诚实错误）
SUBAGENT_TOOL_NAMES= [SUBAGENT]   # 6→1 单一入口（2026-09），action 分流封装原 spawn_agent/spawn_researcher/agent_status/stop_agent（wait_agent 已删 2026-09-25，子代理完成自动唤醒），仅主代理
BROWSER_TASK_TOOL_NAMES= [BROWSER]   # 4→1 单一入口（2026-09），action 分流封装原 run_browser_task/browser_task_status/stop_browser_task/browser_info，仅主代理
OFFICE_TOOL_NAMES      = [OFFICE_READ, OFFICE_WRITE]  # Office 文档读写，主代理 + EXECUTOR
VERIFY_TOOL_NAMES  = [VERIFY_SUBTASK]
PROCESS_TOOL_NAMES = [LIST_PROCESSES, STOP_PROCESS]   # 宿主侧进程管理，主代理 + EXECUTOR
WEB_TOOL_NAMES     = [WEB_SEARCH, WEB_FETCH]   # 主代理 + RESEARCHER（curl HTTP GET 只读网络搜索/抓取，isResearcher || !isSubagent 时注册），EXECUTOR 不注册
KANBAN_TOOL_NAMES  = [KANBAN_TOOL]   # 2026-12 看板单一入口，operation 分流 list/get/list_done/add/update/list_done/report（无 delete），仅主代理（canKanban，见 §3.7）
DOC_CENTER_TOOL_NAMES = [WRITE_DOCUMENT]  # 2026-12 文档中心写入，主代理 + EXECUTOR（需 projectId + ProjectDocStore），RESEARCHER 只读不给，无 delete
SHADOW_TOOL_NAMES  = [SHADOW_STATUS, SHADOW_LOG, SHADOW_SHOW, SHADOW_DIFF, SHADOW_RESTORE]   # 主代理 + EXECUTOR
MCP_TOOL_NAMES     = [MCP_CATALOG, MCP_CALL]   # 2026-12 v1 MCP 懒加载固定工具面，主代理 + EXECUTOR/RESEARCHER（助理纯聊天面排除）
ALL_TOOL_NAMES     = FS + AGENT + PLAN + VERIFY + SUBAGENT + BROWSER_TASK + OFFICE + PROCESS + WEB + KANBAN + DOC_CENTER + SHADOW + MCP   # List<ToolName>，无 SUBAGENT_MGMT（已并入 subagent）
```

`build(toolNames: List<ToolName> = ALL_TOOL_NAMES, directories, sessionId, historyStore, eventBus, modelContextWindow, newContextWindowFlag, diffTracker?, subagentManager?, browserTaskService?, aiModel?, reasoningLevel?, projectId?, questionRequester?, agentMode=AUTONOMOUS, subagentRole?, isAssistantSession=false, planApprovalRequester?, planStore?, notebook?, commandSandbox?, sessionStore?, agentsDiscovery?, apiKeyId?, onFileTouched?, subagentConfigManager?, customTools, requirementManager?（2026-12 看板，null = kanban_tool 不注册）, projectDocStore?（2026-12 文档中心，null = write_document 不注册）, mcpLazyTools?（2026-12 v1：McpLazyTools 实例，null 时两个 MCP 工具仍注册但如实报错）, shadowRepoService?（影子仓库，null 不注册）): ToolRegistry`（`apiKeyId` 继承父会话选定 key；`onFileTouched` 由 SubagentRunnerImpl 挂起收集执行器文件改动；`subagentConfigManager` 供 spawn 时按角色解析独立模型；**`isAssistantSession`（助理模式 D2）：助理会话纯聊天工具面——最终只留 SUBAGENT + ASK_USER（按既有判定构建后过滤），且跳过 batch 与 MCP/自定义旁路合并；TurnExecutor.runTurn 传 `subagentRole == null && session.sessionType != WORK`（isAssistantMain）**）

**影子仓库运行时（2026-12 启用）**：`Mederi.create` 装配单例 `ShadowRepoService(paths.shadowDir)` → `SessionManagerImpl` → `TurnExecutor`（纯内存/测试模式 null；`SubagentRunnerImpl` 的子代理 TurnExecutor 不注入，父 turn 统一提交）。turn 边界：runTurn 开始 `ensureRepo`（惰性建仓+基线提交），正常完成路径 `commitTurn`（每 turn 一条提交，message `[turn] <sessionId> <role> <n> files: ...`）；异常/取消 turn 不提交，改动留到下次成功 turn；全部调用 runCatching 吸收失败只记日志。`prune(projectId, workDir, retentionDays=14, maxCommits=2000, maxBytes=2GB)`：三上限任一超限从最旧 turn 提交截断、保留基线根提交 + `git gc --prune=now`，commitTurn 成功后低频防抖触发（计数器/时间源可注入）；项目删除链路（`ProjectApiImpl.delete` → `ProjectManagerImpl`）级联 `deleteProjectShadow(projectId)` 整删 `<shadowRoot>/<projectId>/`，失败只记日志不阻断删除。**嵌套仓排除（2026-12）**：ensureRepo/commitTurn 前扫描 workDir 直接子目录一层，含 `.git` 的子目录整目录幂等追加进 shadow.git 的 `info/exclude`（嵌套仓自身 git 管自身；深层嵌套不在覆盖范围）；`status()` 追加 `excluded:` 行与 `last snapshot error:`（lastError 按仓 keyed 隔离）。**`reset(projectId, workDir): Boolean`**：删当前工作目录对应的影子仓（canonicalPath 前缀校验防逃逸，knownRepos 同步清理；仓不存在返回 false），绝不触碰工作树与项目自身 .git，下个 turn 自动重建基线。**shadow_reset 工具（2026-12）**：`ToolName.SHADOW_RESET` + `ShadowTools.ResetTool` + ToolFactory 注册（canShadow 同门：主代理+EXECUTOR，研究员/助理排除；未建仓返回诚实 not-initialized 文案）。**提示词（2026-12）**：`SystemPrompts.SHADOW_SNAPSHOT` section 挂 MAIN_PROFILE 与 EXECUTOR_PROFILE（RESEARCHER 不挂）——自动快照无需 AI 做/与项目 .git 隔离/写错先查证再回退。

**裁剪规则**：RESEARCHER 只给 read_file/list_directory/web_search/web_fetch（只读网络搜索/抓取）；web_search/web_fetch 注册条件 = `isResearcher || !isSubagent`（主代理 + RESEARCHER，EXECUTOR 不注册）；子代理（isSubagent = `subagentRole != null`）无 plan/spawn/verify/ask_user/todo 工具，EXECUTOR 保留全量写/执行工具；主代理 canPlan/canSpawn/canAskUser/canTodo 依赖相应依赖项非空。MCP 的 `mcp_catalog`/`mcp_call` 对所有角色默认注册（助理纯聊天面由 assistantKeep 裁掉），连接与 schema 由 `mcpLazyTools` 按需提供。浏览器任务工具（`browser`，action=RUN/STATUS/STOP/INFO）**仅主代理**，且 `browserTaskService != null` 才注册——子代理（含 BROWSER agent）不派发浏览器任务。

**纯内存模式的计划工具（2026-12 ST2a）**：`planCapabilityRequested = !isSubagent && planApprovalRequester != null`；有 store 时照旧装配 `PlanTools`/`VerifyTools`，`planStore == null`（无 configDir）时改注册 `…/tools/UnavailablePlanTools.kt` 的同名同 schema 替身，调用一律返回 `Error: 当前运行模式未启用计划持久化（无项目数据根）`（统一文案常量 `…/plan/PlanStorageUnavailable.kt`），不落盘、不假成功；ST3 的只读 `query_plans` 同样注册替身返回该错误（不返回空列表冒充"项目没有计划"）。`sessionPlanStore(sessionId)` 在内存模式抛 `MederiValidationException`（验收入口；人工签认 2026-12-12 退役），跨 turn `resumeApprovedPlan` 直接返回 false。契约观测：`core/src/jvmTest/kotlin/xyz/mederi/plan/MemoryModePlanStorageTest.kt` → `core/build/memmode-plan-observations.json`（`MEMORY_PLAN_TOOL_HONEST_ERROR`）。

**CustomToolRegistry（全局注册表，`…/tools/CustomToolRegistry.kt`）**：全局 object 注册表（仿 `BrowserRegistry` 模式，见 §7.3），UI 层进程内自定义工具注入点。
- API：`register(name, factory: () -> ToolBase<*,*>)`（同名幂等覆盖，重连时刷新实例）/ `unregister(name)` / `buildAll(): List<ToolBase<*,*>>`（每个注册名调用工厂、每轮产出新实例）/ `clear()`（测试用）/ `names()`（排序，调试/UI 展示用）/ `isEmpty()`；实现 = `ConcurrentHashMap<String, () -> ToolBase<*,*>>`
- 语义：UI 层在启动装配阶段（`MederiAiCore.initialize` / server 启动）register 工厂闭包，闭包捕获自身服务；TurnExecutor **每轮 turn** 调 `buildAll()` 收集（`runTurn` 内，经 `ToolFactory.build(customTools=…)` 传入）；在 `ToolFactory.build` 中旁路合并（`isAssistantSession` 时为空否则 `customTools` → `externalTools`，非空时 `built + ToolRegistry{...}` 包一层）——**不参与 toolNames 角色裁剪**，工具描述由 Koog 自动发给 LLM（MCP 已改为 `MCP_TOOL_NAMES` 内的两个固定工具，走正常注册而非旁路）
- 用途：不改 core 代码、从 UI 层进程内注入原生工具（区别于 MCP server 的跨进程注入）

### 7.2 各工具与安全模型

| 文件 | 工具/类 | 要点 |
|---|---|---|
| `FileSystemTools.kt` | read_file(path（必填，空串显式拒绝）, offset=0, max_lines=2000) / write_file / edit_file(original 唯一匹配，多处报错；replace_all 全量替换) / list_directory / apply_patch(patch: String，必填) | `resolveForRead` **除项目黑名单外全盘可读**（相对路径在项目目录解析）；`ExecutionPermissions` + `SandboxPaths` 统一canonical写边界；项目/实际临时目录/显式白名单自动放行，保护/越界路径先申请一次批准，完全访问免执行审批；无授权上下文只接受显式不可变白名单；write/edit硬链接拒绝、叶子NOFOLLOW写入→diffTracker.recordWrite；**write/edit 落盘前经 `FileWriteRegistry` try-lock**（同文件并发写硬拒绝，见 §7.2 FileWriteRegistry 行）；**read_file 支持 offset（0-based 分页）**：返回区间 `[start, end)` 前闭后开，end 即续读的下一 offset，超界/空文件有明确返回；apply_patch 委托 `PatchFileTransaction`：解析 → 全路径预检/整体写锁 → 快照/dry-run → 写入（I/O 失败尽力回滚）→ A/M/D + diff/touched；源/移动目标一并校验与锁定，拒绝符号链接和 canonical 重复目标；UTF-8 严格解码，保留源行尾。详见 `docs/apply-patch.md`；**read/list 成功后触发 `AgentsSubtreeDiscovery` 回调**（构造参数，AGENTS.md 子树懒发现，见 §7.4） |
| `ShellTools.kt` | `bash(command,cwd="",timeout_seconds=120,background=false,sandbox="default")`；`runCommand(command,timeoutSeconds,cwd,sandboxMode="default",toolName="bash")`；web_search/web_fetch | `prepareCommand` 共用前台/后台/验证授权，运行时每次从同一manager捕获配置；default受限无网络、network本次批准且保留FS、off本次批准解除沙盒；FULL仅无显式黑名单时裸执行。无context不允许提升，nullable backend不再自动裸跑。cwd相对主目录解析；启动前 JVM `withSystemRuntimePath()` 给前台、后台与验证命令补齐常见运行时 PATH，不改沙箱授权；启动登记ProcessRegistry，取消/超时整组回收，输出持续排空并截取4MiB。web工具独立`httpGet`→`WebHttpReader`，不拼shell，保留Bing结果/HTML清洗与maxChars截断。**工具结果上下文上界（2026-12-16，plan_814a8850）**：前台 `runCommand` 返回前经 `truncateForContext` 按唯一真理源常量 `TOOL_RESULT_MAX_CHARS`（64×1024，BoundedToolResult.kt）截断——含省略提示语的总返回长度也不超上限，提示写明省略字符数并引导窄命令（head/tail/grep -c/重定向+read_file 分页）；`BoundedToolResult.boundedToolResult` 同源有界化 batch 分发、MCP `formatResult`（文本/错误/raw fallback 三分支）、office_read markdown、read_file（含 `max_lines=0` 与分页提示共存）——不变量「往上下文灌内容的工具，输出整体 ≤64k 字符」，任何单条工具结果不能再无界打死会话 |
| `ProcessTools.kt` | list_processes(filter?) / stop_process(pid, force=false) | **宿主侧进程回收**（沙箱外）：list 惰性剔除已死组、输出 pid/命令/工作目录/启动时间；stop 只按 ProcessRegistry 定向 kill -- -pgid（TERM→轮询→force 时 SIGKILL），**查不到 pid 即拒绝**，只杀 mederi 自己启动的进程 |
| `AgentTools.kt` | update_todo / ask_user（+未开放 get_context_remaining / new_context） | update_todo：校验 content 非空、至多 1 个 IN_PROGRESS；支持可选 7 字段 detail 工作记忆；允许 FAILED 状态（纠错 todo 模式）；落库 sessions.todos + TODO_UPDATED。ask_user 的 questions 项字段为 id / prompt / options / multiSelect，另有 description（必填、无默认值、允许空串；工具说明写明其用途：给人看的详细说明，Markdown 渲染，无补充传空串），execute 把 description 映射进 `Question.description`；跨轮收答案解历史入参改用仅含问题 id 的容忍型 DTO（`StoredAskUserArgs` / `StoredAskUserQuestion`），旧入参缺 description 不报错；ask_user 的 options 是字符串数组，每项把选项和理由写在同一个字符串里，执行时经 QuestionRequester.request 挂起；`AskUserResult(answers, declined, declineReason)` 结构化输出，拒绝返回 `AskUserResult`（`declined=true` + `declineReason`，原因由 `QuestionResult.reason` 携带），description 同步说明结构化拒绝格式 |
| `PlanTools.kt` | write_plan / generate_spec / write_log / converge_plan | 严格反序列化（2026-11 宽松 serializer 全部删除——错形交 kotlinx 原生报错，由 Koog GenericAgentEnvironment 把原始错误回喂模型自纠；`WritePlanTool.description` 挂 `WRITE_PLAN_ARGS_STRUCTURE` 全字段空值 JSON 结构常量，防错于源头）；write_plan：先 `voidActivePlans` 作废该会话全部非终态旧计划（逐一发 PLAN_PROGRESS(action=voided)）→ validatePlan 聚合校验（强制 approach/keyDecisions/changes/languageStack；不再强制 background/problemAnalysis/expectedOutcome/testMethod/inScope/successCriteria；businessLogic 不再必填，字段保留）→ PlanStore.save → APPROVAL 经 PlanApprovalRequester 挂起（subtasksJson 瘦身 wire 随事件，PlanWire.encodeSubtasksWire；spec/planDetail 全文不进 payload）（superseded/approved/rejected）→ notebook.append → emitPlanProgress（PLAN_PROGRESS：planId/action/subtasks，created 另带 title/summary/planPath、不携 planContent，不携带 todos）；AUTONOMOUS 自动 APPROVED。**无隐式命中（2026-12-11 req-804a375c）**：planId 空 = 永远新建独立计划（新 id，绝不触碰既有计划）；修订必须显式携带 planId（工具描述与 planId/revisionSummary 参数描述均已写明）。**批准请求门禁（2026-12-12 死挂修复）**：CREATE / UPDATE / converge_plan 三处调用点一律先判 `saved.status == PENDING_APPROVAL` 才 `requestApproval`；AUTONOMOUS 修订已被 submitDraft 直批 APPROVED，走 `emitPlanProgress("approved")` + `executionGuidance("Plan updated and auto-approved.")` 立即返回——此前 UPDATE 分支无条件请求批准，发出永远无法 resolve 的请求（approveDraft 只接受 PENDING_APPROVAL），工具永久挂起、会话卡「等待执行」（事故 sess_c30c9591；回归测试 `PlanValidationTest.autonomous revision never waits for approval`）。generate_spec：**updatePlan 原子写** Subtask.spec（brief 不动），并将当前子任务与计划标为 `IN_PROGRESS`（补齐直接执行路径的投影断点）；覆盖既有 spec 必须给 reason——完整旧 spec 文本追加进 Subtask.specChanges（append-only 审计，零销毁）；发 PLAN_PROGRESS("spec-generated", subtasks)。**对齐门禁（2026-12-11）**：写入前校验 spec 用词边界引用本子任务 case ID、且原样包含 checkCommand 的 `--tests '<类名>'` 类名（legacy 无 cases 时只查类名），错位（wrong subtaskIndex）直接返回 Error；**修正 = 执行态写入**（首次与修正统一走 `updatePlan`，不再 `submitDraft`/requestApproval），不翻版本、不落修订档、不触发计划重批；首次要求 spec 空、修正要求 spec 非空且 reason 非空，两路都拒绝 PENDING_APPROVAL 与 COMPLETED。**修订日志可见性（2026-12-11）**：修正调用的返回值回显既有修订日志（历次 reason + 时间戳，首次生成标注 initial generation）——spec 修订日志的真正受众是 AI 自己，防上下文压缩后遗忘「为什么改过」而形成 A→B→A 循环修订；日志与 plan/看板修订同构（AI 写 reason + 机制自动留存完整新旧 spec，append-only）。converge_plan：append-only 追加补救子任务（同 SubtaskArg 结构，含 cases/checkCommand）；当前仅无 cases 的 legacy 计划可追加，对有 cases 的契约计划直接返回 "approved scope is fixed"，要求按原 cases 修复重试或提交替换计划；**单一校验函数 validatePlan**（旧双体系的规则 1/3/4 已删）：approach/keyDecisions/changes/languageStack 必填、changes 逐字段检查、基线 id 唯一与必填、case id 全计划唯一、每子任务 cases≥1、2026-12-12 终裁 MANUAL case 一律拒绝（文案含 retired；仅存量解码容错）、BASELINE 必须引用已存在 baselineId、Exact 禁空泛值（PASS / ALL PASS / BUILD SUCCESSFUL / CHECK_PASS / BEHAVIOR_CHECK_PASS）、checkCommand 单条 ASCII 命令拒散文、GREENFIELD bootstrap 保留；聚合一次点名全部问题，修完重试 write_plan 一次。契约修订经 write_plan 同 ID 新版（revisionSummary / version+1 / PENDING_APPROVAL），`update_verify` 全链删除。**Args 数据类**：`WritePlanArgs`：`projectContext` / `userReviewRequired`（停用）/ `openQuestions`（兼容字段，新调用留空，实质决策先 ask_user）/ `researchNotes` / `appendix` / `subtasks` / `baselines`；`SubtaskArg`（write_plan 与 converge_plan 共用）：`name/planDetail/targetFiles/decisions/appendix` + `cases: List<ContractCaseArg>`（`id/kind/input/observationSource/detects` + 互斥的 `expectedExact` | `expectedMin`+`expectedMax` | `expectedCriteria`（legacy 形状）+ `baselineId/manual`（manual 为 legacy 字段，新计划恒 false）+ `checkCommand/checkCwd/checkTimeoutSeconds`（全部子任务必填）；`BaselineRecordArg`：`id/flow/measured/capturedAt/conditions`；`ConvergePlanArgs`：`remediationSubtasks`；`GenerateSpecArgs`：`spec` + `reason`（修正既有 spec 时必填）。**卡片绑定（2026-12 KD0）**：`WritePlanArgs.kanbanCardId` 可选（为卡片立计划必填）；CREATE/UPDATE 均经注入的 `cardExists`（ToolFactory 接 RequirementManager.getDetail）硬校验，不存在返回 `Error: kanban card not found: <id>`，UPDATE 留空保持原绑定；字段写入 plan.json，旧计划解码为 null。`PlanTools.plansForCard(projectId, cardId)`（及 companion 的 `plansForCard(planStore, projectId, cardId)` 直调入口）经 `allPlansIncludingArchived()` 返回该卡全部计划概要（含归档/作废），供契约层转调 |
| `VerifyTools.kt` | verify_subtask(planId, subtaskIndex, status: PASS/PARTIAL/FAIL, evidence, rootCause?: IMPLEMENTATION/PLAN, remediation?) | **I/O 契约判定**：check 命令**无条件执行**（shellTools.runCommand，timeoutSeconds 默认 30、cwd 可配），stdout 必须是单个 JSON 对象 `{"caseId": 标量}`；机器按 filterNot{manual} 的机器 case 逐条比对 Exact（严格相等）/ Range（闭区间可单边）；Criteria 仅供存量解码。exit 非零 / JSON 解析失败 / 观测缺失 / 比对不符 → 机器 FAIL，声明 PASS 时**拒存 PASS 并落 FAIL**，逐 case expected/observed 摆桌要求重判；超时 / 缺命令 / 无 shell → inconclusive，不记录验证结果；机器全过而模型坚持非 PASS → 记非 PASS + `machineMismatch=true`（异常态，返回文本强制主代理如实告知用户）。2026-12-12 终裁：存量全 MANUAL（或无机器 case）子任务不执行命令，verify 直接置 COMPLETED 并在 verificationResult.evidence 注明「人工验收归看板」；cases 空且 verification 非空的 legacy 子任务返回"不可 verify，须 write_plan 重建计划"。PARTIAL/FAIL 必须给 rootCause（判定顺序硬性：先核实现再核计划）——IMPLEMENTATION → 修实现后按原 cases 重试（`converge_plan` 可直接追加补救子任务）；PLAN → `write_plan` 新版 I/O 契约 / `generate_spec` reason=（见 §8）。真实证据落盘：`commandOutput`（截断 4000 字符）/ `commandExitCode`（超时 null）与模型自述 evidence 分开存；PASS→COMPLETED、PARTIAL/FAIL→FAILED；**updatePlan 原子写入**验证结果+状态；全部 COMPLETED → plan 置 COMPLETED + `writeWalkthrough` + `planStore.archive`；发 PLAN_PROGRESS("verified", subtasks(瘦身 wire)/lastSubtaskIndex/lastSubtaskStatus/lastSubtaskRootCause) |
| `subagent/SubagentTool.kt` | subagent(action: SPAWN/SPAWN_RESEARCHER/STATUS/STOP, task?, briefing?, planId?, subtaskIndex?, agentId?) → JSON | **6→1 单一入口（2026-09）**，action 分流：SPAWN=委托 `SpawnAgentTool`——**planId 可选**：带 planId+subtaskIndex = 计划路径（硬校验 spec 存在性→`updatePlan` 原子置计划与子任务 IN_PROGRESS→PLAN_PROGRESS("subtask-started", subtasks 瘦身 wire 投影)→派 executor 执行存储的 spec，返回 `{agentId,status,modelName}`）；**无 planId = ad-hoc 执行路径**（task+briefing 直接派 executor，无 spec 门禁、不要求 subtaskIndex，用于小改动/自包含任务）；模型/推理档位动态读 session（批准时用户可能切了模型），角色独立配置时 SubagentConfigManager 优先（§3.5）；SPAWN_RESEARCHER=委托 `SpawnResearcherTool`（只读，无计划门禁）；STATUS/STOP=委托 `SubagentManager.status/stop`（agentId 空返回 Error 文本；STOP 传 `operator = "MAIN_AGENT"` 标记为 `"已被主agent关闭"`，区别于用户手动关闭的 `"被用户关闭"`；STATUS 返回含 **specMounted/specChars（2026-12 spec 挂载观测点）**——spawn 的 plan 参数（执行器 spec 全文）非空即 specMounted=true，specChars 为其字符数，供主代理确认执行器已挂载 spec 并与 generate_spec 时已知长度比对查错挂；retired 恢复记录同步保留两字段；不进 SUBAGENT_STARTED 事件 payload）。**返回值增强 + STATUS 轮询拦截（2026-10）**：构造函数接收 `parentSessionId`；SPAWN/SPAWN_RESEARCHER 成功（非 Error）时在 JSON 后追加 `\nSubagent dispatched. N subagent(s) running. End your turn... Do NOT call subagent(STATUS) to poll.`（N = `manager.runningCountForSession(parentSessionId)`，spawn 已注册故含刚派出的这个；Error 含并发上限拒绝原样透传不追加）；STATUS 先查 `manager.runningCountForSession(parentSessionId) > 0`——本会话仍有 RUNNING 子代理时返回合成引导文案 `"Subagents are still running. Do NOT poll — end your turn now. You will be automatically woken when all results are in."` 而非实际状态，全部终态后才返回真实 status（NOT_FOUND + AgentRecoveryInfo 逻辑不变）。无 WAIT——子代理完成经事件链自动唤醒父 turn（§13）。仅主代理注册（canSpawn） |
| `subagent/SubagentManager.kt` | spawn / status / stop(agentId, operator?=null, reason=...) / stopAllForSession / rollbackSubagents(parentSessionId, keptAgentIds) / runningCountForSession(parentSessionId) / getReport | 子代理生命周期管理：spawn 把 `SubagentRunnerImpl.run` 包进后台协程返回 agentId；`agents: ConcurrentHashMap<agentId, BackgroundAgent>` 收敛全部状态（含 parentSessionId/aiModel/reasoningLevel/task/briefing/spec/planId/executorSubtaskIndex/planStore/stopReason/isDiscarded 元数据；`spec` = spawn 的 plan 参数，仅 STATUS 观测用，不进事件 payload）；stop = cancel job（`operator` 非空如 `"MAIN_AGENT"` 时默认 `reason="已被主agent关闭"`，未传 `operator` 时默认 `reason="被用户关闭"`，在协程捕获时写入 result，发 SUBAGENT_STOPPED 汇报给主 AI）；**rollbackSubagents(parentSessionId, keptAgentIds)** = 回退历史时静默丢弃在目标回滚点时尚未创立的子代理（标记 isDiscarded 并 cancel，发 SUBAGENT_DISCARDED 通知前端移除，**坚决不发** SUBAGENT_STOPPED，不进 pendingEventMessages，不告知 AI）；**stopAllForSession(parentSessionId)** = abort/abortAndJoin 级联收割本会话 RUNNING 子代理（幂等）；**runningCountForSession(parentSessionId)** = 查询父会话当前 RUNNING 子代理数（纯读 ConcurrentHashMap 无需加锁；STATUS 轮询拦截 / SPAWN 返回值 runningCount / TurnExecutor 事件冲刷延后判断共用）；`getReport(agentId)` = SubagentReportData{agentId, role, status, reportPath?, content}；agent 已不在内存表时 status/getReport 经 `retired` 恢复部分认知；**生命周期事件**（可选注入 eventBus）：spawn 发 SUBAGENT_STARTED → 终态发 SUBAGENT_COMPLETED/ERROR/STOPPED（驱动父 turn 自动唤醒）/ SUBAGENT_DISCARDED（无感丢弃） |
| `subagent/SpawnAgentTool.kt / SubagentAsyncTools.kt` | spawn_agent/spawn_researcher/agent_status/stop_agent | 内部实现类（被 `subagent` 工具委托），不再单独对外注册；`SubagentAsyncTools` 的 AgentStatusTool/StopAgentTool 类保留未删除（工程内部引用，wait 类 2026-09-25 已删）。**SpawnAgentTool briefing 透传（2026-12 更新）**：plan 路径透传显式 `args.briefing.takeIf { it.isNotBlank() }`（未传/空白仍为 null），`planDetail` 仍**绝不**自动注入（planDetail 可能含处理逻辑，与后续修订的 spec 产生两套要求）；spec 是唯一实现指令来源。ad-hoc 路径仍传调用方 `task`+`briefing`。调研结论/静态详情**不**注入——executor 需要时 `read_file .mederi/plans/{planId}/research.md` / `plan.md`（方案A，§8.1）；spec 作为 `plan` 参数单独传递（执行零漂移），不拼进 briefing。计划路径（planId+subtaskIndex）与 ad-hoc 路径（无 planId）的分流见本表 `subagent/SubagentTool.kt` 行。**apiKeyId 解析（2026-10）**：`effectiveApiKeyId = subagentConfig?.apiKeyId ?: apiKeyId`（`SubagentConfigManager.get(role, parentSessionId)` 读会话生效角色配置）——非 null 覆盖父会话 apiKeyId 透传 `subagentManager.spawn(apiKeyId=…)`，null=继承父；`API_KEY_ROTATION_ID` 哨兵原样透传，由下游 ApiKeyResolver/RotatingLLMClient 解释 |
| `subagent/SubagentRunner(Impl).kt` | 接口 + 实现 | Impl 依赖 ProviderManager+ProjectManager+**mcpConnector+skills（由父 TurnExecutor 注入，仅透传；MCP 在 runTurn 走 McpLazyTools 懒加载，skills 目录清单按角色判定）**；内存 InMemorySessionStore/HistoryStore + 独立 eventBus(replay=64) + 临时 Session(`sub_xxxxxxxx`, AUTONOMOUS) → 独立 TurnExecutor（**scope 继承调用方协程上下文**，取消可级联）→ 按角色拼 inputText + 统一 `buildSubagentActivePlan(role, task, briefing, spec)`（**子代理 # Active Plan 统一注入通道，2026-12**：仅 EXECUTOR 填充 `## Task`/`## Briefing`/`## Spec`，RESEARCHER/BROWSER_* 返回 null 走同一通道零注入；后续扩展只需补对应角色分支）→ sendMessage(subagentRole=role, subagentActivePlan=…)（EXECUTOR: `buildExecutorInput` 为简洁执行触发句，Task/Briefing/Spec 挂载系统提示词 `# Active Plan` 尾部（免疫自动压缩、保持前缀缓存顺序），5 类 SPEC_FEEDBACK 回报机制；RESEARCHER: 只读调研）→ 等 MESSAGE_COMPLETED/ERROR 终态 → 取最后 ASSISTANT 文本；**CancellationException 重新抛出**（标记 STOPPED）；异常转 "[subagent error] ..."。**轮询作用域（2026-10）**：子代理 TurnExecutor 构造传 `rotationSessionId = parentSessionId`——子代理轮与父轮共享同一个轮询计数器（多 key 轮询序连续） |
| `sandbox/CommandSandbox.kt` | `CommandSandbox(projectDirs,extraWritablePaths=[],protectedDirectories=[],deniedPaths=[])` + `SandboxStatus`；internal Linux/平台注入构造供测试 | 仅负责执行 OS 边界，不决定用户授权。`wrap(command, networkAccess=false, unsandboxed=false)` → `WrappedCommand(argv, warning, processGroupLeader)`；macOS Seatbelt 通过 `-p` 直接传可信 SBPL，无可写临时策略缓存，路径字符串转义/控制字符校验；完整 profile 探测失败阻止命令；默认网络关闭，单次联网只扩网络；显式 unsandboxed 仅无黑名单时跳过后端，保留进程组。macOS perl / Linux setsid 保证宿主直接子进程为组长，缺 setsid 阻止执行；Windows 受限后端暂不可用，禁止默默裸跑。`environmentNote` 注入后端能力事实 |
| `sandbox/LinuxCommandSandbox.kt` | `internal LinuxCommandSandbox(projectDirs, extraPaths, home(仅兼容), tempDirs, probe, protectedDirectories=[],deniedPaths=[])`；`status(shell)` / `wrap(command: List<String>, networkAccess=false, fullAccess=false)` | 共享 `SandboxPaths`：根只读、批准根原路径 bind、保护路径后置只读 bind；移除家目录缓存默认白名单；bwrap 自建 `/dev`、独立 PID namespace `/proc`。默认 `--unshare-net` + seccomp：禁止 connect/sendto/sendmsg/sendmmsg/io_uring_setup，防 pathname Unix socket 通往宿主代理；x86_64/aarch64 ABI 白名单并拒绝 x32。BPF 由纯 Kotlin 生成，经固定 sh positional argv + 匿名 pipe/fd3 交给 `--seccomp 3`，不落可篡改文件且保留 payload stdin。联网授权保留文件系统挂载，去掉网络 namespace/filter。版本/完整实际配置探测各限 10 秒并截取 8KiB 输出，按网络策略分别缓存；失败不执行 payload、不裸跑。原生 Linux 验收覆盖宿主 Unix socket 和注册进程组回收；非 Linux 宿主跳过原生用例，`MEDERI_REQUIRE_LINUX_SANDBOX=1` 不允许跳过 |
| `sandbox/SandboxPaths.kt` | `SandboxPaths(projectDirs, extraWritablePaths, tempDirs=defaultTempDirs(), protectedDirectories=[],deniedPaths=[])`；`deniedCanonicalPaths: List<Path>` / `allowsRead(path): Boolean` / `writableRoots: List<Path>` / `protectedPaths: List<Path>` / `allowsWrite(path): Boolean` | 文件工具与 OS 后端共用纯路径策略，不创建宿主目录。canonical 路径级 containment，普通文件白名单不扩大到父目录；默认仅实际 `/tmp`、TMPDIR/TEMP、JVM temp，不再放开整棵 `/private/var/folders`。合并根前收集每个项目/额外根现有 `.git/.agents/.codex/.aws`，解析 gitfile 与 worktree commondir，保护实际运行时配置目录；不泛锁项目 `.mederi` 计划产物。拒绝根目录及覆盖 `/proc`、`/dev`、`/sys` 的白名单 |
| `sandbox/ProcessRegistry.kt` | object（全局单例） | **进程组注册表**：`register(pid, pgid, command, workDir)` 只在 runCommand 启动点写入；`list()` 惰性剔除已死组；`killGroup(pid, pgid, force)` 宿主侧 kill -- -pgid / Windows taskkill /T；`isAlive` = kill -0 组探测。安全边界：只杀 mederi spawn 的进程，沙箱内命令无法写注册表 |
| `PatchFileTransaction.kt` | `internal PatchFileTransaction(directories, reportChanges, extraWritablePaths=[], beforeMutation)`；`apply(hunks): String` | 多文件预检/快照/锁定、逐文件替换、尽力回滚与残余变化追踪；beforeMutation 供内部确定性故障测试；跨文件不具备崩溃原子性 |
| `patch/PatchParser.kt` | `parse(patch): List<PatchHunk>`；`PatchHunk.AddFile/DeleteFile/UpdateFile`；`UpdateChunk(changeContext?, oldLines, newLines, isEndOfFile, contextLineIndices: List<Pair<Int,Int>> = emptyList())` | 固定 Codex `23934d31` 语法；显式记录上下文在 old/new 中的索引，禁止通过相同文本推断上下文；解析错误携行号 |
| `patch/PatchApplier.kt` | `seekSequence / computeReplacements / applyReplacements / deriveNewContents` | 四级匹配，EOF 不回退游标；内部 SourceFile/SourceLine 保留每行 LF/CRLF/CR 和混合行尾、模糊命中上下文原文；新增/替换行采用首个源行尾（空文件 LF），删空输出空串 |
| `patch/ApplyPatchProtocol.kt` | `Arguments(patch)`；工具说明、固定上游 `LARK_GRAMMAR`；`encodeArguments / decodeArguments`；`StreamingArguments.open/append/close/completeArguments(finalInput: String? = null)` | 模型可见格式单一来源；OpenAI Responses custom 原始补丁 ↔ Koog JSON DTO 桥；其他供应商 function 参数同一执行器 |
| `FileWriteRegistry.kt` | object（进程级单例） | **同文件并发写注册表**（2026-09）：`tryAcquire(paths): File?` 在 synchronized 块内整体检查+登记（任一冲突则一个都不登记，返回冲突文件）；`release(paths)` 幂等释放；新增内部 `tryAcquireLease(paths): Acquisition`（`Acquired(lease)` / `Conflict(file)`），`Lease.close()` 按获取时 canonical 键释放且只关闭一次，apply_patch 用租约避免祖先路径变化后释放错键。键 = canonical absolute path；语义 = try-lock + 拒绝（不排队）——占用中的文件直接返回 Error，AI 下轮自行重排。write_file/edit_file/apply_patch 落盘全程持锁（try/finally，异常必释放）；跨 turn/跨子代理/跨 session 生效（实例级锁防不住并行子代理）。bash 与 MCP 工具是外部进程，不在管辖内 |
| `diff/TurnDiffTracker.kt` | trackPatch / recordWrite / recordDelete / captureSnapshot / buildDiff / **mergeChanges** | MAX_FILE_SIZE=512KB + skipDirs(.git/.gradle/build/node_modules…)；captureSnapshot 刷新已追踪文件磁盘内容兜底；**全部公开方法加 @Synchronized**；`mergeChanges(changes)` 合并外部 FileChange 列表进 tracker（子代理 turn 改动合并入口） |
| `diff/TurnDiffTracker.kt`（含 `ParentDiffRegistry`） | `ParentDiffRegistry`（object，进程级注册表，方法同步）：register(sessionId, tracker) / unregister(sessionId) / mergeInto(parentSessionId, changes)；父 tracker 缺席时 mergeInto 把子代理改动暂存到父会话待合并队列（`pending`），下次父 tracker register 时按工作区校验后并进 tracker；`mergeChanges` 先 `normalizePath`；主 turn 工作轮次结束/中止时 `clearTurnDiffTracking` 注销（不再在单次 runTurn finally 注销） |
| `diff/DiffRenderer.kt` | unifiedDiff / countChanges | 行级 LCS（MAX_LCS_CELLS=5,000,000 超限 fallback replace-all），contextRadius=3 |
| `diff/`模型 | `TurnDiff(sessionId, messageId?, changes: List<FileChange>, unifiedDiff, createdAt)`；`FileChange(path, status, before?, after?)`；`PatchChange(path, status, before?, after?)` | |
| `patch/PatchParser.kt` | parse(patch): List<PatchHunk> | Codex 风格补丁状态机（`*** Begin Patch / Add File / Delete File / Update File / Move to / @@ / End of File / End Patch`），heredoc 剥离兜底；`PatchHunk = AddFile / DeleteFile / UpdateFile(path, movePath?, chunks)`；`UpdateChunk(changeContext?, oldLines, newLines, isEndOfFile)`；异常 `PatchParseException{InvalidPatch; InvalidHunk}` |
| `patch/PatchApplier.kt` | seekSequence / computeReplacements / applyReplacements / deriveNewContents | seekSequence 四级放宽匹配（精确→trimEnd→trim→Unicode 标点归一化）；Replacement 游标只增不减；applyReplacements 倒序应用 |
| `office/OfficeTools.kt` | `OfficeTools(allowedDirectories,executionPermissions?)`；office_read(path) / office_write(path,content) | 读全盘；写与FileSystemTools共用canonical权限策略，越界先批准再创建父目录；FileWriteRegistry锁、批准后代次/路径复核、硬链接拒绝，取消透传；转换仍委托OfficeConverter，不承担权限配置 |

## 7.3 浏览器自动化模块（`…/browser/`，2026-09-14 新增）

**架构**：浏览器任务沿用 BrowserPilot 的四阶段循环、运行记忆、drill 和配方。Core 提供 `BrowserControl` 接口与 `BrowserRegistry`。宿主可注册后端，当前应用默认不注册自动化后端。

**分层**（commonMain = 核心能力，jvmMain = 平台实现）：

| 层 | 位置 | 内容 |
|---|---|---|
| commonMain | `…/browser/BrowserControl.kt` | 浏览器控制抽象接口（navigate/click/type/scroll/scrollPage/press/snapshot/screenshot；scrollPage 页面级滚动、无 refid）+ `PageSnapshot(url, title, yaml)`（yaml=后端快照文本，`rawTree` 已删）。**定位器契约（2026-10）**：新增 `LocatorKind` 枚举（CSS/XPATH/TEXT/ROLE/LABEL/PLACEHOLDER/ALT_TEXT/TITLE/TEST_ID）与 `locator(kind, value, name, exact)` 语义定位重载（default 抛 Unsupported）；`BrowserLocator` 增加元素级 `press/check/scroll/type`；新增 `uploadFileBySelector(selector, filePaths)`（default 抛 Unsupported）。**实时画面（2026-11 ST4）**：新增 `screencastFrames(): Flow<ScreencastFrame>`（default `emptyFlow()`——screencast 是可选能力，不支持的后端零破坏零报错；UI 直播面板未实现）+ `ScreencastFrame(data: ByteArray, width, height, metadata: Map<String,String>)`（CDP `Page.screencastFrame` 事件解码：base64 图片字节 + metadata 字符串化）。后端通过 refid 定位元素，通过 start/close 管理任务使用的浏览器。 |
| commonMain | `…/browser/BrowserRegistry.kt` | 宿主注册浏览器后端，`BrowserKind(OBSCURA/CUSTOM)`，OBSCURA=内置无头浏览器（Obscura 外挂二进制，CDP（Chrome DevTools Protocol）WebSocket 驱动，永远 stealth）。支持 resolve/default/list/availableNames；优先使用 `defaultName`，否则使用一个已注册的后端；空注册表返回 null。工厂是 suspend，接受 taskId 和 sessionId，也保留单参数工厂重载。 |
| commonMain | `…/browser/BrowserOperator.kt` | 浏览器操作员（BrowserOperator，手和眼）：遵循 4-phase 循环（perceive → decide → execute → postprocess）。**Obscura 快照感知**（后端快照文本，refs 直传、每快照失效），原生 Koog tool-calling 驱动单步决策，页面操作经通用工具集 `buildBrowserOperatorTools(control)` 装配（core/commonMain 的 BrowserOperatorTools.kt，基于 BrowserControl 抽象），Core 装配内部工具（done/update_memory/judge/execute_drill/collect_info），删除无用工具（sleep/back/noop/close/screenshot）；原生 Koog tool-calling 为唯一路径（已删文本回退）；自管理 memory（滑动 stepHistory + update_memory 工具同步至 taskObj.memory，不累积页面快照）；配备 `BrowserCollector` 临时存储器，支持 `collect_info`；judge 工具联动 BrowserBrain、execute_drill 委托 DrillExecutor；LLM 调用全部走 `BrowserLLMCaller`（`BrowserLLMHelper` 默认实现），支持 `callWithTools`。**args 严格化（2026-11）**：`executeTool` 非对象 argsJson 抛 `tool args must be a JSON object` → 既有 catch 转 ActionResult failure 回喂模型自纠（blank args 仍按空对象处理） |
| commonMain | `…/browser/BrowserCollector.kt` | **临时信息存储器（2026-10）**：`BrowserCollectedItem(url, siteName, content, timestamp)` + `BrowserCollector`（线程安全，生命周期跟随 taskId）。多网站多页面检索时暂存 Markdown 内容（含图片链接），解耦单步对话 Token 膨胀；任务终态与 Brain 判定时统一读取汇总 |
| commonMain | `…/browser/BrowserConstants.kt` | 集中收敛浏览器自动化全部常量（DEFAULT_MAX_STEPS, MAX_HISTORY_ITEMS, ToolNames（NAVIGATE/CLICK/TYPE/SCROLL/WAIT_FOR/TABS/DONE/JUDGE/DRILL/UPDATE_MEMORY/COLLECT_INFO）, ProtocolTags, EventPayloadKeys），杜绝魔法数字与魔法字符串 |
| commonMain | `…/browser/BrowserOperatorTools.kt` | 通用浏览器操作工具集（`NavigateTool`/`ClickTool`/`TypeTool`/`ScrollTool`（两种模式：空 refid 走页面级 scrollPage、非空走元素级 scroll）/`WaitForTool`/`TabsTool` + `buildBrowserOperatorTools(control)`），基于 BrowserControl 抽象 |
| commonMain | `…/browser/BrowserOperatorInternalTools.kt` | 浏览器操作员内部工具集（DoneTool / UpdateMemoryTool / CollectInfoTool / JudgeTool / ExecuteDrillTool），DrillArgs 的 `script` 唯一规范形态 = JSON 字符串（内容为 DrillScript 对象），经 LenientJsonStringSerializer 严格反序列化——只接受字符串 primitive，对象形抛 SerializationException（2026-11 严格化）；ExecuteDrillTool 解析 script 失败返回 `drill=FAIL: script is not valid JSON: ...`（不再把坏文本塞成 JsonPrimitive 继续执行）。**ExecuteDrillTool 支持挂载脚本（2026-10）**：`args.script` 非空优先执行，否则执行 recipe 挂载脚本（`mountedScript`），都空返回明确失败（`drill=FAIL: no drill script provided and none mounted`）；工具描述动态提示已挂载脚本（空参即执行挂载脚本），并给出 DrillScript/DrillStep 全字段 schema（selector_options 值必须是标量 string/number/boolean） |
| commonMain | `…/browser/BrowserBrain.kt` | 浏览器判定脑（BrowserBrain，大脑）：内容分析、规则判定（judge）、终态一句话简报与详细报告生成（generateFinalReport），**完全无状态——每次调用均为独立单发，大脑本身不记忆**；支持接收 `collectedItems: List<BrowserCollectedItem>` 并在用户提示词注入已收集资料参考；**2026-09-22（ST2）**：构造改为 `(llmCaller: BrowserLLMCaller, workingDir: File? = null)`，不再持有 provider/client（无 close）；workingDir 非 null 时 generateFinalReport 真写 `workingDir/reports/task_<ts>.md`（filesWritten 回填） |
| commonMain | `…/browser/BrowserRecipe.kt` | 自动化配方（Recipe，对应 BrowserPilot Skill）：包含任务目标说明、判定准则（judgeRules）与确定性自动化脚本（drillScript） |
| commonMain | `…/browser/BrowserLLMHelper.kt` | 浏览器模块统一 LLM 调用抽象：`BrowserLLMCaller` 接口（`call` / `callWithTools`，供注入/Fake；**2026-10 新增流式** `callWithToolsStreaming(...): Flow<BrowserLLMStreamEvent>`，sealed 事件 `ReasoningDelta/TextDelta/Completed`，默认实现委托非流式发单帧 Completed 保 Fake 兼容）；默认实现 `BrowserLLMHelper : BrowserLLMCaller`（Koog client，client 懒缓存，解析失败返回 "Failed to resolve LLM client" 不抛）；**流式真实现**：`executeStreaming` 收集 `StreamFrame`（TextDelta/ReasoningDelta→emit 对应 delta，120ms 窗口聚合；ToolCall* 攒 args；End→`toAssistantMessageSafe` 重建 `BrowserLLMResponse` 发 Completed）；**vision 门控**：`image != null && aiModel.supportsImages` 时 user 消息拼 data URL 图片 part，否则纯文本；companion `extractText` |
| commonMain | `…/browser/BrowserActions.kt` | 仅含 `ActionResult`（tool result + 事件 payload；文本回退的 BrowserAction 体系已随 ST1 删除） |
| commonMain | `…/browser/BrowserTaskManager.kt` | 浏览器任务管理（唯一入口）：异步派发/查状态/停止，装配 Operator 与 Brain 协同（**2026-09-23 双角色接线**：构造 `(providerManager, scope, eventBus, workingDir: File? = null, recipeStore: RecipeStore? = null, llmCallerProvider: ((AIModel, ReasoningLevel, String?) -> BrowserLLMCaller)? = null, subagentConfigManager: SubagentConfigManager? = null, runtimeProvider: (suspend () -> BrowserRuntimeDirs?)? = null)`——runTask 内按角色解析独立模型；运行目录：宿主可注入 `BrowserRuntimeDirs(workingDir, skillsDir)`，逐任务解析，失败回退构造参数；`resolveRecipeFrom(recipe, store)` 加载可选配方；**2026-10 终态汇报与生命周期**：两路汇报（普通任务由 BrowserOperator 直接汇报；需判定内容时经 `needsBrainJudgment` 留口调用 Brain 判定并将结果反馈给操作员统一汇报），事件 payload 携带 `role: BROWSER_OPERATOR`、`reportPath`；任务终态生命周期：完成/失败/停止一律在 `withContext(NonCancellable)` 里 `control.close()` 真正关闭浏览器；`stopTask` 同步置 STOPPED+发事件再 cancel，终态任务返回真实状态而非伪装 STOPPED。）；浏览器选择走 BrowserRegistry，状态收敛在 `tasks` 表，事件发全局 eventBus（BROWSER_TASK_*） |
| commonMain | `…/browser/BrowserTaskService.kt` | 主代理工具依赖的服务接口（runTask(task,aiModel,reasoning,project,parent,browser?,apiKeyId?,recipe?)/taskStatus/stopTask(taskId)(→String? 状态名/null)/availableBrowsers/defaultBrowser） |
| commonMain | `…/browser/BrowserTaskTools.kt` | **主代理单一入口 `browser`（2026-09 合并 4→1；2026-12-26 增补 `OPEN`）**：BrowserTaskAction=OPEN/RUN/STATUS/STOP/INFO 分流，委托原工具类；**OPEN 委托 `OpenBrowserTool(eventBus, displaySessionId)`**：校验 URL 白名单（http/https 原样放行；`file://` 或裸本地路径须存在且为文件，转 `canonicalFile.toURI().toString()`；其它 scheme 拒绝），通过后向 eventBus 发 `BROWSER_OPENED`（payload `url`）并立即返回 `{status:OPENED,url}`（fire-and-forget，不等待 UI 加载）；校验失败只返回 `Error:` 文本、不发事件；`BrowserTool.buildDescription` 按 allowTaskActions/taskActionsAvailable 如实声明展示用 OPEN 与自动化轨道可用性；RunBrowserTaskArgs 支持 `recipe` 透传；动态描述列出已注册浏览器；独立模型解析下沉到 BrowserTaskManager.runTask 按角色进行 |
| commonMain | `…/browser/BrowserStatus.kt` | 浏览器状态数据模型：`BrowserStatusInfo` / `BrowserStatusEntry` / `BrowserInstanceInfo` + `BrowserStatusSource`（fun interface，实例状态来源） |
| commonMain | `…/browser/BrainResult.kt` | `BrainResult`（BrowserBrain 判定/终态简报结果，经 getTaskDetails/BrowserTaskDetails 暴露） |
| commonMain | `…/browser/BrowserPrompt.kt` / `BrowserBrainPrompt.kt` | `BrowserPrompt` / `BrowserBrainPrompt`（object）——operator/brain 每步重建的 prompt 组装。快照语义：refs 直传交互工具、每快照失效、多 tab 进度属激活 tab、max_chars 预算（见 BrowserPrompt `<browser_state>` 段） |
| commonMain | `…/browser/drill/{DrillScriptExtractor,DrillExecutor}.kt` + `drill/models/DrillModels.kt` | **确定性自动化脚本（Drill）层**：`DrillScript/DrillStep/DrillBranch/DrillResult/ImageAsset` 数据模型（`DrillModels` 实际在 `browser/drill/models/`，含 LooseMapStringSerializer/ContentFromSerializer；2026-11 严格化：LooseMap 取值必须是标量 string/number/boolean（object/array 抛 SerializationException）、ContentFrom 必须是字符串或字符串数组（number/boolean/对象抛错），不再静默 emptyMap/null）；`DrillScriptExtractor` 从技能 markdown 抠 `## Drill` 的 ```json 代码块；`DrillExecutor(control: BrowserControl, workingDir: File?)` 执行器——**只依赖 BrowserControl 抽象**，两阶段（page 级 steps + item_steps，AbortItemException/MAX_CONSECUTIVE_ITEM_FAILURES）/legacy loop（loop_count + nth + record_result）/repeat 轮询；action：navigate/click/fill/hover/press/scroll/extract_list/infinite_scroll/fetch_content/ask_ai（onJudgeContent 回调→BrainResult，字段 filesWritten）/abort_item/branch/write_file/append_file（相对 workingDir，null 跳过）/open_tab/click_new_tab/close_tab/wait_for/wait/type_slowly（fill 近似）。**语义定位器（2026-10）**：定位器按 `playwright_api` 映射到 `LocatorKind`（getByRole 的 role 取 selector_type、name 取 selector_options，exact 缺省 false），语义定位器真正生效；press/check/uncheck/scroll/type_slowly 走元素级定位器动作（press/scroll 无定位器时退回页面级；body/html 走页面滚动）；`extract_chat_history` 单次 JS 抓取（my_class/friend_class 分类 + filter_contains 过滤）；`upload_file` 经 `uploadFileBySelector` + `image_assets` 名称映射；legacy loop 只支持 locator 类动作，navigate 等只在 item_steps 路径。**Unsupported 三路捕获（ST4）**：页面级/条目级/legacy loop 三处均捕获 `UnsupportedOperationException` → 记 step FAIL（`unsupported by backend`）+ 续跑。**严格化（2026-11）**：executeScript 的 jsonHelper 去掉 coerceInputValues（缺字段/非法值抛错而非静默回退）；extract_list JS 返回 parse 失败抛异常 → step 错误处理落成诚实的 DrillResult(success=false)，不再伪装"成功提取 0 条" |
| commonMain | `…/browser/RecipeStore.kt` | 配方存取：Recipe 加载/保存（drillScript 的 skill 文件系统加载在此层，DrillExecutor 不查文件系统） |
| commonMain | `…/browser/bidi/{KeyboardKey,OperationResult}.kt` | 浏览器控制契约共享的键盘与操作结果类型，保留原包路径供适配器使用。 |
| jvmMain | `…/browser/obscura/ObscuraBinaryLocator.kt` | 固定解析链：`compose.application.dir`/jar 位置/`user.dir` 推导应用根 → `../Resources|../resources/obscura(.exe)` → PATH 开发兜底，落空 null，零设置面 |
| jvmMain | `…/browser/obscura/ObscuraCdpClient.kt` | **CDP 通讯模块（ST2，替代原 MCP 路线（ST5 已删除）的底座）**：`ObscuraCdpClient(binary, externalEndpoint?, scope?, commandTimeoutMs=30s)` + companion `connect(endpoint)` 工厂（测试注入：跳过子进程直连既有 WS 端点）；`start()` spawn `serve --port 0 --stealth --allow-private-network --ready-file`（ready-file JSON {pid,host,port,websocket_path} 经 kotlinx 解析、50ms 轮询/10s 上界；幂等且可重复调用，连接/进程病态状态自愈）+ WS 连接 + 独立接收循环（SupervisorJob+IO，逐帧 kotlinx 解析：有 id 键配对应答、有 method 键无 id 键广播事件）；`send(method, params, sessionId?)` 透传 CDP 命令（error 应答抛 `CdpCommandException(code, message, raw)`——MederiException 子类、ST3/ST4 唯一捕获面；30s 默认上界可配；result 缺失→空对象、非对象 result 包 `_raw_non_object_result`）；`attachToTarget(targetId)` 封装显式 `Target.attachToTarget(flatten=true)` 返回**显式** sessionId（createTarget 自动附加的 session 被忽略，显式 attach 返回的 sessionId 是唯一路由身份，页面级命令携带）；`events: SharedFlow<CdpEvent(method, params, sessionId)>`（replay 0 / extraBufferCapacity 256 / DropOldest 防背压卡死；断连发射一次终结标记 `<closed>`、pending 全部以异常完成；事件 params 原样透传——Page.screencastFrame 的 integer sessionId 内部句柄不篡改，Ack 由 ST4 负责）；模块不做域 API 抽象（navigate/click 封装归 ST3 Control）；`close()` 幂等（停接收循环→关 WS→进程回收 SIGTERM→2s 宽限→SIGKILL→清临时文件；取消路径后台线程兜底防孤儿进程）；`process` 暴露供 ST6 回收断言 |
| jvmMain | `…/browser/obscura/ObscuraCdpControl.kt` | **CDP 版 `BrowserControl`（ST3，替代原 MCP 版（ST5 已删除）的新核心）**：`ObscuraCdpControl(client: ObscuraCdpClient, loadWaitMs=30s, maxChars=20000)`；`start()` 幂等（createTarget(about:blank) + 显式 attachToTarget 存 sessionId/targetId）；navigate = `Page.enable`（保 load 事件流）→ 先订阅 events（replay=0 竞态防护）→ `Page.navigate` → 等当前 session 的 `Page.loadEventFired`，**超时不判失败**（页面慢常态），CdpCommandException 才失败；click/scroll/hover/press 全部真实 CDP 输入事件（mouseMoved→mousePressed→mouseReleased / mouseWheel / keyDown[/insertText]/keyUp，MCP 版 evaluate 兜底与 hover 缺失均补齐）；坐标一律 `Runtime.evaluate` getBoundingClientRect 真实布局（DOMSnapshot 合成 bounds 禁用；数值走 Double）；ref 解析 = 快照注入的 `data-mederi-ref` 属性 querySelector（与 AX 树解耦，不依赖未实测 CDP 方法）；tab 族走 Target 域（openTab 不自动切换 / listTabs 过滤 type=page / selectTab=activateTarget+重 attach / closeTab=closeTarget）；截图 `Page.captureScreenshot` base64→PNG；uploadFile* 不覆盖（固定命令行 setFileInputFiles 被禁用）；waitFor 100ms 轮询 evaluate 可见性；**screencast（ST4）**：`screencastFrames()` 覆盖契约 default——冷流单活动会话（每收集一次 `Page.startScreencast`，取消即 `Page.stopScreencast`，无引用计数；重复 start 报错捕获继续）；订阅先于命令（events 过滤收集器顶层 sessionId==当前 page session，onSubscription 确认后发 startScreencast）；帧 `Page.screencastFrame`（integer `params.sessionId` 是 Ack 句柄非路由身份）base64 解码 + metadata 字符串化 → `ScreencastFrame`，**逐帧 Ack 在发射前**（`Page.screencastFrameAck` 的 sessionId 原样 JsonPrimitive 转发，转字符串报 "sessionId must be an integer"）；stop 在独立 scope runCatching 发出（producer 已取消），断连终结标记 `<closed>` 使流正常完成；`close()` 不额外挂 stop 钩子（连接关服务端自然清理）；内部原语（clickAt/scrollAt/hoverAt/pressKeySequence/evalString/fillRef/viewportCenter/elementCenterScript 等）internal 供 `ObscuraCdpLocator` 复用 |
| jvmMain | `…/browser/obscura/ObscuraCdpLocator.kt` | CDP 版 `BrowserLocator`：CSS（querySelectorAll）/XPATH（document.evaluate）两种表达式经同一解析表头（NodeList/XPathResult 同形）；click/hover/scroll = 元素真实布局中心 + CDP 输入事件（先滚入视口）；fill/type = evaluate 覆盖设值 + input/change 事件（`bodyScript` 纪律：body 是完整 IIFE 表达式须以 `return ` 开头——外层闭包返回其结果，缺 return 整体求值 undefined、evalString 得空串误判 "no match"，ST6 真二进制 e2e 实测暴露，fill/type/check/isVisible 同源修复）；press = focus + 按键序列；check = evaluate checkbox 切换；getText/getAttribute/count/isVisible = evaluate 直读；nth/first/last = 匹配列表 0-based 索引（与 MCP 版 :nth-of-type 拼接的差异见 ST3 报告）；filter(hasText) = `CdpTextFilteredLocator`（保留过滤，MCP 版丢过滤属缺陷不复制）；**hover 是 CDP 版核心补齐**（MCP 版 UnsupportedOperationException）；语义 kind 未命中 → `MissingLocator`（Failure recoverable=false，照 MCP 版模式） |
| jvmMain | `…/browser/obscura/ObscuraCdpSnapshot.kt` | CDP 快照层 `captureCdpSnapshot(client, sessionId, maxChars=20000)`：① `DOM.getDocument(depth=-1)` 全树按文档序枚举可交互元素（nodeId==backendNodeId 同源，ST1 实测）② 一次 evaluate 注入 `data-mederi-ref="eN"` 临时属性（页面侧自判可交互 + h1-h6 heading，返回 count/ids）③ `Accessibility.getFullAXTree` 按 backendDOMNodeId 对齐 role/name（对齐失败回退 DOM 侧 tag→role/属性名，ref 照发）→ 行组装：首两行 `URL:`/`Title:`（BrowserOperator parseSnapshotText 锚点零漂移）+ 元素行 `- <role> "name" [ref=eN]` + 正文（body innerText，控件行优先、超 max_chars 截断正文）；`CdpSnapshot(text, url, title, refIndex: Map<String, RefEntry(backendNodeId, role, name, relselector)>)`；kotlinx 全程解析，禁手拼 JSON |
| jvmMain | `…/browser/obscura/ObscuraCdpScripts.kt` | CDP 交互层共享脚本与按键映射（ST3，500 行拆分自 `ObscuraCdpControl`）：JS 脚本模板（`elementCenterScript`/`fillScript`/`waitForScript`，表达式经 JsonPrimitive 编码注入）+ `escapeAttr` + KeyboardKey→CDP key/code/virtualKeyCode 映射（MCP 版 domKeyName 表复制）+ 无状态输入原语 `cdpMouseClick`/`cdpMouseWheel`/`cdpHover`/`cdpKeyPress`（client+session 显式传入，`cdpGuard` 统一 CdpCommandException→Failure 映射、取消透传），供 Control/Locator 复用 |

**关键设计决策**：
- **两路汇报与自动唤醒主 Agent（2026-10）**：`browser`(RUN) 异步派发返回 taskId。任务完成时复用子 Agent 汇报机制：无需判定内容时，BrowserOperator 直接将任务结果汇报给主 Agent；需要判定内容时（通过 `needsBrainJudgment` 留口识别，如带 judgeRules 配方），BrowserOperator 先将提取信息交给 BrowserBrain 判定，Brain 反馈后由操作员统一向主 Agent 汇报。任务终态发 `BROWSER_TASK_COMPLETED/ERROR/STOPPED` 事件（携带 `role=BROWSER_OPERATOR`、`reportPath`），`TurnExecutor` 订阅并组装 `<event_message type="browser_task_completed">` 自动唤醒主 Agent！
- **BrowserOperator + BrowserBrain 双子协同，全自治黑盒**：内部手眼分离。BrowserOperator 负责操作与感知，通过 `judge` action 向 BrowserBrain 索取内容判断与分支决策；任务终态可由 BrowserBrain 辅助输出简报与总结文件。
- **生命周期（终态一律关闭）**：`BrowserTaskManager` 统一把关底层浏览器生命周期——任务终态（完成/失败/停止）一律在协程 `finally` 的 `withContext(NonCancellable)` 里 `control.close()` 真正关闭浏览器，避免取消路径下挂起式 close 被跳过（历史 bug：旧后端 tab 留挂）。`stopTask` 同步置 STOPPED + 发 `BROWSER_TASK_STOPPED` 再 cancel，幂等；终态任务如实返回真实状态。已删除基于任务文本关键词猜测 isTest 的旧逻辑。
- **工具隔离**：浏览器自动化页面操作走 Koog tool-calling（独立工具集 `buildBrowserOperatorTools(control)`，不经主代理 ToolFactory，不污染主代理工具集）。主代理与 EXECUTOR 均可见 `browser` 单一入口；EXECUTOR 仅可用展示用 `OPEN`（`allowTaskActions=false`，调用 RUN/STATUS/STOP/INFO 诚实报错），RESEARCHER 与助理纯聊天面排除。注册门禁（2026-12-26 调整）= `(subagentRole == EXECUTOR || !isSubagent) && !isAssistantSession && browserTaskService != null`：不再要求已注册浏览器后端存在，故无 obscura 时 `browser(OPEN)` 仍可用，自动化轨道因缺少后端而如实报不可用。`TurnExecutor` 构造 `ToolFactory` 时传 `browserOpenDisplaySessionId = approvalConversationId ?: sessionId`，使子代理触发的 `BROWSER_OPENED` 也落到用户可见父会话。
- **用途边界**：`browser` 工具描述和 `BrowserPrompt` 引导模型将浏览器代理用于实际网页操作。Web 开发的冒烟测试、UI/E2E 测试和修复验证走项目测试工具。按任务目的判断，网页地址和部署环境不作为判据。
- **LLM 调用**：Operator decide 走 Koog AIAgent tool-calling（LLMClient 经 `BrowserLLMHelper.resolveClient` 取），Brain judge/report 仍用 BrowserLLMCaller 单次调用；Obscura 快照当步注入不进 ChatMemory 持久累积。vision：nodePerceive 注入截图，helper 按 `aiModel.supportsImages` 门控决定是否拼图片 part。**2026-10 流式**：Operator DECIDE 改调 `callWithToolsStreaming`，reasoning/text 逐 token 经 `onStream` 回调 → BrowserTaskManager emit `BROWSER_TASK_REASONING_DELTA`（120ms 窗口聚合）→ UI 浮动条顶部推理框流式蹦字；非流式 `callWithTools` 保留供 Brain/旧测试。
- **记忆与临时信息存储器（BrowserCollector，2026-10）**：`update_memory` 工具写 operator 运行记忆（onMemoryUpdate 回调同步 BrowserTaskManager taskObj.memory）；Obscura 快照每步新鲜取，当步注入用完即丢、不进 ChatMemory 持久累积。针对跨网站、多页面信息检索场景，为避免长文本和图片数据撑爆单步决策 Token，提供 `BrowserCollector` 临时存储器（生命周期跟随 taskId），配备内部工具 `collect_info(url, site_name, content)`（Markdown 格式，含图片链接）；BrowserBrain 判定（`judge`）与终态报告（`generateFinalReport`）可无缝读取已采集列表进行参考与统一汇总，最终结果挂载在 `BrowserTaskResult` / `BrowserTaskDetails`。
- **装配与浏览器选择**：注册挂 `MederiAiCore.initialize()`（`registerObscuraBackend()`：`obscuraBinaryResolver` 可注入，未命中 info 日志不注册——无 obscura 则自动化 RUN/STATUS/STOP/INFO 缺席，展示用 `OPEN` 仍随 `browserTaskService` 注册）。desktopApp 的 KBrowser 渲染初始化属 UI 层（inkcompose 注入）。宿主可以显式向 `BrowserRegistry` 注册自动化后端。`ToolFactory` 仅在主代理/EXECUTOR 且 `browserTaskService != null` 时提供 `browser` 工具，自动化四动作另需已注册可用后端与模型/项目依赖齐备。
- **测试（ST1-ST6）**：core 侧 `ObscuraBinaryLocatorTest`/`ObscuraCdpProbeTest`/`ObscuraCdpClientTest`/`ObscuraCdpControlTest`（obscura/ 协议观测）+ shared 侧 `ObscuraRegistrationTest`；观测文件协议落在 core/build（obscura-schemas.json / obscura-snapshot-sample.txt / obscura-control.json / obscura-probe.json / obscura-cdp-probe.json / obscura-cdp-client-test.json / obscura-cdp-control-test.json / obscura-registration.json / obscura-locator/ / obscura-contract/）。`ObscuraCdpProbeTest` 是真二进制 CDP `serve` 方法矩阵探针（裸 Ktor WS、零生产模块依赖）：起 `serve --port 0 --stealth --allow-private-network --ready-file`（ready-file 为 JSON {pid,host,port,websocket_path}），逐项落档 14 个探针的 ok/fail + 应答形状（attach flatten / screencast 帧 / 几何 vs DOMSnapshot 合成对照 / 键值与滚动输入 / tabs / getFullAXTree / setFileInputFiles 等）到 obscura-cdp-probe.json；方法级 fail 如实记录 error 原文、测试不 fail（仅二进制缺失 assumeTrue 跳过或进程/WS 基础设施故障才 throw）。`ObscuraCdpClientTest`（ST2）是 CDP 通讯模块 `ObscuraCdpClient` 的单测 + 观测落档：连测试基座 `FakeCdpServer`（core/jvmTest `browser/cdp/`，Ktor server CIO 引擎 loopback 随机端口；能力 = 命令记录 / 脚本化应答 / 主动推事件帧 / 固定 attachSessionId；纯测试工具不依赖生产模块），顺序验证 wire_roundtrip / event_flow / session_routing / close_idempotent（+error_propagation 可选键）落 obscura-cdp-client-test.json（键值全 ok）；不起真 obscura，真二进制进程生命周期由 `ObscuraCdpProbeTest` / ST6 e2e 覆盖。`ObscuraCdpControlTest`（ST3）是 CDP 版 Control/Locator/快照层的单测 + 观测落档：同 FakeCdpServer 脚本化驱动（每场景独立 server/client/control，按表达式 contains 匹配脚本化 Runtime.evaluate），顺序验证 navigate_waits_load（loadEventFired 事件到达前 navigate 不得返回——事件等待语义）/ click_real_mouse_events（三事件序列 + rect 中心 + data-mederi-ref 解析）/ type_key_events（keyDown[/insertText]/keyUp、locator fill/focus）/ scroll_wheel_deltas（mouseWheel delta + 视口中心原点）/ tabs_via_target（createTarget/getTargets 过滤/activateTarget+重 attach/closeTarget）/ snapshot_ref_format（URL:/Title: 前缀 + `- role "name" [ref=eN]` 行 + 注入 evaluate + max_chars 正文截断）落 obscura-cdp-control-test.json（六键全 ok）。`ObscuraScreencastTest`（ST4）是 screencast 帧流的单测 + 观测落档：同 FakeCdpServer 脚本化驱动，顺序验证 contract_default_empty（匿名最小实现直测契约 default 空流——first() 零帧完成 NoSuchElementException/不挂起实现则挂起超时，两者都证明无帧且不抛错；注：拍板 default=emptyFlow() 立即完成，first() 实际抛 NoSuchElementException 而非挂起超时）/ frames_flow（startScreencast 到达即订阅确认，pushEvent 2 帧 → ScreencastFrame data 解码一致 + width/height=metadata 1280×720）/ ack_per_frame（恰 2 次 Ack，params.sessionId 是 integer JsonPrimitive !isString 原样转发）/ stop_screencast（取消费除后恰 1 次 stopScreencast 且在全部 Ack 之后）落 obscura-screencast-test.json（四键全 ok）。`ObscuraCdpEndToEndTest`（ST6）是真二进制 e2e 全链路整体验收 + 观测落档：`ObscuraCdpControl(ObscuraCdpClient(binary))` 完整路径（含 spawn 自己的进程管理，不 connect 注入）在真 obscura 二进制上驱动 `BrowserControl` 契约全链（测试页 data:URL：按钮计数器 / input / 4000px 高内容），顺序落档 e2e_navigate（data: 前缀 + title）/ e2e_click_counter（快照 `URL:`/`Title:`/`- button "go" [ref=eN]` 行 → ref → 真实点击 → `window.__c`==1；数值经 evalString 字符串化 "1.0"，断言走 Double）/ e2e_fill_input（locator("input").fill → input.value=="hello"）/ e2e_scroll（scrollPage 真实滚轮 scrollY==400）/ e2e_tabs（openTab→2→selectTab→closeTab→1）/ e2e_screenshot（PNG 魔数）/ e2e_screencast_frame（**先订阅后触发**：收集协程就位后真实滚轮驱动活动出帧，withTimeout(10s) 上界，data/width/height>0，取消后 200ms 缓冲）/ e2e_process_reaped（close→2.5s 宽限内 !isAlive + 全局 pgrep 无孤儿——孤儿仅计**以 obscura 二进制启动**的进程（命令行以二进制定位路径开头），排除执行 harness 命令行自匹配与测试前基线进程）落 obscura-cdp-e2e.json（八键全 ok；任一键 fail 落原文并**继续后续键**全貌暴露，最后统一断言八键全 ok 否则测试 fail；二进制缺失 assumeTrue 整类跳过）。screenshot 步先重新导航回测试页（e2e_tabs 关当前 tab → 会话作废自愈出新 about:blank tab，契约语义，亦是 screencast 活动驱动前置）。

## 7.4 AGENTS.md 能力（读取/注入/懒发现/生成，2026-09-17 新增）

**代码级自动读取注入**（不是给 AI 写读 AGENTS.md 的工具）：对照 opencode v2 路径链模型——不读平级、不全读，平级/深层子目录的 AGENTS.md 靠懒发现。

| 组件 | 位置 | 职责 |
|---|---|---|
| `AgentsFileLoader` | `…/project/AgentsFileLoader.kt` | ①指令链（向上 + 向下）：**向上**——项目目录探测 `.git` 得 git 根（无 .git 则项目目录自身），读取链上（git 根→项目目录，含两端）全部 AGENTS.md；**向下**——再扫项目目录的**直接子目录（一层）**里的 AGENTS.md（AGENTS.md 不保证在项目根/git 根，可能在下一级子目录如 `mederi/AGENTS.md`、或平级多目录如 `A/{B,C}/AGENTS.md`），跳过隐藏目录（`.git/.gradle/.idea/.mederi` 等，按 `.` 前缀）与生成/依赖目录（`build/node_modules/dist/out/coverage`，常量 `GENERATED_DIR_NAMES`）——防第三方依赖海量 AGENTS.md 爆上下文；更深子树交给懒发现。整体浅→深排列（深层细化覆盖浅层）；②子树发现：从工具访问路径向上到项目目录（不含）最近优先；③全文读取，无大小上限（`file.readBytes().decodeToString()`，不做截断、不做预算）。读取失败静默跳过（增强项非硬依赖）。`AgentsFile(path, relativePath, content)` |
| `AgentsSubtreeDiscovery` | `…/tools/FileSystemTools.kt` 顶层 fun interface | 懒发现回调：`suspend onAccessed(accessedPath) → AgentsFile?`（只返回"本次新发现"的）。TurnExecutor 组合 loader + 当前项目读取策略 + 会话级去重 registry 提供；先过滤黑名单再登记去重，拒绝过的内容不会因后续解除黑名单而永久漏注入 |
| 注入 | `SystemPrompts.withProjectRules(prompt, files)` + TurnExecutor.sendMessageInternal | 每轮 turn 读指令链 → 系统提示词追加 `# Project Instructions (AGENTS.md)` 段（每文件带 relativePath 标题）；仅主代理注入；子代理由主代理将适用规则写入 task/briefing/spec；读取失败不阻塞 turn |
| 懒发现 | ReadFileTool/ListDirectoryTool.execute 成功后 | `appendDiscoveredAgents`：新发现的 AGENTS.md 以 `--- AGENTS.md (relativePath) ---` 块追加到工具返回文本末尾；会话级 registry 去重（v1 内存态，重启后首次访问会重复注入一次，可接受） |
| `AgentsFileGenerator` | `…/koog/AgentsFileGenerator.kt` | **生成服务**（API 形态，暂无命令/UI 入口）：mini agent 模式（对照 compressOnce）——read_file/list_directory 限定项目目录扫仓库 + `mederiSingleRunStrategy`（maxAgentIterations=100），最终回复即完整 markdown（`stripCodeFence` 防御剥围栏）→ 代码写盘项目根 AGENTS.md；已存在则原地改进（现有内容喂模型）。模型解析：显式 modelId → 项目最近会话的 aiModel，都没有 failure。经 AiCore 契约 `generateAgentsFile(projectId, modelId?)` 暴露（见 02-app-shared.md） |

**注入链路**（TurnExecutor 字段）：`agentsFileLoader`（复用实例）+ `agentsDiscovered: ConcurrentHashMap<sessionId, MutableSet<String>>`（懒发现去重 registry）。

## 8. Plan 系统（`…/plan/`）

### 8.1 类图

```mermaid
classDiagram
    class Plan {
        +id +title +summary +sessionId
        +kanbanCardId: String?  % KD0 卡片绑定，旧计划为 null
        +projectContext: ProjectContextType
        +languageStack +businessLogic +background +problemAnalysis +approach +expectedOutcome +testMethod
        +inScope +outScope +keyDecisions: List~Decision~
        +changes: List~PlannedChange~ +dataAndParams +risks +successCriteria
        +userReviewRequired: List~String~（停用） +openQuestions: List~String~ +researchNotes: String
        +baselines: Map~String, BaselineRecord~  % 批准前实测基线，BASELINE case 通过 id 引用
        +architecture: String?  % Mermaid 代码，InkCompose 渲染
        +subtasks: List~Subtask~ +status: PlanStatus
        +createdAt +agentMode +version: Int（同 ID 正文修订递增）
        +isAllCompleted +needsConvergence +currentSubtask +nextPending
    }
    class Subtask {
        +index +name +status +planDetail
        +spec: String? +specChanges: List~SpecChange~  % append-only spec 修正审计（完整旧 spec 保存，信息零销毁）
        +targetFiles +decisions
        +verification: VerificationSpec?  % LEGACY 只读：存量加载/归档渲染，新计划恒 null
        +cases: List~ContractCase~ +check: CheckSpec?  % I/O 契约用例 + 取证命令
        +verificationResult: VerificationResult?
        +executorTouchedFiles +executorProgress? +dependsOn +parallelizable
        +acceptanceRuns: List~AcceptanceRun~  % 逐 case 运行记录（机器取证 + 存量人工记录解码）
    }
    class SpecChange {
        +oldSpec? +newSpec +reason +timestamp
        % 覆盖既有 spec（修正）时 reason 必填
    }
    class ContractCase {
        +id +kind: CaseKind +input +observationSource +detects
        +expected: Expected +baselineId? +manual
    }
    class CheckSpec { +command +cwd? +timeoutSeconds? }
    class BaselineRecord { +id +flow +measured +capturedAt +conditions }
    class Expected {
        <<sealed>>
        +Exact(value)
        +Range(min?, max?)
        +Criteria(description)
        % Exact 严格相等；Range 数值闭区间可单边；Criteria 仅存量 MANUAL 解码
    }
    class VerificationSpec {
        <<LEGACY 只读>>
        +command +cwd? +timeoutSeconds?
        +expected  % 人类可读预期（批准时用户可见）
        +expectStdoutContains +expectStdoutNotContains  % LEGACY 机器硬校验字面量（仅供存量加载/归档，已不参与 verify）
        % 双形态 serializer 仅用于存量 plan.json 加载与归档渲染
    }
    class VerificationResult {
        +status +evidence +rootCause?: RootCause +remediation?
        +commandOutput? +commandExitCode?  % 机器即写即真（截断存储，不经模型转述）
        +machineMismatch  % 机器判定与模型判定矛盾 = 异常态
    }
    class PlanStore {
        +save(plan)  % projects/<projectId>/plans/{id}/ 目录：plan.json + plan.md
        +load(planId) +loadBySession(sessionId) +loadActive()
        +allPlans() List~Plan~  % plans/ 非归档计划（项目级，跨会话）
        +allPlansIncludingArchived() List~Plan~  % plans/ + plans-done/ + plans-voided/ 全量只读
        +submitDraft(draft, revisionSummary) PlanLifecycleChange?  % 同 ID 原地修订：正文实质变化 version+1 → PENDING_APPROVAL + YYYY-MM-DD-HHmm.md 修订档；纯执行态不递增版本；无隐式命中（2026-12-11 req-804a375c）——previous 只认 draft.id 精确命中，盘上无此 id 一律新建独立计划，绝不改写会话活跃计划；缺 revisionSummary 报错指名 planId/标题/状态
        +approveDraft(draft) PlanLifecycleChange?  % 校验草案状态与 plan.json 一致后按 planId 原地激活
        +listBySession(sessionId) List~Plan~  % plans/ + plans-done/ + plans-voided/ 全量（createdAt 降序）
        +voidActivePlans(sessionId) List~String~  % 作废该会话全部非终态计划（置 VOIDED 落盘 + 整目录移入 plans-voided/），调用方逐一发 PLAN_PROGRESS(action=voided)
        +archive(planId)  % 复制整个 {planId}/ 目录到 plans-done/{planId}/，删原目录
        +getPlanRelativePath(planId) String?  % 如 "projects/<projectId>/plans/{id}/plan.md"（相对工作根）
        +getPlanAbsolutePath(planId) String?  % 事件 payload / 事件消费方直读（跨 plans/plans-done/plans-voided 三段查找）
        +getPlanDirAbsolutePath(planId) String?  % 计划目录（不存在则创建，写语义）
        +update(plan)
        +updatePlan(planId, transform)  % 原子读改写(进程级锁)：并行工具下的 IN_PROGRESS/spec/验证结果写入必须走它
        +readPlanReports() Set~String~  % 项目级 plans-reports-read.json 已读 planId 集合；与 plan.json 状态解耦
        +markPlanReportRead(planId) Set~String~  % 幂等写读表，非法 planId no-op；plans-done/ 归档计划同样可标记
        +writeWalkthrough(plan)  % 装配 → plans/{planId}/walkthrough.md（archive 随之移到 plans-done/{planId}/walkthrough.md）
        +planDocumentMarkdown(plan)  % 仅展示期拼修订历史页尾；磁盘 plan.md 永远是唯一正文
        +writeResearchReport(planId, text)  % researcher 报告（有活跃 plan 时）→ plans/{planId}/research.md
        +writeStandaloneResearchReport(text)  % 无活跃 plan 的 researcher 报告 → projects/<projectId>/research/{timestamp}.md（研究报告一律落盘）
        +writeExecutorReport(planId, subtaskIndex, text)  % executor 报告 → plans/{planId}/reports/NN-executor.md（per-subtask）
        +buildWalkthrough(plan)  % 聚合 plan/subtask/spec/cases 逐 case 判定/baselines/changes；legacy 计划保留原段
    }
    class PlanApprovalRequester {
        -pending  % 计划 ID、持久化批准回调与 CompletableDeferred
        +request(planId, planPath, title, summary, subtaskCount, subtasksJson, commitApproval) PlanApprovalResult
        % subtasksJson = 瘦身 Subtask wire JSON（index/name/status/hasSpec，PLAN_APPROVAL_REQUESTED payload 的 subtasks key，UI 审批卡片子任务视图；spec/planDetail 全文在盘上，UI 经 AiCore.getPlanDocument 按需读取）
        +resolve(planId, approved) Boolean  % 确认批准前先持久化；提交失败（草案已变）也发 PLAN_APPROVAL_RESOLVED(approved=false) 并以 PlanApprovalResult(failed=true) 解除等待
        +hasPending() Boolean
        +cancelAll()  % 先发 PLAN_APPROVAL_RESOLVED(approved=false, version)，再 complete(superseded)
    }
    class Notebook {
        +append(entry): Boolean  % .mederi/notebook.md，写路径自愈；false=无可写目录
    }
    Plan "1" --> "*" Subtask
    Subtask --> SpecChange : specChanges
    Subtask --> VerificationSpec : verification (LEGACY 只读)
    Subtask --> ContractCase : cases
    Subtask --> CheckSpec : check
    Subtask --> VerificationResult : verificationResult
    Plan "1" --> "*" BaselineRecord : baselines
    PlanStore --> Plan
    PlanApprovalRequester --> Plan : 审批事件桥
```

- **PlanStore 存储**（`…/plan/PlanStore.kt`，2026-09-24 目录重组）：软件工作目录 `projects/<projectId>/plans/{planId}/` 一个计划一个目录，下挂 `plan.json`（机器真理源）+ `plan.md`（人读 Markdown：契约计划由 `buildMarkdown` 渲染 `## 契约用例（Contract Cases）`（取证命令 + 每个 case 的输入/观测点/预期/参照来源）与 `## 基线（Baselines）`，验证结果逐 case 列预期/实测/判定/来源；legacy 计划保留 `#### Verification` 段并标注不可 verify——验证标准在批准时即对用户可见）+ 可选 `research.md`（researcher 报告）+ 可选 `reports/NN-executor.md`（executor 报告 per-subtask）+ 完成时 `walkthrough.md`。归档到 `projects/<projectId>/plans-done/{planId}/`（整目录复制），作废到 `projects/<projectId>/plans-voided/{planId}/`（整目录移动，`copyRecursively`+`deleteRecursively`）。plan-evidence 双写已退役，新计划只写这一棵根；模块级 `findMederiDir`（只读）/`ensureMederiDir`（Notebook 自愈建 `.mederi/notebook.md`）仅服务非计划用途。**`buildMarkdown` 渲染段名改中文+英文括注**（如 `## 目标（Goal）`、`## 实现方案（Approach）`、`## 验证计划（Verification Plan）`、`## 关键决策（Key Decisions）`）。**Part 1 人读区（2026-10）**：第一个 `---` 分隔符之前 = 人读区（项目背景/summary/默认决策（Open Questions，旧数据兼容；新调用留空）/`## 目标（Goal）`（background+problemAnalysis+expectedOutcome 合并单段叙事，任一非空才渲染）/`## 实现方案（Approach）`（必填，无条件渲染，业务逻辑硬核）/`## 验证计划（Verification Plan）`（仅 legacy 计划且 testMethod 非空才渲染）/范围/风险/成功标准（均条件渲染））。**User Review 段已移除**——需用户拍板的破坏性决策走 pre-plan ask_user，计划只反映已定结果。子任务段每项在 `Brief` 与 `Spec` 之间插入 `#### 技术附录（Technical Appendix）`（渲染 Subtask.appendix，非空才渲染）；第二个 `---` 之后 = 计划级附录区域（`## 计划级附录（Plan Appendix）` 渲染 Plan.appendix，随后 `业务逻辑（Business Logic）`/`关键决策（Key Decisions）`/`改动清单（Changes）`/`数据与参数（Data & Parameters）`/`架构（Architecture）`，均非空才渲染）。**`writeWalkthrough(plan)`**：计划完成（全子任务 COMPLETED）时自动装配 Walkthrough 文档 → 写 `plans/{planId}/walkthrough.md`（archive 随之移动）；`buildWalkthrough(plan)` 负责组装内容（按维度聚合 plan/subtask/spec/cases 逐 case 预期/实测/判定/参照来源、baselines、changes 等；legacy 子任务保留原 verification 段）。**损坏语义（2026-11）**：plan.json 解析失败——单实体读（`load`/`acceptanceReport`）抛原始 `SerializationException`（带文件路径，真实损坏原因浮出，不再误导性 not-found）；列表聚合（`allPlans`/`listBySession`）逐文件 `DebugLog.error` 后跳过，一个坏文件不隐藏其他计划。`VerificationSpecSerializer` 仍只服务 legacy 存量：对象形态缺 `command` 抛 `SerializationException`（空命令会 exit 0 假 PASS），纯字符串形态保留兼容；计划正文一律读项目计划根下的 plan.json。**项目级单一根（2026-12 ST0）**：`PlanStore(projectId, MederiPaths.projectPlansRoot(projectsDir, projectId))`，执行链（SessionManagerImpl→TurnExecutor 三处构造）与 UI 链（MederiAiCore.planStoreForSession）同根；worktree 的 artifactRoot 不再影响计划落盘，项目仓库不得新增 `.mederi/plans`。**内存模式（2026-12 ST2a）**：`projectsDir == null` 时 `TurnExecutor.planStoreForProjectOrNull` 返回 null；对话/子代理照常，计划能力不可用（统一文案见 §7.1），不放宽模型字段、不建数据兜底。**汇报已读读表（2026-12-14）**：项目计划根下另有 `plans-reports-read.json`（JSON 字符串数组），`PlanStore.readPlanReports()` / `markPlanReportRead(planId)` 幂等读写这份已读表，与 `plan.json` / `plan.md` 完全解耦——只记「用户看过该计划汇报」，不改计划状态或正文；读表损坏按空表处理，归档计划同样可标记。`AiCore.markPlanReportRead(projectId, planId)` 写表后递增本地 revision 触发 `observeProjectPlans` 重拉，`ProjectPlanItem.reportRead` 由该表投影（旧 wire 缺省 false）。
- **正文内容指纹（2026-12-11 定稿）**：`PlanStore.contentFingerprint` 只投影人审正文——`ContentFingerprint`（title/summary/goal(background+problemAnalysis+expectedOutcome)/approach/testMethod/inScope/outScope/userReviewRequired/openQuestions/keyDecisions/changes/dataAndParams/risks/successCriteria/architecture/researchNotes/appendix/baselines/subtasks）；`SubtaskFingerprint` 仅 index/name/planDetail/targetFiles/decisions/cases/check/dependsOn/parallelizable/appendix，**spec 不参与**（spec 是批准后才生成的执行态 HOW，不是计划正文）；status（计划/子任务）、specChanges、验证结果、验收记录与时间戳同样不参与。spec 修正走 `generate_spec` 执行态写入：append-only 保存新旧 spec + reason，不翻版本、不落修订档、不重批；契约 cases/checkCommand 变更才需 `write_plan` 重批。
- **方案A 落盘策略（2026-09-24）**：主↔子代理交互只传简介+路径，全量内容落盘到 `projects/<projectId>/plans/{planId}/` 下，谁需要谁 `read_file` 全。
  - `researcher` 报告**一律落盘**：有活跃 plan → `{planId}/research.md`（`writeResearchReport`）；无活跃 plan（分诊阶段）→ `projects/<projectId>/research/{timestamp}.md`（`writeStandaloneResearchReport`）——父上下文两种情况都只收**头部 800 字符 + 路径**，全量报告不再进父上下文（需要详情时 `read_file`）
  - `executor` 报告 → `{planId}/reports/NN-executor.md`；父上下文只收尾部 1500 字符 + 路径（捕获 SPEC_FEEDBACK）；无 plan 上下文/写盘失败时兜底全文回灌
  - 主代理 activePlan 段只挂**动态状态**（status/进度计数/指针行/状态速览/活跃子任务 spec/验证结果）；静态详情（brief/targetFiles/cases/checkCommand/decisions）落 `plan.md`，按需 `read_file`
  - **删除** Subtask 摘录列表字段（及 `AppendixEntry` / `AppendixEntryArg` 数据类、GenerateSpecArgs 对应参数）——executor 自己 `read_file` 原文件，不再要求 generate_spec 手工转录文件摘录
- **分层规则**：write_plan = WHAT（中层技术方案，含 I/O 契约，用户批准对象）；批准后 generate_spec 逐子任务派生 HOW（行级规范，写 Subtask.spec，**brief 恒不覆盖**）；subagent(SPAWN, planId, subtaskIndex) 硬绑定执行存储的 spec（无 planId 的 ad-hoc 执行路径不受本条约束，§7.2）。
- **verify 判定与两分支（根因轴，先验实现、实现无误再验计划）**：check 命令无条件执行，stdout JSON `{"caseId": 标量}` 按机器 case（filterNot{manual}）逐条比对（Exact 严格相等 / Range 闭区间可单边）；全过 → 下一个子任务（2026-12-12 终裁：存量全 MANUAL 子任务直接收口 COMPLETED 并标注人工验收归看板）。声明 PASS 而机器 FAIL（exit 非零/解析失败/比对不符）→ 拒存 PASS、落 FAIL + 逐 case 预期/实测摆桌重判；超时或缺命令 → inconclusive 不记录。PARTIAL/FAIL → 必须给 rootCause：**IMPLEMENTATION**（spec 说得清楚、执行没做到）→ 按原 cases 修实现后重跑（`converge_plan` 可直接追加补救子任务——契约计划与 legacy 均开放，2026-12-09）；**PLAN**（实现照 spec 做到、计划本身错）→ `write_plan` 同 ID 提交完整新版 I/O 契约（revisionSummary/version+1）、spec 错用 `generate_spec` reason=（完整旧 spec 进 specChanges）→ 重执行。机器 PASS 而模型坚持未通过 → 记非 PASS + `machineMismatch=true`（异常态，主代理必须如实告知用户，见 §7.2 VerifyTools 行）。legacy 子任务（cases 空 + verification 非空）拒验，要求重建计划。
- **并行与原子写（2026-09）**：工具执行节点 `parallel=true`——同消息多工具并行、无并发上限（信任 AI 调度）。约束：write_plan 单独发；禁止同消息混发 generate_spec 与 spawn_agent（并行无序）；独立子任务先全量生成 spec 再同消息并行 spawn。plan 状态写入一律走 `PlanStore.updatePlan`（原子读改写，进程级锁），裸 load→copy→save 在并行下会互相覆盖。
- **Decision**：`question, choice, rationale, alternatives`；**PlannedChange**：`module, action(MODIFY/NEW/DELETE), filePath, description, rationale`；**ContractCase**（I/O 契约用例）：`id, kind, input, observationSource, expected, baselineId?, detects, manual`；**CaseKind**：`DERIVED`（需求推导）/ `BASELINE`（批准前实测，通过 id 引用 Plan.baselines）/ `CLARIFIED`（用户澄清）/ `MANUAL`（legacy 存量解码，签认已退役）；**Expected**（sealed）：`Exact(value)` 严格相等 / `Range(min?, max?)` 数值闭区间可单边（拒 NaN/Inf 与 min>max）/ `Criteria(description)` 仅存量 MANUAL 解码；**CheckSpec**：`command, cwd?, timeoutSeconds?`——执行后 stdout 必须输出 `{"caseId": 标量}`；**BaselineRecord**：`id, flow, measured, capturedAt, conditions`（计划级 `Plan.baselines`）；**VerificationSpec**（LEGACY 只读，`@Serializable(with = VerificationSpecSerializer)` 双形态 serializer 保留——序列化恒输出 Object 且新增字段非空才输出，反序列化遇 JsonPrimitive 纯字符串兼容旧形态）：`command, cwd?, timeoutSeconds?, expected, expectStdoutContains, expectStdoutNotContains`——仅存量 plan.json 加载与归档渲染，新计划恒 null 且不可 verify；**VerificationResult**：`status, evidence（模型人工解读）, rootCause?, remediation?, commandOutput?（真实输出截断 4000 字符）, commandExitCode?（超时 null）, machineMismatch（默认 false，机器/模型判定矛盾 = 异常态）`——机器证据与模型解读分开存；**AcceptanceRun**：逐 case 运行记录（机器取证 + 存量人工记录解码，`Subtask.acceptanceRuns` 保留历史）；**SpecChange**：`oldSpec?, newSpec, reason, timestamp`（spec 修正审计，generate_spec 覆盖既有 spec 时追加一条，首次生成 oldSpec=null）。

## 9. Provider / Koog 适配（`…/provider/`）

### 9.1 Koog 适配类图

```mermaid
classDiagram
    class KoogClientFactory {
        <<object>>
        +create(provider, apiKey) LLMClient
        -createOpenAIClient(provider, apiKey)
        % 始终 MederiOpenAILLMClient（超集：解析 reasoning_content/reasoning）
        % 标准 Koog OpenAILLMClient 无 reasoningContent 字段会静默丢弃推理内容
        -createGoogleClient(provider, apiKey) GoogleLLMClient
    }
    class KoogModelBuilder {
        <<object>>
        +build(model: AIModel, type): LLModel
        -buildCapabilities(model, type)
        % OPENAI_CHAT→Completions, RESPONSES→Responses
        % supportsReasoning→Thinking, supportsImages→Vision.Image(能力必须传导到引擎)
    }
    class KoogParamsBuilder {
        <<object>>
        +build(type, reasoningLevel, reasoningParameter?, temperature?, maxTokens?, baseUrl?): LLMParams
        % 级别 JSON 片段根级合并 additionalProperties（用户填什么发什么）
        % OPENAI_CHAT 输出上限字段按 baseUrl 探测移植 opencode detectMaxTokensField：命中 legacyMaxTokensHosts 子串（api.moonshot.ai/api.together./api.z.ai/open.bigmodel.cn/integrate.api.nvidia.com/cerebras.ai/llm.chutes.ai/gateway.ai.cloudflare.com/api.cloudflare.com/deepseek.com）时 maxTokens 置 null + additionalProperties 发 "max_tokens"（级别片段含同名键时探测值优先覆盖），其余/null 走 Koog 默认 max_completion_tokens 通道；RESPONSES/GOOGLE 不受 baseUrl 影响
        % Google: thinkingConfig 数字→thinkingBudget, low/high→thinkingLevel, includeThoughts=true
    }
    class MederiOpenAILLMClient {
        % 覆盖 Koog 默认 client 的兼容性修复
        % reasoning_content + vLLM `reasoning` 别名; Ktor SSE 自建解析
        % Responses API 全套自实现(delta 事件→StreamFrame)
        % SSE 自计空闲超时: SSE_IDLE_TIMEOUT=5min 无任何行（含 keep-alive）则取消本次请求
    }
    class RetryableLLMClient {
        +settingsProvider=null(默认: 自动重试开+LlmRetryConfig区间, 实时读)
        % settingsProvider(suspend)每次重试决策实时读(autoRetryEnabled+retryMaxDelaySeconds):
        %   autoRetryEnabled=false时临时故障立即上抛(含服务端建议也忽略)
        % 临时故障无限重试；ProviderRetryPolicy先判可重试性及服务端等待
        % 无指令每次独立随机(按供应商三态区间)；有指令遵守下限+0~1s抖动，无指数递增
        % STATUS(scope=provider, RETRYING/RETRY_FINISHED)推UI；首帧恢复/退出清提示
        % 每次请求局部Long计数，从1开始；零等待每轮ensureActive，停止立即取消
    }
    class ProviderRetryPolicy {
        <<object>>
        +inspect(error: Throwable, nowMillis: Long) ProviderRetryAdvice
        +classify(error: Throwable) ProviderErrorClass
        % 毫秒头 → 秒/HTTP-date头 → Google RetryInfo → 随机兜底
        % 余额/消费限额与明确PerDay配额先停；x-should-retry=false先停
        % 不使用任何reset头；不按供应商名称复制解析器
        % classify 语义分类与 inspect 同源快照判定（顺序: 永久/日配额→400上下文溢出→400临时体码→鉴权→配额→限流→服务端临时故障→其余4xx→未知），不改变 inspect 重试决定
    }
    class ProviderRetryAdvice {
        +retryable: Boolean?
        +delayMs: Long?
        +source: String?
    }
    class ProviderHttpException {
        +statusCode: Int
        +responseHeaders: Map~String,String~
        +responseBody: String?
        % cause保留KoogHttpClientException，沿本次异常链传递，不用全局last-response
    }
    class RotatingLLMClient {
        % LLMClient 装饰器 — 轮询模式: 每次 execute/executeStreaming 换下一个 key 的底层 client
        +provider: Provider
        +apiKeys: List<String>  % 全部 key 明文, 有序(轮询顺序=列表顺序)
        +rotationCounter: AtomicInteger
        +nextIndex() Int  % getAndIncrement mod keys.size (round-robin)
        +currentClient() LLMClient  % 懒创建 + 缓存复用 (double-checked locking)
        % companion: getCounter(sessionId) 进程级计数器注册表 → 会话内共享轮询序
        % 外层由 RetryableLLMClient 包: 流式 key 选择发生在 executeStreaming 返回 Flow 之前,
        %   重试时重新取下一个 key(轮换+重试叠加)
    }
    class LlmRetryConfig {
        <<object>> @Volatile minDelayMs/maxDelayMs
        % server 可用 MEDERI_LLM_RETRY_MIN_MS/MAX_MS 配置等待边界；不再支持次数上限
    }
    class OneShotCompletion {
        <<object>>
        +execute(provider, model, apiKey, tag, prompt, maxTokens) String?
        % 轻量一次性补全（会话自动命名等）
        % 不注入任何推理参数(reasoningParameter=null, 服务器默认) — 推理型模型关思考普遍报错
    }
    class UrlNormalizer {
        <<object>> +normalize(url): NormalizedUrl(base, versionPath)
        % 拆 https://host/v1 → base + versionPath，不纠错
    }

    class ModelCatalog {
        % models.dev 目录 api.json 内存索引, 每小时刷新
        +start()(幂等) +refresh() +get(baseUrl, modelId) +getFor(...)
        +version: StateFlow~Int~
    }
    class MederiHttpClientFactory {
        <<object, KoogHttpClient.Factory>>
        +create(clientName, baseUrl, headers, ...) KoogHttpClient
        +userAgent: String  % @Volatile, 装配层注入(MederiConfig.userAgent)
        % 出站 HTTP 唯一工厂: 统一注入 User-Agent 身份头(权威覆盖同名头)
        % 禁用 Koog/Ktor requestTimeout+socketTimeout(0): 超长推理不被总时限切断
        % 连接死亡超时由 OpenAI 与 Google 流式接收端共用 5 分钟 SSE_IDLE_TIMEOUT
        % 禁止在其他位置直接 HttpClientFactoryResolver.resolve()
    }
    class ApiKeyResolver {
        -sharedCurrentKeyByProvider: ConcurrentHashMap  % 静态共享记忆（按 ProviderManager 分组）
        +resolve(providerId, requestedKeyId?): ResolvedApiKey
        +currentKeyId(providerId): String?
        % 兜底链(2026-10): 轮询哨兵(取第一个key+写记忆) → 显式归属通过(并写记忆)
        %   → 记忆(哨兵按轮询语义重取第一个key) → 供应商默认key → 抛IllegalStateException
        % 轮询哨兵 API_KEY_ROTATION_ID="__rotate__"(同文件组件级 const): 不校验归属,
        %   存入记忆让内部消息轮也继承, 返回第一个 key 明文(实际轮换由 TurnExecutor 建 RotatingLLMClient)
        % 负载均衡单一变化点: 未来仅改 resolve 内部(记忆单值→key池选择器), 消费端零改动
    }
    class ResolvedApiKey {
        +providerId: String
        +keyId: String?
        +name: String
        +value: String  % 明文密钥，消费端直接用于 LLMClient 构造
    }
    ApiKeyResolver --> ResolvedApiKey
    ApiKeyResolver --> ProviderManager
    KoogClientFactory --> MederiHttpClientFactory
    KoogClientFactory --> MederiOpenAILLMClient
    KoogClientFactory --> UrlNormalizer
    RetryableLLMClient --> ProviderRetryPolicy
    ProviderRetryPolicy --> ProviderRetryAdvice
    ProviderRetryPolicy --> ProviderHttpException
    MederiHttpClientFactory --> ProviderHttpException : 失败响应元数据
    RetryableLLMClient --> LlmRetryConfig
    RetryableLLMClient --> RotatingLLMClient : delegate(轮询模式)
    RotatingLLMClient --> KoogClientFactory : 底层 client 懒创建
    MederiHttpClientFactory --> KoogHttpClient
    ProviderManagerImpl --> MederiHttpClientFactory
    ModelCatalog --> MederiHttpClientFactory
    OfficialRegistrySource --> MederiHttpClientFactory
```

**API Key 唯一真理源（`…/provider/ApiKeyResolver.kt`，2026-09）**：
- **`ResolvedApiKey` 实体化**：携带明文密钥（`.value`）、`providerId`、`keyId` 与 `name`，消费端拿到即可直接用于构建 LLM 客户端，绝不回传 UI。
- **进程级静态共享记忆**：`ApiKeyResolver` companion object 维护按 `ProviderManager` 分组的 `sharedCurrentKeyByProvider` 映射，确保主 `TurnExecutor`、子代理 `TurnExecutor`、`BrowserLLMHelper`、`AgentsFileGenerator` 共享同一份选定 key 记忆。
- **轮询哨兵（2026-10）**：`API_KEY_ROTATION_ID = "__rotate__"`（`ApiKeyResolver.kt` 组件级 const）——作为特殊 apiKeyId 值流经现有管道（Session → ChatPromptInput → SendMessageRequest → TurnExecutor → 子代理），无需新增库列或契约字段。`resolve` 对哨兵的处理：**不校验归属**，取该供应商第一个 key 明文并写入记忆（记录实体 `keyId=哨兵`，让内部消息轮也继承轮询）；记忆分支同样哨兵感知——记忆为哨兵时按轮询语义重取当前第一个 key 明文（明文以当前取值为准），key 删光则清除记忆继续往下。哨兵解析出的明文仅满足 resolve 契约（返回一个有效 key），实际轮换由 TurnExecutor 检测 `resolvedKey.keyId == API_KEY_ROTATION_ID` 后创建 `RotatingLLMClient`（§9.1）完成。
- **解析兜底链**：
  0. `requestedKeyId == API_KEY_ROTATION_ID`（轮询哨兵）→ 取第一个 key 明文并写入记忆；
  1. 显式请求且归属校验通过 → 用它，并写入记忆；
  2. 否则回落记忆中的 key（校验依然有效；记忆为哨兵按轮询语义重取；若被删则清除记忆继续往下）；
  3. 否则回落供应商默认 key；
  4. 均无可用 key 时抛 `IllegalStateException`（不静默伪装成功）。
- **内部消息轮去硬编码**：计划批准自动执行轮与事件唤醒续轮构造 `SendMessageRequest` 时，通过 `effectiveModel` 查询 `ProviderManager` 获取所属 `providerId`，再取 `apiKeyResolver.currentKeyId(providerId)` 携带记忆 key，消灭了 `apiKeyId = null` 硬编码导致误用默认 key（进而 token 耗尽）的 bug。
- **负载均衡预留**：`resolve(providerId, requestedKeyId?)` 为未来 key 池负载均衡的单一变化点，未来仅需在 resolver 内部将单值记忆改为 key 池调度器，所有消费端（Turn/Browser/Agents）零改动。**2026-10 轮询实际落地**：采用了"哨兵 + 消费端装饰器"路线（`RotatingLLMClient`，见上）而非改 resolver 内部——resolve 保持单值语义，轮换逻辑下沉到 LLM client 层（TurnExecutor 检测哨兵后装饰），消费端仅需感知哨兵值。

**sanitize 包**（`…/provider/infrastructure/koog/sanitize/`）：`MederiOpenAILLMClient`（非流式/流式 Chat Completions 与 Responses 共用 `postJson`/`streamSseFrames` SSE 清洗诊断管线、`withChatPromptCacheKey`、针对 `https://opencode.ai` 端点按 `Prompt.id` 注入 `x-opencode-session` 请求头、`detectSupportsStore`（按 baseUrl host 子串判定 OpenAI/Azure 官方端点，命中且未显式设置 `store` 时 Chat 路径经 `withEndpointDefaults` 在 `OpenAIChatParams` 补 `store=false`、Responses 路径在 `buildResponsesRequestJson` 补 `"store":false`，官方端点默认按组织级日志存储故显式拒绝；其他严格兼容端点遇未知字段可能 400，非命中端点请求体零变化不出现 store 键）、`buildUsageMetaInfo` 统一写入 `cachedTokens` 和 `cacheWriteTokens`；`executeResponsesAPI/buildResponsesRequestJson/executeStreamingResponsesAPI/processResponsesStreamingFlow` 自实现 Responses 并识别 `response.status=incomplete`；`processStreamingFlow` Chat 流式帧弃用 Koog `buildStreamFrameFlow` 单槽包装，改 `flow{}` 直发 + 按 resolvedIndex 多槽累积工具参数（toolMetaByIndex/argsByIndex，Complete 仅流尾按 index 升序补发；text/reasoning 本地累计并在段边界/流尾冲刷 Complete，与 builder 语义对齐；Delta 即时直发不缓冲），交错并行 toolcall 不再被切成残片 Complete；注意 `OpenAIStreamToolCall.index` 在 Koog 1.4.0 为非空 Int、wire 缺省续片读作 0，归槽时 wireIndex==0 且槽非 0 按续片回退 lastToolCallIndex）、`SanitizeJson`（Json: ignoreUnknownKeys+isLenient+explicitNulls=false+coerceInputValues=true+SnakeCase）、`SanitizedModels`（`SanitizedChatCompletionResponse/.../SanitizedResponsesAPI*`/`SanitizedInputTokensDetails` / `SanitizedChatUsage`，`effectiveReasoning = reasoningContent ?: reasoningAlias`，`SanitizedResponsesUsage.effectiveCachedTokens` 兼容 `input_tokens_details/prompt_tokens_details/cached_tokens`）。

**Responses 请求项与函数调用参数**：流式和非流式共用 `buildResponsesRequestJson`。`input` 数组的 developer、user 和 assistant 文本消息均显式携带 `type: "message"`；用户附件以 `input_image` 或 `input_file` 写入。工具调用及结果携带各自的类型，按原顺序写入，并在出站前校验调用 ID、工具名及配对关系。工具结果输出为空或全空白时一律写 `(no output)` 占位（`EMPTY_TOOL_OUTPUT_PLACEHOLDER`，`function_call_output` 与 `custom_tool_call_output` 同规则；`KoogMessageMapper.toKoogPart` 对存量历史空输出回放同样替换）——严格方言端点（如商汤 SenseNova）把空串 `output` 判为「缺少必填参数 input[N].output」400。标准端点发送已配置的输出上限、推理配置、工具选择等参数，自定义请求片段按 JSON 值根级合并，协议自管字段拒绝被覆盖。ChatGPT OAuth 保持强制流式与 `store=false`。`MederiOpenAILLMClient` 按 output index 聚合参数，读取 `response.function_call_arguments.done` 的完整参数，并核对已收增量前缀、输出索引和调用 ID、工具名及后续终态。截断事件优先于嵌套消息状态。流式正文和拒答按输出项及内容索引核对增量与完成帧。缺失、冲突或未完成的函数调用报错；出站 Responses 函数调用校验（`requireToolCallArguments`）以及入站工具参数修复与校验（`prepareInboundToolArguments`）统一使用 `commonMain` 下的纯 Kotlin + 官方 `kotlinx-serialization-json`（`…/koog/ToolCallArguments.kt`，已移除 `jackson-core` 与 `jvmMain` 实现），工具参数反序列化仍由 `kotlinx.serialization` 负责。

**JSON 失败反馈**：出站 Responses 历史工具参数、入站工具参数、Chat/Responses 响应体及单条 SSE JSON 解码失败时，由 `JsonSyntaxScanner` 提取字段摘要（标记收发方向与记录类型，仅保留工具描述或响应 DTO 声明的字段名，最多 32 项，其余键显示为未知字段）与精确的行列号/脱敏语法描述；`JsonRecordException` 不保留参数值、调用 ID 或未知键，`ErrorCollector` 沿 cause 链找到 `JsonRecordException` 后在 `fullDiagnostic` 的 Facts 段补一行 `JSON error (<kind.label>): <briefProblem(exact=false)>`（脱敏：语法原因给码位不给字符、无字段全集/原文/栈，仿 Foundation 的 `Unexpected character 'x' around line L, column C.` 单句定位，报告仍守 ≤25 行）。`JsonRecordException` 携带 `syntaxLocation` / `exactSyntaxDetail` / `redactedSyntaxDetail`，`briefProblem(exact)` 统一产出单行定位。对于流式工具调用中无法靠纯符号/schema 类型兜底修复的非法 JSON，`formatToolJsonErrorForModel` 仍生成三段式精简反馈（工具名 + 位置行合并 Cause + 修复重试指令，不含参数片段），主 turn 改由 `formatMalformedToolArgumentsNotice` 的 Harness 通知回喂（见策略节点），Browser 侧仍用精简反馈文本，均不触发 UI 错误弹窗。**Browser 降级（ST3）**：`BrowserLLMHelper` 流式改走 `toAssistantMessagePrepared`（坏调用替换为 `MALFORMED_TOOL_ARGS_PLACEHOLDER` + 反馈进 text），非流式 catch `JsonRecordException` 降级为反馈文本，二者均不抛 fatal、不新增 DTO 字段。

**模型响应数据非法：Harness 反馈 + 自动重试一次（2026-12）**：`JsonRecordException` 携带 `kind: JsonRecordKind`；`findModelResponseDataFailure` 沿 cause 链（最多 8 层、引用防环）只认 `SSE_EVENT` / `RESPONSE_BODY` 类型的 provider JSON 解码失败（穿透 `LLMClientException` 等外包），工具参数类型与取消不算。对话题策略的 `collectAndPersistStreamingResponse` 在保留 `collectAssistantPreservingPartial` 先落库半截正文/推理再重抛的行为之上，用 `wrapModelResponseDataFailure` 把命中的失败包装为 `ModelResponseDataException`（保留原始失败作 cause）——压缩策略直接调用 `requestLLMStreaming` 不经过该入口，浏览器等辅助调用与工具参数自纠路径也不在此列。`TurnExecutor.runTurn` 的通用 catch 在完成流收尾后先查该标记：命中时用原始失败调用 `ErrorCollector.collect` 记录首次失败诊断（不 emit 错误事件），以 `ModelResponseFeedback.forInvalidResponse` 生成英文 Harness 提示（首行 `[Harness notice — not a message from the user]`，只附脱敏后的 `record.message` 与 `record.record`，声明非法数据未被修补、要求重发有效回答或从中断处继续、说明为自动重试 1/1），并向续跑循环抛 `TurnModelDataSignal`。`sendMessageInternal` 用独立的 `MODEL_RESPONSE_DATA_MAX_RETRIES = 1` 计数器：首次命中把反馈作为 user 消息写入 `historyStore`（与断流 `Continue` 同一机制）并重跑本轮；重试成功正常交付，第二次失败才按原错误出口 `ERROR + MESSAGE_ERROR` 如实报出原始诊断；重试预算独立于断流/空回复续写预算，主代理与子代理共用同一循环。

**apply_patch wire 协议（2026-10）**：`MederiOpenAILLMClient` 在官方 `https://api.openai.com` Responses 请求里把 `apply_patch` 声明为 `type=custom` + 固定 Codex Lark grammar，其他工具仍 function；兼容端点与 Chat Completions 保持普通 function `{patch:string}`。`SanitizedResponsesOutputItem.input` / `SanitizedResponsesStreamEvent.input` 承接 custom 输入，`SanitizedResponsesAPIResponse.status` 检查非流式完整性；非流式整 DTO 编码，流式 custom input delta 经 serializer 编码桥逐片发 Koog 工具参数，按 output index 独立聚合 custom/function 参数，正文或另一工具交错不会提前截断；UTF-16 高代理半字暂存至下一片，确保逐帧 UTF-8 安全；done 时收尾/检查一致性。后续请求从 Koog 统一 JSON 参数恢复 `custom_tool_call.input`，工具结果写 `custom_tool_call_output`；普通工具结果写 `function_call_output`，不丢弃工具反馈；assistant 历史正文用 `output_text`。调用 ID 保持一致。详见 `docs/apply-patch.md`。

**出站 HTTP 唯一工厂**（`…/http/MederiHttpClientFactory.kt`）：`MederiHttpClientFactory`（object，实现 `KoogHttpClient.Factory`）是所有 Koog 链路出站请求（LLM 对话 / models.dev 目录 / MCP registry / 模型列表拉取）的唯一创建入口，`create()` 统一注入 `User-Agent` 身份头（`Mederi/<version> (<os> <os-version>; <arch>)`，值来自 `MederiConfig.userAgent`，由装配层注入），并返回内部 `MederiKoogHttpClient` 包装（通过协程上下文 `PendingRequestHeaders` + `SendingRequest` 钩子回填逐请求自定义头如 `x-opencode-session`/`Accept`/`Cache-Control`/`Authorization`，规避上游 Koog 1.4.0 `KtorKoogHttpClient.applyRequestHeaders` 误调顶层 `io.ktor.http.headers` 丢弃请求头的缺陷；仍保持 `User-Agent` 权威）。**硬性规则：禁止在其他位置直接 `HttpClientFactoryResolver.resolve()`**——KoogClientFactory（LLM 三客户端）、ProviderManagerImpl.fetchRemoteModels、ModelCatalog.fetch、OfficialRegistrySource.withClient 均已切换。**超时策略（2026-09）**：Koog/Ktor 默认 requestTimeout=15min / socketTimeout=15min 是"从发请求/首帧起算的总时限"，超长推理（30min+）会被切断（本质在约束 AI 处理时长）。本工厂禁用两者，OpenAI 与 Google 流式客户端共用 `SSE_IDLE_TIMEOUT`（5 分钟），从请求发起后开始等待下一次 SSE 活动。OpenAI 收到原始行时重置；Google 收到 Ktor SSE 事件时重置，两者都计入 keep-alive 注释。

**传输异常识别（2026-11）**：`RetryableLLMClient.isTransientError` 在既有网络类型/词标之外，沿 Koog/LLMClientException 的 cause 链识别 `EOFException` 与 `ClosedChannelException`（含异步关闭子类）；首帧前读取提前结束/通道关闭按临时传输失败退避重试，主/子代理共用。明确的 HTTP 鉴权/参数/余额拒绝仍优先，不能因内层 IO 异常被覆盖。首帧后仍原样抛出并保留已消费输出，不重放请求或整项子任务。

**供应商级重试设置（2026-11，开关+延迟双字段，实时读真理源）**：`Provider.autoRetryEnabled: Boolean=true`（自动重试开关，false=临时故障立即上抛不重试、含服务端 Retry-After 建议也忽略）+ `Provider.retryMaxDelaySeconds: Int?=null`（null=全局默认 `LlmRetryConfig` 区间（默认随机 0~30 秒）/ 0=无延迟立即重试 / N≥1=随机 1~N 秒）；由纯函数 `resolveProviderRetrySettings(autoRetryEnabled, retryMaxDelaySeconds, globalMin, globalMax)`（`…/retry/ProviderRetrySettings.kt`）四分支解析。`TurnExecutor.retryWrapped` 注入 `settingsProvider`——**每次重试决策时实时读唯一真理源 `ProviderManager.get(provider.id)` 的双字段再 resolve**（供应商被删/读取失败回退 turn 启动快照），turn 运行中用户改设置立即生效，不等下个 turn 重建 client；`settingsProvider` 为 null 时（测试/默认）实时读 `LlmRetryConfig` 全局区间。开关关闭时仍保留 RetryableLLMClient 包装以保 `lastStreamDiagnostics` 诊断链路。

**服务端重试提示（2026-11）**：`…/http/ProviderHttpException.kt` 保留本次 HTTP 状态、白名单响应头（`retry-after-ms/retry-after/x-should-retry/date`，另外保留但不解释 `x-ms-retry-after-ms`）与响应体，cause 链保留 Koog HTTP 异常供 ErrorCollector 使用。`MederiHttpClientFactory` 的 Ktor 失败响应钩子在 Koog 丢弃 headers 前抛出该异常，覆盖 get/post/lines/sse（Chat/Responses/Google 共用）；失败体在钩子中读 `rawContent`（局部 opt-in Ktor InternalAPI，避免 `bodyAsText` 再入 SSE 变换器丢失错误体）；成功 SSE 不提前读取。底层显式使用 `KtorKoogHttpClient.Factory(baseClient=HttpClient { … })`，保留上游默认引擎选择、UA、timeout 与序列化行为。

**供应商失败转储（ST0，2026-12；2026-12-16 治理修订）**：网关常把上游错误细节吞成 `raw="ERROR"`，仅凭响应体无法确诊被拒参数。响应失败时把状态码/URL/错误体/白名单响应头写成多行 JSON 到 `debug/provider-http-<yyyyMMdd-HHmmss-SSS>-<status>.json`（目录最多保留最近 50 个）。**治理修订（plan_814a8850）**：① 不再抄 requestBody——当轮 prompt 原文已在 DB message_history（listRaw API 直查），重复抄写只会放大转储（历史上单文件 600KB 单行 JSON，被 grep 命中即倾倒整行，酿成 4MB 工具输出打死会话的事故燃料）；② 只有确定性失败（`ProviderRetryPolicy.isDeterministicFailure`：4xx 非限流类）才落盘——429/5xx 等被重试策略消化的中间失败不落盘，日志（`DebugLog.event`）与异常传播照常。目录解析与 `runCatching` 容错不变；只写白名单重试头，不落 Authorization/API key；`ProviderHttpException` 结构零变化。
URL 落盘前经 `sanitizeProviderDumpUrl` 脱敏（去 userinfo 凭据、敏感查询参数值替换为 `REDACTED`）。

`…/provider/infrastructure/koog/retry/ProviderRetryPolicy.kt`：内部 `ProviderRetryPolicy.inspect(Throwable, nowMillis=System.currentTimeMillis()) → ProviderRetryAdvice(retryable:Boolean?,delayMs:Long?,source:String?)`。私有 `@Serializable` DTO `ErrorEnvelope(error?)` / `ProviderError(code/type/status/details:JsonElement?)` / `ProviderErrorDetail(@type,retryDelay?,violations)` / `QuotaViolation(quotaId?)` 分层解码（详情逐项失败隔离，避免畸形详情丢失永久错误码或其他有效RetryInfo），不抓取自由文案。依次取有效 `retry-after-ms` 毫秒、`Retry-After` 秒（兼容小数）或 三种 RFC HTTP 日期（IMF-fixdate/RFC850/asctime）、Google `google.rpc.RetryInfo.retryDelay` Protobuf duration（最多9位小数、亚毫秒向上取整）。负数、非数值、溢出、错误JSON安全降级；HTTP日期可用响应Date消除本机时钟偏移；多条RetryInfo取最大下限。服务端下限不以30/60秒截短，加0～1000ms抖动；没有合法提示才使用配置随机区间。所有reset头与未经证实的私有同义字段不作等待依据。已知余额/消费限额码、结构化QuotaFailure的PerDay标志（产品长期配额策略）、明确鉴权/参数失败、`x-should-retry=false` 先拒绝；未知429保留重试。`insufficient_quota` 在兼容服务可表示 TPM/RPM 限流，不单独作为停重试依据（无论出现在 error.code 还是 error.type）；仍优先处理明确余额码及显式服务端拒绝。402仅带有效明确重试头或显式许可才恢复。调研证据与边界见 `docs/retry-delay-research.md`。

**错误语义分类（`classify`，ST1，2026-12）**：同文件 `ProviderRetryPolicy.classify(error: Throwable): ProviderErrorClass` 与 `inspect` 共用 `analyze` 快照判定，只新增语义出口、不改变 `inspect`/`isTransientError` 的重试决定。枚举 `ProviderErrorClass`（internal）值：`AUTH`（401/403 及 400 鉴权文案）、`QUOTA`（永久余额/消费限额码、PerDay 配额、402）、`RATE_LIMIT`（429 或 rate_limit/too_many_requests/throttlingexception 码与文案）、`CONTEXT_OVERFLOW`（仅 400 + 上下文溢出文案模式）、`INVALID_REQUEST`（其余 4xx）、`TRANSIENT`（408/409/529、5xx、服务端临时体码/文案、400 临时体码）、`UNKNOWN`（无状态码且未命中信号，如裸网络异常——是否重试仍由 `inspect`/`isTransientError` 决定，`classify` 不参与）。判定顺序：永久/日配额 → 400 上下文溢出 → 400 临时体码 → 鉴权 → 配额 → 限流 → 服务端临时故障 → 其余 4xx → 未知。


**硬性规则**：
- 推理机制使用 `ReasoningParameter.withProtocolDefaults(type)` 解析生效档位。自定义供应商的显式值覆盖同档协议默认值，缺失、null 或空白继承对应协议。内置供应商在启动同步时保存代码选定的完整映射（`useProtocolDefaults=false`），按映射发送。Chat Completions 的默认 `NONE` 发送 `reasoning_effort: "none"`，Responses 和 Google 默认省略。
- 任何路径不允许假流式（禁止"非流式拿全量再转帧"）。
- 系统永不自动写存量模型元数据（refresh 只按远端增删列表：新增 FETCHED 模型、删除远端已不存在的 FETCHED 模型、MANUAL 模型保留）；两处同步（refresh 与 autoSetup）只能喂不同输入（endpoint 有无），合并规则改 ModelMerge 一处 + ModelMergeTest 穷举组合。

**跨包相关类**：`…/http/SseIdleTimeoutException`（SSE 空闲超时异常类型，OpenAI 与 Google 流式路径连续 5 分钟未收到 SSE 活动时抛出）；`…/metadata/ModelCatalogParser.kt`（models.dev 目录解析：`parseModelsDevResponse` → CatalogIndex、`toModelMetadata` / `toReasoningLevelOrNull` 等，供 ModelCatalog 刷新）；`…/provider/domain/model/ReasoningEffort`（常量对象 NONE/MINIMAL/LOW/MEDIUM/HIGH/XHIGH/MAX——推理档位 wire 值字符串常量）。

## 10. MCP（`…/mcp/`）

**配置与开关模型（项目级开关 + 全局停用）**：`mcp_servers` 表的 `enabled` 列已退役（恒写 1、不再当开关读写），`McpServerConfig` 整行 JSON 存 `payload`，其中 `unavailable: Boolean` 为全局持久化停用标记（调用连接失败自动置位、对所有项目生效、仅手动「重新检测」且 verify 成功才清除）。项目级启停落在独立表 **mcp_project_disabled**（`project_id + server_name` 联合主键；行存在=该项目关掉、无行=开，新项目默认全开）；`SqliteMcpServersStore` 首次构造时把存量 `enabled=0` 一次性搬运为「全部现有项目关闭」并幂等回写 `enabled=1`。最终 `McpServerItem.enabled = !unavailable && name !in disabledFor(projectId)`，`unavailable` 单独上抛供 UI 展示红色停用态。

```mermaid
classDiagram
    subgraph servers["mcp/servers/ 配置管理"]
        class McpServerManager {
            +install(mcpServersJson) +list() +getJson(name) +update(name, json)
            +setProjectEnabled(projectId, name, enabled) +delete(name)
            +disabledFor(projectId) Set~String~ +visibleFor(projectId) List~McpServerInfo~
            +markUnavailable(name) +clearUnavailable(name)
            +discover(name) McpDiscoveryResult +verify(name) +verifyAll() +verifyConfig(json)
            % statusCache: name→(status, toolCount, lastError, lastCheckedAt)
            % install/update 后自动 verify 写缓存；verify 成功 clearUnavailable
            % install/update 保留 unavailable；delete 清 mcp_project_disabled 孤儿行
        }
        class McpServerConfig {
            +name +unavailable +raw: JsonElement
            +connection: McpConnection
        }
        class McpConnection {
            <<sealed>>
            Stdio(command, args, env)
            Remote(url, headers, transportType?)
        }
        class McpServersParser {
            <<object>> +parse(json): Result
            % 接受 {"mcpServers":{...}} 标准形态与裸条目兼容
        }
        class McpServersStore
            % list/get/save/saveAll/delete + listProjectDisabled/setProjectEnabled/deleteProjectDisabledFor
    end
    subgraph engine["mcp/engine/ 内核引擎（Koog agents-mcp）"]
        class McpConnector {
            +discover(config) McpDiscoveryResult
            +verify(connection) McpVerifyResult
            +catalog(projectId?) List~McpCatalogServer~
            +openSession(projectId?) McpSession
            +connectForLazyUse(serverName) McpLazyConnection
            +describeFailure(e) String
            % catalog/openSession 过滤 = 项目关闭名单 ∪ unavailable；目录只读 store 不连接、不列工具
            % connectForLazyUse 对 unavailable 直接抛停用挡板错误
            % transport 映射: stdio→jvmMain起进程+defaultStdioTransport
            % remote sse→SseClientTransport / 默认→mcpStreamableHttpTransport
            % openSession()/McpSession/MederiMcpTool 为旧的全量连线工具面（供 verify/discover），
            %   turn 工具面已改为 McpLazyTools 懒加载，schema 不并入注册表
        }
        class McpLazyConnection {
            +toolCatalog: List~McpLazyToolInfo~
            +call(tool, arguments) CallToolResult
            +close()
        }
        class PrefixedMcpToolDescriptorParser
        class MederiMcpTool {
            % 旧全量连线工具：LLM 侧带前缀名，server 调用回落原始名(ToolId)
        }
        class McpStdioTransport {
            <<expect/actual>>
        }
    end
    subgraph tools["tools/ MCP 懒加载固定工具面"]
        class McpLazyTools {
            +catalog(server) String
            +call(server, tool, arguments) String
            +closeAll()
            +onConnectionFailure(serverName) suspend
            % 每 turn 一个实例；连接按服务名缓存，turn 末统一关闭
            % 仅 connectForLazyUse 连接失败回调，call 阶段服务端错误不触发
        }
        class McpCatalogTool {
            % mcp_catalog：首用连接、返回工具名+说明+input schema
        }
        class McpCallTool {
            % mcp_call：复用连接执行；错误原文回喂模型自纠
        }
    end
    subgraph market["mcp/market/ 市场"]
        class McpMarketManager {
            +search(query, cursor, pageSize) +detail(id)
            +installOptions(detail) +buildInstallConfig(detail, optionId?, inputs)
            +installConfig(id, optionId?, inputs)
        }
        class OfficialRegistrySource {
            % registry.modelcontextprotocol.io v0.1
            % 即用即毁 KoogHttpClient, cursor 翻页
        }
        class McpClientConfigBuilder {
            <<object>> % 变量替换编译器
            % runtime 推导: npm→npx -y, pypi→uvx, oci→docker, nuget→dnx, cargo→二进制
            % {token} 代入链: 预填→用户输入→default→空串
            % 发射 {"mcpServers": {短名: 条目}}
        }
        class McpMarketSource
    end
    McpServerManagerImpl --> McpServersStore : 项目开关表 + unavailable 持久化
    McpServerManagerImpl --> McpConnector
    McpServerManagerImpl --> McpServersParser
    McpServerManagerImpl ..> McpHealthMonitor : verifyAll / 结果变化广播 health
    McpServerConfig --> McpConnection
    McpConnector --> McpServersStore
    McpConnector --> McpLazyConnection : connectForLazyUse
    McpConnector --> PrefixedMcpToolDescriptorParser
    McpConnector --> McpStdioTransport
    McpLazyConnection --> McpConnector
    McpLazyTools --> McpConnector
    McpCatalogTool --> McpLazyTools
    McpCallTool --> McpLazyTools
    McpMarketManagerImpl --> McpMarketSource
    McpMarketManagerImpl --> McpClientConfigBuilder
    McpMarketManagerImpl --> OfficialRegistrySource
```

**关系**：市场产出标准 mcpServers JSON → `McpServerApi.install` 消费入库 McpServersStore；两者零耦合。`McpServerManagerImpl` 管配置与开关：`setProjectEnabled(projectId, name, enabled)` 写/删 `mcp_project_disabled` 行，`disabledFor(projectId)` 取项目关闭名单，`visibleFor(projectId)` = 排除 `unavailable` ∪ 项目关闭名单；`markUnavailable(name)` 持久化全局停用并发 `MCP_CHANGED{change=unavailable}`，`clearUnavailable(name)` 仅由 `verify(name)` 成功时调用并发 `restored`（`install`/`update` 保留 `unavailable`，`delete` 连带清理所有项目的孤儿关闭行）。`McpConnector`（引擎）按同样的「项目关闭名单 ∪ unavailable」过滤可见服务：`catalog(projectId)` 只读 store 给出服务名 + 配置说明（不连接、不列工具），`openSession(projectId)` 只连接可见服务；`connectForLazyUse(serverName)` 对 `unavailable` 直接抛停用挡板错误（提示去 MCP 设置重新检测）。`verify`/`discover` 时经 Koog `agents-mcp` + MCP Kotlin SDK 真连 server、initialize + listTools 计数（`PrefixedMcpToolDescriptorParser` 加 `serverName_` 前缀防撞名，`MederiMcpTool` 让 server 调用回落 metadata[ToolId] 的原始名；这条全量连线工具面仅用于验证/发现）。`describeFailure(e)` 把连接失败转脱敏文本。替代了早期手写握手 `McpVerifier`（已删）。

**本地运行时**（`core/src/jvmMain/kotlin/xyz/mederi/mcp/runtime/McpRuntime.kt`）：`missing(): Set<Component>` 对必装的 `NODE`（Node.js、npm/npx）、`PYTHON`（Python 3）、`GIT` 实际执行探针，不设 Mederi 专属的最低版本。uv/uvx 仍可用于 MCP stdio，但不参加启动检查。MCP stdio 的 `stdioCommandLine()` 在找不到 `uvx` 时尝试等价的 `uv tool run`；两者都缺失时抛出 `McpRuntimeUnavailableException`，只对该 MCP 返回安装指引。MCP stdio、Git 工作区驱动与探针使用同一套命令解析；默认查继承的 PATH 和平台常见安装目录。MCP 配置显式提供的 PATH 优先。Windows 上 Node.js 自带的 npm/npx 批处理入口通过 `node.exe` 直接执行对应的 JavaScript，参数按原样传给进程。

**状态缓存**（`McpServerManagerImpl.statusCache`，内存，非配置）：install/update/verify/verifyAll 与 `markUnavailable` 时更新；`list()` 合并进 `McpServerInfo`。core 重启归零为 UNCHECKED（但 `unavailable` 在 config.db `mcp_servers.payload` 持久保留）。

domain 模型（market）：`McpSearchResult/McpServerSummary/McpServerDetail/McpPackage/McpRemote/McpTransport/McpKeyValue/McpArgument/McpInputSpec/McpInstallOption(kind: LOCAL/REMOTE, id="package-N"/"remote-N")/McpInputField`；servers：`McpInstallResult(installed, errors)`、`McpServerInfo(name, enabled, kind, summary, status=UNCHECKED, toolCount?, lastError?, lastCheckedAt?, unavailable=false)`、`McpVerifyResult(ok, latencyMs, serverInfo?, toolCount?, error?)`、`McpToolInfo(name, description?)`、`McpDiscoveryResult(ok, tools, error?)`、`McpServerStatus(UNCHECKED/OK/FAILED)`。

**事件与体检**：`MederiEventType.MCP_CHANGED` 经 `Mederi.create` 的统一发射器沿 `sessionEvents` 广播，payload = `serverName` + `change`（`install|update|delete|toggle|unavailable|restored|health` 七处变更点，sessionId 空串）；UI 收到即重拉列表，不依赖 payload 细分。`McpHealthMonitor`（默认周期 10 分钟）全量 `verifyAll()` 刷新状态缓存，仅当相对上轮结果（ok/toolCount/error）有变化时才逐个广播 `health`（稳态不吵）；`resetAndRunNow()` 取消等待、立即全量体检并重置倒计时，并发触发合并为单飞——由新会话成功落库（`onSessionCreated`）与调用连接失败（`mcpOnConnectionFailure`，先 `markUnavailable` 再 `resetAndRunNow`）两处触发。**体检绝不解除 `unavailable`**，恢复只能手动重新检测成功。

**接线（2026-12 v1 懒加载 + 调用侧自动停用）**：`McpConnector` 由 `Mederi.create` 装配 → `McpServerManagerImpl`（verify/discover）+ `SessionManagerImpl → TurnExecutor` + `SubagentRunnerImpl`。MCP 工具面收敛为 `tools/McpLazyTools` 的两个固定工具 `mcp_catalog(server)` / `mcp_call(server, tool, arguments)`，注册进 `ToolFactory.build(mcpLazyTools=...)`；**不再每轮 turn 预连所有 server、也不再把 MCP schema 整包并入工具表**。系统提示词只拼一段 `# MCP Servers` 目录（`SystemPrompts.mcpCatalogSuffix(servers, isAssistantMain)`，servers 由 `McpConnector.catalog(projectId)` 项目过滤得出，注入工作主代理 / EXECUTOR / RESEARCHER，助理纯聊天面排除，无可见服务则整段不出现）；模型先用 `mcp_catalog` 看某服务的工具名 + 一句话说明 + input schema（首用才连接），再 `mcp_call` 复用同一连接执行。连接按服务名缓存在本 turn 实例内，turn 末 `McpLazyTools.closeAll()` 统一关闭。缺 uv 提供具体安装提示；连接失败经 `describeFailure` 转脱敏文本回喂模型（不泄露连接参数、环境变量或原始异常）；服务端校验错误原文回喂供模型自纠；无已配置服务时两个工具如实报错。`McpLazyTools.onConnectionFailure` 回调链由 `TurnExecutor` / `SessionManagerImpl`（含子代理 `SubagentRunnerImpl` 透传）一路上抛到 `Mederi.create`：仅 `connectForLazyUse` 阶段连接失败触发 `markUnavailable(name)` + `mcpHealthMonitor.resetAndRunNow()`，`call` 阶段服务端错误不触发停用。依赖：`ai.koog:agents-mcp:1.2.0-beta` + `ktor-client-core/cio` + `ktor-sse`（core 新增）。契约观测：`core/src/jvmTest/kotlin/xyz/mederi/tools/McpLazyToolsContractTest.kt` → `core/build/mcp-lazy-observations.json`，`core/src/jvmTest/kotlin/xyz/mederi/mcp/McpAutoDisableAndFilterTest.kt` / `McpEventAndHealthTest.kt` / `McpProjectSwitchDataLayerTest.kt`。

## 11. 事件系统（`…/model/MederiEvent.kt`）

总线 = `SessionManagerImpl` 内 `MutableSharedFlow<MederiEvent>`（replay=0、extraBufferCapacity=256、DROP_OLDEST）。TurnExecutor/工具/RetryableLLMClient/Requester 均 emit。

| EventType（全部 45 个） | payload 约定 |
|---|---|
| `SESSION_CREATED` / `SESSION_UPDATED` | 无 / 状态变化 |
| `MESSAGE_DELTA` | `type`(text/reasoning/tool_call)、`content`；tool_call 另有 `name`、`state`(running/completed) |
| `MESSAGE_COMPLETED` | 正常交付携 `finalMessageId`，取消/异常/截断不确认交付；等待子代理可确认本轮阶段回复，但没有 workCompletedAt；本 turn 有 diffTracker 时携带 `turnDiffSummary`（TurnDiffSummary JSON = 本 turn 文件变更摘要，同时经 historyStore.replace 写进最后一条 assistant 消息的 Message.turnDiffSummary 字段）+ `diffMessageId`（摘要挂靠的 assistant 消息 id）；**旧兼容事件的断流诊断可携带 ErrorRecord payload**（`error`=formatShortMessage、`errorId`、`fullDiagnostic`、`errorCategory`=NETWORK、`errorSeverity`=WARNING、`failureMode`=PREMATURE_CLOSE、`providerName`/`modelName`，另带 `warning` 人类提示文本）。两类来源——① End 帧无 finishReason（`collectWarning`，无异常）：`流式连接提前中断：服务器关闭连接但未发送结束标记（已接收 N 帧 / N 字符）`② 流消费异常（`collect`）：`流式中断：<ErrorRecord.formatShortMessage()>（已接收 N 帧 / N 字符）`。当前 TurnExecutor 对断流先有限续写，耗尽或未形成完整交付时发 MESSAGE_ERROR（见 04-flows「推理中断恢复与失败终态」）；客户端兼容旧 MESSAGE_COMPLETED 分支把 `error/errorId/fullDiagnostic` 写入快照 errorMessage/errorId/errorDiagnostic（severity=WARNING 不进 Error 状态，会话保持 Idle），`failureMode==PREMATURE_CLOSE` 时置 `errorIsStreamInterrupted=true` → ErrorBoard 显示"继续"按钮（重发 Continue 走正常 send 流程，历史里的半截回复让模型自然续写）→ ErrorBoard 展示 |
| `MESSAGE_ERROR` | rich payload（由 `ErrorRecord.toPayload()` 生成）：`error`(简报。**有 `serverMessage` 时 = `[分类] 供应商真实报错(HTTP xxx)`**（如 `[RATE_LIMIT] Insufficient Balance (HTTP 429)`，从 errorBody JSON 提取）；否则 `[分类] 异常类型: 消息(HTTP xxx)`，向后兼容)、`errorId`、`errorCategory`、`errorSeverity`、`errorType`(完整类名)、`errorPhase`、`httpStatus`、`errorBody`、`serverMessage`(errorBody 解析出的真实报错)、`networkErrorType`、`providerName`、`modelName`、`toolName`、`recoverySuggestion`、`fullDiagnostic`(完整分层诊断报告)、`causeChain` |
| `TOOL_CALLED` | `tool`、`toolCallId`、`args` |
| `TOOL_RESULT` | `tool`、`toolCallId`、`output`、`isError` |
| `LLM_REQUEST_STARTED` | 每个对话模型步骤和压缩批次在发起前登记请求账本，再向归属会话发事件。messageId 为请求 ID，executionSessionId 区分主代理和子代理。 |
| `LLM_REQUEST_COMPLETED` | 模型响应 End 的用量先写入同一请求记录，再通知归属会话更新用量。请求发起和用量完成共用请求 ID。失败或中断仍保留发起记录，只有非错误结束响应计次，有效用量独立汇总。 |
| `QUESTION_REQUESTED` | `questionId`、`questions`(JSON) |
| `QUESTION_RESOLVED` | `questionId`、`answers`(JSON) |
| `PLAN_APPROVAL_REQUESTED` | `planId`、`planPath`、`title`、`summary`、`subtaskCount`、`subtasks?`（瘦身 Subtask wire：index/name/status/hasSpec，subtasksJson 非空才发——UI 审批卡片子任务视图；**不再携带 planContent**，正文经 `getPlanDocument` 按需读盘） |
| `PLAN_APPROVAL_RESOLVED` | `planId`、`approved`；作废请求路径另带 `requestKind="void"`（UI 归约据此短路草案审批语义，只改作废请求状态） |
| `PLAN_VOID_REQUESTED` | `planId`、`reason`、`awaitingApproval`（2026-12-30）：APPROVAL 模式下 `void_plan` 挂起作废请求时发出；UI 归约写入 `ConversationSnapshot.planVoidRequests`（status=PENDING） |
| `PLAN_PROGRESS` | `planId`、`action`(created/approved/subtask-started/spec-generated/verified/converged/completed/**voided**；voided = 待批草案被取代或批准新版后旧计划作废时逐计划发)、计数（passed/failed/pending）、`subtasks`（瘦身 Subtask wire：index/name/status/hasSpec，由 PlanWire.encodeSubtasksWire 编码；verify 时另带 `lastSubtaskIndex`/`lastSubtaskStatus`/`lastSubtaskRootCause`）。created 时另带 `title`/`summary`/`planPath`（**不携 planContent**，正文经 `getPlanDocument` 按需读盘）。**不再携带 `todos`**——todo 唯一来源 = session.todos（TODO_UPDATED） |
| `TODO_UPDATED` | `todos`(JSON)、可选 `explanation` |
| `STATUS` | 环境态（不落库不改状态机）：①LLM 重试——`scope=provider`、`code=RETRYING`、`message`、`attempt`、`maxAttempts`、`delayMs?`(重试延迟毫秒，可选)；插话接收不再发 STATUS，使用 SESSION_UPDATED{inputAccepted=true} |
| `BROWSER_TASK_STARTED/STEP/COMPLETED/ERROR/STOPPED` | 浏览器任务生命周期（异步，UI 浏览器任务面板消费）：`taskId`、`status`(STARTED/RUNNING/COMPLETED/ERROR/STOPPED)、`step?`、`thought?`、`results?`、`message?`。终态事件另带 `role=BROWSER_OPERATOR`、`reportPath?`。sessionId = 派发会话的 parentSessionId。**终态驱动自动唤醒**：`TurnExecutor` init 订阅 COMPLETED/ERROR/STOPPED → `handleBrowserTaskTerminalEvent` 组装 `<event_message type="browser_task_completed">` 放入 `pendingEventMessages`，在父会话空闲时启新 turn 汇报！UI 可据 taskId 经 `AiCore.stopBrowserTask(taskId)` 真停。 |
| `BROWSER_TASK_REASONING_DELTA` | 浏览器 decide 阶段 LLM 流式增量（2026-10）：Operator DECIDE 改走 `BrowserLLMCaller.callWithToolsStreaming`（Koog `executeStreaming` Flow<StreamFrame>，120ms 窗口聚合），reasoning/text 逐 token 推送。payload：`taskId`、`step?`、`kind`("reasoning"\|"text")、`content`(增量文本)。UI 浮动条顶部推理框流式蹦字；`BROWSER_TASK_STEP`（新步）与三终态复位 `liveReasoning/liveText`。不复用 `MESSAGE_DELTA`（会污染主聊天流） |
| `BROWSER_OPENED` | 内置浏览器打开请求（展示用，非自动化任务，2026-12-26）：`url`（http/https 或本地文件转 canonical `file://` 绝对地址）。`sessionId` = 用户可见会话 ID（子代理触发时经 `TurnExecutor` 注入父会话 ID）；fire-and-forget，工具发完事件立即返回 `{status:OPENED,url}`，不等待 UI 加载结果。遥控端/headless 下该事件无人消费，工具不谎报失败 |
| `SUBAGENT_STARTED` | 子代理启动（SubagentManager 发，UI 子代理面板消费）：`agentId`、`role`(EXECUTOR/RESEARCHER)、`modelId`、`modelName`、`reasoningLevel`、`task`(主代理派发的命令)、`briefing?`。sessionId = 父会话 ID |
| `SUBAGENT_PROGRESS` | 标准事件信封：`agentId`、`role`、`eventJson`（@Serializable MederiEvent 原始事件）、`sequence`（每子代理从 1 递增）。SUBAGENT_PROGRESS.sessionId 为父会话；原始响应 ID、推理/正文类型、工具 ID/参数/结果、终态和工作时间保留于 eventJson。客户端以相同 reducer 聚合主/子代理，序号用于快照重放对账与去重。 |
| `SUBAGENT_COMPLETED/ERROR/STOPPED` | 子代理终态：`agentId`、`role`、`status`、`reportPath?`（报告落盘路径）、`result?`（摘要/部分结果）、`planId?`、`subtaskIndex?`、`completedAt?`（终态时间戳，用于耗时统计）。STOPPED 覆盖 stop（用户主动关闭带 reason="被用户关闭"）与 abort 级联收割两条路径。汇报全文不进事件。**终态事件驱动父 turn 自动唤醒**：TurnExecutor init 订阅这三个终态事件 → `handleSubagentTerminalEvent` 组装 `<event_message>` 内部消息（含 Note 提示验证真实完成性）入 `pendingEventMessages` → 在父会话空闲时启新 turn 向 AI 汇报 |
| `SUBAGENT_DISCARDED` | 子代理无感丢弃（回滚到某句对话时，丢弃该句时尚未创立的子代理）：`agentId`、`role?`。**坚决不进** `pendingEventMessages`、不通知 AI、不触发新 turn；仅通知前端 `SubagentTracker` 将其从状态缓存中移除（`states - agentId`） |
| `REQUIREMENTS_CHANGED` | 项目需求看板数据变更（`RequirementManager` 的 create/update/updateStatus/delete 后发，2026-12）：payload=`projectId`；sessionId=当前会话或空串。真理源=data.db `requirements` 表，事件仅投影通知 UI 刷新（照 `SANDBOX_SETTINGS_CHANGED` 先例） |
| `MCP_CHANGED` | MCP 域变更（manager 变更与体检结果变化共用 `Mederi.create` 发射器，sessionId 空串）：payload=`serverName`（变更对象；体检批量变化时为逗号分隔）+ `change`（`install\|update\|delete\|toggle\|unavailable\|restored\|health` 七处变更点）。真理源=config.db `mcp_servers` + `mcp_project_disabled`，事件仅通知 UI 重拉列表（照 `REQUIREMENTS_CHANGED` 先例） |

## 12. QuestionRequester（`…/question/QuestionRequester.kt`）

挂起-恢复机制：`Question(id, prompt, description="", options=[], multiSelect=false)`（description 是问题项的详细说明：来自 `ask_user` 入参 questions 项的同名必填字段，允许空串，ArUI 提问卡以 Markdown 折叠栏展示；缺该字段的历史提问事件按空串解码）；`QuestionResult(answers: List<List<String>>, rejected=false, reason: String? = null)`（answers 与 questions 顺序一致，多选内层多个；`reason` 携带用户拒绝原因，无原因为 null）。
- `PendingQuestion(questionId, questions)` 域模型：当前挂起的一条提问请求（core 内存真相，Bridge 据此构建快照）。`QuestionRequester.pendingQuestion()` 取最近一条仍挂起的提问，无挂起返回 null。
- `request(questions)`：生成 `q_xxxxxxxx` → 注册 CompletableDeferred → 发 QUESTION_REQUESTED → await。
- `resolve(questionId, answers)`：complete → 发 QUESTION_RESOLVED。`reject(questionId, reason)`（rejected=true，`reason` 为拒绝原因，可空）。`cancelAll()`（turn 中止时 TurnExecutor 调，全部以 rejected 完成）。
- 会话级纯内存读透出：`TurnExecutor.pendingQuestion(sessionId): PendingQuestion?`、`SessionManager.getPendingQuestion(id): PendingQuestion?`、`SessionApi.getPendingQuestion(sessionId): PendingQuestion?`——三层均为纯内存读，不查 DB、不触发 IO，作为快照 pendingQuestion 的唯一真相源。
- 等待用户真值透出：`TurnExecutor.isWaitingOnUser(sessionId): Boolean`（`questionRequesters[sid].hasPending()` / `planApprovalRequesters[sid].hasPending()` / `sandboxManager.pendingApprovals(sid).isNotEmpty()` 任一成立）→ `SessionManager.isWaitingOnUser(id)` → `SessionApi.isWaitingOnUser(sessionId)`——同样纯内存读，供 `MederiAiCore` 判定会话 WaitingUser 状态（不依赖事件对齐）。

## 13. 提示词组装（`…/prompt/`）

文件：`core/src/commonMain/kotlin/xyz/mederi/prompt/{SystemPrompts,EnvironmentInfoProvider,SteeringPrompt,ActivePlansSuffix}.kt`（2026-12 v1 骨架重构：`GeneralPrompts`/`CodingPrompts`/`PromptGuides` 及中心能力表 `AgentCapabilities`、`WORKER` 角色均已删除；一切工具用法迁入工具描述，文案真理源在代码，本节只记结构与行为）。契约观测：`core/src/jvmTest/kotlin/xyz/mederi/prompt/PromptSkeletonContractTest.kt` → `core/build/prompt-skeleton-observations.json`；顺序不变量另由 `TurnExecutorPromptOrderTest` 锁定。

**profile × section 注册表**：`SystemPrompts` 内部以 `PromptProfile(id, sections)` + `PromptSection(id, render(ctx))` 注册公共文案，`renderProfile` 按 section 顺序 `joinToString("\n\n")` 渲染。四个 profile：
- `MAIN_PROFILE`（`build(agentMode)`）：协作骨架按 IDENTITY → HONESTY → EVIDENCE → COMMUNICATION（含 artifact 信封语法）→ BUSINESS_VS_TECHNICAL → WORKFLOW（四步流程，2026-12-26 改为「澄清先行」：①需求提出→用自己的话完整陈述理解（不限一句）+假设+歧义点与用户核对，澄清阶段只问「理解对不对」禁抛问题/选项清单（理解未确认时设计的问题同样不可靠）；纯问答/讨论/分析无动作可误解、直接回答；②理解未确认前不判简单复杂、不选执行路径、不调查不派活——澄清先于一切工作流；③理解确认后才谈方案（业务逻辑/根因/修复方向）+查看板卡；④分诊执行；看板生命周期粘合：方案阶段查卡、收敛后新建/更新卡、随进展维护状态与验收回写、无计划直接改动留 report；尾部「Division of labor」分工总纲（2026-12-15）：卡=WHAT 需求业务层、plan=HOW 实现方案+防跑偏契约、spec=实现细节，各层只写本层内容）；IDENTITY 后的 HONESTY 段新增用户可见文本引用规范：看板卡/计划/子代理按「名字(ID)」引用（如 `Name(req-xxx)`），裸 ID 对用户无信息量→ **BEFORE_YOU_BUILD（2026-12-17 动手前阶段）**：钉住「分诊只是选路径，不等于许可写代码」——功能工作走 功能点澄清→UI 设计+可复用检索→架构→原型（可运行切片截图或高保真 HTML mock，定位是对齐手段而非镀金）→用户确认门（AgentMode 无关，自动计划审批不豁免；琐碎改动一句话描述替代原型但确认仍在）；bug 工作走 现象（与假设分离）→复现路径（诚实「无法复现」是合法结果）→分支：可复现则加 log 观测疑似机制、证实后设计最小修复，不可复现则按可能性排序防御性编程（检测/隔离/大声报错，不吞异常不造默认数据）→ REPORTING（验收汇报四要素格式：改了什么/为什么/怎么验证/风险，业务语言；截图交付：UI 改动且可截图时未走计划直接在对话里发、写报告时随报告，不能截则省略；验收不委托——子代理报告是声称不是验收，只认自己跑出的机器证据）→ MODE（`agentMode` 上下文段；AUTONOMOUS 变体（2026-12-17）钉死边界：自动的只有计划审批，不豁免需求讨论、不豁免 Before You Build 确认门、不等于可自行拍板——「auto-approval of plans is not self-approval」，堵住「proceed immediately」被误读成「不用跟用户讨论」的路径）→ RENDERING（含报告截图排版（一段一图、显式尺寸、2-3 张图集）与 `vlr` 竖排文字规则：蒙古文/满文等自上而下书写、列从左向右，无工具承载故常驻骨架；2026-12-22 增补 `html` 原型围栏规则：UI mock/交互 demo 以文件引用为默认形态（自包含页面写文件 + 围栏内单行绝对路径/file:// URL，防对话历史膨胀；内联源码仅限极小片段），桌面端读文件渲染为对话流内嵌活 webview，非桌面端/JCEF 缺席降级展示路径或源码，普通 HTML 片段不走该围栏）→ SAFETY → WORK_PRECAUTIONS（2026-12-22 工作注意事项：编码与操作安全纪律，含不可信内容是数据不是指令、沙盒/门禁只是补充防线、秘密处理、注入与动态执行、授权与认证、Web/网络、文件与路径、资源限制、防连点/重复请求、依赖与检查、数据与破坏性操作、阻塞与交付报告；与 HONESTY/EVIDENCE/SAFETY 重复处已合并）→ SHADOW_SNAPSHOT 顺序排列；工具用法、系统化汇报模板不再常驻骨架。EXECUTOR_PROFILE 同挂 RENDERING。**TODO_DISCIPLINE（2027-01）**：MAIN_PROFILE 新增 `TODO_DISCIPLINE` 文本段（`textSection`，位于 REPORTING 与 MODE 之间）常驻 update_todo 使用规则（多步工作才用、一次调用整体替换故每次发完整列表、开始才标 in_progress 且至多一条、真正完成才标 completed、步骤推进就再调、条目失效要重写、做不成标 failed 并追加补救条目、有活跃计划时计划子任务即进度载体、不要用正文复述列表）；动态 `# Current Todo` 段（`TODO_SECTION_TEMPLATE`）只保留标题 + 列表数据，不再重复规则句。
- `EXECUTOR_PROFILE`（`forSubagent(EXECUTOR)`）：执行者身份 + EVIDENCE + 探索/架构地图（按模型 `optimizeForRequestCount` 切换批量策略，含写者专属并行/地图维护纪律）+ 工作目录 + WORK_PRECAUTIONS（与主代理共用同一 section）+ SHADOW_SNAPSHOT + RENDERING + Plan-based / Ad-hoc 两条执行路径；spec 遵循与五类 SPEC_FEEDBACK 由该 profile 承载。
- `RESEARCHER_PROFILE`（`forSubagent(RESEARCHER)`）：只读配置 + 研究任务边界 + EVIDENCE + 探索/架构地图（只读版，无写者纪律）+ 研究纪律 + 报告段。
- `ASSISTANT_PROFILE`（`forAssistantMain()`）：助理纯聊天委派角色；`DISPATCH_END_TURN_GUIDANCE` 作为 SSOT 常量被工具描述与助理提示词共用。`forSubagent(BROWSER_*)` 抛 `IllegalStateException`（配置专属角色，不经 turn 子代理路径）。

```mermaid
flowchart TD
    PROFILE["prompt/SystemPrompts: profile × section 注册表"] --> BUILD["build: MAIN 骨架"]
    PROFILE --> EXEC["forSubagent(EXECUTOR): 执行者 profile"]
    PROFILE --> RESEARCH["forSubagent(RESEARCHER): 只读研究 profile"]
    PROFILE --> ASSISTANT["forAssistantMain: 纯聊天委派 profile"]
    BUILD --> SKILLS["withSkillsForRole: skills 目录清单(工作角色) + 已激活全文(全员)"]
    SKILLS --> RULES["withProjectRules: 仅工作主代理注入 AGENTS.md"]
    RULES --> MCP["mcpCatalogSuffix: # MCP Servers 目录(工作角色, 不连接)"]
    MCP --> DYNAMIC["dynamicSuffix: 活跃 plan 或 todo, 互斥; activePlansSuffix: 项目活跃计划"]
    DYNAMIC --> ENV["composeSystemPrompt: 静态骨架 → 动态段(环境/看板/计划/目录)"]
```

**装配顺序不变量**：静态骨架 → skills → AGENTS.md → 动态段；动态段永远在静态骨架之后，保证 OpenAI 按最长前缀缓存（prefix cache）不变量。`composeSystemPrompt(base, kanban, environment, planTodo, planLast, activePlans, mcpCatalog)` 是唯一拼接定义点（TurnExecutor 只调这里）：
- `planLast=false`（主代理）= 骨架 → 计划/todo → 看板 → 活跃计划段 → MCP 目录 → 环境。
- `planLast=true`（子代理，`subagentRole != null`）= 骨架 → 看板 → 活跃计划段 → 环境 → MCP 目录 → 计划段；执行器 `# Active Plan` 承载 `## Task`/`## Briefing`/`## Spec`，Spec 是其唯一需求来源，压在最末（末位注意力最强，环境不再尾随其后）。

**状态注入矩阵**（谁注入什么；文案见代码）：

| 段 | 工作主代理 | EXECUTOR | RESEARCHER | 助理主代理 |
|---|---|---|---|---|
| 静态 profile 骨架 | MAIN | EXECUTOR | RESEARCHER | ASSISTANT |
| skills 目录清单（`withSkillsForRole`） | ✓ | ✓ | ✓ | ✗（纯聊天面） |
| 已激活 skill 全文（load_skill 产出） | ✓ | ✓ | ✓ | ✓ |
| AGENTS.md 指令链（`withProjectRules`） | ✓ | ✗（task/spec 携带约束） | ✗ | ✗ |
| 看板段（`formatOpenKanbanPrompt`） | ✓ | ✗ | ✗ | ✗ |
| 活跃计划段（`activePlansSuffix`，项目级只读） | ✓ | ✗ | ✗ | ✗ |
| 活跃 plan / todo（`dynamicSuffix`，互斥） | ✓ | ✓（仅 `# Active Plan`） | ✗ | ✗ |
| 常驻 todo 规则段（`TODO_DISCIPLINE`，静态骨架内） | ✓ | ✗ | ✗ | ✗ |
| 按轮数 todo 提醒（`TodoReminder`，≥10/10，`hiddenFromUi` 落库） | ✓（无活跃计划时） | ✗ | ✗ | ✗ |
| MCP 目录段（`mcpCatalogSuffix`） | ✓ | ✓ | ✓ | ✗ |
| `mcp_catalog` / `mcp_call` 工具 | ✓ | ✓ | ✓ | ✗ |
| 环境信息（`EnvironmentInfoProvider`） | ✓ | ✓ | ✓ | ✓ |

**懒加载形态**：skills 目录清单只给 name/description/location，模型经 `load_skill` 按需激活（全文进系统提示词、不进对话历史）；MCP 目录段只给服务名 + 配置说明，模型经 `mcp_catalog(server)` 看工具名/schema、`mcp_call(server, tool, arguments)` 调用，连接首用才开、turn 末 `closeAll`（详见 §10）。二者都避免把细节整包塞进每轮系统提示词。

- 主代理沟通/协作骨架（讨论先行、说人话、少即是多）由 `MAIN_PROFILE` 承载：能直接答就直接答、需调查先说清待确认事项；执行前讨论方案、实质决策用 ask_user；Plan Loop 仅用于以软件为交付物的复杂开发。`WritePlanArgs.openQuestions` 为旧数据兼容保留，新调用留空（无新增代码门禁）。
- EVIDENCE section 由 MAIN / EXECUTOR / RESEARCHER 三个 profile 各挂一次：以可靠证据建立因果解释、不确定时做聚焦实验、不把推测写成事实、不新增运行时代码门禁。
- 执行器 profile 的 spec 路径遵守存储 spec 与五类 SPEC_FEEDBACK，执行适用 build/compile 检查（不适用时 spec 说明原因并给替代），计划测试交父代理；ad-hoc 路径按 task+briefing 交付并适当核验，不套必编译/禁测试约束。两路径均不自行计划、派发或问用户。
- 报告与截图纪律、委派成本权衡、渲染规则等行为约束由对应 profile 的 section 承载（截图=主代理交付职责：未走计划的改动直接在对话里发、写报告时随报告，不能截省略；EXECUTOR 测试边界=冒烟级「能跑通不报错」，不跑截图设施/更大套件、不声称行为验收；主代理=出题人+批卷人，子代理报告只是声称，验收只认主代理自己跑出的机器证据；排版统一由 RENDERING 承载）；此处不抄文案。
- `withSkillsForRole(base, available, active, isAssistantMain)`：skills 目录对全部工作角色常驻、助理排除；已激活 skill 全文对所有角色注入（那是 `load_skill` 的产出本体）；清单段只给 name/description/location，全文经 `# Active Skill Workflows` 注入。Skill 只在角色权限与用户约定范围内细化工具用法，不覆盖安全边界。
- `withProjectRules(basePrompt, files)` 按浅→深追加 AGENTS.md；`AgentsFileLoader` 全文读取、无大小上限；仅工作主代理调用，读取失败不阻塞 turn。
- 子代理派发后下一响应必须是无工具的阶段回复，说明等待什么且不冒称整体完成；终态事件自动聚合唤醒，不轮询。完成时正式交付自足，与过程记录区分。

### 报告与计划状态落盘

- Plan executor 输入只传存储 spec；task/briefing 不追加实现要求。ad-hoc 输入为 task+briefing。`SubagentRunnerImpl.buildExecutorInput` 只组装内容，纪律由系统提示词定义。
- Executor 报告写 `{planId}/reports/NN-executor.md`，父上下文收尾部 1500 字符 + 路径；无 plan/存储或写盘失败时回退全文。Researcher 始终写报告：有活跃计划写 `{planId}/research.md`，否则 `.mederi/research/{timestamp}.md`，父上下文仅收头部约 800 字符 + 路径。
- 主代理活跃计划段只挂状态、进度、活跃 spec 和最近验证结果，静态详情按需读 `projects/<projectId>/plans/{planId}/plan.md`。完整落盘布局见 §8。
- 子代理终态经 eventBus → TurnExecutor.pendingEventMessages → 批量唤醒主代理；同会话仍有运行子代理则延后到全部终态，无 WAIT 拉取。详见 §11 和 `04-flows.md`。

## 14. debug 包（`…/debug/`）

- `DebugLog`（object）：`Level{DEBUG,INFO,ERROR}`；`@Volatile enabled`（JVM 属性 `mederi.debug`，缺省 true）、`minLevel`、`layers: Set<String>?`；`@Volatile logDirectory: File?`（软件工作目录 `debug/`，由 Mederi.create 注入，null = 诊断不落盘）；inline 展开零开销关闭、调用点位置 `(类.方法 文件:行号)`。
- `ErrorCollector`（object）：**全项目错误唯一收集点**。`collect(throwable, ErrorContext(phase/sessionId/providerId/providerName/modelId/modelName/toolName))` → `ErrorRecord`（id/timestamp/category[NETWORK,API,AUTH,RATE_LIMIT,TOOL,CONFIG,SERIALIZATION,STATE,CANCELLED,INTERNAL]/severity[FATAL,RECOVERABLE,WARNING]/exceptionType/exceptionMessage/causeChain/stackTrace/httpStatusCode/errorBody/serverMessage/networkErrorType/failureMode/fullDiagnostic/上下文/recoverySuggestion）。内部自动完成：诊断提取（HTTP 状态码优先来自异常链中携带状态码的 `KoogHttpClientException`，避免外层无状态 SSE 包装遮蔽、网络类型超时/重置/TLS/DNS，原 `SseDiagnostics` 逻辑已吸收）+ 分类 + 严重级别 + 恢复建议 + `DebugLog.error` 全量日志 + 写入内存 ring 历史（MAX_HISTORY=50）。**`extractServerMessage(errorBody/throwable)`**：宽容解析错误体 JSON（`error.message`/`message`/`detail`，支持 OpenAI/Anthropic/Gemini/FastAPI 形状，非 JSON 回退首行文本），提取供应商真实报错；`collect()` 存入 `serverMessage`，`formatShortMessage()` 优先展示（429 时区分欠费 vs 限流，不再只有干瘪异常名）。查询：`recent()` / `recentForSession(sessionId)` / `get(errorId)`。事件载体 `ErrorRecord.toPayload()` = MESSAGE_ERROR rich payload（含 `failureMode`/`serverMessage`）。**`collectWarning(message, detail?, ErrorContext)`**：无异常上下文（断流静默失败）生成 WARNING 级 ErrorRecord（category=NETWORK、exceptionType=StreamInterrupted、**failureMode=PREMATURE_CLOSE**、`detail` 拼入 fullDiagnostic），随 MESSAGE_COMPLETED 走统一错误出口。
- `StreamCloseDiagnostics`（debug）：SSE 流关闭的结构化诊断。`MederiOpenAILLMClient.streamSseFrames`（Chat/Responses 流式共用）的 `onCompletion` 块写入 `lastStreamDiagnostics` 字段（mode=done/premature-close/exception、lines/bytes/durationMs/maxGapMs/ttfbMs/lastRawLines[最后 5 条原始 SSE 行、data: 过滤前]、errorSseLines[非 data: 疑似错误行]、errorType/errorMessage）；`TurnExecutor` 断流时经 `diagnosticsProvider`（穿 clientRef→RetryableLLMClient.delegate()→MederiOpenAILLMClient.lastStreamDiagnostics）读取并拼入 `collectWarning` 的 detail。**核心判读：premature-close 无异常 = 服务端/代理关闭连接（客户端网络问题会抛异常）→ 责任方 SERVER/PROXY**。
- `ProcessStatsMonitor`（object，JVM）：`snapshot(): ProcessStats`——CPU（OperatingSystemMXBean）/堆/RSS（Linux /proc/self/statm、macOS `ps -o rss=`、Windows null 不造假值）；无后台线程，调用方 ≥500ms 轮询。
- `StreamTimingLog`：流式速率统计（ttfb/duration/maxGap/avgGap + 每秒 progress）；每次 flow 收集须新建实例。
- `StreamTrace`（object）：结构化内存 ring（CAPACITY=2048/layer、MAX_SESSIONS=8）；`StreamSession`（deltaCount/charCount/minDeltaLen/maxGapMs + type-interleave/tiny-delta 判定）；`exportJson()/summary()`。

## 15. 一页速查：core 对象创建链

```mermaid
flowchart LR
    M["Mederi.create()"] --> Paths["MederiPaths + 双库 driver"]
    M --> Stores["7 个 Store<br/>(显式注入 > Sqlite > InMemory)"]
    M --> PM["ProviderManagerImpl<br/>(providerStore, apiKeyStore)"]
    M --> PRM["ProjectManagerImpl<br/>(projectStore, sessionStore, historyStore, diffStore)"]
    M --> SM["SessionManagerImpl<br/>(sessionStore, historyStore, PM, PRM, diffStore)<br/>+ eventBus + TurnExecutor"]
    M --> MM["McpServerManagerImpl / McpMarketManagerImpl"]
    M --> CAT["ModelCatalog"]
    M --> APIs["6 个 ApiImpl 包装对应 Manager"]
```

### 2026-10 统一消息生命周期补充

- `HistoryStore.updateHistory(sessionId, transform)` 是与 append 原子隔离的历史读改写契约，`updateMessage(sessionId, messageId, transform)` 更新单条消息且保留序号；内存实现用同步锁，SQLite 实现用事务并增加 payload 更新查询。ChatMemory 的 reconcile/压缩回写也使用同一原子契约，避免并发接纳的 pending 输入被旧历史覆盖。只增加 SQL 查询，不新增表/列，无需数据库迁移。
- `TurnIncrementalPersister` 负责每次模型响应的稳定 ID、`turnId` 和初始 `isFinalAnswer=false`；图安全结束后由运行时确认交付，持久化最终标记。
- `MESSAGE_DELTA` 的 `type=response_started/response_completed` 及正文/推理/工具增量统一携 `messageId`、`turnId`，保持响应边界。
- `HistoryStoreChatHistoryProvider.aiViewWindow` 排除未消费的 pending 输入；历史回写保留已有消息的工作与交付字段。
- `KoogMessageMapper.toKoogMessages` 在生成 AI 视图时只回放参数合法且有对应结果的工具调用，排除孤立结果，按 call ID 与工具名关联。原始历史保留所有记录。有合法调用的工具失败结果照常回放。
- 主代理提示词增加输出纪律：过程说明可折叠，最终回答必须自足、完整交付结论/分析/方案，不能要求用户展开过程才能理解；不依赖供应商 phase 或正文类型标签。

- `TurnExecutor` 构造新增 `llmClientFactory: (Provider, String) -> LLMClient = KoogClientFactory::create` 注入点；生产默认行为不变，回归测试以 Fake 流式客户端运行真实 Koog 图，覆盖工具循环/插话/最终交付而无需启动宿主或联网。

- 本轮正式回复检查排除空文本、工具调用和 length/content_filter/未知结束原因；不完整响应经 ErrorBoard 返回原因。正常收尾与新输入接纳使用同一会话锁，晚到输入继续运行而不先提交旧候选答案。
- 子代理状态终结到终态事件入队之间也属于未完成工作：`hasPendingSubagentWork` 同时检查运行态、终态事件是否已被观察和待唤醒消息，避免终态事件到达前提前结束工作；等待与事件续跑保留同一 turnId。显式停止/回滚抑制旧子代理晚到终态再次唤醒。

- `TurnIncrementalPersister.persistBeforePending(message)` 原子保存当前响应/工具结果到未消费输入之前：接收时间早于响应落库不代表模型已消费插话，历史重放必须保持模型因果顺序。接收即落库与因果顺序通过 pending 标记共同维护。
- 提问/审批事件若发生时已有 pending 输入，Core 自动重新接纳该输入并中性解除挂起，避免等待用户再发一次；同 ID 已消费重试不会解除其他挂起。
- 自定义 `HistoryStore` 实现需要提供 `updateHistory` 的原子语义；不存在 load→replace 的默认伪原子实现。


### 工作时钟与子代理事件契约（2026-10-28）

`Message` / `MessageDiagnostics` 新增可空 epoch ms `workStartedAt`、`workCompletedAt`；`TurnIncrementalPersister` 持久化起点，`TurnExecutor.WorkClock` / workClocks 为同一工作保留起点，中心事件出口透传锚点，真正完成/异常/取消时落库终点。工具执行、子代理等待及终态唤醒均计入；安全挂起后继续保留原工作，不伪造结束。无旧数据时不回填假时间。

`finalMessageId/isFinalAnswer` 表示本次主 turn 完整正式回复，与整项工作的 `workCompletedAt` 分离。派发子代理后可交付简短阶段回复；pending 子代理/终态事件仍保留同一 work ID、无结束时间，唤醒后可产生后续完整回复。先前已确认的阶段回复不撤销。提示词要求阶段说明自足、明确等待事项，不冒称全任务完成。

`SubagentRunner.run` 的 onProgress 改为 `suspend (MederiEvent) -> Unit`，`MederiEvent/EventType` 可序列化。SubagentProgressBatch 120ms 仅合并同类同响应文本；边界、工具参数/结果不可混型，单消费者保证终态前冲刷尾帧。`BackgroundAgent` 新增 `completedAt: String?`、`progressEvents: MutableList<MederiEvent>`；在同一同步区追加事件并生成信封序号，供 MederiAiCore 重放。不再通过“下一个工具开始”猜测上一个工具成功。


### 2026-11：执行权限 API 边界

`Mederi.sandbox: SandboxApi` 由 `SandboxApiImpl(sandboxManager)` 装配，与 runtime 使用同一个 manager；桥只做 DTO 映射并转调此 API。旧全局权限及设备偏好不迁移为项目权限，旧数据保持原样。`SandboxApiTest` 验证 IO 故障转为 MederiInternalException、领域异常不重复包装、取消透传以及 API/runtime 同源。共用 `mederiCall` 对 CancellationException 直接重抛，不把协程取消当成内部业务失败。

### 7.2.1 宿主权限模型与执行授权（2026-11-01）

文件路径：`core/src/commonMain/kotlin/xyz/mederi/tools/sandbox/SandboxManager.kt`、`ExecutionPermissions.kt`；对外薄API见 `api/SandboxApi.kt` / `api/impl/SandboxApiImpl.kt`。

- `ExecutionPermissionMode { NEEDS_APPROVAL, FULL_ACCESS }`；`SandboxSettings(mode=NEEDS_APPROVAL,extraWritablePaths=[],version=0,deniedPaths=[],allowedCommands=[],deniedCommands=[])` 为持久化完整配置，SettingsStore key=`sandbox.projects.{projectId}.settings`。
- `ExecutionApprovalRequest(id,conversationId,executionSessionId,toolName,command?,paths=[],cwd?,access,reason?)`：不可变单次申请；`access=outside/network/unsandboxed`。
- `SandboxManager(settingsStore,eventBus,protectedDirectories=[],projectManager?)`：`getSettings(projectId)` / `updateSettings(projectId,settings,expectedVersion?)`；`pendingApprovals(conversationId)` / `requestApproval(projectId,request,expectedGeneration?)` / `resolve(conversationId,id,approved)` / `cancelExecution(executionSessionId)` / `cancelConversation(conversationId)`。manager由Mederi单实例装配，各项目配置代次/待批表受同一互斥保护，await不持锁；存储失败不放权，取消不能切断已开始的配置提交。
- `ExecutionPermissions(manager,directories,conversationId,executionSessionId=conversationId,projectId)`：`resolvePath(raw)` / `authorizeWrite(tool,paths)` / `authorizeCommand(command,cwd,sandbox,tool="bash")` / `readPolicy()` / `checkRead(path)` / `checkGrant(grant)` / `validateGrant(grant)`；Grant持配置代次及精确canonical目标，落盘/启动前重新核验。FULL仍校验显式路径黑名单。
- DI：Mederi 创建 sessionEvents 与 manager → SessionManagerImpl → TurnExecutor → ToolFactory → 文件/Office/Shell工具；SubagentRunnerImpl复用manager，申请归父conversationId，自己的executionSessionId用于清理。主turn阶段完成不取消子代理待批请求。
- 三事件：`EXECUTION_APPROVAL_REQUESTED` payload.request=DTO JSON；`EXECUTION_APPROVAL_RESOLVED` payload.requestId/status（APPROVED/DENIED/CANCELLED/SETTINGS_CHANGED）；`SANDBOX_SETTINGS_CHANGED` payload.projectId/ settings=JSON，sessionId为空，按projectId失效UI投影。待批仅内存，重启/取消后历史不能重新授权。
- `VerifySubtaskArgs.sandbox="default"` 仅选择本次存储验证命令的授权方式，不更改VerificationSpec及其append-only审计；无法执行不能静默略过机器验收。
- `http/WebHttpReader.kt`：`suspend get(url,timeoutSeconds,userAgent):String`，http(s) GET、最多5次重定向、总时长及2MiB响应上限，独立于命令网络，不携带本机凭据。

`SandboxApi.updateSettings` 将输入 version 传给 manager 进行原子版本校验；保存后递增并返回版本，防旧客户端表单覆盖新权限。事件通知先同步tryEmit，存在背压时由单发布任务按FIFO排空，状态锁不等待订阅者；`SandboxManager.close()`拒绝待批并取消发布任务。

apply_patch每次实际mutation前核对目标属于授权前捕获的canonical目标集合，避免等待批准期间多项目相对路径查找改变而把批准用于另一文件。


### 项目权限规则补充（2026-11-01）

`tools/sandbox/CommandRules.kt`：internal `validate(patterns)` / `allowsEscalation(command, settings): Boolean` / `arguments(command): List<String>?`。静态 argv 前缀匹配、拒绝优先；允许仅免提升请求的批准，不改变 default 后端边界。有拒绝规则时复杂 shell 拒绝，否则复杂 shell 不能匹配自动允许。词法规则不判断任意程序的等效行为。

每项目以 `settingsKey(projectId)` 持久化，配置版本和运行时代次按项目独立；A 更新不取消 B 请求/授权。生产 manager 注入 ProjectManager 验证真实项目。旧全局权限不迁移。项目路径黑名单读写均拒绝，优先于 FULL/单次批准；FileSystemTools read/list、Office read、AGENTS 自动注入过滤，ShellTools 传 deniedPaths 给 OS 后端。FULL/off 有黑名单时采用黑名单后端，Windows 不支持则失败即停；Linux 缺失拒绝目标失败即停。

### 7.3 工作区子系统 Workspace Subsystem（2026-11-02）

对应 Worktree Spec（WT-2026-11-02.1）。支持基于 Git worktree 与独立 checkout 的多工作区并发隔离、快照保护与权限收敛。

- **领域模型与持久化**（`core/src/commonMain/kotlin/xyz/mederi/workspace/WorkspaceModels.kt`）：
  - 核心实体：`WorkspaceInfo`（工作区元数据，含 `workspaceRoot`、`projectRelativePath`、`gitCommonDirectory`、`branch`、`baseCommit` 等）、`WorkspaceBinding`（`workspaceId`、`sessionId`、`generation`、`active`）、`WorkspaceOperationRecord`（审计操作流水）、`SnapshotManifest`（快照清单）、`SnapshotEntry`、`SnapshotIndexBlob`。
  - 数据表迁移（DataDatabase v4）：`workspaces`、`workspace_bindings`、`workspace_operations`，`sessions` 表扩充 `workspaceId`、`originWorkspaceId`、`workspaceArchiveStatus`、`workspacePinned`，`turn_diff_summaries` 扩充 `workspaceId`。
- **Store 契约与实现**（`core/src/commonMain/kotlin/xyz/mederi/store/WorkspaceStore.kt`）：
  - `WorkspaceStore` 提供 `getWorkspace` / `saveWorkspace` / `getActiveBinding` / `commitBinding`（原子 CAS + 审计落盘） / `listOperations` 等。
  - 实现：`InMemoryWorkspaceStore`（并发互斥与 CAS 检查）与 `SqliteWorkspaceStore`（事务原子提交与外键级联保护）。
- **Git 驱动与仓库锁**（`core/src/commonMain/kotlin/xyz/mederi/workspace/GitWorkspaceDriver.kt`）：
  - `GitWorkspaceDriver`：通过 JVM 的 `systemGitExecutable()` 使用与桌面启动探测相同的 Git 路径解析；纯参数化执行 Git，强制 `-c core.hooksPath=/dev/null` 与禁用 fsmonitor，安全隔离仓库 hook；NUL (`\0`) 解析 porcelain v2 与 ls-files。
  - `WorkspaceLeaseManager`：按 `gitCommonDirectory` 进行跨项目/工作区协调，支持共享执行租约（多读/非独占）与独占管理意图（管理操作独占，**实际等待活跃执行租约归零**——`withManagementIntent` 轮询 `getExecutionCounter` 归零后进入临界、超时抛 `WORKSPACE_BUSY`），避免并发 Git 索引或工作树竞争损坏。执行租约生产调用方 = `TurnExecutor.runTurn`（RF-07，整个 turn 持租约、finally 释放），归档/配额快照因此包含等待期间的 late writes。
  - 超时管理与进程组清理：基于 `ProcessRegistry` 按进程组安全收割。
- **快照与恢复**（`core/src/commonMain/kotlin/xyz/mederi/workspace/WorkspaceSnapshotService.kt`）：
  - `captureSnapshot`：生成 `head.bundle`、暂存区 `index.bin`、blob 原始数据与清单 `manifest.json`，支持 `TRANSFER` 与 `PREIMAGE` 模式。清单使用 Git 的 `/` 分隔路径，既有日志的 v2 指纹保留宿主分隔符计算方式；恢复时按 canonical 路径核对 worktree 注册。
  - `restoreToCleanCheckout`：在干净目录初始化仓库、解包 bundle、还原 stage0 blob、暂存区 index 与工作区未提交/忽略文件及符号链接（仅限自包含快照验证/明确导出，不用于正式受管恢复）。
  - `restoreToLinkedWorktree(snapshotId, targetCheckoutRoot, gitCommonDir)`（RF-06）：正式受管恢复路径——在**原仓库 common-dir** 以 `git worktree add --detach <target> <headOid>` 注册 detached linked worktree（原仓库缺少快照提交对象时，从 bundle 补齐对象），再调 `materializeSnapshotIntoCheckout` 物化快照；原 common-dir 缺失抛 WORKSPACE_MISSING，注册失败转 RECOVERY_REQUIRED。`WorkspaceManager.restoreWorkspace` 和 `executeRecovery(RESTORE_TO_NEW_MANAGED)` 均使用该方法并核验恢复结果。
  - `materializeSnapshotIntoCheckout(snapshotDir, manifest, targetRoot)`（RF-06）：快照物化共享方法——`hash-object -w --stdin` 写暂存区 blobs、物化条目（文件/目录/软链接/墓碑）、原子恢复 index.bin；目标须已是 git 仓库（linked worktree 或独立 init），不改变仓库注册/元数据。
  - `rollbackCheckout`：仅回滚当前 journal 所拥有的 postimage 路径——第一遍全量核对受影响路径当前 exists/type/hash 与 journal postimage，任一未知变化（用户/IDE 事后改动）→ RECOVERY_REQUIRED 零覆盖；第二遍仅处理本操作路径（操作新建且后像仍匹配 → 删除；preimage 存在 → 恢复原内容）。保留外部与用户新产生文件。
  - 安全防御：校验路径 traversal、拒绝 `.git` 目录注入，并保持符号链接目标不被穿透跟踪。**NOFOLLOW 枚举（RF-03）**：`walkNoFollow` 树遍历把符号链接作为叶子记录 link 文本、不递归 target；`validateManifest` 拒绝重复路径/父文件/父符号链接与子路径冲突/类型不一致；物化前逐组件 `noSymlinkAncestor` 祖先检查，任一祖先是符号链接则拒绝写盘（不写穿链接目标）。
- **工作区权限策略与沙盒隔离**（`core/src/commonMain/kotlin/xyz/mederi/workspace/VerifiedWorkspaceRoot.kt`、`SandboxPaths.kt`、`ExecutionPermissions.kt`）：
  - `VerifiedWorkspaceRoot`：内部不可序列化凭证，仅能由 Manager/Driver 核验后构造；持有 `checkoutRoot`、`workingDirectory`、`artifactDirectory`、`verifiedArtifactWritablePaths`（精确限制为 `plans/`、`plans-done/`、`plans-voided/`、`research/`、`notebook.md`，不扩大到原项目整体）、`generation` 与 `gitCommonDirectory`；严格拒绝符号链接替换与身份篡改。
  - `SandboxPaths`：当装配 `VerifiedWorkspaceRoot` 时，有效写根收敛为当前工作区 `workingDirectory` + 精确产物根 + 临时目录 + 额外白名单；原项目黑名单动态重映射至工作区相对路径，不改写底层 `SettingsStore`；宿主 `controlRoot` 覆盖 `worktrees` 时对当前 `checkoutRoot` 提供精确例外，兄弟工作区、数据库、快照及 `.git` 依然保护。
  - `ExecutionPermissions.Grant`：同时绑定项目权限代次与工作区代次/ID；在等待审批后、文件落盘前、命令执行前双重校验，Handoff 后旧工作区授权即刻失效。
  - OS 沙盒：macOS Seatbelt 采用 `require-all(subpath controlRoot, require-not(subpath verifiedCheckoutRoot))` 精确放行工作区；Linux bubblewrap 遵循 controlRoot 只读在前、verified workingDirectory 与 artifact 产物可写在后、保护目录 ro-bind 再后、显式黑名单遮罩最后的挂载堆叠顺序；黑名单内的额外根不得在准备阶段 mkdir。
- **包含规则与指令覆盖**（`core/src/commonMain/kotlin/xyz/mederi/workspace/WorkspaceIncludeService.kt`、`xyz/mederi/project/AgentsFileLoader.kt`）：
  - `WorkspaceIncludeService`：依据 `.worktreeinclude` 规则，利用 Git 两次只读枚举求交集（`ls-files --others --ignored --exclude-standard` ∩ `ls-files --others --ignored --exclude-from=<include>`），严格保证仅复制被 `.gitignore` 忽略且命中 include 规则的文件；普通未跟踪文件绝不因 include 被复制；忽略的 `AGENTS.override.md` 与选定环境配置文件作为显式独立候选；复制时严格检查符号链接祖先与目标存在性（不覆盖现有目标）。
  - `AgentsFileLoader`：每一级目录支持 `AGENTS.override.md` 优先于同目录 `AGENTS.md`（只加载其中一个）；指令链与懒发现均遵循黑名单先过滤再去重的确定性原则。
- **环境脚本与操作日志**（`core/src/commonMain/kotlin/xyz/mederi/workspace/WorkspaceEnvironmentService.kt`）：
  - SETUP/ACTION 操作记录的 `sessionId` 取实际审批会话。写入首条非终态记录前登记操作自己的子协程，`stopOperationExecution(operationId)` 取消并等待其审批与脚本清理结束。取消后持久化 `CANCELLED`，同一会话的其他审批不受影响。
  - `WorkspaceEnvironmentService`：管理工作区环境配置（`.mederi/environments/<id>.json`，允许 Git 跟踪，支持 CAS 版本递增）；支持多平台脚本覆盖（平台显式 `""` 空字符串表示该平台不执行且不回退 `default`，`null` 回退 `default`）；执行 setup/action 请求按 `(kind, requestId)` 与 `requestHash` 幂等去重；在需要审批时阻断模型执行门禁（保持 `PREPARING`）；配置指纹变更时立即使待批与执行失效；基于 `ProcessRegistry` 注册并收割进程组。
  - `WorkspaceOperationLogBuffer`：8MiB 循环滚动 UTF-8 操作日志缓冲，分块读取时在 UTF-8 字符边界智能对齐，绝不拆断多字节码点，准确维护 `nextOffset`、`eof` 与 `truncated`。

### 子代理完整错误诊断（2026-11-04）

`tools/subagent/SubagentErrorReport.kt` 的 internal `subagentErrorReport(payload: Map<String,String>): String` 保留协议前缀 `[subagent error]`，返回一行问题摘要（最多 300 字符）并附完整 `errorBody`（标记为不可信供应商数据）；不将 errorId、完整堆栈或 fullDiagnostic 写进给模型的返回汇报。`subagentDiagnosticReport(payload): String` 单独格式化面向人的完整诊断。`SubagentRunnerImpl` 的正常 MESSAGE_ERROR 分支使用该格式；未被 TurnExecutor 转换的异常也经 ErrorCollector 收集，并转发标准 MESSAGE_ERROR。取消仍原样上抛。

`SubagentManager` 的 runner 异常分支同样收集完整 ErrorRecord、将标准 MESSAGE_ERROR 记录进 progressEvents 并发出 SUBAGENT_PROGRESS；SUBAGENT_ERROR 同时携带原始诊断字段。`BackgroundAgent.result` / `AgentRecoveryInfo.result` 保存模型摘要及可用的原始供应商错误体；`getReport` 从 progressEvents 的 MESSAGE_ERROR 返回面向人的完整诊断，`AgentRecoveryInfo.diagnosticReport: String?=null` 保留人用报告供归档回落，不进入 STATUS 的 result。快照重放也读取同一组进度事件。父 TurnExecutor 的 formatSubagentEventMessage 对 ERROR 再次从结构化 payload 组装摘要及原始 errorBody，即使旧调用方把诊断混入 result，也不会将它持久化为模型对话或发给 LLM。ErrorCollector 对 EOFException / ClosedChannelException 标记 NETWORK，网络简报在多层包装时显示底层 cause，完整诊断仍保留包装链、堆栈和上下文；重试提示复用底层网络诊断摘要。

### 推理中断恢复与失败判定（2026-11-05）

- `TurnExecutor.hasEmittedTokens` 同时识别非空 Text、Reasoning.content/summary；主/子 turn 的 PREMATURE_CLOSE、NETWORK_ERROR 与静默缺 finishReason 的流关闭共用最多一次 Continue 恢复。首帧前请求级重试由 RetryableLLMClient 负责，但本地 SseIdleTimeoutException 委托 turn 追加 Continue，即使无输出也允许一次恢复；不直接重放已消费流。
- `MederiAgentStrategies.toAssistantMessageSafe` 为未完成的推理 delta 补建 ReasoningComplete，仅用于保留已收输出；私有 `collectAssistantPreservingPartial` 在流抛错时持久化已生成正文/推理后重抛原异常，不保留可执行的中断工具调用。三个流式请求节点共用此入口。
- `runTurn` 没有完整交付候选时发 MESSAGE_ERROR 并返回 null；length/incomplete/空响应不伪装 MESSAGE_COMPLETED。静默断流诊断经 TurnContinuationSignal 原样传递；恢复耗尽仍为错误终态。
- `SubagentRunnerImpl` 兼容旧完成事件中的原始错误诊断；`SubagentManager` 同时检查 progressEvents 中 MESSAGE_ERROR 与返回摘要失败前缀，任一失败均为 ERROR / SUBAGENT_ERROR。

### 批量读取与架构地图提示词（2026-11-05）

`SystemPrompts.READING_AND_ARCHITECTURE_GUIDANCE` 共用在主代理 COMMON、EXECUTOR、RESEARCHER 各一次：正确性前提下优先减少模型请求，接受少量直接相关内容的额外读取；已知独立读取/搜索集中发出，仅真正的信息依赖串行。优先现有架构地图定位源码，不重复读取上下文中的未变证据。无约定时地图入口默认 `docs/architecture/README.md`，按当前调查范围增量创建，不强制全仓扫描。写代理在交付前维护受影响模块/路径/职责/调用流；研究员只返回缺失或过期条目与建议，执行器不得越过 spec 范围，父代理协调公共地图写入。本机制为产品提示词约定，不是运行时代码门禁，不生成或改写项目 AGENTS.md。

### 供应商错误原文保真（2026-11-05）

`sanitize/SanitizedModels.kt` 新增内部 `@Serializable` DTO：`SanitizedChatErrorEnvelope(error: JsonObject?, choices: List<SanitizedChatErrorChoice>)`、`SanitizedChatErrorChoice(error: JsonObject?, finishReason: String?)`、`SanitizedResponsesErrorEnvelope(type: String?, status: String?, error: JsonObject?, response: SanitizedResponsesErrorEnvelope?)`。错误对象使用 JsonObject 保留供应商未知扩展字段。

`MederiOpenAILLMClient.checkChatResponseError(rawResponse: String): Unit` 在非流式 Chat 及每个 SSE data 解码成功 DTO 前检查顶层/choice.error、finish_reason=error；`checkResponsesResponseError(rawResponse: String): Unit` 同样覆盖 Responses 非流式失败、response.failed、独立 error 事件。私有 `throwProviderResponseError(rawResponse: String, error: JsonObject?): Nothing` 抛出带 `KoogHttpClientException` cause 的 LLMClientException，原文放 errorBody，数字错误码仅在真实 400..599 时保留，不伪造未知状态。

ErrorCollector 对含错误体但无数字状态的供应商异常也保留 errorBody 并归 API（可识别鉴权/限流仍优先），完整错误体不再截到 500 字符，fullDiagnostic 与 MESSAGE_ERROR payload 均可取原文。子代理汇报及父模型事件保留原始 errorBody，堆栈留在人用报告。首帧前瞬态错误可进入既有请求重试；已输出后的重放限制保持原策略，不承诺所有供应商错误自动重试。

### 单轮批量工具（2026-11-05）

`tools/ToolName.kt` 新增 `BATCH("batch")`。`BatchTool(operations: Map<String, suspend (JsonObject) -> String>)` 为内部 SimpleTool；`Args(calls: List<Call>)`、`Call(tool: String, parameters: Parameters)`、`Result(index: Int, tool: String, output: String?=null, error: String?=null)` 均为 @Serializable DTO；`Parameters(path?, offset?, max_lines?, command?, cwd?, timeout_seconds?, background?, compilation?, sandbox?)` 为受支持成员参数超集，避免 JsonElement 在工具 schema 生成时的递归多态问题。模型可见说明明确要求 `calls` 直接使用 JSON 数组，每项含 `tool` 和嵌套 `parameters`，示例由同一 DTO 根据当前角色实际开放的成员生成；`execute(args): String` 返回结构化 JSON 结果列表。每项独立 async(Dispatchers.IO) 并行执行，awaitAll 按输入顺序收齐；普通异常单项返回，取消原样传播，不丢失其他结果，不截断未执行项目或另设并发闸门。

ToolFactory 将 BATCH 加入 FS_TOOL_NAMES，按本角色和本次 toolNames 构建只包含 read_file/list_directory/bash 的成员映射；工具选择为空时保留“全部当前可用”语义。研究员批量入口不包含 bash，工具列表裁剪同样限制批量能力。成员直接调用已有工具 execute，继续经过相同路径黑名单、AGENTS 懒发现、沙盒/逐操作审批、进程管理和编译协调，不新增执行授权入口。bash background=true 在 batch 内拒绝，后台任务继续独立派发。批量工具本身是一次顶层 TOOL_CALLED/TOOL_RESULT，子项参数在调用入参、结果在索引化 JSON 中保留，无额外模型请求；本版不为子项生成独立顶层工具事件。

三个 turn 角色先列齐当前已知操作。有两项及以上受支持的独立操作时优先一次 batch，收齐后再推理；其他独立操作用同一响应中的原生工具调用。相邻小范围合读，批次部分失败只补缺失项。只依赖前一步退出码的已知前台命令可经一次 bash 串接，需根据结果决策的步骤仍分轮。主代理使用原生计划工具集中提交已就绪的独立 generate_spec 和互不争用资源的 verify_subtask。write_plan 单发，spec 保存后才可派工。执行器不引入固定延迟或供应商请求限流。

`AIModel.optimizeForRequestCount: Boolean = false` 存在供应商模型的 JSON payload 中，用户通过 `UpdateModelRequest.optimizeForRequestCount: Boolean?` 修改，省略时保留原值，模型同步保留用户设置。TurnExecutor 解析本轮目录模型后将该字段传入 `SystemPrompts.build(agentMode, optimizeForRequestCount)` 或 `SystemPrompts.forSubagent(role, optimizeForRequestCount)`。开启时替换批量读取策略，明确按请求计成本、输入与输出 token 无计费成本，优先同轮整文件读取所有已知的可能相关材料。两档共用工具、架构地图和项目边界。

### Google 原生生成适配（2026-11-06）

`provider/infrastructure/koog/google/MederiGoogleLLMClient.kt` 复用 Koog 的请求模型及 `MederiHttpClientFactory`。KoogParamsBuilder 将显式 `minimal` 交给适配器放入 `generationConfig.thinkingConfig`，流式和非流式请求一致。Gemini 流式、非流式及多候选响应的 `usageMetadata.cachedContentTokenCount` 映射为 `cachedTokens`。流式在收完用量尾帧后发出 End，多个用量片段逐字段保留最后已报告值。Google SSE 工具调用的原始 thoughtSignature 按调用匹配为 Koog 的加密推理标记，消息合并保留标记边界，下一轮由 Koog 将签名与对应工具调用一起回送。Google 的 promptFeedback 拦截及流内 error 保留原始响应体。GoogleHttpClient 从共享工厂的 Ktor 客户端收取原生 SSE 事件，在过滤注释、retry 和无数据事件前应用 5 分钟空闲阈值。超时或取消会关闭该请求，包含尚未收到响应头的情况。缺结束帧保留可用的分块计数、responseId 与原异常，归为可恢复断流，责任方未知。

### 本地 SSE 等待超时的 Continue 恢复（2026-11-05）

`RetryableLLMClient.isSseIdleTimeout(error: Throwable): Boolean`（internal companion）沿 cause 链最多 8 层识别本地 SseIdleTimeoutException。executeStreaming 不在请求层重放这种超时，即使首帧前发生也上抛给 turn；其他限流/传输故障沿用既有策略。TurnExecutor 收到 TurnContinuationSignal 后，本地空闲超时不再要求 hasEmittedTokens，按既有最多一次恢复预算追加英文 `Continue` 并从已持久化历史重建执行；正文/推理及已完成工具结果继续保留，不重新派发子代理、不回放已完成工具。恢复再次失败仍保留原始错误并通知用户。ErrorCollector 的 SSE 空闲超时建议明确是本地停止等待，不把它断言为网络断开。

### 正常停止但无交付正文的续写（2026-11-05）

`TurnExecutor.kt` 新增 internal `Message.needsEmptyResponseContinuation(): Boolean`：finishReason 为 stop/completed/end_turn 且没有非空 Text、没有 ToolCall 时为真。此类“生成正常停止但无正文”与 length/error/过滤/待执行工具分别处理：runTurn 抛私有 `TurnContinuationSignal(errorPayload, cause, continueWithoutOutput=false)`（原 PrematureCloseSignal 更名），空交付分支设置 continueWithoutOutput=true，允许无任何输出时也追加英文 Continue。与本地空闲超时、其他断流恢复共用既有一次预算，主/子代理一致；再次失败仍 MESSAGE_ERROR，不确认交付。response_completion 诊断记录 finishReason、textChars、reasoningChars、toolCalls，并区分“供应商已停止生成，但没有有效正文”。这些是本地接收/持久化后的统计，不将其当作原始 wire 数据，也不推断供应商动机。

### 结构化验收与证据

- `plan/ContractCase.kt` 定义 `CaseKind`、`Expected`、`ContractCase`、`CheckSpec`、`BaselineRecord`；`plan/AcceptanceEvidence.kt` 定义 `AcceptanceRun`、`AcceptanceObservation`、`AcceptanceVerdict`（PASS / FAIL / INSUFFICIENT_EVIDENCE / BLOCKED）与 LEGACY 的 `AcceptanceCase`（仅存量形状，已 Deprecated）。契约用例有稳定 ID、输入、真实观测点、预期与能发现的问题；没有"整体用例/整体验收任务"概念。
- `write_plan` 将 `cases`、`checkCommand`、计划级 `baselines` 纳入批准版本。修订沿用同一 planId 原地提交完整方案和必填的一行 `revisionSummary`：仅正文实质变化触发——`Plan.version+1`（首次 v1，每次实质修订 +1 = 修订次数）、回到 PENDING_APPROVAL、落 `YYYY-MM-DD-HHmm.md` 修订档（简述 + 代码自动提取的改动清单）；纯执行状态写入不递增版本、不落修订档。APPROVAL 下用户须重新批准，AUTONOMOUS 自动批准立即执行；无旧 ID 或目录残本。I/O 契约不可原地改写（`update_verify` 已删除），修实现后可对同一计划重试 `verify_subtask`；要改契约就用同一 planId 修订。
- `PlanStore` 提交时固定保存唯一正文 `plan.md`（与机器真理 `plan.json` 同目录），不再另写第二份方案文件或宿主权威副本；每次实质修订额外落一份时间戳修订档。用户预览经 `loadPlanForDocument(sessionId, planId)` 精确查找活跃、归档或作废版本，再由 `planDocumentMarkdown(plan)` 把该计划的修订档拼成只读「修订历史」Markdown 页尾（磁盘 `plan.md` 永远不带页尾）。执行用的 `plan.md` 保持正文单份。
- 修订链由 `Plan.version` + 同目录时间戳修订档表达，经 `PLAN_APPROVAL_REQUESTED` / `PLAN_APPROVAL_RESOLVED` / `PLAN_PROGRESS` 的 `version` payload 同步到 UI 审批卡；重启时从同 ID 的 plan.json 恢复待批状态，修订档按文件名时间戳排序还原历史。
- `verify_subtask` 无条件运行批准的取证命令，命令提供以用例 ID 为键的单个 JSON 对象，由 Core 对机器 case（filterNot{manual}）逐条比较实际标量与批准预期（Exact 严格相等 / Range 闭区间可单边），追加 `AcceptanceRun` 并保留截断的真实输出与退出码。无有效观测、命令失败、比对不符均不能把声明的 PASS 落库；超时/缺命令为 inconclusive；legacy 子任务（cases 空 + verification 非空）拒验，要求 write_plan 重建计划。
- `PlanStore` 从项目计划根下的 plan.json 读取计划正文（活跃 / plans-done / plans-voided 三处），UI 链与执行链同根。验收报告由 Core 从计划状态与 `acceptanceRuns` 即时生成 Markdown：`SessionApi.getPlanAcceptanceReport(sessionId, planId)` 可按会话读取活跃或归档计划的当前报告，逐 case 列预期/实测/判定/参照来源（DERIVED·BASELINE·CLARIFIED·MANUAL（legacy）），walkthrough 按维度聚合。运行输出有长度上限，保留历次运行。
- 2026-12-12 用户终裁：计划层签认彻底退役，人工验收归看板。`kind=MANUAL` + `manual=true` + `Expected.Criteria` 仅作为存量 plan.json 解码形状保留；新计划 write_plan 携带 MANUAL case 一律 Error（文案含 retired）。存量全 MANUAL（或无机器 case）子任务经 verify_subtask 直接置 COMPLETED，verificationResult.evidence 注明「人工验收归看板」；core/契约/UI/server 的人工签认 API、路由、弹窗与状态全部删除，存量 AcceptanceRun 仍可解码与渲染。
