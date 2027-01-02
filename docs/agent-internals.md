# AI 运行时内部机制

> 本文档从 AGENTS.md 拆出，记录 AI 运行时的**机制实现细节**（沙盒实现、子代理事件机制、上下文挂载、审计备忘）。
> AI 作为使用者**不需要时刻背这些**——只在排查系统自身行为、或改动系统内部机制时读。
> 规则/不变量/真理源仍在 AGENTS.md。

## 1. 执行沙盒实现细节

**安全模型 = 分诊判断 + 项目权限策略 + 沙箱**。项目级「需要批准/完全访问」由 `SandboxManager` 经 `SettingsStore` 管理；配置、状态和批准走 AiCore 四处契约。具体机制与验收见 `docs/sandbox-plan.md`，不做 AI 自动审查。

**不变量（代码强制，全平台）**：
- 需要批准模式：文件工具共用 `SandboxPaths` 与 `ExecutionPermissions`，项目/实际临时目录/显式白名单自动可写，保护目录及越界写在落盘前申请本次批准；除显式项目黑名单外可读全盘。完全访问仍遵守黑名单，免执行审批；计划批准不改变权限模式。
- **同文件并发写硬拒绝（2026-09）**：write_file/edit_file/apply_patch 落盘前经进程级 `FileWriteRegistry`（`tools/FileWriteRegistry.kt`）try-lock——文件已被其他并发工具调用占用则直接返回 Error，写完（含异常）finally 释放；键 = canonical path，跨 turn/跨子代理/跨 session 生效。bash 与 MCP 工具是外部进程，不在注册表管辖内（提示词约束兜底）
- bash：macOS Seatbelt（可信内联 profile）/ Linux bwrap + seccomp（默认阻止命令联网及宿主 socket 连接）；前台/后台/验证共用授权入口。`network` 保留文件边界，`off` 及完全访问解除默认写限制，但保留显式路径黑名单封套。后端失败阻止受限执行，Windows 未实现受限后端。shell 探测链 bash→sh（Windows bash.exe→cmd）。
- **进程回收**：每条命令是独立进程组，bash 启动即登记 `ProcessRegistry`；`list_processes`/`stop_process` 宿主侧（沙箱外）按注册表整组回收——macOS 沙箱内信号不可用（profile 无 process-signal，实测 unbound），只能靠宿主侧。**只杀 mederi 自己启动的进程**，注册表查不到 pid 即拒绝，沙箱内命令无法写注册表
- AgentMode 两模式工具集完全一致，**唯一区别 = 计划批准者**：APPROVAL 等用户批准，AUTONOMOUS 自动批准立即执行
- `subagent`(action=SPAWN) planId/subtaskIndex 可选：携带 planId+subtaskIndex 时硬校验 spec 存在性（spec 不存在即拒）；不带 planId 走 ad-hoc 执行路径（task+briefing 直接派 executor，无 spec 门禁）

**项目目录模型**：`directories.first()` = 主目录（承载 `.mederi/` 工作区、shell cwd、相对路径解析首选），
其余目录平等读写。多目录 containment 白名单有效。

**并行工具调度（2026-09 定稿）**：Koog 工具执行节点已开 `parallel=true`——同一条消息里的多个工具调用并行执行，**无并发上限，由 AI 调度**（信任 AI 策略）。配套硬性约束：
- `create_plan` 必须单独发一条消息，不得与任何工具同消息批量；
- **禁止同消息混发 `generate_spec` 与 `subagent`(SPAWN)**（并行无序，spawn 可能读到未写入的 spec）——先为所有独立子任务生成 spec，再同消息一起 subagent(SPAWN)；
- 并行批量时杜绝竞争：同文件并发写已由 `FileWriteRegistry` 代码级硬拒绝（占用即 Error，AI 下轮重试）；不重复执行同一命令仍靠 AI 自律（shell 是外部进程，管不了）。
- 因并行而生，plan 状态写入必须原子：`subagent`(SPAWN) 的 IN_PROGRESS 标记、`generate_spec` 的 spec 写入、`verify_subtask` 的验证结果一律走 `PlanStore.updatePlan`（原子读改写，进程级锁），禁止裸 load→copy→save。

**系统环境注入**：`EnvironmentInfoProvider` 每轮将时间、shell/沙箱和项目目录等环境事实追加到系统提示词动态后缀；用户消息不重复携带整份环境快照。

