# 助理模式设计（Assistant Mode Design）

> 状态：**历史方案（2026-12 归档）**——本文描述的 WORKER 角色**已从代码删除**（`SubagentRole` 现为 EXECUTOR/RESEARCHER/BROWSER_OPERATOR/BROWSER_BRAIN；`SPAWN_WORKER`、`AgentCapabilities.WORKER`、WORKER 提示词均不存在），文中 WORKER 链路不再实施。助理模式 v3（砍 WORKER + 助理任务项目）见看板 #req-059c1bdd；当前代码事实以 `docs/architecture/01-core.md` 为准。
> 仍可作背景参考的部分：助理会话域切真（core 契约 / ArUI 助理会话 / 沙盒选择器）；涉及子代理角色、提示词、工具面的内容一律按上述口径视为作废。
> 机制事实（类名/签名/行为）均按 2026-12 代码核对；**实施与设计的具体差异见 §8 实施偏差记录**。
> 指针已挂 AGENTS.md 懒加载文档表（「改助理模式/助理会话」场景，标注为历史方案）。
> **口径更新（2026-12 工作目录批）**：Fake 体系（`ArFakeRepository*` / `ArDemoFixtures`）与 `useRealSettings` 开关已整体退役，真仓储直连；本文残留的「Fake」字样均为历史设计叙述，未接真域现状一律按「接口未定义 + ViewModel 注释「实现中」+ 诚实空态」理解。「依据 Fake 定型反改 core」「Fake 接口与真 API 同构」均已作废。

## 1. 定位与拓扑

助理模式 = **纯聊天 agent + 套娃子代理**。它没有任何直接能力（无文件/命令/web/ask_user/todo/plan 工具），
唯一的动作是派活；干活全部靠子代理，子代理干完回灌结果，由助理组织语言答用户。

```mermaid
graph TD
    U[用户] <-->|纯聊天·提问卡| A[助理主 agent<br/>工具面 = 仅 spawn/status/stop<br/>提示词 = 派活的人不干活]
    A -->|调研| R[RESEARCHER·已有<br/>只读 + web 搜索]
    A -->|简单执行| E[EXECUTOR·已有<br/>全量执行工具·无计划]
    A -->|非平凡任务| W[WORKER·新增角色<br/>任务级主 agent 化身<br/>AUTONOMOUS·计划免审批]
    W -->|自己决定拆法/计划| E2[EXECUTOR / RESEARCHER]
    A -.真会话.-> P[(assistant 隐藏项目<br/>目录 = 工作目录/assistant/)]
    W -.计划落盘.-> P
```

**分层设计依据（用户 2026-12 原话）**：「它是一个对话 agent，它没有任何权限，除了聊天以外，它干任何事都是调子代理……
worker 应该是类似于工作模式主 agent 的东西，它会分析助理模式 agent 给它的任务，然后它如何执行是它的问题了」。

## 2. 已拍板决策（不变量）

| # | 决策 | 内容 |
|---|---|---|
| D1 | 挂靠 | **隐藏系统项目 `assistant`**（真项目真会话），目录 = `<软件工作目录>/assistant/`（**绝不在 `~/.mederi`**）。UI 的 projects 流中隐藏该 id。主聊 = 隐藏项目内 ASSISTANT_MAIN 类型单例会话，旁聊 = 普通创建 |
| D2 | 助理工具面 | **只有对话 + spawn/status/stop**。无文件/命令/web/ask_user/todo/plan 工具 |
| D3 | WORKER 能力面 | **完整工作模式主 agent**：全量工具 + 计划系统（write_plan/verify）+ 再 spawn EXECUTOR/RESEARCHER + 自己的 todo。AUTONOMOUS：**计划免审批**；「用过以后再决定砍不砍计划」 |
| D4 | 沙盒归属 | **沙盒是助理对话设置的，不是 worker 的**：助理输入区出现沙盒选择器（需要批准/完全访问），值落到隐藏项目的 per-project 沙盒（`sandbox.projects.assistant.settings`，SandboxManager.kt:72 既有键排布），worker/executor 继承。**默认「需要批准」**，用户可切「完全访问」 |
| D5 | 提问卡 | **助理有，worker 无**。澄清属聊天的一部分，助理问完再派活；子代理一律自治执行（现有 `canAskUser = !isSubagent` 不变量不变） |
| D6 | 计划去留 | worker 保留计划能力（D3），先做出来用；「助理模式不可能有大项目，顶多执行用户任务需要写代码」；**砍不砍等实操反馈** |
| D7 | 四件套 | 助理域四件套（data.db/skills/browser/assistant 记录）住软件工作目录（三层存储第 2 层，见 ArRepository.kt KDoc）；四件套整体迁移留独立批。`browser/` / `mermaid/` 属应用层槽位：core 只分配路径、永不创建，宿主自理（两权分离，AGENTS.md §5.7） |
| D8 | 提示词 | 助理专属系统提示词（派活的人不干活；澄清再派活；不亲自读写执行）——`SystemPrompts.forAssistantMain()`；WORKER 提示词见 §5 |
| D9 | 基建扩展点 | `SubagentRole` + `WORKER`；`AgentCapabilities` + `WORKER(inheritMcp=true, injectSkillCatalog=true)`（2026-12 字段更名：inheritSkills→injectSkillCatalog，目录清单按角色注入；激活 skill 正文全角色注入）；`ToolFactory` WORKER 分支；`SystemPrompts.forSubagent(WORKER)`；`SubagentConfigManager` 自动获得 WORKER 配置槽 |
| D10 | 延后项 | 助理三域（任务/人设/密码）接口未定义、ViewModel 调用点标「实现中」+诚实空态（Fake 已退役），另批；跨会话记忆读取边界另批；四件套整体迁移另批 |

## 3. 数据与存储

### 3.1 隐藏项目（D1 细化）

- core 启动（`Mederi` 装配）时 `getOrCreate` 隐藏项目：id = `assistant`（固定，MederiIdentity 常量候选），name = 「助理」，directory = `<工作目录>/assistant/`（工作目录未设置时**不创建**，首个助理会话操作前要求先设工作目录——欢迎模态已有该前置）。
- `Project` 模型不动（既无 hidden 字段）；**隐藏 = UI/契约投影层过滤**：`MederiAiCore.projects` StateFlow 与 `ServerAiCore` 侧 projects 投影按 id 过滤（`refreshProjectsLocked()` MederiAiCore.kt:1523 过滤点），server 路由 `GET /v1/projects` 同步过滤。core 内部（TurnExecutor/PlanStore/沙盒）对它**不隐藏**——就是普通项目。
- 会话机制共享零改动：消息/审批卡/回滚/插话/token/压缩/子代理卡全部按 session 走，projectId = `assistant`。

### 3.2 工作目录（前置依赖，本批做真）

- `observeWorkingDirectory()/setWorkingDirectory(path)` 契约已有（ArRepository.kt:117）；本批已切真（当时由 Fake 实现，Fake 体系现已整体退役）：工作目录路径持久化 configRoot 的 `config.db` settings 表（key = `app.workingDirectory`，SettingsStore 既有 get/set），data.db 等四件套挂 workingRoot。
- 隐藏项目目录动态解析：`setWorkingDirectory` 后 `assistant` 项目 directory 改绑（`ProjectManager` rename 不改目录；新增 rebind 语义或删旧建新——实施时按 ProjectManager 现状选最小改动，**迁移既有隐藏项目目录**而不是留孤儿目录）。
- 三层存储不变量（ArRepository.kt KDoc）：`~/.mederi` = 全局配置；软件级工作目录 = 对话/skills/会话记录（data.db 等四件套，整体迁移留独立批）；项目级 `./mederi` = 项目产物。

### 3.3 主聊与旁聊

- 主聊 = 隐藏项目内 ASSISTANT_MAIN 会话。引导：`ensureMainAssistantConversation()`——已有则返回最新，无则创建（title「主要聊天」）。无全局单例注册表：判定 = 会话列表内 type 标记（`Session` 增 `sessionType` 字段或按 title 约定——实施时定，倾向显式字段）。
- `main_chat` 假 ID **彻底废弃**（D7f' 同源）：ArUI 的 ASSISTANT_MAIN 项 id = 真会话 id；`ArSessionListPane.kt:97` 的兜底占位项仅在列表加载前渲染，不进数据流、不可被选中触发真 core 观察。