**提示词拼装**：`core/prompt/SystemPrompts.kt` 用 profile × section 注册表拼装协作骨架（身份/诚实/证据/沟通/业务与技术分层/工作流/模式/渲染/安全）；工具参数与返回值由工具描述承载，唯一例外是 update_todo 的使用规则常驻主代理骨架（`TODO_DISCIPLINE` 段，前提是「何时用、怎么维护列表」属协作纪律而非工具参数说明）。`PromptGuides`/`GeneralPrompts`/`CodingPrompts` 已退役。

## 2. 分诊流程的角色与上下文挂载

### 三角色

| 角色 | 职责 | 工具 | 生命周期 |
|---|---|---|---|
| 主代理 | 唯一决策者：分诊、调研结论、计划、验证、收敛；小改动亲自动手 | 全套（含写） | 长期存活 |
| Researcher | 眼睛：只读深度调研，输出完整报告，不做决定、不写文件 | read_file + list_directory（+ MCP 工具） | 一次任务即死 |
| Executor | 执行已确认任务：计划路径照 spec 执行，5 类 SPEC_FEEDBACK 回报阻塞，适用构建检查由 spec 指定；ad-hoc 路径按 task+briefing 完成任意交付并适当核验，不强套编译/禁测试规则 | 全套（无 plan/spawn/verify/ask_user）+ MCP 工具 + skills 提示词注入 | 一次任务即死 |

> **工具面与状态段注入（2026-12 v1 重构后，`AgentCapabilities` 能力表已退役删除）**：不存在"是否继承 MCP / 注入 skills"的中心化布尔表；注入范围由装配点按角色直接判定。
> - **MCP 懒加载**：工具面仅 `mcp_catalog` / `mcp_call` 两个固定工具（`tools/McpLazyTools.kt`），连接按服务名首用即开、同 turn 复用、turn 末统一关闭，工具 schema 永不并入工具表；`# MCP Servers` 目录段由 `SystemPrompts.mcpCatalogSuffix` 从 store 只读拼装（服务名 + 配置说明，不连接、不列工具），注入工作主代理 / EXECUTOR / RESEARCHER，助理纯聊天面排除。
> - **skills 目录**：`SystemPrompts.withSkillsForRole` 对全部工作角色（主代理 / EXECUTOR / RESEARCHER）常驻清单，助理排除；已激活 skill 的 SKILL.md 全文对所有角色一律注入（那是 `load_skill` 的产出本体，关掉会破坏功能）。**中途装卸即时生效（2027-01 方案 A）**：`load_skill`/`unload_skill` 只写会话激活列表，TurnExecutor 在每次 LLM 请求前重算 skills 段（`refreshSystemPrompt` 闭包贯穿 `collectAndPersistStreamingResponse`），同一 turn 内下一请求即携带装卸后的全文——子代理自加载场景由此打通（子代理一 turn 即死、装了用到死，不挂卸载纪律）；主代理的已激活段带卸载纪律（工作彻底完成才卸，装卸各重建一次 prompt cache，不为暂停装卸）。
> - **AGENTS.md**：仅工作主代理注入，子代理由 task/spec 携带约束。

### 上下文挂载（防失忆，方案A 2026-09-24）

- **主代理**：每轮 turn 从 PlanStore 现读活跃计划，只把**动态状态**挂进系统提示词的 `# Active Plan` 段——
  title/status/businessLogic + 进度计数（passed/failed/pending/in-progress）+ `Current: Subtask N` 指针行 +
  每个子任务的一行状态速览（`- [status] Subtask N: name`）+ 活跃子任务 spec + 已验证子任务最近一次验证结果（status/gapType/evidence）。
  静态详情（brief/targetFiles/verification 命令/decisions）**不再挂**——`plan.md` 落盘在
  `.mederi/plans/{planId}/plan.md`，主代理按需 `read_file` 取（活动子任务 spec 仍挂：spawn 前确认要用）。
  段尾给两个路径指针：`plan.md`（静态详情）+ `research.md`（researcher 报告）。