## 4. 契约（AiCore 四处同步）

新增薄 API（AiCore.kt → MederiAiCore → ServerAiCore → server 路由）：

```kotlin
/** 助理会话列表流（隐藏项目全部会话，主聊置顶）。 */
fun observeAssistantConversations(): Flow<List<Conversation>>
/** 确保主聊存在（幂等，返回主聊会话）。 */
suspend fun ensureMainAssistantConversation(): Result<Conversation>
/** 创建旁聊。 */
suspend fun createAssistantConversation(title: String): Result<Conversation>
```

共享零改动：sendMessage / observeConversation / abort / rollbackToMessage / steerMessage /
updateConversationSettings / resolveQuestion / resolvePlanApproval / resolveExecutionApproval /
compressHistory / listRawMessages / listBackgroundTasks —— 助理会话 id 一样喂进去。

沙盒（D4）：`getSandboxSettings("assistant")/updateSandboxSettings("assistant", ...)` 既有契约直用；UI 助理输入区选择器读写它。

## 5. 提示词与工具面

### 5.1 助理主提示词（D8）

`SystemPrompts.forAssistantMain()`：派活的人不干活——无文件/命令工具，干活全派子代理；任务含糊先提问卡澄清；
简单执行派 EXECUTOR、只读调研派 RESEARCHER、非平凡任务（多步/要写代码/要自主拆分）派 WORKER；子代理结果是唯一事实来源，不编造。
装配点：`TurnExecutor.sendMessageInternal` basePrompt 选择处（TurnExecutor.kt:683）加 `sessionIsAssistant` 维度
（从 session.projectId == 隐藏项目 id 判），`subagentRole == null && isAssistant → forAssistantMain()`。AGENTS.md 注入链照走（D8c：隐藏项目目录无 AGENTS.md 时仅全局）。

### 5.2 WORKER 提示词（D3）

`SystemPrompts.forSubagent(WORKER)`：拿到助理分配的任务后**自治执行**——自己分析、自己决定建不建计划、怎么拆、派谁干；
沙盒档位继承助理对话设置（提示词里说明当前档位，越界操作会被拦）；完成后向助理回报结果与证据。
无 ask_user（D5）；计划免审批（AUTONOMOUS，D6）。

### 5.3 工具面矩阵（ToolFactory 分支）

| 角色 | 文件读 | 文件写 | 命令 | web | spawn | plan | todo | ask_user |
|---|---|---|---|---|---|---|---|---|
| 助理主 | – | – | – | – | ✔（含 SPAWN_WORKER） | – | – | ✔ |
| WORKER | ✔ | ✔ | ✔ | ✔ | ✔（EXECUTOR/RESEARCHER） | ✔ | ✔ | – |
| EXECUTOR | ✔ | ✔ | ✔ | – | – | – | – | – |
| RESEARCHER | ✔ | – | – | ✔ | – | – | – | – |

- 助理主 = 新增「助理会话」装配分支：全量砍掉只留 AgentTools（spawn/status/stop）+ ask_user。落点：ToolFactory 新参 `isAssistantSession: Boolean`（或按 directories 空 + projectId==assistant 判），与 subagentRole 正交。
- spawn 动作：`SubagentAction` 新增 `SPAWN_WORKER`（SubagentTool.kt:23 枚举）；**SPAWN_WORKER 仅助理会话主代理可用（spawnWorker 装配条件 = isAssistantSession，2026-12-09 用户裁定）**，WORKER 自己与主工作会话的 spawn 面保持 SPAWN/SPAWN_RESEARCHER。
- WORKER 分支：`canPlan/canSpawn/canTodo/canWrite/canExecute` 全 true、`canAskUser` false——机制上 WORKER 是「子代理里的主 agent」，`isSubagent` 判定需排除 WORKER 或为其单列（ToolFactory.kt:120-127 改造点）。

### 5.4 子代理装配（SubagentRunnerImpl）

- `SubagentRole.WORKER` 加枚举 + `AgentCapabilities.WORKER(inheritMcp=true, injectSkillCatalog=true)`（字段 2026-12 更名 inheritSkills→injectSkillCatalog）+ `of()` 分支（AgentCapabilities.kt 既有两步法）。
- `SubagentRunnerImpl.run` 的 WORKER 输入：task 原文 + 助理 briefing；`approvalConversationId = parentSessionId`（既有，SubagentRunnerImpl.kt:114——审批卡回助理对话）；session 落隐藏项目（projectId=assistant，既有参数照传）；沙盒按隐藏项目读（既有 `sandboxManager.loadSettings(projectId)` 机制）。
- 计划产物落盘（D6b）：worker 的 PlanStore 以 `projectDirectories=[隐藏项目目录]` 装配——计划落 `<工作目录>/assistant/.mederi/plans/`（PlanStore `ensureMederiDir` 既有 `.mederi` 布局：plans/ + plans-done/ + notebook.md）。

## 6. UI（ArUI 助理域切真）

- `observeAssistantSessions()` → `AiCore.observeAssistantConversations()` 投影（ArCoreSessionRepository 新增；Fake 委托已整体移除，真仓储直连、无 `by` 委托）。
- `createSession(null, title, ASSISTANT_SIDE)` → `createAssistantConversation(title)`；主聊引导 `ensureMainAssistantConversation()` 在首次进入 CHAT 模式/启动恢复时调。
- 助理输入区沙盒选择器（D4）：读写 `getSandboxSettings("assistant")`；工作模式输入区选择器复用既有组件。
- `SwitchAppMode(CHAT)` reducer 假 ID 链根治（D7f'）：主聊真会话 id 来自 `observeAssistantConversations`，不再有 `main_chat` 兜底选中。
- 顺带修（D7f''）：`ArCoreSessionRepository.conversationFlow` 防御层判据改「会话不存在」语义——core 经 `mederiCall` 把 `NoSuchElementException` 包装成 `MederiNotFoundException`（MederiException.kt:81-82），现 catch 类型从没对上；jvmTest 用测试替身 fake SessionApi 对齐真 core 行为（该测试 fake 非已退役的 `ArFakeRepository`）。

## 7. 边界与风险

### 7.1 执行边界（v1）

- 子代理文件/命令默认只能在 `<工作目录>/assistant/` 内（隐藏项目 directories 既有机制：文件白名单 + 命令沙盒按项目目录）。
- 用户工作项目不可碰（跨项目授权属后续批，用户已确认）。
- 沙盒默认「需要批准」→ 越界写/命令弹审批卡到**助理对话**（approvalConversationId 既有机制），用户可切「完全访问」。

### 7.2 明确延后（D10）

助理三域（任务/人设/密码）接口未定义 + VM「实现中」注释/诚实空态（Fake 已退役）；跨会话记忆读取边界（Koog 向量插件层）；四件套整体迁移；`setWorkingDirectory` 的四件套目录初始化（本批只持久化路径 + 隐藏项目挂靠）。

### 7.3 风险

- **WORKER 的 `isSubagent` 语义改造**是本批最深的机制改动（工具面裁剪判定中心），回归面 = 全部现有角色工具面测试。
- 隐藏项目目录改绑（工作目录变更时）需迁移，防孤儿目录/丢会话。
- `forAssistantMain` 与 AGENTS.md/skills 注入顺序受 TurnExecutorPromptOrderTest 锁定，新分支不得破坏装配顺序不变量。

## 8. 实施偏差记录（2026-12 实施 vs 设计）

实施相对设计文档的可核对差异（均已在 core/app 落地并有 jvmTest 锚点）。此处只记「实施选了哪条 + 为何」，机制细节不重复正文：