- **计划修订读取**：`Active Plan` 按会话选生效版；待批草案期间继续指向已批准的旧版，批准后指向新版正文。同轮批准的工具结果也给出新正文路径。查看档案先读摘要，按选中路径打开单份正文。送审快照由用户文档入口按需读取，用于在页尾生成普通 Markdown 差异。
- **轻量 todo（update_todo，2026-09）**：todo-list 与 plan 彻底解耦——todo-list 只由 update_todo 驱动（session.todos 列，每轮挂 `# Current Todo` 段，turn 边界刷新），plan 期间也允许 update_todo 记录 plan 之外的独立事项；plan 子任务展示由 planApprovals 投影表驱动
- **Executor**：计划路径只注入存储 spec（Subtask.spec），不追加 task/briefing/planDetail；ad-hoc 路径注入 task+briefing；
  不再注入 researchNotes 全文或 appendix 摘录（appendix 字段已删）。需要调研结论时 read_file
  `.mederi/plans/{planId}/research.md`；需要某个原文件认知时直接 read_file 该路径——executor 是
  干脏活的便宜模型，自己读盘，模型不必预先转述文件内容。报告完成时落盘到
  `.mederi/plans/{planId}/reports/NN-executor.md`，父上下文只收摘要+路径（尾部 1500 字符 + 路径，捕获
  SPEC_FEEDBACK）。
- **Researcher**：研究报告始终落盘——有活跃 plan 时（spawn 时 planStore.loadBySession 返回非空）
  落 `.mederi/plans/{planId}/research.md`；无活跃 plan 时（分诊阶段调研）经
  `PlanStore.writeStandaloneResearchReport` 落 `.mederi/research/{timestamp}.md`；父上下文都只收摘要
  （头部约 800 字符）+ 路径。

### 工作文件落地（方案A 2026-09-24）

主↔子代理交互只传简介；全量内容落盘到 `.mederi/plans/{planId}/` 下，谁需要谁读全：

| 文件 | 内容 | 谁写、何时 | 谁读、何时 |
|---|---|---|---|
| `plans/{planId}/plan.json` | 聚合根（含全部动态状态：subtasks[].status/spec/verificationResult/executorTouchedFiles/researchNotes） | create_plan 写；后续 spawn/verify/converge 通过 updatePlan 原子改动态字段 | PlanStore.load（代码内部） |
| `plans/{planId}/plan.md` | 人读投影（动态渲染） | save 同步写 | UI 批准卡片、用户查看；主代理按需 read_file 取静态详情 |
| `proposal.md`（结构化计划启用受保护目录时存宿主侧） | 固定的送审方案正文 | 提交时保存；旧版缺快照时首次修订补存 | 用户打开修订预览时读取当前版与上一版 |
| `plans/{planId}/research.md` | researcher 报告全文 | researcher 子代理完成时落盘（有活跃 plan 才落） | executor 需要调研结论时 read_file；主代理按需 |
| `.mederi/research/{timestamp}.md` | researcher 独立研究报告（无活跃 plan 时落盘） | researcher 子代理完成时经 `PlanStore.writeStandaloneResearchReport` 落盘 | 主代理按需 read_file（父上下文收摘要+路径） |
| `plans/{planId}/reports/NN-executor.md` | executor 报告全文（per-subtask） | executor 完成时落盘 | 主代理按需 read_file（摘要+路径默认回灌） |
| `plans/{planId}/walkthrough.md` | 完成总结 | 全部 PASS 时 writeWalkthrough 装配（archive 时随之移到 plans-done/{planId}/） | 用户阅读；AI 可补 Notes 段 |
| `plans-done/{planId}/...` | 归档整个计划目录（同结构复制） | archive(planId) 触发 | 审计留痕 |
| `plans-voided/{planId}/...` | 作废整个计划目录（同结构移动） | voidActivePlans → moveToVoided 触发 | 作废留痕 |

**不落盘的内存字段**：spec 文本（落 Subtask.spec 在 plan.json 内）；executorProgress/executorTouchedFiles（落 plan.json）。

### 子代理主动上报（异步唤醒，2026-09-25）

子代理终态时 `SubagentManager` 向主 `eventBus` 发终态事件**主动通知父会话**，父代理不再需要 WAIT 阻塞拉取：

- **完成即唤醒**：子代理后台协程终态（COMPLETED/ERROR/STOPPED）时，`SubagentManager` 发
  `SUBAGENT_COMPLETED`/`SUBAGENT_ERROR`/`SUBAGENT_STOPPED` 事件到主 `eventBus`（NonCancellable emit，
  payload = agentId/role/planId?/subtaskIndex?/status/reportPath?/result?）。
- **事件 → 内部消息**：TurnExecutor init 订阅 `eventBus`，收到终态事件时 `handleSubagentTerminalEvent`
  组 `<event_message>` 内部消息，入该会话的 `pendingEventMessages` 队列。
- **批量合并**：父 turn 空闲时 `dispatchPendingEventMessages` 把同会话待处理事件合并成一条消息、
  一次 turn 唤起（省 token）；撞上 RUNNING（用户消息恰好进来、会话正在跑）→ 重新入队，等下一轮冲刷。
- **STOPPED 也通知**：否则父代理永远等不到被 stop 的子任务的音讯。
- **abort 清队列**：`abortAndJoin` 清掉该会话的 `pendingEventMessages`——用户中止后不该再被唤起。
- **计划活性校验**：冲刷时校验 `planStore.loadBySession` 仍返回活跃计划；已归档/作废时丢弃消息。
- **WAIT 已删**：`SubagentAction` 枚举不再有 WAIT 值。历史消息中的旧 WAIT 调用不会反序列化失败
  （args 是原始 JSON 字符串不经枚举解码），模型收到错误后自纠。
**已删除的旧字段**：`Subtask.appendix` 与 `AppendixEntry`（2026-09-24）——executor 直接 read_file 原文件，
不再要求模型在 generate_spec 时手工转录文件摘录（输出 token 浪费）。

### 安全网

1. **项目权限与沙盒（代码强制）**：需要批准模式按共享路径策略自动放行范围内操作、越界批准一次，命令默认隔离文件写与网络；完全访问免执行审批，显式项目拒绝规则仍生效。计划审批不改变权限。
2. **分诊与协作**：只读调查 → 讨论确认 → 执行验收；仅复杂软件开发走 Plan Loop，其他交付可用 Todo。子代理按效率、成本与上下文后续价值选择，不由复杂度强制触发。
3. plan 从"写文件通行证"降级为"复杂工作的审批流程"——用户批准点保留（APPROVAL 模式），不再锁所有写

## 3. 审计备忘（暂不修，记录以免重复分析）

### 5.5 审计备忘（2026-09）

下列几项经审计确认为"真实代码特性但符合当前哲学/暂不修"，遇到真问题再说：

1. **小改路径无 spec 落盘**：triage "小改直改"路径不建 plan、无 `Subtask.spec`，spec 只在聊天里。
   按哲学（AI 判断 = AI 责任）可接受。kvstore 事件**未确认**是否为其实例（不知 AI 当时判小改还是判复杂跳过）。
   要修须先定：是否强制所有写都走 plan——目前否。
2. **spec 自动更新只到提示词级**：`verify_subtask` 的 spec-冲突分流（CONTRADICTS→re-generate_spec）是
   提示词引导，无代码强制 re-generate。符合"信任 AI"哲学。要升级为代码强制再动。
3. **spec 每轮挂载范围**：主代理每轮只挂**活跃子任务**的 spec（非全部），executor 在 spawn 时拿一次。
   已满足"todo 开始时加载一次"。删 per-turn spec 挂载是可选优化，暂不做。
4. **triage 声明 gate（update_todo 当小改许可证）**：曾提议让"判了复杂"可观测以强制写 plan。
   kvstore 未证实该失败模式（真根因是 ask_user 缺支，已修，见下）。先搁置。
5. **动态上下文只挂状态、不挂指令**（已落地）：`TurnExecutor` 的 `# Active Plan` 段已砍掉
   "WARNING: ... call converge_plan" 这行每轮说教——它重复静态 Plan Loop 规则且是 gap-D 实例。
   **不要再往动态注入里加指令/警告行**；指令归静态系统提示词，动态段只挂状态事实（status/result/evidence）。
6. **已修的真缺陷（2026-09）**：① `VerifyTools` 按 gapType 分流（CONTRADICTS→re-generate_spec，
   其余→converge_plan），不再对所有 FAIL 笼统说 converge；② spec 内部自相矛盾（不可满足，非"跟代码对不上"）
   时禁止自行修改，强制 `ask_user`——加进 Core Principles 第 7 条 + Plan Loop 第 6 步第 4 分支 +
   executor SPEC_FEEDBACK 5 类：`missing` / `ambiguous` / `vs-reality` / `unsatisfiable` / `compile-blocked`。
7. **Markdown 警示块语言**（已修）：`PromptGuides` Alerts 段教模型用 GitHub 警示块，但原规则没说内容用什么
   语言，模型在中文回复里抄了英文 `[!WARNING]`，红框看起来像系统报错。已补：警示块正文必须用用户输入语言
   （Core Principles 第 6 条）。UI 红色撞车问题后续单独处理。