1. **sessionType 显式字段定案（设计 §3.3 留「实施时定，倾向显式字段」）**：选显式字段而非 title 约定——`Session.sessionType: SessionType`（`SessionType { WORK, ASSISTANT_MAIN, ASSISTANT_SIDE }`），data.db **v7** `sessions.session_type TEXT NOT NULL DEFAULT 'WORK'`，存量会话迁移默认 WORK。主聊/旁聊判定走 `type`，不再靠 title。
2. **沙盒 i18n 全复用既有 key 零新增**：助理输入区沙盒选择器直接复用工作模式既有 i18n（chip 标签 `ar_composer_sandbox_full/controlled`、下拉项 `ar_popup_sandbox_full/controlled`、策略头 `ar_popup_sandbox_policy`），**零新增 key**；复用既有 `ArSandboxDropdownPopup(showNetwork=false)` 收敛为「完全访问 / 权限受控」两档（无网络档）。设计 D4 未限定 i18n 策略，实施取「零新增」最小路径。
3. **ensureMain 引导防重入用 `ensureMainChatJob`（设计 §6 未指定防重入机制）**：`ArWorkspaceViewModel` 新增 `ensureMainChatJob: Job?`——`init` 收集器（`observeAssistantSessions` 无 `ASSISTANT_MAIN` 项时引导 `createSession(null,"主要聊天",ASSISTANT_MAIN)`）与 `EnsureMainChat` intent（占位主聊点击）两条路径**共用同一 Job**，在飞不重复发起。
4. **占位项收敛（细化设计 §3.3「`main_chat` 假 ID 彻底废弃」）**：`ArSessionListPane` 保留占位主聊项但**仅当 `assistantSessions` 为空时**合成显示（空态兜底）；点击走 `EnsureMainChat` 幂等创建真实主聊并经 `observeAssistantConversations` 回流顶替占位——即占位项「触发 ensureMain」，而非设计所述「不可被选中触发真 core 观察」。非空时主聊为真实 `ASSISTANT_MAIN` 项走正常选中，`main_chat` 假 ID 已彻底移除。
5. **防御层判据含 `[404]` 遥控形态（扩展设计 D7f''）**：设计 §6 只预判「core 经 `mederiCall` 把 `NoSuchElementException` 包成 `MederiNotFoundException`、按类型 catch 会漏」→ 实施 `ArCoreSessionRepository.isSessionNotFound(t)` = `t is NoSuchElementException` **或** 消息含 `"Session not found"`（本地 `MederiNotFoundException`）**或** `"[404]"`（遥控端 `ServerAiCore` 对非 2xx 抛 `RuntimeException("[404] ...")`），三形态兼容；非「会话不存在」异常上抛不吞。
6. **测试锚点多次修订的收集器教训**：`isSessionNotFound` 三形态判据与 `observeAssistantSessions` 收集器（init 引导 + `EnsureMainChat` 防重入）在实现中测试锚点多次修订才收敛——`ArCoreSessionRepositoryTest` 需**同一组用例**分别钉住 `NoSuchElementException` / `MederiNotFoundException("Session not found")` / `RuntimeException("[404] …")` 三种形态（缺一即漏一种静默终止路径），`ArWorkspaceViewModelTest` 需钉住「无主聊帧触发 ensureMain 且防重入」。教训：防御层/引导逻辑的「触发条件 + 防重入 + 双端异常形态」必须一次对齐，只改单点 mock 会反复假通过/假失败。
7. **启动白屏修复：`observeAssistantConversations` 冷流门禁（实施后补，2026-12-02）**：首版实现方法体急切解引用 `mederi.sessions`（lateinit）——`ArWorkspaceViewModel.<init>` 构造期 `combine` 实参求值同步触达本方法，`initialize()` 未完成时抛 `UninitializedPropertyAccessException` 炸首帧组合（启动白屏，与工作目录是否设置无关）。修复：`flow{}` 冷流包裹 + 门禁 `_isReady.first { it }`（等初始化完成再接上游信号流），解引用全部进收集期；回归用例 `MederiAiCoreAssistantTest.observeAssistantConversations_safeBeforeInitialize`（未 initialize 先构建流再并发收集，等就绪后出空首帧）。桥内其他流方法（如 `events()`）为同款急切模式但当前调用点时序安全，未动（无崩溃路径不动）。
