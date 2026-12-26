# 04 · 核心流程图与时序图

> 本篇描述运行时行为。类与文件的位置见 01-core.md / 02-app-shared.md。

## ChatGPT 授权供应商生命周期（2026-11-05）

```mermaid
sequenceDiagram
    participant UI as 供应商设置(commonMain)
    participant AC as AiCore(进程内/REST)
    participant PM as ProviderManager
    participant AUTH as ChatGptOAuthManager(core)
    participant B as 宿主系统浏览器
    participant OAI as OpenAI OAuth/Responses
    UI->>UI: 添加供应商目录选择ChatGPT(详情仅展示该连接)
    UI->>AC: startChatGptLogin(providerId?)
    opt 新连接
        AC->>PM: createChatGptProvider()
        PM-->>AC: 独立OPENAI_RESPONSES + CHATGPT_OAUTH供应商
    end
    AC->>AUTH: start(providerId)
    AUTH->>AUTH: 持久host ID + state/nonce/PKCE + loopback listener
    AUTH-->>UI: PENDING + authUrl(无token)
    UI->>B: 收到URL即打开浏览器，再导航到新供应商详情
    Note over UI,B: macOS走系统open；失败显式反馈，可重试/复制；遥控端提示宿主浏览器
    B->>OAI: authorize + 用户授权
    OAI->>AUTH: 127.0.0.1/auth/callback(code,state,issued client_id)
    AUTH->>OAI: authorization_code换token + OIDC发现/JWKS
    AUTH->>AUTH: 校验state/签名/issuer/audience/expiry/nonce/scope
    AUTH->>AUTH: 原子保存保护凭据；终止listener
    Note over AC,AUTH: AiCore宿主后台观察授权终态，离开设置页不停止同步
    AC->>AUTH: 观察到CONNECTED
    AC->>PM: 同步账号实际模型目录(每供应商mutex去重)
    PM->>OAI: GET /v1/models (OAuth Bearer)
    UI->>AC: getChatGptAuthState(providerId)
    AC-->>UI: CONNECTED + 独立模型同步结果
    Note over UI,AC: 额度窗口只展示真实来源；新SIWC无已确认直读接口时返回unavailable + Usage链接
    UI->>AC: 选择该供应商模型发送消息
    AC->>PM: 读取供应商及运行时凭据回调
    PM->>AUTH: accessToken(providerId)
    AUTH->>AUTH: 每账号mutex + 文件锁重读，必要时串行refresh并原子替换
    AUTH-->>PM: 有效token(不跨AiCore)
    PM->>OAI: Responses store=false/stream=true；namespace工具
    OAI-->>UI: 既有Koog事件/交付链路
    UI->>AC: disconnectChatGpt(providerId)
    AC->>AUTH: 取消待登录、撤销refresh token、清本地tokens
    AUTH-->>UI: SIGNED_OUT(撤销未确认时明确报错)
```

取消、超时、重新登录使用待授权实例身份检查，旧回调不能覆盖新连接或恢复已经取消的授权。退出保留账号与 issued client_id/host ID 映射，后续重新授权复用注册。授权凭据、普通 API keys 分开保存；不会修改其他供应商，也不安装/启动 Codex CLI。

## 桌面启动与 MCP 运行时引导

```mermaid
flowchart TD
    A[启动桌面端] --> C[窗口立即可见<br/>工作台组合 + core 初始化立即启动]
    A --> B[后台并行探测 Node.js、Python 3 和 Git<br/>（异步非阻塞，不拦窗口显示与 core 初始化）]
    B -->|全部可用| R[无覆盖层，工作台直接可用]
    B -->|有缺项| D[RuntimeSetupPage 全屏覆盖层弹出<br/>盖在已组合的工作台之上，说明用途并等待用户确认]
    D -->|安装并继续| G[在引导页终端中运行安装<br/>（期间 core 继续在后台初始化）]
    G -->|最小化 / 恢复| G
    G -->|需要授权| H[提示输入密码或确认 UAC]
    H --> G
    G -->|安装进程退出| E[复检必需组件]
    E -->|全部可用| X[覆盖层消失：core 已就绪，零二次初始化]
    E -->|仍有缺项| F[保留终端输出并显示重试]
    F -->|重试| G
```

引导页使用独立 PTY 运行固定安装命令。Linux 和 Windows 从 jsDelivr 下载固定提交的脚本。macOS 使用 Homebrew，缺少时运行 Homebrew 官方安装器。Linux 的 sudo 和 Homebrew 直接通过终端请求授权，Windows 通过 UAC 并将提权安装器输出转回引导终端。页面识别安装阶段和授权提示，最终以环境复检为准。最小化时 PTY 继续运行。macOS 在后台就绪时移除 Dock 的引导缩略图。安装一并提供 uv/uvx，启动检查只要求 Node.js（含 npm/npx）、Python 3 和 Git。

**探测与初始化并行（2026-11）**：`McpRuntime.missing()` 在 `LaunchedEffect + Dispatchers.IO` 后台探测，窗口 `visible` 不再等探测结果；工作台（AppState + `MederiAiCore.initialize()`）在探测三态下保持组合、只初始化一次。缺项时 `RuntimeSetupPage` 以全屏覆盖层（`Box` 叠加，不透明 `Surface`）弹出而非替换内容，安装期间 core 继续后台完成 DB 打开/崩溃恢复扫描，覆盖层消失时工作台已就绪。退出守卫语义不变：探测未完成（null）或有缺项时点关闭 = 最小化，仅全齐允许真正退出（含 Command-Q/系统 Quit 菜单路径）。

## 1. 发送消息全链路（sendMessage 端到端时序图）

> **Chat 流式 toolcall 累积时序（2026-12 ST2）**：下图流式帧循环中，Chat Completions 的多路并行 toolcall 不再走单槽累积（旧实现交错到达的续片互相切碎，产生多个残片 Complete）。`MederiOpenAILLMClient.processStreamingFlow` 改为按 `resolvedIndex` 多槽累积（`toolMetaByIndex`/`argsByIndex`）：各 index 的参数增量独立拼接，Delta 即时直发，`ToolCallComplete` 仅在流尾按 index 升序统一补发；wire 缺省续片（index 读作 0）若当前槽非 0 按续片回退到 `lastToolCallIndex`，不误归 0 号槽。text/reasoning 维持本地累积、段边界与流尾冲刷 Complete 不变。详见 01-core §9.1 sanitize 包条目。

```mermaid
sequenceDiagram
    autonumber
    participant UI as WorkspaceViewModel<br/>(app/shared commonMain)
    participant AC as AiCore<br/>(MederiAiCore 直调 / ServerAiCore REST)
    participant SM as SessionManagerImpl
    participant TE as TurnExecutor
    participant HS as HistoryStore (data.db)
    participant K as Koog AIAgent (turn 内)
    participant LLM as LLM 供应商
    participant EB as eventBus (SharedFlow)

    UI->>UI: guardImageSupport 剔除放行(模型不支持图片 → 剔除本次图片<br/>+ 一次性轻提示 imageStrippedNotice, 历史保留)<br/>PromptComposer.compose(主指令+粘贴文本)<br/>乐观消息入 pendingUserMessages
    UI->>AC: sendMessage(conversationId, ChatPromptInput{text, model, agent, thinkingLevel=effectiveThinkingLevel, apiKeyId=getApiKeyId(model.provider)})
    AC->>AC: MederiInputMapper.toMessageParts / toAgentConfig；记录 lastApiKeyIdByProvider（自动命名跟随用）
    AC->>SM: SessionManager.sendMessage(id, SendMessageRequest{..., apiKeyId})
    SM->>TE: TurnExecutor.sendMessage(sessionId, request)
    TE->>TE: activeApiKeyId = request.apiKeyId（本 turn 唯一真理源）
    TE->>TE: 校验 IDLE → 读 Project → PlanStore.loadBySession<br/>组装 activePlanContent/spec指针/activeTodoContent(互斥)
    TE->>TE: 系统提示词装配(SystemPrompts profile×section 注册表): build/forSubagent/forAssistantMain 渲染静态骨架 → withSkillsForRole(skills 目录清单: 工作主代理+executor+researcher, 助理排除; 已激活全文: 全员) → withProjectRules(AGENTS.md 指令链, 全文无上限,<br/>向上:git根→项目目录 + 向下:项目目录直接子目录一层, 浅→深; 仅工作主代理注入) → mcpCatalogSuffix(# MCP Servers 目录段: 工作主代理+executor+researcher, 助理排除, 只读 store 不连接) → dynamicSuffix(planTodoSuffix, plan/todo 互斥) + kanbanSuffix(formatOpenKanbanPrompt, 仅工作主代理, 失败空串不阻塞) + activePlansSuffix(项目活跃计划, 仅工作主代理) + EnvironmentInfoProvider(环境信息)<br/>（动态段永远在静态骨架之后, 保证前缀连续=OpenAI prefix cache 不变量; 次序由 composeSystemPrompt 单点定义: 主代理 计划/todo→看板→活跃计划→MCP 目录→环境, 子代理 看板→活跃计划→环境→MCP 目录→计划段——执行器 # Active Plan/## Spec 压在最末）<br/>注: AGENTS.md/看板/活跃计划仅工作主代理(sessionType==WORK 且 subagentRole==null)注入; 子代理由 spec 携带约束; MCP 工具面仅 mcp_catalog/mcp_call 两个固定工具, 连接与 schema 按需加载(见 runTurn)
    TE->>TE: effectiveModel/effectiveReasoningLevel → sessionStore.updateAgentConfig
    TE->>HS: append(用户消息+durable时间戳) 【durable-first】
    TE->>EB: SESSION_UPDATED (客户端 refreshPage 即时回查, 新 turn 用户消息立即可见)
    TE->>TE: sessionStore.updateStatus(RUNNING)
    TE->>TE: scope.launch { runTurn() }
    AC-->>UI: (立即返回)
    alt 用户在 turn 运行中插话 (引导模式 Steering, 见 2.1)
        UI->>AC: steerMessage(conversationId, input)
        AC->>TE: steerMessage
        TE->>TE: sendMessage统一接纳，稳定ID落库<br/>运行中pending输入 / 空闲启动工作
    end

    rect rgb(235, 244, 255)
        note over TE,LLM: runTurn（后台协程）
        TE->>TE: ApiKeyResolver.resolve(provider, activeApiKeyId)<br/>命中轮询哨兵(API_KEY_ROTATION_ID="__rotate__")?<br/>→ listKeys 全量明文建 RotatingLLMClient(getCounter(rotationSessionId))<br/>→ retryWrapped 包 RetryableLLMClient<br/>未命中 → 单 key client + RetryableLLMClient<br/>(哨兵不校验归属: 记忆/默认 key 兜底链另见 01-core §9.1;<br/>compressOnce 同源哨兵感知, 与 runTurn 共用同一计数器)
        TE->>TE: preflightCompressionIfNeeded<br/>(contextUsedTokens > 可配置阈值（默认 20%）窗口 → compressOnce，带 apiKeyId)
        TE->>TE: CustomToolRegistry.buildAll() 收集 UI 层注册的自定义工具
        TE->>TE: MCP 目录只读 store(mcpConnector.catalog) 给 # MCP Servers 段; 每 turn 建 McpLazyTools(连接按服务名首用才开, turn 末 closeAll), 不再预连所有 server、不整包并入工具表
        TE->>TE: ToolFactory.build(工具集, agentMode/role裁剪, customTools 旁路合并; MCP 仅 mcp_catalog/mcp_call 两固定工具经 mcpLazyTools 注入)<br/>透传 AgentsSubtreeDiscovery: read/list 工具访问路径上<br/>发现未注入过的 AGENTS.md 时追加进工具返回文本(会话级去重)
        TE->>TE: buildTurnAgent: KoogClientFactory(+RetryableLLMClient)<br/>+ KoogModelBuilder + KoogParamsBuilder（自定义档位继承协议默认值，内置按预设）<br/>+ ChatMemory(HistoryStoreChatHistoryProvider)<br/>+ graphStrategy(+Compression) + EventHandler
        K->>HS: load → aiViewWindow(最后 SUMMARY 之后) → KoogMessageMapper
        K->>LLM: requestLLMStreaming(系统提示+AI视图窗口+哨兵输入)
        loop 流式帧
            LLM-->>K: StreamFrame (text/reasoning/tool_call/tool result/end)
            note over K,EB: launchStreamConsumer 事件发射统一过 `SubagentProgressBatch` 120ms 合并：<br/>text/reasoning delta 同 messageId/sessionId/type 合并为一条事件；响应边界/类型切换/工具事件为屏障（先冲刷 pending 再原样直发）；<br/>finally `flushNow` 冲刷尾部（与子代理流同语义，见 01-core launchStreamConsumer 条目）
            K-->>EB: MESSAGE_DELTA (合并后发射)
            EB-->>UI: SSE 或进程内 → SnapshotReducer 更新快照
            note over EB,UI: 报告流式实时解析：delta 文本出现 <mederi artifact title="..."> 即出文档卡，<br/>行数/字符数随正文增量更新；此时尚未落盘，Open 置灰（无 docId/url）
        end
        loop 工具循环 (maxAgentIterations=3000)
            K->>K: toAssistantMessageSafe（合并续片后校验完整工具参数）
            break 参数不是有效 JSON 对象
                K->>HS: 仅保存已收到的正文与推理
                K-->>EB: MESSAGE_ERROR（接收方向、工具参数字段名及可用的语法错误位置）
            end
            K->>HS: TurnIncrementalPersister.persistAssistant（增量定向写防崩丢：内存真理源 + B 单写队列，commit 后换内存引用）
            K->>K: nodeExecuteTools: 执行工具<br/>(文件写白名单/沙盒命令/office_read/office_write(pptx 只读)/<br/>list_processes/stop_process/Plan/Verify/ask_user...)
            K-->>EB: TOOL_CALLED / TOOL_RESULT 事件
            K->>K: 工具边界 (nodeSendToolResult) pre-LLM pollSteering 出队<br/>→ SteeringItem 注入工具结果消息 (引导模式插话)<br/>各 LLM 节点 post-LLM pollSteering 出队→注入并再发一轮 LLM
            alt ask_user / write_plan(APPROVAL)
                K-->>EB: QUESTION_REQUESTED / PLAN_APPROVAL_REQUESTED (工具协程挂起)
                UI-->>AC: resolveQuestion / resolvePlanApproval
                AC->>TE: resolveQuestion/resolvePlanApproval → deferred.complete
                K->>HS: persistToolResults
            end
            K->>LLM: send_tool_results → requestLLMStreaming
        end
        K->>HS: ChatMemory store → HistoryStoreChatHistoryProvider.reconcile<br/>(指纹对齐/插 SUMMARY/补诊断, 失败退回 replace)
        TE->>HS: (压缩触发时) 插入 SUMMARY 标记消息
        TE->>TE: diffTracker.captureSnapshot → diffStore.save(TurnDiff)<br/>装配 turnDiffSummary (files/additions/deletions 单轮文件变更汇总)<br/>回填最后一条 assistant 消息.turnDiffSummary (UI TurnDiffCard)
        TE->>SR: shadowRepoService.ensureRepo(基线) / commitTurn(turn 提交)【正常完成路径】<br/>turn 开始 ensureRepo 捕获基线；异常/取消 turn 不提交，改动留到下次成功 turn<br/>影子仓失败 runCatching 吸收只记日志，绝不阻断 turn 主流程<br/>(子代理 TurnExecutor 不注入，父 turn 统一提交)
        TE->>AM: materializeTurn(sessionId, turnId, projectId)【MESSAGE_COMPLETED 前】<br/>扫描本 turn 全部 COMPLETED assistant 消息<br/>写 projects/<projectId>/documents/*.md + documents 行<br/>成功后 HistoryStore.updateMessage 文本级替换：正文块 → 紧凑 <mederi artifact .../> 标签（前后 Text 保留）<br/>替换后的消息随 turn 落库；失败保留原文，启动对账重试
        Note over AiCore: initialize 后台先跑 ArtifactEnvelopeRestore.restoreAll<br/>存量 DocumentRef（有 documents 行+contentMd）→ 同款紧凑标签；再跑 reconcileCompleted<br/>读取 listMessages/listMessagesPage 为纯读，不再物化
        Note over AM,HS: 引用存在性守卫 ArtifactReferenceGuard（同 readProjectDocument 判据）：<br/>materializeTurn / reconcileCompleted 对悬空 Reference（无 documents 行或 contentMd 空且文件不可读）<br/>随 changed 持久写回降级为 {title}（文档未生成），二次对账幂等；<br/>SessionManagerImpl.listMessages/getMessage 只在返回实例里内存降级，绝不 updateMessage
        TE->>TE: sessionStore.updateStatus(IDLE)
        TE->>EB: MESSAGE_COMPLETED (可选 warning)<br/>有文件变更时携 turnDiffSummary/diffMessageId
        TE->>TE: finally 冲刷: pendingEventMessages 补发 + pendingSteerings 残留降级新 turn<br/>(sendMessageInternal 避免 ERROR 污染, 撞 RUNNING 放回队列)
    end
    UI->>UI: SnapshotReducer.applyWithRefresh + refreshPage 回查落库对齐
```

### 消息视口：推理展开与底部跟随（2026-10）

```mermaid
flowchart TD
    ITEMS["chatItems 时间正序"] --> PROJECTION["ChatScrollLayout 反向布局投影<br/>固定 index 0 底部留白"]
    PROJECTION --> FOLLOW{"当前位于底部？"}
    FOLLOW -- 是 --> MEASURE["本次测量从底边向上布局<br/>推理增长/展开不先下沉再滚回"]
    FOLLOW -- 否 --> HISTORY["按稳定消息 key 保留阅读锚点<br/>新内容不强制拉回"]
    MEASURE --> NEXT["后续正文/工具接续<br/>原推理块自然向上移"]
    SEND["用户发送消息"] --> REQUEST["requestScrollToItem 0<br/>下次测量回到底部"]
    REQUEST --> PROJECTION
```

`Workspace.MessageList` 与 `SubagentConversationPanel` 共用底部锚定视口；前者按 conversationId、后者按 agentId 隔离列表状态。不再以布局变化后的异步滚底修正推理展开高度；短内容保持顶部对齐，输入区仍在消息视口外正常占位。

### 过程详情的可展开状态（2026-10）

```mermaid
flowchart LR
    R["推理状态行"] --> T{"正文非空？"}
    T -- 否 --> STATUS["仅状态，无箭头/点击"]
    T -- 是 --> DISCLOSE["可展开推理正文"]
    TOOL["工具详情展开"] --> INPUT["展示已有输入参数"]
    INPUT --> OUTPUT{"结果/错误非空？"}
    OUTPUT -- 是 --> BODY["展示真实输出或错误"]
    OUTPUT -- 否 --> EMPTY["按 Pending/Running/Completed/Failed<br/>展示明确状态，无空白详情"]
```

运行中子代理也允许查看输入与执行状态；报告正文为空时走通用详情，不再生成空 REPORT 折叠。ASK 保持原结构化问答展示。

### 1.1 输入框设置真理源翻转（2026-10：全局偏好 → 会话）

**语义**：输入框全部设置（模型 / Agent / API Key / 推理档位 / 草稿文本）的真理源已从"全局偏好"翻转为**会话**：

- **切换会话**（`WorkspaceViewModel.hydrateSelectionFromConversation`，在 `!selectionHydrated` 守卫内触发）：
  - 会话已绑定模型（`conv.modelId != null`）→ 调 `appState.applyConversationSettings(model, agent, apiKeyId=conv.apiKeyId, thinkingLevel=conv.thinkingLevel, hasSessionModel=true)` **按会话快照覆盖**全局内存态（只改内存、不写偏好文件）——模型、Agent、API Key（按模型供应商写入 selectedApiKeyIds，null=默认 key）、推理档位（写入 modelReasoningLevels，effectiveThinkingLevel 推导链唯一输入）四项全部恢复。
  - 全新未发送会话（`conv.modelId == null`）→ 调 `applyRecentConversationDefaults()`（新/空会话默认取最近修改会话的设置）：`appState.projects` 拍平 → 筛 `modelId != null` 的会话 → `maxByOrNull { it.updatedAt }`（跨项目最近修改会话）→ 递归复用 `hydrateSelectionFromConversation(recent)` 恢复其设置；recent == null（无任何已发送会话）→ 不填，由 AppState.hydrate first-available 兜底。
- **选择器改动统一保存到当前会话**（2026-10：统一全量覆盖写）：`selectModel` / `selectApiKey` / `selectAgent` / `selectAgentMode` / `updateThinkingLevel` 在改动 AppState 后统一调 `saveComposeState()` → 读全量当前值（`buildComposeStateInput()`）→ 同步更新快照缓存（UI 零延迟）+ 后台协程调用 `aiCore.updateConversationSettings(convId, input)` 全量覆盖写到该会话。底层 `updateComposeState` SQL 做 SET（非 COALESCE），null 直接写 null（清空语义）。`conversationId == null`（会话未建立）时跳过。
- **新会话创建继承机制**：`send()` 自动创建新会话后，在 `selectConversation(conv.id)` 触发 `attach` 之前，立即调用 `updateConversationSettings(conv.id, buildComposeStateInput())` 将当前 UI 选好的模型、Key、推理档位一次性全量写入新会话；杜绝新建空记录覆盖用户界面选择。
- **草稿文本持久化**：
  - **已绑定会话输入**：`updateInputDraft` 携带 300ms 防抖，连续打字暂停后自动触发 `saveComposeState()` 同步缓存与落库。
  - **未绑定会话输入**：`conversationId == null` 时草稿暂存 `unattachedDraft`，切换至已有会话再切回未绑定会话（`attach(null)`）时自动恢复；发送创建会话后清空。
  - **切换会话时**：`attach(newId)` 在切换前取消防抖，不再反向盲写旧 convId（用户在旧会话的修改在发生时已实时入库，切走时绝不拿当前界面设置反写旧会话，杜绝跨会话污染）。
  - **程序关闭时**：VM init 注册 `appState.registerFlushCallback { flushComposeState() }`；`main.kt` onCloseRequest 调 `runBlocking { appState.flushAll() }`（先跑 flush 回调保存 compose state，再 flushPreferences）。
- **草稿恢复**：`applySessionSettings(conv)` 在 modelId null check 之前 `inputDraft = TextFieldValue(conv.draftText ?: "")`——无模型也恢复草稿。
- **不再有全局偏好模板**：`workspace.lastModelId` / `workspace.lastModelProviderId` / `workspace.lastAgentId` / `workspace.apiKey.$provider` / `workspace.reasoningLevel.$modelId` 不再 persist/hydrate——`selectModel` / `selectAgent` / `selectApiKey` / `setModelReasoningLevel` 只改内存镜像；启动 `hydrate()` 仅保留首启 first-available 兜底（模型/Agent 列表就绪后限时 3s 填首个可用项）。导航偏好 `workspace.lastProjectId` / `workspace.lastConversationId` 保留（选中态恢复）。
- **不动项**：`effectiveThinkingLevel` 推导链（ReasoningMenu.resolve）不变——`modelReasoningLevels` 兼任"当前会话档位载体"，切换会话时按会话重填；`send`/`rollbackMessage`/`approvePlan` 仍读 appState 全局选择（此时全局已是会话镜像）；`applySnapshot` 的 `!selectionHydrated` 守卫不变（防持久化后快照再发重入 hydrate）。

### 首响应前的输入顺序对齐（2026-11-05）

桌面 `MederiEventAggregator` 与遥控 `ServerAiCore` 首次读取快照后才订阅事件，期间可能错过 `SESSION_UPDATED`。`ConversationStateReducer.applyWithRefresh` 收到尚不存在的响应 ID（MESSAGE_DELTA / TOOL_CALLED / TOOL_RESULT）时，先回查持久化输入，再发布响应状态：只补真实、已消费的用户输入，按落库消息邻接关系定位；不按时间排序，不导入可能领先事件队列的落库响应正文，也不覆盖既有流式块。已有响应后续帧不重复查询；查询失败保留现有事件处理。工作完成后的全量对齐仍保留。

```mermaid
flowchart TD
    E[响应或工具事件] --> Q{响应ID已存在?}
    Q -->|是| A[按ID应用增量]
    Q -->|否| R[回查持久化消息]
    R --> U[只补缺失的已消费用户输入 按持久化邻接定位]
    U --> A
    A --> S[发布快照 用户气泡先于新响应 不产生重复等待占位]
```

### 侧栏会话导航

`AppState.projects` → `SidebarViewModel.recentConversations` 按活动时间倒序取前五条 → 侧栏在项目树上方显示可折叠的最近会话组。点击任一会话行先同步所属项目，再选中会话，由 `WorkspaceViewModel` 观察选中项并切换，浮层抽屉随后收起。顶部「新建会话」清空当前会话选中，进入当前项目的新会话输入态。

## 2. Turn 执行流程图（含错误分类）

```mermaid
flowchart TD
    S["sendMessage(sessionId, request, subagentRole?)"] --> V{"会话状态 == IDLE?"}
    S2["sendMessage统一入口 / steer兼容别名"] --> RQ{"会话 RUNNING<br/>且 activeJobs 活跃?"}
    RQ -- "否" --> S
    RQ -- "是" --> STQ["Core统一接纳并持久化pending输入<br/>安全边界消费完整parts后继续；收尾原子检查"]
    STQ --> RUN
    V -- "否" --> E1["上抛异常(上游包装 MederiException)"]
    V -- "是" --> PREP["组装上下文: Project/PlanStore/Notebook<br/>activePlanContent(计划+spec指针+活跃spec)<br/>activeTodoContent(仅无活跃Plan)"]
    PREP --> SP["系统提示词装配(SystemPrompts profile×section 注册表): build/forSubagent/forAssistantMain 静态骨架 → withSkillsForRole(skills 目录: 工作主代理+executor+researcher, 助理排除; 激活全文: 全员) → withProjectRules(AGENTS.md 全文无上限, 仅工作主代理) → mcpCatalogSuffix(# MCP Servers 目录: 工作角色, 只读不连接) → dynamicSuffix(plan/todo 互斥) + kanbanSuffix(仅工作主代理) + activePlansSuffix(仅工作主代理) + EnvironmentInfoProvider<br/>（动态段永远在静态骨架之后=prefix cache 不变量; composeSystemPrompt 次序: 主代理 计划/todo→看板→活跃计划→MCP 目录→环境, 子代理 看板→活跃计划→环境→MCP 目录→# Active Plan/## Spec 压最末）<br/>注: AGENTS.md/看板/活跃计划仅工作主代理注入; MCP 工具面仅 mcp_catalog/mcp_call 两个固定工具, 连接与 schema 按需加载"]
    SP --> CFG["解析 effectiveModel + effectiveReasoningLevel<br/>回写 sessionStore.updateAgentConfig"]
    CFG --> DF["durable-first: buildUserMessage()<br/>historyStore.append → SESSION_UPDATED → RUNNING"]
    DF --> BG["scope.launch runTurn"]
    BG --> PF{"usedTokens > 可配置阈值（默认 20%）窗口?"}
    PF -- "是" --> COMP["compressOnce(mini agent maxAgentIterations=10, compressOnlyStrategy)<br/>失败不阻塞"]
    PF -- "否" --> BUILD
    COMP --> BUILD["ToolFactory.build → buildTurnAgent"]
    BUILD --> RUN["agent.run(MEDERI_INPUT_PERSISTED)"]
    RUN --> OK{"正常结束?"}
    OK -- "是" --> DONE["IDLE + MESSAGE_COMPLETED(warning?; 有文件变更时携 turnDiffSummary/diffMessageId)<br/>diffTracker.captureSnapshot → diffStore.save → 回填最后一条 assistant 消息 turnDiffSummary"]
    OK -- "异常 e" --> T{"isTransientError(e)<br/>或 RECOVERABLE?"}
    T -- "是" --> IDLE["IDLE + MESSAGE_ERROR(可恢复环境态/限流/网络中断)<br/>(首帧前重试/首帧后防重留痕，保持可继续状态)"]
    T -- "否" --> ERR["ERROR + MESSAGE_ERROR<br/>(ErrorCollector rich payload: 简报/errorId/完整诊断)"]
    DONE & IDLE & ERR --> STOP
    ABORT["abort(id): cancel job → stopAllForSession(级联收割本会话 RUNNING 子代理)<br/>+ cancelAll requester<br/>IDLE + MESSAGE_ERROR(ErrorCollector CANCELLED/WARNING)<br/>(abortAndJoin 同链路, cancelAndJoin 后收割)"] --> STOP["结束"]
```

**事件流消费侧**：`eventBus` → 三路消费：① `MederiAiCore.events()`（进程内）/ `GET /v1/events`（SSE 遥控端）→ 客户端 `SnapshotReducer` 聚合快照；② `launchStreamConsumer` 把 StreamFrame 转 MESSAGE_DELTA——事件发射统一过 `SubagentProgressBatch` 120ms 合并（text/reasoning delta 同 messageId/sessionId/type 合并，响应边界/类型切换/工具事件为屏障：先冲刷 pending 再原样直发，事件顺序保证不变；finally 冲刷尾部——与子代理流同语义，防每帧直发打满下游观察管道，详见 01-core launchStreamConsumer 条目）；③ UI 层特性（SessionTitleService 等）订阅。

### 2.1 统一用户输入与安全边界消费（2026-10）

UI 与 API 只提交 `sendMessage`，不选择排队/立即发送。`steerMessage` 和旧 `/steer` 路由保留为同一入口的兼容别名。

```mermaid
flowchart TD
    U[用户发送文本和附件] --> VM[生成稳定 messageId / 乐观显示]
    VM --> AC[AiCore.sendMessage]
    AC --> C[Core 会话级串行接纳]
    C --> D[按稳定ID持久化 / 重试去重]
    D --> STATE{当前执行状态}
    STATE -->|空闲| START[启动工作]
    STATE -->|工作区待准备| PREP[持久化原消息和待执行配置 / 开始准备]
    PREP -->|READY| START
    PREP -->|失败| RETRY[保留消息 / 等待重试准备操作]
    RETRY -->|重试成功| START
    STATE -->|执行或压缩中| PENDING[完整输入待消费 / pendingSteering]
    STATE -->|等待提问或审批| RESUME[中性结束挂起 / 处理新输入]
    PENDING --> SAFE[工具边界或文本输出后安全点注入]
    SAFE --> NEXT[继续模型调用]
    NEXT --> CHECK{还有输入或待完成子代理?}
    CHECK -->|输入| SAFE
    CHECK -->|子代理| STAGE[确认本轮完整阶段回复 / 保留工作时钟]
    STAGE --> WAIT[等终态唤醒 / 同一工作继续]
    CHECK -->|无且正常完成| FINAL[持久化最终消息标记 / finalMessageId]
    START --> NEXT
    RESUME --> NEXT
    FINAL --> UI[UI显示完整最终正文 / 过程仍折叠]
```

每次模型响应使用稳定消息 ID，`MESSAGE_DELTA` 的 `response_started/response_completed` 与内容增量经同一有序流传输，并携带 `turnId`。实时占位与落库消息保持同一 ID；不再把整个工具循环拼进一个占位消息。

插话在接收时即落库，消费前从 AI 视图排除；当前响应和工具结果原子插入未消费输入之前，保留历史的因果顺序。注入时使用完整 parts（含图片），消费后更新标记。若输入先到、提问/审批后挂起，Core 在挂起事件上自动处理已有输入，不让其悬空。接收确认 `SESSION_UPDATED{inputAccepted=true}` 回查不会清除挂起或未落库响应。UI 仅按 ID 移除对应乐观消息。

待准备工作区的首次发送先发出接收确认事件，随后执行准备。失败保留同一条历史记录和待执行配置，操作状态报告准备错误。桌面与服务端的重试均经 `WorkspaceApiImpl.retryWorkspacePreparation`，成功后在原会话接纳锁内恢复同一条消息。模型开始消费时清除待执行配置，重复重试不会再次调用模型。

过程进入折叠块；Core 正常收尾确认本轮完整回复，含派发子代理后等待的阶段回复。阶段回复与成功派发通知在折叠块外保留；UI 仅在 `subagent` 的 SPAWN/SPAWN_RESEARCHER 工具 Completed 且结果非 `Error:` 时生成固定通知（已启动子 Agent / 概览查看详情 / 可继续与主 AI 对话，不影响子 Agent），不依赖模型输出文字；未完成、失败及 STATUS/STOP 保留在工具过程内。通知是历史派发记录，实时状态由概览展示；只有整项工作结束才写 workCompletedAt。UI 以用户消息切分显示段，同一 turnId 不跨插话气泡合并后续推理。取消、异常和截断不确认最终交付；收尾未消费输入不能静默清掉。历史重开使用持久化标记，不依赖 UI 猜测。

## 3. 事件 → UI 状态机聚合流程

供应商响应 `usage`（Gemini 为 `usageMetadata`）经协议适配器归一到 `ResponseMetaInfo`。主代理和子代理在对话模型步骤或压缩批次发起前写入同一归属会话的请求账本并发送 `LLM_REQUEST_STARTED`；模型 End 上报的用量补到同一请求 ID，并发送 `LLM_REQUEST_COMPLETED`。Core `SessionUsage` 合并账本和未被账本覆盖的旧历史，仅对收到非错误结束响应的步骤计一次。token 与缓存率独立采用有效上报用量，成功响应未上报 token 仍计次，按请求时的供应商、端点、上游模型与推理档位分组，并为输入框选中的模型提供该模型在本会话最近一次主代理对话请求。会话命中率为有效样本的 `Σ缓存读取 / Σ总输入`。应用桥按各请求的 models.dev 目录价计算估价，随桌面快照和 REST 消息页返回。概览切换请求与会话，详情弹窗展示模型用量、估价、命中率样本覆盖及单次命中范围。

```mermaid
flowchart TD
    EB["core eventBus<br/>MutableSharedFlow(replay=0, buffer=256, DROP_OLDEST)"] --> MAP["MederiModelMapper.toCoreEvent"]
    MAP --> CH1["desktop/server: 进程内 Flow"]
    MAP --> CH2["GET /v1/events SSE<br/>(15s 心跳注释帧, Bearer 鉴权)"]
    CH1 & CH2 --> CLIENT["客户端 (commonMain)"]
    CLIENT --> OB["observeConversation(id)"]
    OB --> INIT["初始: buildInitialSnapshot 单一实现构建完整状态机<br/>(getSnapshot/observe 共用: Session+历史Message+todos+subagents hydration;<br/>token 复用已加载消息 + 计划目录单次扫描)"]
    INIT --> LOOP
    LOOP["事件循环"] --> SR["ConversationStateReducer.applyWithRefresh(state, event, refreshPage)"]
    SR --> SW{"event type"}
    SW -- "MESSAGE_DELTA" --> D["在 streaming Assistant 占位消息上<br/>合并 Text/Reasoning 块 / 增量 ToolCall / 新建 File 块 / 复位中断标记"]
    SW -- "MESSAGE_COMPLETED" --> C1["先发完成状态，回填 turnDiffSummary 变更摘要"]
    C1 --> C2["refreshPage() 回查 listMessagesPage<br/>(token统计/contextUsedTokens 对齐落库) → 发第二个状态"]
    SW -- "MESSAGE_ERROR" --> ER["写 errorMessage/errorId/errorDiagnostic,<br/>回查后发最终状态(status=Error)"]
    SW -- "TOOL_CALLED/RESULT" --> TO["按 toolCallId 精确匹配更新 ToolCall block"]
    SW -- "QUESTION_*/PLAN_APPROVAL_*" --> PE["写/清 pendingQuestion / pendingPlanApproval"]
    SW -- "TODO_UPDATED" --> TD["解码 payload.todos 整体替换(失败丢弃事件)"]
    SW -- "SUBAGENT_*" --> SA["增量维护 state.subagents (生命周期/动态/流式输出/耗时统计)"]
    SW -- "BROWSER_TASK_*" --> BA["维护 state.browserAutomation (STARTED 记录 taskId 并设置 activeDockPanel=BROWSER; 终态一律关闭面板(isPanelOpen=false、activeDockPanel=null)并清空 taskId; STEP/终态复位 liveReasoning/liveText)"]
     SW -- "BROWSER_TASK_REASONING_DELTA" --> BRD["聚合 liveReasoning/liveText (kind=reasoning|text; 2026-10 decide 流式)"]
    SW -- "STATUS RETRY_FINISHED" --> RC["首帧恢复/请求退出清statusHint，收起状态条<br/>下一次请求重试从1计数"]
    SW -- "STATUS RETRYING" --> ST["statusHint='attempt/?|serverMsg|retryAt'(serverMsg=供应商真实报错; retryAt=delayMs+当前时间)<br/>UI 仅重试显示第X次/倒计时/原因，无次数上限"]
    SW -- "SESSION_UPDATED" --> SU["status=Working, 清旧 errorMessage<br/>+ refreshPage 即时回查 listMessagesPage(新 turn 用户消息立即可见)"]
    SW -- "SESSION_UPDATED(inputAccepted=true)" --> SIG["输入接收/消费确认回查<br/>保留挂起交互与未落库实时响应"]
    D & C2 & ER & TO & PE & TD & SA & BA & ST & SU --> UI["WorkspaceViewModel.conversationState<br/>→ chatItems(derivedStateOf 展平渲染)"]
```

**桥层线程边界（2026-11，AGENTS.md §5 固化为规则）**：`MederiAiCore.observeConversation` 返回流尾接 `flowOn(Dispatchers.IO)`、`getSnapshot` 包 `withContext(Dispatchers.IO)`、`ServerAiCore.observeConversation` 尾接 `flowOn(Dispatchers.Default)`（commonMain 无 IO）——首帧构建、事件归约与 refreshPage 全量映射全部离开 UI 线程；emit 顺序与订阅时序不变，`applySnapshot` 写 Compose 状态仍在 Main。观察流失败由 `WorkspaceViewModel.ensureObserving` 的 `retryWhen` 指数退避（1s 起倍增、封顶 30s、无限重试；CancellationException 透传）自动恢复，失败不再删除状态机池缓存条目（「切走再切回才显示」的载体消除）。

**`contextUsedTokens` 口径（与自动压缩同源）**：refreshPage 回查落库的 `contextUsedTokens` 现走 `SessionManager.contextUsedTokens`（→ `aiViewContextUsedTokens`），口径 = AI 视图窗口（首条 SUMMARY 走估算、否则最近一条 Assistant inputTokens 真值）——故手动压缩结尾的 MESSAGE_COMPLETED 触发 refreshPage 时，界面当场拿到压缩后的小值，不再滞后一轮。

**BROWSER_TASK_* 与 SUBAGENT_* 全量收敛（2026-10）**：`SUBAGENT_*` 与 `BROWSER_TASK_*` 全量收敛入 `ConversationStateReducer` 驱动 `ConversationState` 更新，彻底废除了 ViewModel 内部的旁路协程和私有缓存 Map；会话切换直接从状态机池（`sessionCache.conversationStates`）恢复，各会话的子代理列表、Dock 展开状态、浏览器自动化流程天然隔离且绝不丢失。

## 4. 通用协作与软件 Plan Loop

```mermaid
flowchart TD
    U["用户请求"] --> R["核实目标与事实，用证据解释原因或需求缺口<br/>必要时实验检验假设，方案与验证对应产生问题的机制"]
    R --> Q{"需要执行修改或操作?"}
    Q -- "否" --> ANSWER["交付分析/回答"]
    Q -- "是" --> DISCUSS["讨论具体方案与验收；ask_user 确认实质决策<br/>已有确认不重复问；Mermaid 按需辅助"]
    DISCUSS --> KIND{"复杂且软件本身是交付物?"}
    KIND -- "否" --> GENERAL["执行已确认方案，可用 Todo<br/>研究/浏览器/Office 再复杂也不进现有 Plan<br/>临时脚本不改变此边界"]
    GENERAL --> CHECK["验证原始失败或预期结果及相关行为并交付"]
    KIND -- "是" --> PLAN["write_plan：已确认方案，无开放问题"]
    PLAN --> APPROVAL["APPROVAL 用户批准 / AUTONOMOUS 自动批准"]
    APPROVAL --> SPEC["generate_spec：实际代码、约束、适用构建检查<br/>派发前自检路径/签名、前序结果、调用点、边界与行为验收"]
    SPEC --> CHOOSE{"按总效率/成本/上下文后续价值选择"}
    CHOOSE -- "直接" --> DIRECT["主代理执行"]
    CHOOSE -- "可选委派" --> SPAWN["独立 specs 先保存，再并行 SPAWN<br/>下一响应为无工具阶段交付，等待自动唤醒"]
    SPAWN --> SUB["Executor 核对引用源码，按存储 spec 执行<br/>事实冲突或无法解决原问题则上报，禁止照错执行<br/>报告落盘，摘要+路径回传"]
    SUB --> WAKE["终态 eventBus 事件，全部完成后批量唤醒"]
    DIRECT --> VER["verify_subtask：无条件执行 checkCommand<br/>stdout JSON 按 caseId 给标量，逐 case 比对机器 case<br/>存量全 MANUAL 直接收口 COMPLETED（人工验收归看板）；legacy 无 cases 拒验"]
    WAKE --> VER
    VER --> MACHINE{"机器放行机器 case?"}
    MACHINE -- "否：声明 PASS 被拒" --> FAILNODE["落 FAIL + 逐 case 预期/实测摆桌重判"]
    FAILNODE --> RESULT
    MACHINE -- "是但模型坚持非 PASS" --> MIS["记非 PASS + machineMismatch（异常态须告知用户）"]
    MIS --> RESULT
    MACHINE -- "PASS / legacy 收口" --> RESULT
    RESULT{"先核实现，再核计划"}
    RESULT -- "IMPLEMENTATION" --> REMEDY["修实现后按原 cases 重试<br/>converge_plan 追加补救子任务（契约/legacy 均开放）"]
    RESULT -- "PLAN" --> AMEND["提交新版计划并重新批准"]
    REMEDY --> SPEC
    AMEND --> PLAN
    RESULT -- "内部不可满足" --> ASK["ask_user 决定冲突意图"]
    ASK --> AMEND
    RESULT -- "PASS" --> NEXT{"全部子任务通过?"}
    NEXT -- "否" --> SPEC
    NEXT -- "是" --> ARCH["验收证据报告 + 归档 + 自足交付"]

```

证据与因果推理是三个 turn 角色共享的提示词引导，同样适用于无 Plan 路径；不规定调查次数/工作量阈值或固定替代解释数量。Spec 派发前自检由父代理完成，基于真实来源和前序实际交付，不把猜测下发成事实。这些提示词不新增审批或执行门禁。主代理静态提示词不按浏览器可用性分支，能力由工具注册声明。

**并行执行（2026-09，2026-09-14 异步化，2026-09 并发上限硬门禁）**：工具执行节点 `nodeExecuteTools(parallel=true)`——同一条消息的多个工具调用并行执行；**子代理单会话并发受限**（设置页可配，默认 2，见下述并发门禁），同父会话内 EXECUTOR 与 RESEARCHER 同池计数，达到上限时 spawn 工具返回指导文案让模型结束 turn 等待唤醒；浏览器任务不经 SubagentManager，天然排除在外。约束：`write_plan` 单独发；`write_plan` 支持同 ID 修订路径：planId 非空时修订已有非终态计划（不新建，必填 revisionSummary，空字段保留原值；正文实质变化 version+1 → PENDING_APPROVAL 并落时间戳修订档）；**禁止同消息混发 generate_spec 与 subagent(SPAWN)**（并行无序，spawn 可能读到未写入的 spec）；同文件并发写已由 `FileWriteRegistry` 代码级硬拒绝（write_file/edit_file try-lock，占用即 Error，AI 下轮重试），不得重复执行同一命令仍靠 AI 自律。plan 状态写入一律走 `PlanStore.updatePlan`（原子读改写），防止并行 subagent(SPAWN)/generate_spec/verify 互相覆盖。**子代理异步化（2026-09-14）+ 主动上报（2026-09-25）**：子代理统一为单一 `subagent` 工具 action 分流（SPAWN/SPAWN_RESEARCHER/STATUS/STOP，原 6 个独立工具封装合并；`agent_status`/`stop_agent` 工具类保留但不向 AI 注册）。`subagent(SPAWN)` 支持 planId 可选：有 planId 走计划流程（spec 硬校验+IN_PROGRESS），无 planId 走 ad-hoc 路径（task+briefing 直接派 executor，跳过 spec/IN_PROGRESS）。派工异步（立即返回 agentId，后台协程跑子代理），父代理 turn 不再被阻塞，可继续对话；子代理终态经主 eventBus 发 `SUBAGENT_COMPLETED/ERROR/STOPPED` 事件（NonCancellable emit），父 TurnExecutor 订阅后 `handleSubagentTerminalEvent` 合成 `<event_message>` 入 `pendingEventMessages` 队列，父 turn 空闲时 `dispatchPendingEventMessages` 批量合并成一条内部消息自动唤起新 turn（同会话多个完成合并成一次 turn；竞态（父会话正忙）时放回队列等 turn 收尾 finally 冲刷；abortAndJoin 清空该会话队列）。agent 丢失/归档（不在内存表）时 `subagent(STATUS)` 返回 NOT_FOUND + `AgentRecoveryInfo`（retired 记录：末次状态/result/报告路径/touchedFiles 部分认知），父代理据此判断已改动文件（与 targetFiles 比对查越界）再决定重跑或接受部分成果。`wait_agent` 枚举值已删，父代理不再阻塞拉取。**轮询拦截 + 返回值增强 + 冲刷延后（2026-10）**：`subagent(STATUS)` 先查 `SubagentManager.runningCountForSession(parentSessionId)`——本会话仍有 RUNNING 子代理时返回合成引导文案（"Subagents are still running. Do NOT poll — end your turn now..."）而非实际状态，杜绝父代理 STATUS 轮询；`SPAWN/SPAWN_RESEARCHER` 成功返回在 JSON 后追加 `\nSubagent dispatched. N subagent(s) running. End your turn... Do NOT call subagent(STATUS) to poll.`（N = 派工后的 runningCount，含刚派出的这个；Error 原样透传）；`dispatchPendingEventMessages` 冲刷前查 runningCount>0 则延后派发（不加定时器/轮询——最后一个子代理终态事件触发再次冲刷，此时 runningCount=0 才真正唤醒），使同会话多个并发子代理完成只唤醒父代理一次、父代理拿到的是一次性聚合结果。**diff 合并子代理改动（2026-09-23；2026-12 修复跨轮丢失/累计）**：主 turn 按会话复用当前工作轮次的 `TurnDiffTracker`（`turnDiffTrackers`，跨断流续写与子代理唤醒续跑累计全部编辑/写入补丁改动），runTurn 开头 `ParentDiffRegistry.register`；tracker 不在单次 runTurn finally 注销，而是随工作轮次真正结束（无待续子代理的交付 / 中止 / 异常收尾）才 `clearTurnDiffTracking` 注销。子代理 turn 结束时把文件改动经 `onTurnDiff` 回调 + `ParentDiffRegistry.mergeInto` 合并进父 turn tracker（`mergeChanges` 规范化路径）；父 tracker 当下缺席（如后台子代理在父 turn 收尾后才完成）时 `mergeInto` 把改动暂存到父会话待合并队列，下次父 tracker register 时按工作区校验并补并进来——修复"turn 改动摘要不含子代理改动 / 经常没有 Diff"。子代理自身 diff 仍独立落库（其临时 InMemory store），合并只影响父 turn 的 TurnDiff 聚合。**walkthrough 自动生成（2026-09-23）**：计划全部子任务 COMPLETED 时，`PlanStore.writeWalkthrough(plan)` 自动装配 walkthrough 文档写至 `plans/{planId}/walkthrough.md`（archive 时随整个计划目录移到 `plans-done/{planId}/walkthrough.md`，内容由 `buildWalkthrough` 聚合 plan/subtask/spec/cases 逐 case 判定（预期/实测/判定/参照来源）/baselines/changes，legacy 子任务保留原 verification 段；`verify_subtask` 全 PASS 文案亦指向该路径）。

**Plan 审批时序（APPROVAL 模式）**：

```mermaid
sequenceDiagram
    autonumber
    participant M as 主代理(工具协程)
    participant PAR as PlanApprovalRequester
    participant EB as eventBus
    participant UI as WorkspaceViewModel(SnapshotReducer)
    participant TE as TurnExecutor
    participant PS as PlanStore(projects/<projectId>/plans/)

    M->>PS: submitDraft 同 ID 保存草案/修订档（version+1 → PENDING_APPROVAL）
    M->>PAR: request(planId, planPath, title, summary, subtaskCount, subtasksJson=encodeSubtasksWire(...), version=plan.version)
    PAR->>PAR: 取消当前 pending(superseded)
    PAR->>EB: PLAN_APPROVAL_REQUESTED(payload 携 version；不携 planContent，UI 按需 getPlanDocument)
    EB-->>UI: SnapshotReducer → pendingPlanApproval + planApprovals
    UI->>TE: resolvePlanApproval(convId, planId, approved)
    TE->>PAR: resolve(planId, approved)
    opt 用户批准
        PAR->>PS: 按 planId approveDraft（校验草案状态与 plan.json 一致），同 ID 原地激活
        PS-->>PAR: 返回已持久化的批准结果
    end
    PAR->>EB: PLAN_APPROVAL_RESOLVED(payload 携 version)
    EB-->>UI: 清 pendingPlanApproval, 对应项 status=APPROVED/REJECTED
    PAR-->>M: PlanApprovalResult(approved, superseded=false)
    alt approved=true
        M->>M: notebook.append → 继续生成 spec/spawn
    else approved=false
        M->>M: 向用户说明, 不执行计划
    end
```

**等待解除的终态闭环（2026-12-12 ST0）**：`resolve` 中批准提交失败（草案在请求后被并发改写）也发 `PLAN_APPROVAL_RESOLVED(approved=false, version=请求版本)`，并以 `PlanApprovalResult(failed=true)` 唤醒工具重读当前版本；提问与审批的 `cancelAll`（abort/回滚/turn 结束）同样先发 `QUESTION_RESOLVED` / `PLAN_APPROVAL_RESOLVED` 再完成等待 Deferred（rejected/superseded），不留悬空 UI 卡片。

**跨 turn / 重启后批准（"批准与 turn 解耦"）**（2026-09）：
上面是同 turn 批准——requester（内存 CompletableDeferred）存活，`resolvePlanApproval` 直接唤醒挂起的 write_plan，AI 同 turn 执行。
**批准请求只在 PENDING_APPROVAL 时发出（2026-12-12）**：write_plan（create/update）与 converge_plan 均先判计划状态再 `requestApproval`。AUTONOMOUS 修订由 `submitDraft` 直批 APPROVED，工具立即返回自动批准提示、不发 `PLAN_APPROVAL_REQUESTED`——此前后者无条件请求批准，而 `approveDraft` 只接受 PENDING_APPROVAL 草案，请求永远无法 resolve，工具协程永久挂起、会话卡「等待执行」（事故 sess_c30c9591）。
翻历史 / 进程重启后 requester 已消亡，无法唤醒任何挂起协程，走**跨 turn 分支**（`TurnExecutor.resolvePlanApproval`）：
1. 审批仅批准技术方案，不修改会话模型与配置；2026-12-12 用户拍板：跨 turn 拒绝（approved=false）也闭环——待批计划置 VOIDED（原地写 plan.json，版本与修订档语义不变）、发 `PLAN_PROGRESS(action=voided)` 与 `PLAN_APPROVAL_RESOLVED(approved=false, version=...)` 终态事件、不启动新 turn；VOIDED 后水合不再映射 PENDING_APPROVAL，审批卡不重建，重复拒绝返回 false；
2. 从 PlanStore 按 planId `load` 并校验：会话匹配、非终态、PENDING_APPROVAL——不满足则跳过（作废/已完成/他会话计划不可批）；
3. 持有与普通输入共用的会话输入锁，确认该会话可启动新轮次，再按 planId `approveDraft`（校验草案状态与 plan.json 一致）原地批准落盘并发出 `PLAN_APPROVAL_RESOLVED(version=...)`；
4. 以一条 **UI 隐藏内部消息**（`hiddenFromUi=true`，`MederiModelMapper` 清空渲染块且 `ChatItemsBuilder` 不渲染气泡 → 用户不可见、AI 可见）经 `sendMessageInternal` 启动新执行 turn。该 job 捕获同一输入锁，用于正常及失败收尾。AI 读到 Active Plan 已是 APPROVED 后自行走 generate_spec → spawn → verify。

**重启/翻历史恢复待批准卡片**：`MederiAiCore.initialPlanHydration()`（buildInitialSnapshot 单一实现，getSnapshot 与 observe 共用；计划目录单次扫描同时产出 pending 与全量列表）将该会话最新 PENDING_APPROVAL 草案（同 ID 修订后的版本）映射为 `"PENDING"` 并填入 `pendingPlanApproval`，`version` 来自 plan.json。修订沿用同一 planId 原地覆盖（`version` 来自 plan.json，每次实质修订 +1，修订档按 `YYYY-MM-DD-HHmm.md` 落同目录）；APPROVAL 模式仍需用户重批，AUTONOMOUS 自动批准后以 APPROVED 落盘并进入全量计划列表。
职能边界：core **只把计划状态作为数据给 UI**，不判定卡片必须在对话内/外——UI 层自决渲染位置。

**项目级计划面板读取链（ST4）**：`ArWorkspaceViewModel` 以有效项目 ID（本地选择 > 上次项目 > 列表首项）驱动 `ArCoreRepository.observeProjectPlans(projectId)`，仓库直通 `AiCore.observeProjectPlans`（首帧 + PLAN_PROGRESS / PLAN_APPROVAL_REQUESTED / PLAN_APPROVAL_RESOLVED 事件整表重拉）；桌面桥经 `MederiPaths.projectPlansRoot(projectId)` + `PlanStore.listBySession` 聚合该项目各会话的活跃 / `plans-done` / `plans-voided` 计划，状态取 `PlanStatus.name` 原值、版本取 `Plan.version`、时间取 plan.json 最后修改；遥控端走 `GET /v1/projects/{projectId}/plans/stream` 的 SSE。VM 侧该读取流统一经 `guardedRead`（上游异常 → Toast + 退避重订阅），切项目即按新 projectId 重拉；`ArProjectPane`「执行中的计划」只列 `PENDING_APPROVAL` / `APPROVED` / `IN_PROGRESS`，卡片展示标题 / `vN` / 诚实状态 / 摘要，可展开显示「已完成 X/Y」与按子任务状态着色的行，随事件重拉实时刷新，终态 / 作废计划与空态均明示。会话概览不再渲染计划手风琴（对话内审批卡与 `planApprovals` 投影不变）。

修订预览只在用户打开计划时从同一 planId 目录读取 `YYYY-MM-DD-HHmm.md` 修订档，拼成只读「修订历史」Markdown 页尾（磁盘 `plan.md` 仍为唯一正文）。AI 每轮从会话生效版获得状态与 `plan.md` 路径。同轮批准时工具结果返回同一计划的新版本路径，跨轮批准时新轮次重新选取生效版。

**问与计划挂起时用户直接回复**（三条硬规则之一）：`sendMessageInternal` 检测到 pending 时先 `injectNeutralPlanToolResult`（补写中性 ToolResult 落库，非批准/非拒绝）再 abort 旧 turn——计划保持 PENDING_APPROVAL，AI 响应新消息，绝不反问"为什么"。计划无"拒绝"态，只有批准/作废/被无视三态。

### 4.1 子代理生命周期与事件流（spawn → 终态）

UI 提示与主对话可交互性分离：成功派发后在对话折叠块外保留固定派发记录（提示概览详情与可继续聊天）；输入框上方不再重复显示子 Agent 运行横条。概览整块子 Agent 手风琴（含折叠行头）在有 RUNNING 子代理时呼吸描边，终态自动停止；该运行标记不表示主 AI 当前轮次正在执行。Workspace 标题栏 Grid 按钮与窗口 X 共用 OverviewWindowState.visible，仅切换显示/隐藏（无最小化胶囊），隐藏保留展开项，重新显示恢复；显隐偏好写设备本地 preferences.json。

2026-10-29首批表现调整只改变展示层：助手诊断在本地按需展开、消息/文档/终态通知减重；输入仍走原send/submit回调；概览标题固定、内容限高滚动，按同一展开状态驱动箭头与内容；运行由整栏统一呼吸而非文字闪动表达。关闭/显隐/滚动不调用停止，任务、接续和交付状态流未变化。


```mermaid
sequenceDiagram
    autonumber
    participant M as 主代理(subagent 工具)
    participant SS as SessionStore
    participant SM as SubagentManager
    participant SR as SubagentRunnerImpl
    participant EB as eventBus(主)
    participant TE as TurnExecutor(父)

    M->>SS: get(parentSession) — 动态读模型<br/>(session.aiModel ?: 构造捕获的 turn 模型)
    M->>SM: spawn(task, briefing, spec, aiModel, reasoningLevel, ...)
    SM->>SM: agents[agentId] 占位注册 RUNNING<br/>后台协程跑子代理, 不阻塞调用方
    SM->>EB: SUBAGENT_STARTED(agentId, role, modelId, modelName, reasoningLevel, task, briefing?)
    Note over EB: sessionId=父会话；UI SubagentTracker 聚合进<br/>SubagentState 缓存(每个子代理一个 MVVM 对象)
    SM-->>M: 返回 agentId（立即，不阻塞父 turn）
    M->>M: END TURN（父代理结束 turn，期间可自由对话）
    SM->>SR: 后台协程 run(内存 store + 独立 TurnExecutor, 挂载 onProgress)
    loop 流式执行
        SR->>SM: onProgress(MederiEvent)（120ms 仅同类同响应增量聚合，边界先冲刷）
        SM->>EB: SUBAGENT_PROGRESS(agentId, role, eventJson, sequence)
        Note over EB: UI 实时蹦字视窗 + 最新一句话(现场死因)
    end
    alt 正常完成/出错/停止
        SR-->>SM: 汇报全文（executor 报告落盘 {planId}/reports/NN-executor.md）
        SM->>EB: SUBAGENT_COMPLETED / ERROR / STOPPED(agentId/role/status/result/reportPath/planId/subtaskIndex/completedAt)<br/>(NonCancellable emit, sessionId=父会话)
        Note over SM: finally 同步写 retired[agentId]=AgentRecoveryInfo<br/>(agent 丢失/归档后 STATUS 仍能返回部分认知)
    else agent 丢失/归档(不在内存表)
        M->>SM: subagent(STATUS, agentId) → NOT_FOUND + recovery<br/>(AgentRecoveryInfo: 末次状态/result/报告路径/touchedFiles 部分认知)
    end
    EB->>TE: SUBAGENT_* 终态事件 → handleSubagentTerminalEvent<br/>组 <event_message> (type/agentId/status/ReportPath/Summary + 批判性核验Note)
    TE->>TE: pendingEventMessages 入队(按父会话分组)<br/>父 turn 空闲 → dispatchPendingEventMessages 批量合并成一条内部消息<br/>→ sendMessageInternal 唤起新 turn（同会话多通知合并成一次 turn）
    Note over TE: 竞态：唤起时父会话正忙 → 放回队列，等 turn 收尾 finally 再冲刷<br/>abortAndJoin → 清空该会话队列
```

**abort 级联收割**：用户点"停止"（abort/abortAndJoin）→ cancel 父 turn job → `stopAllForSession(parentSessionId)` 杀本会话全部 RUNNING 子代理——子代理挂全局 scope 不随父 turn 取消而亡，不收割即孤儿（旧模型继续写文件，与"继续"后重 spawn 的新代理并发写同一批 targetFiles）。注册时已经持有可取消的 job，首次调度前收到取消也会发 `SUBAGENT_STOPPED`，且不进入 runner。plan 子任务保持 IN_PROGRESS（"继续"后重 spawn 是干净路径）。

**子代理汇报取数链（2026-09）**：全量报告可随时拉取——`AiCore.getSubagentReport(agentId)` → `SessionManager.getSubagentReport` → `SubagentManager.getReport`：磁盘读报告全文（`{planId}/reports/NN-executor.md` / `research.md`），文件缺失时回退内存 result 或 `AgentRecoveryInfo`（retired）记录；遥控端对应路由 `GET /v1/subagents/{agentId}/report`。`<event_message>` 唤醒消息的 UI 通道：对话流内由 `EventMessageCard`（系统事件卡）渲染——读落盘报告全文/摘要展示，**非**仅 SubagentTracker 卡片。

**子代理状态机水合与全量收敛（2026-10 新增）**：getSnapshot 从 SubagentManager.agents 内存表读出该会话全部子代理（listForSession → 按 parentSessionId 过滤 + startedAt 排序），映射成 contract SubagentState 放入 `ConversationState.subagents`。UI 端废除散落的 `subagentStates` 私有 Map 与独立协程监听，改由 `ConversationStateReducer` 统一消费增量事件并直接写进 `state.subagents`。切换会话直接从状态机池（`sessionCache.conversationStates`）恢复，彻底根治切换会话丢失子代理或状态错位的问题。

## 5. 上下文压缩流程（自动 + 手动）与并发互斥保护

```mermaid
flowchart TD
    A["触发1: runTurn 前 preflight<br/>aiViewContextUsedTokens > 可配置阈值（默认 20%）窗口(与 UI 同源)"]
    B["触发2: graphStrategy 节点内<br/>isHistoryTooBig(prompt) > 可配置阈值（默认 20%）"]
    C["触发3: 用户手动 compressHistory()"]
    A --> P1["preflight 压缩: compressOnce(keepLastMessages=null)<br/>失败/超限直接阻断本轮(抛错走 MESSAGE_ERROR, 不带超限上下文继续对话)"]
    B --> D["MederiCompressionStrategy.compress(llmSession, memory)<br/>(图策略内 nodeCompressHistory 直连 nodeSendToolResult, 保证工具结果与引导不丢失)"]
    C --> P["手动压缩预检(在翻状态机之前)<br/>window = HistoryStoreChatHistoryProvider.aiViewWindow(...)<br/>→ KoogMessageMapper.toKoogMessages(includeImages=model.supportsImages)<br/>→ manualCompactionSkipReason(koogWindow, model.contextWindow)<br/>(手动模式: keepLastMessages 条数切分 + 16k 绝对门槛)"]
    P --> S{"skipReason != null?"}
    S -- "否(值得压)" --> P2["compressOnce(keepLastMessages=3)"]
    P1 & P2 --> D
    S -- "是 low_tokens / too_few" --> X["emit STATUS{scope=compaction, code=SKIPPED, reason} 后直接 return<br/>不翻 RUNNING、不发 SESSION_UPDATED / MESSAGE_COMPLETED → UI 无闪屏"]
    X -. 裸事件旁路.-> U["WorkspaceViewModel.init 收集器(仿 BROWSER_TASK_STARTED, 不经快照)<br/>filter: STATUS && payload.scope==compaction && sessionId==当前会话<br/>→ 清 sessionCache.turnStartByConv 锚点(StatusBar 计时不留'已耗时 0')<br/>→ trySend(UiEffect.ShowCompactionNotice(code, reason))"]
    U -.-> V["MainScreen effects.collect → 本地 compactionNotice 状态 → 模态<br/>文案 composeResources: compaction_skipped_title +<br/>compaction_skipped_low_tokens / _too_few(values/ 与 values-en/ 双份)"]
    D --> D0{"先按同一 recentKeepRatio 规划<br/>olderBatches 为空或旧消息少于 2 条?"}
    D0 -- 是 --> N["静默 no-op: 不发 RUNNING/IDLE<br/>不触发 onCompactionStart/onCompactionEnd"]
    D0 -- 否 --> D1["STATUS{scope=compaction, code=RUNNING} + 加入 compactingSessions 互斥保护<br/>(onCompactionStart / compressOnce 登记; 拦截新消息/事件唤醒/AutoContinue, 引导消息入队暂存)"]
    D1 --> E["压缩源 = llmSession.prompt.messages<br/>CompressionPlanner(自动模式): 保留段≤窗口×min(30%, 阈值/2, 4%)（默认 4%，压缩后总占用低于 5%） / 旧消息按窗口×0.5 分批 / 单条超窗口×0.9 head-trim<br/>CompressionPlanner(手动模式 keepLastMessages): 保留段 = 最后 3 条消息原文, 其余全部旧消息压成 TLDR"]
    E --> F["逐批 requestLLMStreaming(toolChoice=null) 生成小结 → combineBatchSummaries 合并为单条 TLDR:(五节)<br/>(流式——与主 turn 统一走 executeStreaming，复用 SSE 空闲超时；非流式无超时保护，慢模型上被代理/网关超时杀连接)"]
    F --> G["新历史 = system + TLDR:... + recent<br/>(head-trim 仅影响 AI 视图, HistoryStore 全量不删)"]
    G --> H1["STATUS{scope=compaction, code=IDLE} + 移出 compactingSessions 互斥保护<br/>(try-finally 兜底: 正常/异常一律发; 规划后空转早退不发, 并触发冲刷积压的事件消息)"]
    H1 --> H["ChatMemory 回写 store → HistoryStoreChatHistoryProvider.reconcile<br/>检测首条 TLDR 未落库 → TLDR 之后的保留段与库尾指纹对齐(用 id 过滤前的全量 incoming)<br/>→ SUMMARY 插在保留段起点(压缩点)之前, 不删任何已有消息"]
    H --> I["效果: message_history 全量保留(UI 可见/回滚可用)<br/>aiViewWindow = SUMMARY + 保留段原文 + 之后新消息 → AI 视图变小"]
```

**压缩后缺少用户输入的续跑（主、子代理共用）**：普通模型请求若以 `TLDR:` 摘要开头，且当前 Prompt 没有普通用户内容（工具结果不计），对话策略仅在本次请求中于摘要前插入一条 `user` 续跑指令，要求结合摘要和工具结果继续当前任务。工具调用与结果顺序保持完整。Koog 捕获请求 Prompt 后立即恢复原 Prompt，ChatMemory 和 UI 都不会收到这条合成消息。后续请求按同一条件判断，已有用户输入时直接使用原 Prompt。摘要请求及空闲会话的手动压缩不触发续跑。

**压缩互斥与暂停保护（2026-10，防止压缩被打断或空转重入）**：
- **`compactingSessions` 排他集合**：`TurnExecutor` 维护 `compactingSessions` 集合。在 `compressOnce` 全程以及 `MederiCompressionStrategy` 执行图策略内联压缩（`onCompactionStart` / `onCompactionEnd`）期间，当前会话处于压缩保护状态；
- **全链路互斥保护**：
  1. `sendMessageInternal`：若会话在 `compactingSessions` 中，直接拒绝并提示等待压缩完成；
  2. `steerMessage`：用户插话在压缩期间直接进入 `pendingSteerings` 等待队列，不打断压缩，待压缩完成进入下一个工具边界时消费；
  3. `dispatchPendingEventMessages`：子代理/后台任务终态事件在压缩期间暂缓唤醒，压缩 finally 移出 `compactingSessions` 时自动冲刷唤醒；
  4. `WorkspaceViewModel.checkAndTriggerAutoContinue`：流式断流续跑检测到 `isCompacting` 时直接 return，严禁并发打断压缩；
- **预检压缩阻断（废除过度兜底）**：`preflightCompressionIfNeeded` 在上下文 > 可配置阈值（默认 20%）触发时执行 `compressOnce(keepLastMessages = null)`（自动走 token 预算规划）。若压缩失败或压缩后上下文仍超过模型窗口硬上限，**直接抛出异常阻断本轮**，由 `runTurn` 统一发射 `MESSAGE_ERROR` 并置会话 `IDLE`，严禁带着超限上下文盲目向 LLM 发送请求；
- **图策略直连**：`mederiSingleRunStrategyWithCompression` 中，`nodeCompressHistory` 直接连接 `nodeSendToolResult`，消除旧的 `nodeSendCompressedHistory` 丢失工具结果回传、持久化与引导注入的缺陷。

**手动压缩预检（2026-09，"无需压缩"提醒，触发3 专属）**：手动 `compressHistory` 在**翻状态机之前**先用 `manualCompactionSkipReason(aiViewWindow → KoogMessages, model.contextWindow)` 预检，判定口径为：
- a. `aiViewWindow` 估算总 tokens 低于 **16k 绝对门槛** → `low_tokens`（手动是"按需一次压到位"，不跟随窗口大小浮动）；
- b. 按 `keepLastMessages=3` 条数切分后 `olderBatches` 为空 → `low_tokens`；旧消息总条数 < 2 → `too_few`；
- 与 `MederiCompressionStrategy`（`keepLastMessages` 模式）共用 `planCompression` 同一口径——手动与自动的"切分/保留"逻辑同源，**但手动不再与自动共用窗口×30% 保留预算**（手动只受 16k 绝对门槛约束）；
- **自动路径仍为窗口相对口径**（可配置阈值（默认 20%）触发 preflight / 自动保留段 ≤ 窗口×min(30%, 阈值/2, 4%)，默认 4% 使压缩后总占用低于窗口 5%），不受手动改动影响。

窗口取 `HistoryStoreChatHistoryProvider.aiViewWindow`（即"最后一条 SUMMARY 及其后"，与实际压缩所见一致），图片按当前模型 `supportsImages` 能力剔除。

**工具调用与压缩边界**：按工具调用 ID 与工具名配对，保留段和旧消息分批都不能切开完整调用与结果；超硬上限的组合整体从摘要请求中去除。轮内压缩先于结果入 prompt，尚待追加结果的调用留在保留段。摘要标记优先按首条保留消息的 ID 定位原始历史位置，回放投影省略的工具记录仍留在原始历史。

**SUMMARY 插入位置与 AI 视图（2026-10 修复）**：压缩回写时 SUMMARY 标记插在**保留段（recent）起点之前**——库里顺序为 `...被压掉的旧消息 | SUMMARY | 保留段原文 | 之后新消息`，AI 视图 = SUMMARY + 保留段 + 新消息，模型既看到摘要又看到压缩点前保留的最后几句原文。对齐必须用 **id 过滤前的完整 incoming**：Koog ChatMemory 在 strategy 完成时把压缩后的历史 `[TLDR, recent...]` 整体交给 store，recent 携带与库中一致的 id，若先按 id 过滤（`existingIds`）再对齐，recent 会被全部剔除、k 恒为 0，SUMMARY 会追加到历史末尾、保留段退出 AI 视图（压缩后模型只看到摘要、看不到保留原文——历史上该 bug 真实存在，修复 + 回归测试见 `CompressionSummaryPositionTest`）。

- **命中空转**（`low_tokens` / `too_few`）：只发一条机器码事实 `STATUS{scope=compaction, code=SKIPPED, reason}` 后直接 `return`——**不翻 RUNNING、不发 SESSION_UPDATED / MESSAGE_COMPLETED**，UI 完全不闪屏（老行为会 Working→Idle 闪一下再说明失败）；
- **未命中**：照旧 `compressOnce` 全流程（session RUNNING → compressOnce → IDLE）——`MederiCompressionStrategy.compress` 先按实际压缩所用比例规划；只有 olderBatches 非空且旧消息 ≥ 2 条才触发 `onCompactionStart` 并发 `STATUS{scope=compaction, code=RUNNING}`，异常由 try-finally 发 `code=IDLE`；空转跳过不发 RUNNING/IDLE，也不调用 onCompactionStart/End（三种触发的手动/自动构造均注入 eventBus+sessionId）；结尾 `MESSAGE_COMPLETED` 触发的 `refreshPage` 取到的 `contextUsedTokens` 即为压缩后窗口口径（`aiViewContextUsedTokens`），概览「上下文占用」当场下降，不用等下一轮回复。

**快照直读 + 裸事件旁路并存**：`ConversationStateReducer` 现在对 `STATUS{scope=compaction, code=RUNNING/IDLE/SKIPPED}` 只写 `ConversationState.compactionRunning`（`RUNNING→true`、`IDLE→false` 且同时清 `awaitingModelResponse`、`SKIPPED→false`），不碰会话状态机与 statusHint —— ArUI 与遥控端经快照直接消费；旧 UI 的裸事件旁路（`WorkspaceViewModel` 本地 `isCompacting` / SKIPPED 模态）仍保留，两套消费互不影响。UI 侧走**裸事件旁路**（core 只发事实，不认识模态）：`WorkspaceViewModel.init` 里仿 `BROWSER_TASK_STARTED` 的收集器直接订阅 `aiCore.events()`，按 `type==STATUS && payload["scope"]=="compaction" && sessionId==当前会话` 过滤（按会话过滤防串台）——**`code=RUNNING` → 置本地 `isCompacting=true`（压缩中 StatusBar 覆盖为"压缩中"，见下）、`code=IDLE` → `isCompacting=false`（压缩结束复位，不清 turnStart 锚点）**；命中 `SKIPPED` 时先清 `sessionCache.turnStartByConv` 里 `requestCompaction` 事先设的锚点（否则 StatusBar 计时挂着一个"已耗时 0"），再 `trySend(UiEffect.ShowCompactionNotice(code, reason))`；`MainScreen` 的 `effects.collect` 收该 effect 落成本地 `compactionNotice` 状态渲染**本地化模态**（`compaction_skipped_title` + 按 `reason` 选 `compaction_skipped_low_tokens` / `compaction_skipped_too_few`，values/ 与 values-en/ 双份），"确定"关闭是纯本地 UI 动作不走效果通道。

**快照不污染 turn 状态与 statusHint**：`ConversationStateReducer` 的 STATUS 分支对 provider scope 仍只写 statusHint（RETRYING 写 / RETRY_FINISHED 清），对 compaction scope 只写 `compactionRunning`（IDLE 顺带清 `awaitingModelResponse`），既不翻会话状态机也不改 statusHint —— 不能再说「reducer 完全不写状态」（ArUI 与遥控端正是靠这份快照字段直接消费压缩态）；"core 发机器码事实 / UI 渲染"的解耦仍是这条链路的设计要点（core 不需要知道 UI 有没有模态；旧 UI 的裸事件旁路只负责本地状态栏与模态，与新快照字段互不影响）。

**压缩中状态栏（2026-10）**：压缩进行中（`STATUS{scope=compaction, code=RUNNING}` → `WorkspaceViewModel.isCompacting=true`）UI StatusBar 经**裸事件旁路**显示"压缩中"（`TurnStatus.Compacting`）：`WorkspaceFloatingOverlay` 渲染期 `if (viewModel.isCompacting) TurnStatus.Compacting else turnStatus` 优先覆盖派生状态，`shouldDisplayInStatusBar=true` 持续显示压缩耗时，文案 `status_compacting`（"压缩中"/"Compacting"）+ 图标 FeatherIcons.Archive——**不污染 turn 状态与 statusHint**（compaction STATUS 经 Reducer 只写 `compactionRunning`，会话状态仍由 turn 事件驱动）。`isCompacting` 三重复位：IDLE 事件 / 切会话（`attach` 复位，防别的会话压缩事件串台）/ snapshot 已 Idle/Error（IDLE 事件丢失时按快照状态兜底复位）。

**SUMMARY 不渲染 + 压缩完成提示条（2026-10）**：
- **SUMMARY 不在聊天流渲染**：`computeChatItems` 遇 `ChatRole.Summary` 只切断 Assistant 轮次边界、不再生成聊天项——SUMMARY 留库（存储位置不变：压缩点之前）、AI 视图正常取用（`aiViewWindow` 不变），仅 UI 隐藏其内容；
- **压缩中输入框禁用**：`ChatInputCard` 读 `viewModel.isCompacting`——`TextField(enabled=!isCompacting)` 禁输入、`canSend` 加 `&& !isCompacting`、`isStreaming` 计算排除 `isCompacting`（按钮显示发送图标而非停止图标，压缩中不允许 abort）；
- **压缩完成浮动提示条**：`STATUS{scope=compaction, code=IDLE}` → `isCompacting=false` 的同时置 `WorkspaceViewModel.compactionCompletedNotice=true`，`WorkspaceFloatingOverlay` 渲染期读该标志显示 `StatusStrip` 提示条（`compaction_completed_notice`："已压缩会话"/"Conversation compressed"，FeatherIcons.Archive），3 秒后自动清除；`attach` 切会话一并复位。SKIPPED 路径不变（仍走 `ShowCompactionNotice` 模态）。

## 6. ask_user 问询时序

```mermaid
sequenceDiagram
    autonumber
    participant K as Koog 工具协程(AskUserTool)
    participant QR as QuestionRequester
    participant EB as eventBus
    participant UI as WorkspaceViewModel(questionPage/questionAnswers)
    participant TE as TurnExecutor

    K->>QR: request(List<Question>)
    QR->>EB: QUESTION_REQUESTED(questionId=q_xxxxxxxx, questions JSON)
    EB-->>UI: SnapshotReducer → pendingQuestion → QuestionCard
    Note over K: deferred.await() 挂起
    UI->>UI: 用户逐题作答(选项/自定义/多选) 或 拒绝
    alt 提交答案
        UI->>TE: replyQuestion → resolveQuestion(convId, questionId, answers)
        TE->>QR: resolve(questionId, answers) → deferred.complete
        QR->>EB: QUESTION_RESOLVED
        EB-->>UI: 清 pendingQuestion
        QR-->>K: QuestionResult(answers)
        K->>K: 工具返回 AskUserResult JSON 给模型
    else 拒绝/中止
        UI->>TE: rejectQuestion
        TE->>QR: reject(questionId)(rejected=true) / abort 时 cancelAll()
        QR-->>K: QuestionResult(rejected=true) → 工具返回 "User declined..."
    end
```

**ask_user 状态恢复与 ToolResult 补写（2026-10，真相源 2026-12 修订）**：
- **切回会话重建快照 → 注入 core 当前挂起提问（真 id `q_xxxxxxxx`）→ 卡片可直接 resolve**：`MederiAiCore.buildInitialSnapshot`（getSnapshot / observe 共用）把 core 内存 `QuestionRequester.pendingQuestion()`（经 `SessionApi.getPendingQuestion`）映射为 `QuestionRequest` 注入 `buildInitialSnapshot`，id/questions 原样透传，有挂起时会话状态为 `WaitingUser`。重启后内存提问随进程消失 → core 返回 null（工具行走"未回答"显示）；用户绕过提问发消息后 core 清除挂起 → 同样不恢复。桥层不再从消息/DB 反推 ask_user Pending：`MederiEventAggregator.hydratePendingQuestion` 与伪造 `pending_<callId>` id 已删除（伪 id 必然 resolve 失败）。
- **ChatItemsBuilder 对 Pending 状态渲染 QuestionCard**：ask_user 内联 `QuestionCard` 条件从 `is Running` 扩展为 `is Running || is Pending`，使 store 重建（Pending）时也能渲染卡片。
- **applySnapshot 缓存清除排除 WaitingUser**：`WaitingUser`（ask_user 挂起 / 计划待批准）是交互挂起态 ≠ turn 结束，缓存保留。
- **isStreaming 排除 pendingQuestion**：`ChatInputCard.isStreaming` 加 `&& viewModel.pendingQuestion == null`（与 `!isWaitingPlanApproval` 对称），防御性确保挂起提问时不阻塞输入。
- **用户绕过提问时补写 declined ToolResult**：`TurnExecutor.sendMessageInternal` 中 `hasPendingQuestion` 时，在 `abortAndJoin` 前调 `injectAskUserDeclinedToolResult`（与 `injectNeutralPlanToolResult` 对称），主动落库 "User declined to answer the questions." 结果，确保工具调用不留 Pending、下一轮 AI 视图有完整工具循环、UI 工具行正确显示"已拒绝回答"。
- **ToolCallsBlock 对 Pending 状态显示"未回答"**：ASK kind 加 `isAskPending` 判断（calls 有 `ToolCallState.Pending`），Pending 时显示 `tool_action_ask_unanswered`（"未回答"/"Unanswered"），覆盖重启后 session 复位 IDLE、工具调用残留 Pending 但无 pendingQuestion 的边界场景。
- **per-event 异常隔离（2026-11）**：`MederiEventAggregator` observe 的 collect 循环对 `applyWithRefresh` 包 `try/catch`（`CancellationException` 照常上抛）——单个坏事件打 log 后跳过、保留上一好快照，不再杀掉整条 UI 订阅。注意：live 期间**不重读快照补提问**：唯一真相是 observe 启动时注入的 core 内存挂起提问（事件流负责写/清 pendingQuestion）——重读会在问题已回答、ToolResult 尚未落库的窗口期重建出幽灵 pendingQuestion（强制 WaitingUser、挡住发送→停止转换），弊大于利。
- **WaitingUser 不在 StatusBar 显示（原始设计保持）**：ask_user 挂起的指示就是答题卡片本身（QuestionCard），状态条只承载重试过程；不在输入框上方另加"等待回答"提示。

## 7. 子代理（subagent 工具 action 分流 / 异步管理 / 主动上报）时序

> 2026-09-14：spawn 改为**异步派工**——单一 `subagent` 工具（`ToolFactory.SUBAGENT_TOOL_NAMES`，
> action=SPAWN/SPAWN_RESEARCHER/STATUS/STOP；原 6 个独立工具 spawn_agent/spawn_researcher/agent_status/
> stop_agent/wait_agent 封装合并，内部实现类保留但不向 AI 注册）调 `SubagentManager.spawn`
> 立即返回 agentId，子代理在后台协程运行，父代理 turn 不被阻塞。
> 2026-09-25：**主动上报（eventBus 事件链）**——子代理终态经主 eventBus 发
> `SUBAGENT_COMPLETED/ERROR/STOPPED` 事件（NonCancellable emit，sessionId=父会话），父 TurnExecutor
> 订阅后组 `<event_message>` 入 `pendingEventMessages` 队列，父 turn 空闲时
> `dispatchPendingEventMessages` 批量合并成一条内部消息唤起新 turn；
> 父代理不再需要 `wait_agent`（已删），用 `subagent(STATUS)` 查询、`subagent(STOP)` 主动停止。
> 2026-10：**STATUS 轮询拦截 + SPAWN 返回值增强 + 冲刷延后**——`subagent(STATUS)` 在本会话仍有
> RUNNING 子代理时返回引导文案而非实际状态（SPAWN 返回值也带 runningCount 与 end-turn 指令，
> 提示词同步简化为"SPAWN 后下一条必须是纯文本收尾"）；`dispatchPendingEventMessages` 冲刷前查
> `runningCountForSession>0` 则延后，等全部子代理终态聚合一次唤醒父代理。
> 2026-10：**后台任务终态同样唤醒父 turn（与子代理同模式）**——`BackgroundTaskManager` 终态
> （BACKGROUND_TASK_COMPLETED/ERROR/STOPPED，Command/Timer 两种）经 eventBus 发射，TurnExecutor
> init 订阅 `handleBackgroundTaskTerminalEvent` 组 `<event_message>`（type/taskId/taskType/status/
> command?/description?/exitCode?/output?）入 `pendingEventMessages`；冲刷前同样查
> `backgroundTaskManager.runningCountForSession>0` 则延后；abort/abortAndJoin/rollbackAndJoin
> 级联 `stopAllForSession` 收割本会话 RUNNING 后台任务（COMMAND 型整组杀进程）。
> **子代理关闭来源区分（用户 vs 主 Agent）**：UI 针对运行中的子代理提供关闭按钮（`WorkspaceViewModel.stopSubagent` → `AiCore.stopSubagent(agentId)` → `SubagentManager.stop(agentId)`，不传 `operator`），默认设置 `stopReason = "被用户关闭"`；当主 Agent 通过工具调用 `subagent(action=STOP)` 时传 `operator = "MAIN_AGENT"`，设置 `stopReason = "已被主agent关闭"`。子代理退出时发射携带对应 `result`（`"被用户关闭"` 或 `"已被主agent关闭"`）的 `SUBAGENT_STOPPED` 事件，进入父会话 `pendingEventMessages` 汇报给 AI。
> agent 丢失/归档（不在内存表）后无超时卡死类通知机制（代码无该实现）——`subagent(STATUS)` 返回
> NOT_FOUND + `AgentRecoveryInfo`（retired 记录：末次状态/result/报告路径/touchedFiles 部分认知），
> AI 据此判断已改动文件、再决定重跑或接受部分成果。
> 子代理 `SPAWN` 的 planId 可选：无 planId 走 ad-hoc 路径（task+briefing 直接派 executor，
> 跳过 spec/IN_PROGRESS）；有 planId+subtaskIndex 时 spec 存在性硬校验仍成立。

```mermaid
sequenceDiagram
    autonumber
    participant M as 主代理工具协程(subagent 工具 → SpawnAgentTool)
    participant SM as SubagentManager
    participant PS as PlanStore
    participant SR as SubagentRunnerImpl<br/>(后台协程)
    participant ITE as 独立 TurnExecutor<br/>(InMemory store + 独立 eventBus)
    participant PTE as 父 TurnExecutor<br/>(pendingEventMessages 队列)
    participant EB as 主 eventBus

    M->>M: subagent(action=SPAWN, planId?, subtaskIndex?)
    Note over M,SM: EXECUTOR/RESEARCHER 派发时按父会话读取角色覆盖与并发上限；无覆盖动态继承系统默认，配置中的 null 字段继承父会话。
    Note over M: 浏览器角色沿用系统配置，不参与会话覆盖。
    alt planId 非空（计划流程）
        M->>PS: load(planId) 硬校验 subtaskIndex/spec<br/>(subtaskIndex 越界/spec 缺失/已 COMPLETED 均返回拒绝文本)
        M->>PS: updatePlan 原子置 subtask IN_PROGRESS
        M->>EB: PLAN_PROGRESS('subtask-started' + subtasks 全量 JSON 列表)
    else planId 为空（ad-hoc 执行）
        M->>M: task+briefing 直接派 executor<br/>(跳过 spec/IN_PROGRESS/PLAN_PROGRESS)
    end
    M->>M: SubagentConfigManager.resolve(role=EXECUTOR/RESEARCHER,<br/>fallbackModel=会话模型, fallbackReasoning=会话推理档)<br/>→ 配置了独立模型/推理档则覆盖父会话, 否则继承<br/>apiKeyId: effective = config.apiKeyId ?: 父会话 apiKeyId<br/>(null=继承 / keyId=指定 / "__rotate__"=轮询 原样透传)
    M->>SM: spawn(task, briefing(简化: 只 task + planDetail, 不再注入 researchNotes/appendix), plan=st.spec, role=EXECUTOR, planId, executorSubtaskIndex, planStore, apiKeyId=effectiveApiKeyId)
    SM->>SM: agents[agentId]=RUNNING<br/>scope.launch 后台协程跑子代理, 不阻塞调用方
    SM->>EB: SUBAGENT_STARTED(agentId, role, modelId, modelName, reasoningLevel, task, briefing?)
    SM-->>M: 立即返回 {"agentId":"sub_xxx","status":"RUNNING"} (不阻塞)
    M-->>M: 主代理 END TURN, 期间继续对话/派发其他任务
    Note over SM,ITE: 后台执行(与父 turn 并行)
    SR->>SR: 内存建临时 Session(sub_xxxxxxxx, AUTONOMOUS)
    SR->>ITE: sendMessage(inputText=buildExecutorInput触发句, subagentRole=EXECUTOR, subagentActivePlan=Task/Briefing/Spec挂载)<br/>plan路径与ad-hoc路径统一: task+briefing(如有)+spec挂系统提示词# Active Plan<br/>SPEC_FEEDBACK 5类: missing/ambiguous/vs-reality/unsatisfiable/compile-blocked
    Note over ITE: RESEARCHER 则 inputText=只读调研任务<br/>工具裁剪=read_file+list_directory
    Note over ITE: MCP 目录段(# MCP Servers)注入主/执行/研究; 工具面仅 mcp_catalog/mcp_call, 连接首用才开、turn 末 closeAll(能力表 AgentCapabilities 已删)<br/>Skills 目录清单: 主/执行/研究常驻, 助理纯聊天面排除; 已激活全文全员注入
    loop 子 turn 内
        ITE->>ITE: 正常 TurnExecutor 流程(事件走独立 eventBus)
        ITE-->>SR: MESSAGE_DELTA / TOOL_CALLED / TOOL_RESULT / MESSAGE_COMPLETED / MESSAGE_ERROR
        SR->>SM: onProgress(MederiEvent)（120ms 仅同类同响应增量聚合，边界先冲刷）
        SM->>EB: SUBAGENT_PROGRESS(agentId, role, eventJson, sequence)
        Note over EB: UI 详情弹窗消费: 实时蹦字流与最新输出/死因现场
    end
    SR->>SR: 等 MESSAGE_COMPLETED/MESSAGE_ERROR 终态事件
    SR->>SR: 取最后一条 ASSISTANT 消息文本 → persistReportAndReturnSummary<br/>EXECUTOR: 落盘 {planId}/reports/NN-executor.md, 返回尾部1500字符+路径(捕获SPEC_FEEDBACK)<br/>RESEARCHER: 报告始终落盘——有活跃 plan → PlanStore.writeResearchReport 写 {planId}/research.md<br/>无活跃 plan → PlanStore.writeStandaloneResearchReport 写 .mederi/research/{timestamp}.md<br/>(两种均返回头部800字符+路径, 全量报告不再回灌父上下文)
    SR->>SM: 更新状态 COMPLETED/ERROR, 返回摘要
    Note over SM,SR: scope 继承调用方协程上下文: subagent(STOP) 取消可级联取消内部 turn
    SM->>EB: SUBAGENT_COMPLETED/ERROR/STOPPED (payload agentId/role/status/result/reportPath/planId/subtaskIndex/completedAt)<br/>NonCancellable emit, sessionId=父会话, 同时写 retired[agentId]=AgentRecoveryInfo
    EB->>PTE: SUBAGENT_* 终态事件 → handleSubagentTerminalEvent<br/>组 <event_message> (type/agentId/status/ReportPath/Summary + 批判性核验Note)
    PTE->>PTE: pendingEventMessages 入队(按父会话分组)<br/>父 turn 空闲 → dispatchPendingEventMessages 批量合并成一条内部消息<br/>→ sendMessageInternal 唤起新 turn<br/>2026-10: 冲刷前查 runningCountForSession>0 → 延后(等全部终态聚合一次唤醒)<br/>竞态(父会话正忙) → 放回队列, 等 turn 收尾 finally 冲刷<br/>abortAndJoin → 清空该会话队列
    PTE->>M: (被唤醒的新 turn) verify_subtask / converge_plan / 下一个 subagent(SPAWN)
    Note over M: 独立子任务可同消息并行: 多个 subagent(SPAWN/SPAWN_RESEARCHER) 各自后台跑,<br/>单会话受并发上限控制(默认 2, 达上限原子拒绝), 完成事件合并唤醒后逐个 verify_subtask
    Note over ITE: 子代理一次任务即死, 无会话残留
```

**子代理统一 # Active Plan 注入通道 + 报告落盘（2026-12 更新）**：SpawnAgentTool plan 路径透传显式 `args.briefing.takeIf { it.isNotBlank() }`（`planDetail` 仍绝不自动注入——planDetail 可能含处理逻辑，与 spec 产生两套要求）；spec 仍是唯一实现指令来源。`SubagentRunnerImpl.buildSubagentActivePlan(role, task, briefing, spec)` 纯分发函数统一组装：仅 `EXECUTOR` 填充 `## Task` / `## Briefing`（如有）/ `## Spec`（如有）三段，其余角色（RESEARCHER/BROWSER_*）返回 `null`（走同一通道、零注入，后续扩展只需补对应角色分支）。`buildExecutorInput` 改为简洁执行触发句（LLM API 要求非空 User 消息）——Task/Briefing/Spec 不再进首条 User 消息，统一经 `turnExecutor.sendMessage(subagentActivePlan = ...)` 挂载到**系统提示词尾部 `# Active Plan`**（`TurnExecutor` L743-746：主代理取 PlanStore/Todo，子代理取 `subagentActivePlan`，共用 `SystemPrompts.dynamicSuffix` 同一入口）——天然免疫 `MederiCompressionStrategy` 自动压缩（System 消息原样保留，spec 多轮工具调用不丢失），且保持前缀缓存顺序不变量（静态骨架 → skills → AGENTS.md(仅主代理) → 执行器：# Runtime Environment → # Active Plan，Spec 为末段；主代理：# Active Plan → 看板 → # Runtime Environment）。纪律指令（5 类 SPEC_FEEDBACK、不猜边界、编译命令由 spec 指定）全部在执行器系统提示词 `forSubagentExecutor()` 中，`buildExecutorInput` 不重复——避免两处漂移。不再注入 `researchNotes` 全文、不再注入 `appendix` 摘录（appendix 字段已删）。executor 需要调研结论时自己 `read_file .mederi/plans/{planId}/research.md`，需要原文件认知时直接 `read_file` 该路径。executor 完成时报告落盘到 `{planId}/reports/NN-executor.md`，父上下文只收尾部 1500 字符 + 路径（尾部捕获 SPEC_FEEDBACK）；researcher 报告**始终落盘**——有活跃 plan 时写 `{planId}/research.md`，无活跃 plan 时经 `PlanStore.writeStandaloneResearchReport` 写 `.mederi/research/{timestamp}.md`，两种情况父上下文都只收头部 800 字符 + 路径（全量报告不再有回灌通道；详情一律 read_file 取盘）。EXECUTOR 无 planId/planStore 或写盘失败时才回退全文回灌。子代理 TurnExecutor 透传 `onTurnDiff` 回调，结束时把文件改动经 `ParentDiffRegistry` 合并进父 turn 的 diffTracker（见 §4 diff 合并说明）。端到端验收见 `SubagentActivePlanInjectionTest`（jvmTest：挂载/顺序/其他角色空注入/压缩免疫）。

**per-role 模型解析（2026-09）**：`SpawnAgentTool` / `SpawnResearcherTool` 派发时经 `SubagentConfigManager.resolve(role=EXECUTOR/RESEARCHER, fallbackModel=会话模型, fallbackReasoning=会话推理档)` 覆盖父会话模型——配置了独立模型/推理档则覆盖，否则继承。**apiKeyId 同策略（2026-10）**：派发时读 `SubagentConfigManager.get(role)?.apiKeyId`，非 null 则 `effectiveApiKeyId = config.apiKeyId` 覆盖父会话 apiKeyId（null=继承父），轮询哨兵 `API_KEY_ROTATION_ID`（`"__rotate__"`）原样透传；`SubagentManager.spawn(apiKeyId=effectiveApiKeyId)` → 子代理 TurnExecutor（构造传 `rotationSessionId = parentSessionId`，与父共享轮询计数器）在 resolve 后检测哨兵建 `RotatingLLMClient`（见 §1 runTurn 与 01-core §9.1）。

## 8. 回滚（rollbackMessage）流程

```mermaid
flowchart TD
    U["用户点击用户消息上的「退回并重新编辑」"] --> VM["WorkspaceViewModel.rollbackMessage(convId, messageId, messageText)"]
    VM --> V1["先验后切: restoreInputFromMessage 反解该消息内容<br/>(主指令 PromptComposer.parse + 大段文本附件 + data: 图片 base64 还原)"]
    VM --> V2["本地切片: messages 截到目标消息之前(UI 零等待)<br/>即时从 subagentStates 剔除被回退子代理(保留消息外全删)"]
    V2 --> AC["AiCore.rollbackToMessage(convId, messageId)"]
    AC --> SM["SessionManager.rollbackToMessage"]
    SM --> EXT["计算 keptAgentIds: 从截断后保留消息中提取全部子代理 ID"]
    EXT --> TE["TurnExecutor.rollbackAndJoin(sessionId, keptAgentIds)"]
    TE --> RS["SubagentManager.rollbackSubagents(sessionId, keptAgentIds)<br/>遍历会话内未保留的子代理: 标记 isDiscarded=true + cancel 协程<br/>发射 SUBAGENT_DISCARDED(UI 剔除) 坚决不发 STOPPED(无感丢弃不惊动 AI)<br/>从 agents 与 retired 内存表中彻底清理"]
    RS --> AB["abortAndJoin(sessionId)<br/>等旧 turn 完全死透(防收尾落库复活已删消息)"]
    AB --> HS["historyStore.replace(id, msgs.take(targetIndex))<br/>(目标不存在显式抛错)"]
    HS --> RE["回退成功 → 内容粘贴回输入框重建待发态:<br/>inputDraft=主指令 + pendingPastedTexts=大段文本 + pendingImages=图片<br/>用户切换模型/模式/Agent、修改后自行发送<br/>(失败 → error 走 ErrorBoard，输入区保持原状)"]
```

**回滚子代理无感丢弃（2026-09）**：当用户回滚到某一条消息时，若该消息时尚未创立子 Agent（即子 Agent 是在后续被回退掉的对话轮次中生成的），这些子 Agent 会被静默丢弃。`SessionManager` 从保留的历史消息中提取所有合法的 `keptAgentIds`，通知 `SubagentManager.rollbackSubagents`。未保留的子代理标记为 `isDiscarded = true` 并取消运行，发射 `SUBAGENT_DISCARDED` 事件通知 UI 即时移出缓存；**坚决不发射 `SUBAGENT_STOPPED` 事件**，不生成 `<event_message>`，绝不向 AI 汇报，真正实现无感丢弃。

## 8.1 浏览器任务（browser，2026-09-14；2026-09 合并为单一入口）

> 主代理只派发/看状态/停止，浏览器内部对主代理完全透明。BROWSER agent 在后台协程跑
> Koog AIAgent tool-calling 循环（`agent.run` 驱动 call_llm→execute_tools→send_tool_results），
> nodePerceive 当步注入 Obscura 快照（refs 直传、每快照失效）、用完即丢，记忆走 update_memory 工具。
> 细节经 BROWSER_TASK_* 事件给 UI，用户自己看。
> 滚动工具有两种模式——空 refid 走页面级 `scrollPage`、非空走元素级 `scroll`。
> 主代理入口为 `browser` 工具（action=RUN/STATUS/STOP/INFO，委托原 run_browser_task 等四个工具类）。
> 主代理根据工具描述派发网页自动化任务，Web 开发测试走项目测试工具。若 BrowserOperator 收到 Web 开发测试任务，其系统提示词要求先通过 `done` 报告任务超出范围。

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant MA as 主代理 turn
    participant RBT as browser(RUN)→RunBrowserTaskTool
    participant BTM as BrowserTaskManager
    participant BO as BrowserOperator(手和眼)
    participant BB as BrowserBrain(大脑)
    participant BC as ObscuraCdpControl(CDP 子进程)
    participant EB as eventBus
    participant WV as WorkspaceViewModel

    U->>MA: "搜一下51job的Java开发工作"
    MA->>RBT: browser(action=RUN, task, browser="obscura", recipe='{"name":"job_filter","description":"Java岗位筛选"}')
    RBT->>BTM: runTask(task, model, projectId, sessionId, browser, recipe)
    BTM->>BTM: resolve(browser)→factory(suspend)→新建 ObscuraCdpControl<br/>tasks[taskId]=STARTED; scope.launch{...}
    BTM->>EB: BROWSER_TASK_STARTED(taskId, STARTED, browser="obscura")
    RBT-->>MA: {"taskId":"bt_xxx","status":"RUNNING","browser":"obscura"} (立即返回, 不阻塞)
    MA-->>U: 主代理继续对话(浏览器任务在后台跑)
    Note over WV: 任意 BROWSER_TASK_STARTED：UI 自动展开浏览器面板
    EB-->>WV: BROWSER_TASK_STARTED(任意 browser)
    Note over WV: openDockPanel(BROWSER_AUTOMATION)（任务监控）
    Note over BTM,BC: 后台执行(与主 turn 并行)
    BTM->>BC: start() 起 obscura serve --port 0 --stealth --allow-private-network 子进程（CDP WebSocket）
    BTM->>BO: operator.run(task)
    loop AIAgent tool-calling 循环(每步)
        BO->>BO: agent.run → call_llm(nodePerceive 注入当步 Obscura 快照，refs 直传)
        BO->>BO: LLM 选 tool (judge→BrowserBrain / collect_info→BrowserCollector / update_memory)
        opt 选到 collect_info (多网站信息检索存入临时存储器)
            BO->>BO: collector.add(BrowserCollectedItem(url, siteName, content))
        end
        opt 选到 judge (需要内容判定 / ask_ai)
            BO->>BB: judge(content, instruction, recipeRules, collectedItems)
            BB-->>BO: BrainResult (参考已收集资料返回结构化判定)
        end
        BO->>BC: execute_tools(navigate/click/type/scroll/done... SimpleTool)
        BO->>BO: send_tool_results(注入新 Obscura 快照，每快照失效) → 循环
        BO->>BTM: onToolEvent(phase, toolName, step, results)
        BTM->>EB: BROWSER_TASK_STEP(taskId, step, thought=自动文案, results, browser, collectedCount)
        Note over BO: update_memory 工具写记忆; collect_info 暂存条目<br/>Obscura 快照当步注入用完即丢
    end
    BO-->>BTM: BrowserTaskResult(success, rawMessage, collectedItems)
    alt 需要大脑判定 (needsBrainJudgment == true)
        BTM->>BB: generateFinalReport(taskHistory, goal, rawMessage, recipeRules, collectedItems)
        BB-->>BTM: BrainResult (结合已收集资料产出一句话简报 + reports/*.md 落盘)
        Note over BTM,BO: Brain 将判定与简报反馈给操作员，操作员统一准备汇报
    else 无需大脑判定 (直接汇报)
        Note over BTM,BO: 操作员直接采用任务执行 message 准备汇报 (含 collectedItems)
    end
    BTM->>EB: BROWSER_TASK_COMPLETED/ERROR(taskId, role="BROWSER_OPERATOR", summary, reportPath)
    EB-->>WV: 终态事件 (终态一律关闭 Dock 面板并清空 taskId)
    EB-->>MA: TurnExecutor 监听终态 → 组装 <event_message> 自动唤醒主 turn 汇报！
    Note over BTM,BC: 终态一律 withContext(NonCancellable) control.close()
    BTM->>BC: control.close() 销毁进程（SIGTERM→2s→SIGKILL 双保险）
```

> **汇报机制与主代理自动唤醒（2026-10）**：任务结束时复用子 Agent 汇报通道：
> - **两路汇报**：无需判定内容时，操作员（`BrowserOperator`）直接向主 Agent 汇报；需判定内容时（通过 `needsBrainJudgment` 留口识别，如带 judgeRules 配方），操作员先把提取信息交给大脑（`BrowserBrain`）判定，大脑将判定/简报反馈给操作员后，由操作员统一向主 Agent 汇报。
> - **自动唤醒**：任务终态发 `BROWSER_TASK_COMPLETED/ERROR/STOPPED`（携带 `role=BROWSER_OPERATOR`），`TurnExecutor` 订阅并组装 `<event_message type="browser_task_completed">` 放入待发队列，自动唤醒主 Agent 开启新 turn 向用户汇报，无需主代理主动轮询。
> - **用户停止链路（真停）**：UI 浮条「停止」→ `WorkspaceViewModel.stopBrowserAutomation()` 读 `browserAutomationState.taskId` → `AiCore.stopBrowserTask(taskId)` → `MederiAiCore` → `SessionApi.stopBrowserTask` → `BrowserTaskManager.stopTask`：同步置 STOPPED + 发 `BROWSER_TASK_STOPPED` + `cancel(job)`，协程 `finally` 在 `NonCancellable` 上下文 `control.close()` 真正关闭浏览器。UI 不再 `abort()` 主 turn（浏览器任务与主 turn 无生命周期绑定）。
> - **生命周期（终态一律关闭）**：任务终态（完成/失败/停止）一律 `control.close()` 真正关闭浏览器并折叠 UI Dock 面板；已删除基于 isTest 关键词保留现场的旧逻辑。
> 浏览器任务依赖 `BrowserRegistry` 注册的 `BrowserControl`（每任务经工厂新建 ObscuraCdpControl → `start()` 起 `obscura serve --port 0 --stealth --allow-private-network` 子进程并经 CDP WebSocket 连接 → 任务终态 `close()` 销毁进程（SIGTERM→2s→SIGKILL 双保险））。主代理只有在有可用后端时才收到 `browser` 工具。
> 任意 BROWSER_TASK_STARTED 都会把浏览器自动化监控面板展开，遥控端同样可以查看任务事件。

> 执行模型（2026-10 重构）：BrowserOperator 遵循 4-phase 循环（perceive → decide → execute → postprocess）。
> 感知层统一走 **Obscura 快照**（refs 直传、每快照失效），单步重建 prompt，杜绝上下文累积与快照爆炸；采用 Koog 原生 tool-calling（原生 tool-calling 为唯一路径），页面物理工具
> 由通用工具集 `buildBrowserOperatorTools(control)` 装配（基于 BrowserControl 抽象，适配宿主注册的实现），Core 注册内部工具
> （done/update_memory/collect_info/judge/execute_drill），删除无用工具（sleep/back/noop/close/screenshot）；
> 配备 `BrowserCollector` 临时存储器，支持在多网站查找时调用 `collect_info` 暂存 Markdown 内容（含图片链接），解耦上下文避免 Token 膨胀，并在终态由 Brain / 操作员统一汇总；
> `execute_drill` 支持 recipe 挂载脚本（空参执行），drill 定位器支持语义 getBy* 与元素级 press/check/scroll/type；
> 开启浏览器面板时，默认宽度占全屏 2/3（受 maxPanelWidth 保护）；
> 记忆自管理（滑动 stepHistory + update_memory 工具同步至 taskObj.memory），每步发射带真实
> thought、memory 与 action 结果的 BROWSER_TASK_STEP 事件。

> 浏览器子代理模型解析（2026-09-23）：browser(RUN) 派发时，RunBrowserTaskTool 直传父会话模型/推理档
> （不再按浏览器名解析）；BrowserTaskManager.runTask 后台按角色独立解析——操作者
> （SubagentRole.BROWSER_OPERATOR）与大脑（SubagentRole.BROWSER_BRAIN）经 SubagentConfigManager.resolve
> 各取配置的独立模型/推理档（设置页 Agents 面板与 Executor/Researcher 同款卡片可配模型+推理档+恢复继承），
> 配置了独立模型/推理档则覆盖父会话，否则继承；operator/brain 各建独立 llmCaller
> （BrowserLLMHelper 或注入的 llmCallerProvider），Operator 按操作者模型执行、Brain 按大脑模型执行。
> 浏览器实现由 browser(RUN) 的 browser 参数选择，与角色配置无关。

> **坏 JSON 工具参数降级（2026-12 ST3）**：`BrowserLLMHelper.callWithTools`/`callWithToolsStreaming` 收到参数非法 JSON 的工具调用时不再抛 fatal 中断任务——流式路径经 `toAssistantMessagePrepared` 把坏调用替换为占位参数（`MALFORMED_TOOL_ARGS_PLACEHOLDER`）并把精简反馈文本（工具名 + 位置 + 修复指令）拼进 text；非流式路径 catch `JsonRecordException` 降级为反馈文本。操作员在同一轮即可自纠重发，任务不中断。详见 01-core「JSON 失败反馈」Browser 降级条目。

> `BrowserTaskManager` 把父会话 ID 和任务 ID 传给注册的浏览器工厂，终态关闭控制器。

## 8.2 内置浏览器 OPEN（展示用，2026-12-26）

> 与 §8.1 的自动化轨道（RUN/STATUS/STOP/INFO）正交：`browser(action=OPEN, url)` 只把网页或本地文件展示给用户看，fire-and-forget、无浏览器后端依赖，也不创建浏览器任务。主代理与 EXECUTOR 均可用（EXECUTOR 仅 OPEN）；子代理触发时 `TurnExecutor` 经 `browserOpenDisplaySessionId = approvalConversationId ?: sessionId` 把事件落到用户可见父会话。

```mermaid
sequenceDiagram
    autonumber
    participant AI as 主代理 / EXECUTOR 工具协程
    participant BT as BrowserTool → OpenBrowserTool(core)
    participant EB as eventBus / MederiEvent
    participant VM as WorkspaceViewModel(BROWSER_OPENED 收集器)
    participant HOST as UiBrowserHost(JcefBrowserHost)
    participant R as ConversationStateReducer

    AI->>BT: browser(action=OPEN, url)
    BT->>BT: 校验白名单：http/https 原样；file:// 或裸本地路径须存在且为文件<br/>→ canonicalFile.toURI()；其它 scheme / 空白拒绝
    alt 校验失败
        BT-->>AI: "Error: ..."（不发 BROWSER_OPENED 事件）
    else 校验通过
        BT->>EB: emit BROWSER_OPENED(sessionId=可见会话, payload={url: resolvedUrl})
        BT-->>AI: {status:OPENED, url}（立即返回，不等待 UI 加载）
        EB-->>R: CoreEventType.BROWSER_OPENED → no-op（不改会话状态机）
        EB-->>VM: 裸事件旁路（单次守卫，viewModelScope 常驻）
        VM->>HOST: uiBrowserHost?.loadUrl(e.sessionId, url)
        HOST->>HOST: getOrCreateSession(sessionId) + openTab(initialUrl=url, select=true)
        opt 事件会话 == 当前绑定会话 且会话快照已缓存
            VM->>VM: updateActiveDockPanel(RightDockPanel.BROWSER)<br/>（本地写 sessionCache，与用户点击同权）
        end
    end
```

失败分支与边界：URL 校验失败只返回 `Error:` 文本、零事件；桌面宿主未注入或遥控端 / headless server 下 `BROWSER_OPENED` 事件无人消费，`loadUrl` 无操作而工具仍如实返回 `{status:OPENED,url}`（仅表示请求已发出，不谎报页面已加载或失败）。后台会话收到 OPEN 时只在其浏览器容器常驻开 tab，不抢当前会话的面板焦点。

## 9. 会话自动改名（SessionTitleService）

```mermaid
sequenceDiagram
    autonumber
    participant TE as TurnExecutor(durable-first 落库)
    participant EB as eventBus
    participant ST as SessionTitleService(jvmMain, 挂 MederiAiCore.initialize)
    participant MC as ModelCatalog(models.dev 价格目录)
    participant OC as OneShotCompletion(复用用户供应商 Koog 链路, 不发推理参数)
    participant SM as SessionManager.rename

    TE->>EB: SESSION_UPDATED(用户消息已落库)
    EB-->>ST: 事件
    ST->>ST: 首次处理该会话?<br/>标题=="New Session" 且恰好一条 user 消息?
    alt 条件满足
        ST->>ST: 选模型(当前供应商优先→其他已连接; 全量模型不过滤 isEnabled)<br/>① 免费(input==0&&output==0)<br/>② 小模型(flash/lite, 排除 mini)
        Note over ST: 有候选 → 逐个请求, 报错换下一个
        ST->>MC: getFor(providerKey, baseUrl, modelId) 查免费/价格
        ST->>OC: execute(provider, model, key): 候选之一<br/>key = preferredApiKeyId(provider)?.let{getKeyValue} ?: 默认<br/>(候选即当前会话供应商时用该会话最近选定 key, 其余默认)
        OC-->>ST: ≤40 字标题
        alt 全部候选失败
            ST->>OC: execute(用户发信息用的模型): 兜底
            alt 兜底也失败
                ST->>ST: session_yyyy-MM-ddTHH:mm:ss
            end
        end
        ST->>SM: rename(id, title)
    end
    Note over ST: 全程静默不重试; 每会话只处理一次
```

**ArUI 创建路径（2026-12）**：`ArWorkspaceViewModel.submitHomePrompt` 的 WORK 分支传空标题，`ArCoreSessionRepository.createSession` 只调用 `AiCore.createConversation` 且不再 `renameConversation`——与老 UI 的创建路径一致地保留 core 默认标题 `"New Session"`，确保首条用户消息落库后 `SessionTitleService` 的上图触发条件成立；AI 改名经 projects 流回传 UI，改名完成前由 `ar_session_untitled` 占位展示。助理主聊 / 旁聊仍走 `ensureMainAssistantConversation` / `createAssistantConversation(title)` 且传非空标题，不参与该触发链。

## 10. 遥控链路启动（desktop 内嵌 / 独立 server / wasm 密码门）

```mermaid
flowchart TD
    subgraph host1["desktop: main.kt"]
        D1["LaunchedEffect(remoteControlEnabled)"] --> D2["DesktopRemoteControlHooks.start(port, password)<br/>= Server.start(aiCore, port, password, webappDir)"]
        D2 --> D3{"请求端口可用?"}
        D3 -- "是" --> D4["Running(port)"]
        D3 -- "否(被占)" --> D5["port=0 OS 挑空闲 → Running(actualPort, portFallback)"]
        D4 & D5 --> D6["AppState 回写 remote.port 实际端口"]
        D6 --> D7["手动启动隧道，或恢复已启用的自动模式<br/>使用 Running.port"]
        D7 --> D10{"cloudflared 已装?"}
        D10 -- "否" --> D11["UI 提示自行安装"]
        D10 -- "是" --> D8{"有 API Token?"}
        D8 -- "否" --> D12["用手动连接器 Token 启动 cloudflared"]
        D8 -- "是" --> D13["按域名查 Zone 与 CNAME，复用或创建隧道"]
        D13 --> D14["比对并按需更新 Service URL<br/>首次补建 CNAME，读取连接器 Token"]
        D14 --> D15["启动 cloudflared，验证公网 /v1/ready"]
        D15 --> D16["Running(url)，保存自动恢复状态"]
    end
    subgraph host2["server: Application.kt"]
        S1["读环境变量(PORT/CONFIG_DIR/PASSWORD/WEBAPP_DIR/RETRY)"] --> S2["MederiAiCore(configDir) + runBlocking initialize()"] --> S3["embeddedServer(Netty){ serverModule(...) }.start(wait=true)"]
    end
    subgraph client["wasmJs 遥控端"]
        W1["ComposeViewport { RemoteGate { MederiApp() } }"] --> W2["探测: GET origin/v1/providers + localStorage 密码 Bearer"]
        W2 -- "200" --> W3["Ready → ServerAiCore.initialize<br/>(轮询 /v1/ready 20s → 拉全局状态)"]
        W2 -- "401" --> W4["密码输入 → 重试 → 写 localStorage"]
    end
    D4 & S3 --> ROUTE["serverModule(aiCore):<br/>Bearer 鉴权 / webapp 托管 / SPA fallback<br/>/v1 路由 → AiCore 方法 / SSE /v1/events"]
```

**webapp 资源托管**：desktop 内嵌 wasmJs 遥控 UI——`webappDir` 优先（环境变量 `MEDERI_WEBAPP_DIR` 或探测常见 wasm 产物路径），为空时 `Server` 回退 classpath `staticResources("/","static")`（内置 wasm 产物）；浏览器访问 desktop IP:port 即加载同源托管（SPA fallback）的遥控 UI（详见 02-app-shared.md §9）。

## 11. 初始化时序（desktop 冷启动全链）

```mermaid
sequenceDiagram
    autonumber
    participant M as main.kt(desktop)
    participant APP as MederiApp/App/MainScreen
    participant ST as AppState
    participant MAC as MederiAiCore
    participant MED as Mederi.create()
    participant SVC as 子服务

    M->>M: PtyTerminalHub() → terminalManager
    M->>APP: setContent { App() }
    APP->>ST: 创建 AppState(AiCoreProvider.default(), preferences)
    APP->>MAC: initialize()
    MAC->>MED: Mederi.local(configDir)
    MED->>MED: config.db 先开 → 读/落 app.workingDirectory（显式覆盖 > settings > <user.home>/Mederi）
    MED->>MED: MederiPaths(configRoot, workingRoot).ensureDirectories + handleLegacyFiles(旧文件须批准)
    MED->>MED: data.db driver + Schema.create/迁移 + 7 Store 装配
    MED->>MED: Manager 层 + API 层装配
    MAC->>MAC: cleanupLegacyBuiltinProviders / cleanupStaleRunningSessions
    MAC->>MED: syncBuiltinProviders → 写回已有内置供应商的预设协议和推理参数
    MAC->>MAC: refreshGlobalState(4 个 StateFlow) → isReady=true
    MAC->>SVC: modelCatalog.start()(models.dev 每小时刷新)
    MAC->>SVC: autoRefreshBuiltinGoogleModels(后台)
    MAC->>SVC: autotitleService.start()(自动改名)
    MAC->>SVC: startSessionStatusSync()(core 事件流 → _projects 会话状态点, 驱动侧边栏)
    APP->>ST: hydrate()(恢复偏好, 列表就绪后 3s 内回填选中态)
    APP->>APP: MainScreen 组合 Sidebar+Workspace, WorkspaceViewModel.attach(选中会话)
    M->>M: 等待 isReady → KBrowserRuntime.ensureInitialized() → 成功后注入 InkCompose Mermaid/PDF 渲染
    M->>M: 观察 remoteControlEnabled → 自动启停内嵌 Server
```

**工作目录与双根启动不变量（2026-12 ST3/ST5）**：上图 `config.db 先开 → 读/落 app.workingDirectory → data.db 挂 workingRoot` 即 `MederiPaths` 双根顺序——configRoot（`~/.mederi`）放 config.db + 设备级 preferences.json；workingRoot 放 data.db / skills / auth / debug / plan-evidence / worktrees / workspace-snapshots；`browser/` / `cache/mermaid/` 为应用层槽位，core 只分配路径、永不创建，宿主自建自理（两权分离，AGENTS.md §5.7）。`ArWelcomeModal` 启动引导的工作目录阶段预填当前真值（经 `repository.observeWorkingDirectory()` 回流）：用户「确认」走 `SetWorkingDirectory` → 仓储 `AiCore.setWorkingDirectory`（校验 + 落 settings 键 + 建 core 骨架 + 助理隐藏项目改绑，失败经 Result 上抛 / UI Toast），「跳过」不写盘，随后进入既有 `ArInstallStage` 运行时检测/安装流程；C 盘警示与旧数据残留提示见 `02-app-shared.md` §7.3「工作目录警示与残留提示」。**改路径重启生效**：当前进程的 DB 句柄与已装配目录不迁移、存量数据不搬移，新写入待重启后按新工作目录生效，UI 须明示该提示。

## 12. apply_patch 工具（主代理与 EXECUTOR）

```mermaid
flowchart TD
    W["每次 LLM 请求的工具声明"] --> O["官方 OpenAI Responses: custom + 固定 Lark grammar<br/>custom_tool_call_input.delta 逐片编码为 Koog JSON 参数"]
    W --> G["Chat / 兼容端点 / 其他供应商: function<br/>必填 patch 字符串 + 完整格式说明"]
    O --> P["统一 ApplyPatchArgs → PatchParser.parse"]
    G --> P
    P --> L["解析源/移动目标全部路径<br/>白名单、符号链接、canonical 冲突检查<br/>FileWriteRegistry 整体 try-lock"]
    L --> V["读取原始字节快照，严格 UTF-8 解码<br/>PatchApplier dry-run 全部计算<br/>保留 LF/CRLF/CR/混合行尾和上下文"]
    V -- "预检失败" --> F["磁盘零改动；Error 含路径/行号/缺失上下文"]
    V -- "通过" --> A["重新校验快照/路径后逐项写入或删除"]
    A -- "I/O 失败" --> R["尽力按字节快照回滚<br/>如实返回残余变化与回滚错误"]
    A -- "成功" --> D["A/M/D 摘要 + diff + onFileTouched<br/>移动源/目标独立追踪，覆盖保留原目标内容"]
    R --> T["仍有残余改动时按实际磁盘追踪"]
    D --> U["finally 释放全部路径写锁"]
    T --> U
    F --> U
    U --> H["结果经相同 call_id 回传<br/>Responses custom_tool_call_output / function_call_output"]
```

系统静态提示词在主代理和 EXECUTOR 中均说明补丁调用包装、匹配失败重读及写入失败后先核对回滚结果；RESEARCHER 不注册写工具。固定上游版本、兼容性差异与更新步骤见 `docs/apply-patch.md`。

## 13. 图片发送链路（能力门禁）

```mermaid
flowchart TD
    P1["用户粘贴/选择图片<br/>ClipboardHelper.getImage / tryAttachImage<br/>(剔除放行：模型不支持图片也允许附加，<br/>给一次性轻提示 imageStrippedNotice；附件按钮仍按模型能力显隐)"] --> G1{"guardImageSupport<br/>剔除放行(模型不支持图片时：发送不拒绝，<br/>一次性轻提示 imageStrippedNotice，图片保留在对话历史)"}
    G1 -- "模型不支持(supportsImages=false)" --> N["放行：发送继续，图片从本次 AI 上下文剔除<br/>一次性轻提示：模型不支持图片，发送信息中已剔除（历史保留）"]
    G1 -- "支持" --> A1["ImageAttachment(base64DataUrl) 入 pendingImages"]
    A1 --> SEND["send(text)"]
    SEND --> M1["MederiInputMapper.toMessageParts<br/>图片 → MessagePart.Image(base64 dataUrl)"]
    M1 --> CORE["core SendMessageRequest"]
    CORE --> H1["HistoryStoreChatHistoryProvider(includeImages = model.supportsImages).load<br/>KoogMessageMapper.toKoogMessages(window, includeImages)<br/>用户 Image part → null（AI 上下文无图，历史存储仍带图）"]
    H1 --> K1["KoogMessageMapper.toKoogPart<br/>Image → Attachment(includeImages=true 时图片仍映射为 Attachment)"]
    K1 --> CAP["KoogModelBuilder.buildCapabilities<br/>supportsImages → LLMCapability.Vision.Image<br/>缺 Image 时 Koog 会拒绝图片消息——本方案在 AI 视图层剔除，请求体无图，天然不触发"]
    CAP --> LLM["LLM 供应商"]
```

## 14. 终端（Terminal）数据流

```mermaid
flowchart LR
    TM["PtyTerminalHub(TerminalManager 实现, JVM)<br/>key→常驻 shell(pty4j, TERM=xterm-256color)"] --> |output 流| TS["PtyTerminalSession"]
    TS --> HUB2["64KB scrollback 环形缓冲<br/>(新客户端 attach 先回放再续流)"]
    HUB2 --> TVM["TerminalViewModel(多 tab 状态机: tab/未读/错误/结束)"]
    TVM --> TV["TerminalView(expect: desktop=jediterm+SwingPanel;<br/>wasm/移动端=遥控端占位)"]
    TV -- "write stdin/resize/kill" --> TS
    Note["生命周期: 会话随宿主进程;<br/>进程退出→OS 关 pty master→SIGHUP→shell 退出"]
```

## 15. 状态机汇总

**Session 状态机**：`IDLE → (sendMessage) RUNNING → (正常) IDLE`；`RUNNING → (可重试错误) IDLE(限流提示)`；`RUNNING → (致命错误) ERROR → (下次 sendMessage 前校验失败)`；`RUNNING → (abort) IDLE`。

**契约层会话状态（ConversationStatus，SnapshotReducer）**：4 值 `Idle / Working / Error / WaitingUser`——`QUESTION_REQUESTED`/`PLAN_APPROVAL_REQUESTED` → **WaitingUser**（同时把流式占位消息 isStreaming 置 false，交互挂起），对应 `QUESTION_RESOLVED`/`PLAN_APPROVAL_RESOLVED` → Working；双侧（进程内与 SSE 遥控端）经 `startSessionStatusSync` 同步驱动侧边栏状态点。**子代理延长 Working（jvm 桥 + SSE 遥控端，2026-10）**：`SUBAGENT_STARTED` → Working（agentId 记入 `runningSubagentIds`，MederiAiCore 用 core `EventType`、ServerAiCore 用契约 `CoreEventType`，逻辑一致）；子代理终态（COMPLETED/ERROR/STOPPED/DISCARDED）移出集合，集合清空且主 turn 不活跃（`mainTurnActive=false`，MESSAGE_COMPLETED/ERROR 置 false、SESSION_UPDATED 置 true）才回 Idle；**MESSAGE_COMPLETED 时子代理集合非空 → 保持 Working**（主 turn 结束但子代理仍在后台跑，侧边栏不误闪 Idle）。**快照层同源（2026-12）**：`ConversationStateReducer` 同步此口径——`MESSAGE_COMPLETED` 读 `snapshot.subagents` 有 RUNNING 则保持 Working 而非置 Idle；`SUBAGENT_STARTED` 置 Working；子代理终态且无流式消息（主 turn 已结束）才回落 Idle。这样 ArUI `projectArConversationRun.isRunning` 与侧栏状态点一致，等待子代理期间会话算「活动中」。ArUI 流尾扫光两态另用 `ArConversationRun.isAwaitingResponse`（= Working && 快照 `awaitingModelResponse`，模型首个输出到达即灭）与 `isCompacting`（= 快照 `compactionRunning`，压缩优先并禁用概览压缩按钮），与 isRunning 口径分离（2026-12）。**整表重读活跃叠加（2026-12）**：两桥 `refreshProjects()`（SESSION_UPDATED/MESSAGE_COMPLETED/MESSAGE_ERROR 触发整表重读 DB/远端真值）经 `Conversation.withRuntimeLiveness` 叠加子代理存续（真值 Idle + 本会话子代理 RUNNING → Working；WaitingUser 优先、Error 不被掩盖），防阶段交付后 DB Idle 把子代理期 Working 冲回 Idle；`runningSubagentIds` 由可变容器改为 @Volatile copy-on-write 快照（collect 协程写、整表重读跨协程读，`RuntimeConversationLivenessTest` 钉矩阵）。

**统一输入（见 §2.1）**：所有发送走 Core 单入口；执行期间输入先落库为 pending，在工具边界/文本输出后的安全点消费。收尾串行检查 pending，存在则继续；只有确认结束才提交最终消息。UI 无待发队列。

**Message 状态机**：`PROCESSING(streaming 占位) → COMPLETED / ERROR`；快照里 isStreaming 对应 PROCESSING。

**Plan 状态机**：`PENDING_APPROVAL → (批准) APPROVED → (spawn 首子任务) IN_PROGRESS → (全子任务 COMPLETED) COMPLETED → archive(plans-done/)`。APPROVAL 先持久化待批准草案，旧版保持活跃。新版批准落盘后旧版进入 VOIDED 并移入 plans-voided/。AUTONOMOUS 的初版与替换版均直接批准落盘。被新草案取代的旧待批准草案进入 VOIDED。

**Subtask 状态机**：`PENDING → (spawn) IN_PROGRESS → (机器 case 比对 PASS / 存量全 MANUAL 直接收口) COMPLETED`；`IN_PROGRESS → (机器 FAIL / 声明 PASS 被拒落 FAIL / PARTIAL) FAILED → (按原 cases 修实现重试 或 write_plan 新版 I/O 契约 / generate_spec 改 spec) 重执行`。`converge_plan` 当前仅对无 cases 的 legacy 计划追加补救子任务，契约计划会拒绝。2026-12-12 终裁：计划层签认退役，存量全 MANUAL 子任务 verify 直接置 COMPLETED 并标注人工验收归看板；legacy 子任务（cases 空 + verification 非空）拒验、不迁移状态。

**ToolCallState（契约层）**：`Pending → Running → Completed / Failed`。

**RemoteServerUiState**：`Idle → Starting → Running(port, portFallback?) / Failed`；**TunnelUiState**：`Idle → Starting → Running(url) / Failed(reason, notInstalled)`（`url` 为公网 HTTPS 地址；`notInstalled=true` 表示本机未装 cloudflared）。


### 工作反馈投影（2026-10-28）

```mermaid
flowchart TD
    CORE[Core 工作开始 / workStartedAt] --> RESP[稳定响应 ID / 标准推理正文工具事件]
    RESP --> SEG[UI 按用户消息分段 / 不跨插话合并]
    RESP --> CHILD[子代理原始事件 / eventJson + sequence]
    CHILD --> REDUCE[与主代理共用 ConversationStateReducer]
    REDUCE --> SEG
    SEG --> TRACE[默认折叠 / spinner + 结构化活动摘要]
    RESP --> STAGE[正常 turn 收尾 / finalMessageId]
    STAGE --> VISIBLE[完整阶段回复外显 / 派发条与交互卡外显]
    STAGE --> CHECK{还有子任务或待唤醒事件?}
    CHECK -->|有| RESP
    CHECK -->|无| END[workCompletedAt / 冻结墙钟]
    END --> TRACE
```

SubagentManager 同步追加 progressEvents 并编号；快照重放后按序号去重，终态不被旧 RUNNING 快照覆盖，空快照成员集合有效。客户端不从普通文本猜消息类型，也不从下一工具事件推测上个工具已完成。


### 对话表现层第二批（2026-10-29）

过程折叠继续由组件本地展开态驱动，新增标准expand/collapse语义不改变Core交付/任务状态。问答仍以外部selectedAnswers为真理源，单/多选、自定义、翻页、提交、取消沿原回调；计划查看与pending批准为独立点击目标，其他状态仅显示真实标签。错误详情/恢复/关闭互不触发；StatusBar继续只读既有TurnStatus和计时锚点，背景任务不参与全局忙态。共享卡壳/动作按钮仅表达视觉，未改send/abort/接续/审批链路。


### 文件与阅读器表现层第三批（2026-10-29）

FilesPanelTabs/ArtifactTabs/DiffFilesContent仍向原VM入口转发选择/刷新；文件卡/树仍经openDocument统一路由，不另建文件打开或任务生命周期。ProjectTreeContent刷新按钮递增refreshTick并使树内容key失效→重新查询同一provider→使用既有query/expandedPaths/activePath渲染；没有把刷新理解成清空阅读位置。图片工具栏只切本地比例，文本工具栏只发复制/导出回调；导出继续原DocumentExporter与exportingNow互斥机制。多文档只减少工具栏重复标题，不修改Markdown正文，也不改变主输入焦点与异步任务接续机制。


### 辅助面板表现层第四批（2026-10-29）

共同Header关闭→原onClose/onDismiss→隐藏面板，不改任务事实；TerminalTabs关闭→原closeTab(key)→终止该shell，和隐藏终端面板分开。终端Route的bootstrap/ensureSession与session.isRunning监听保持，纯视图只显示事实和转发选择/关闭/新增/恢复意图。

子代理停止→按当前agentId持有确认表现态→用户确认且仍RUNNING→原stopSubagent(agentId)；切agentId复位确认，同目标完成也收起并清理确认，不保留过期停止操作。对话正文仍共用ChatListContent与按agentId阅读状态。

浏览器自动化Dock→直接渲染BrowserAutomationPanelContent（不依赖浮动展开）；浮动Popover→同一内容。stop/preview沿原VM入口；状态只读BrowserAutomationUiState，不从结束推导成功。全部步骤使用稳定step.id，用户在底部才跟随追加；流式推理/输出独立滚动。网页宿主BROWSER路由保持，无host显示真实说明；原生PTY/网页遮挡与focus不以组件测试替代实机验收。


### 工作台第五批：诊断与概览步骤（2026-10-29）

资源采集仍由AppState提供ProcessStats → Workspace收集 → SystemInfoBar；点击只改变View本地expanded，默认收起，不暂停/启动采样。原始消息仍由RawMessagesViewModel绑定会话、派生字段与格式化JSON，UI按会话+seq保存展开/复制呈现，复制prettyJson维持原行为；JSON独立工具栏不阻挡阅读。Todo与计划通过WorkspaceTaskStep共用图形表现，状态与数据独立；计划批准、原文、Spec仍发VM原目标，步骤展开按计划ID隔离。所有动作不改变主对话与后台任务并行生命周期。


### 工作台第六批：公共弹层（2026-10-29）

模型/Key/推理/项目选择的数据与VM写入不变，菜单仅委托共享壳/行；原生dismiss独立于选择回调。确认/输入仍由调用方决定关闭和业务操作，公共Dialog只处理布局与原平台dismiss，View本地草稿不变；关闭弹层不产生停止任务意图。Dock点击只发onSelectPanel目标，selected读activePanel，Tooltip不介入选择。Help点击/焦点/hover只控制呈现，Esc/外部点击收起。错误报告仍调用既有formatter构造，复制相同Markdown、提交Bug仍复制并打开相同预填URI，不自动发送Issue。


### 设置S1：布局与设备偏好（2026-10-29）

SettingsDialog仍默认AGENTS，七类路由保留。SettingsOverlay背景点击或显式关闭→原onClose；内容空白拦截穿透不发关闭，关闭设置不发后台任务停止。SettingsWorkspaceContent只发分类选择和关闭，宽窄导航共用同一selectedTab。GeneralSettingsPanel收集AppState.theme/language→纯Content→原setTheme/setLanguage设备本地持久化，未建立第二套配置；SystemSettingsPanel复制原完整值，沿用CopyFeedbackScope反馈。保存/服务/供应商链路无变化。


### 供应商S2a：管理/目录/凭据（2026-10-29）

```mermaid
stateDiagram-v2
    [*] --> Manage
    Manage --> Catalog: 添加供应商
    Manage --> Detail: 选已配置ID（窄屏下钻）
    Detail --> Manage: 返回列表
    Catalog --> Manage: 返回管理
    Catalog --> Preset: 未配置预设
    Catalog --> Detail: 单个已配置内置ID
    Catalog --> Manage: 多个匹配ID集合过滤
    Catalog --> Custom: 自定义端点
    Preset --> Catalog: 返回（清Key草稿、保留目录query/scroll）
    Custom --> Catalog: 返回或取消
    Preset --> Preset: 提交失败，保留Key与真实错误
    Preset --> Detail: AiCore成功，新ID选中/原自动同步
    Custom --> Detail: 原创建成功
```

宽屏Manage/Detail同为已配置列表+原详情；目录替换整供应商工作区，静态preset名单不再常驻管理侧栏。三种查询分别管理providers、presets、models；不互相覆盖。添加/保存同步置saving防重复，期间不能切添加步骤；结果失败不关闭，成功后才回Detail，字段只在Composition中不进偏好。ErrorBoard是统一错误呈现；原详情成功计时只清success，不能误清后来失败。未改变Core/REST/存储契约。


## InkCompose 文本选区与菜单（2026-10）

```mermaid
flowchart TD
    Input[鼠标按下拖动 / 触摸长按] --> Gesture[SelectionGestures]
    Gesture --> Anchor[实际文字布局坐标 → stableId + 字符偏移]
    Anchor --> Range[MarkdownSelectionController 归一化跨块选区]
    Range --> Highlight[可见文本片段高亮 / 触屏手柄]
    Range --> Edge[拖至可见区边缘 → 逐帧滚动内部或父列表 → 重算字符锚点]
    Range --> Menu[右键或触屏松手请求菜单]
    Menu --> Items[按 SelectionMenuAction 数组渲染]
    Items --> Copy[Copy → 全文逻辑索引抽取 → 平台剪贴板]
    Items --> Paste[Paste → 宿主 onPasteRequested → 可编辑目标]
    Items --> Custom[Custom → 开发者回调 + 选中文本]
    Menu --> Dismiss[关闭菜单保留选区]
```

普通触摸滑动不启动选区；正文、代码行和表格单元格共用逻辑选区；TEXT/CODE 字面量入口与 Markdown 使用同一菜单链。没有粘贴目标时 Paste 禁用，不修改只读文档。菜单默认仅 Copy/Paste，自定义数组完整决定内容和顺序，空数组无菜单。


### 供应商S2b：纯详情与表单（2026-10-30）

ProviderSettingsViewModel事实 → Route绑定ProviderDetailActions → ProviderDetailContent/ModelItemRow发原精确目标回调；模型查询/筛选/批量/刷新/自动设置/新增/删除维持原链路。UI按provider.id隔离弹窗与阅读状态，移除正在编辑的model后收起，避免旧目标兜底。同步失败使用共同ErrorBoard，只有刷新恢复动作，无假的dismiss；成功计时仍只清success。

编辑模型按现有权限分支：MANUAL完整onSave → updateModelConfig → 原AiCore；FETCHED其他字段只读、图片onSave → 已有setImageOverride → AiCore.updateProviderModel(supportsImages=...)，不发送被保护元数据。Key编辑保持原名称/端点/JSON原值，只有新Key输入才写入；空Key沿原VM变成null保留，DTO掩码不再作为请求值。Key管理仍按keyId设默认/删除，旋转哨兵不作真实Key呈现。此批没有改Core权威或REST/存储。


### Agents 设置 S3：读取、保存、失败恢复（2026-10-30）

```mermaid
flowchart TD
    Route[AgentSettingsPanel 进入] --> VM[AgentSettingsViewModel]
    VM --> R1[listSubagentConfigs]
    VM --> R2[getSubagentGlobalSettings]
    R1 --> UI[不可变快照到纯 Content]
    R2 --> UI
    UI -->|角色模型 / 推理 / 精确 Key ID| W1[updateSubagentConfig 全量三个字段]
    UI -->|并发步进| W2[updateSubagentGlobalSettings]
    W1 -->|成功，保持角色操作禁用| R1
    W2 -->|成功，保持并发操作禁用| R2
    W1 -->|失败，保留原快照| E[共同 ErrorBoard]
    W2 -->|失败，保留原快照| E
    R1 -->|失败，不作为空配置| E
    R2 -->|失败，不制造默认并发值| E
    E -->|重新读取对应区| VM
```

角色/并发是独立请求区；角色的三个字段通过现有API全量保存，写和回读结束前拒绝下一次角色写，避免旧快照覆盖。模型切换保留该模型支持的原推理值，否则送null；恢复继承提交三个null。Key null/精确ID/`API_KEY_ROTATION_ID` 原样传递Core，UI不解析运行时凭据。配置列表读取失败保留旧快照但禁用写；global读取失败置null，禁止伪装默认2。写失败可保留已确认快照继续操作。并发UI仍1–16；如果Core已有更大值，允许按原步进规则减小，不自动钳制写库。此链路仅设置表现协调，不改变子代理派发/异步工作生命周期。


### Skill/MCP 管理弹窗 P0（2026-10-30）

```mermaid
flowchart TD
    Draft[弹窗局部草稿] -->|非空提交，按原规则trim| Guard[DialogSubmissionState 同步busy去重]
    Guard --> Callback[领域回调]
    Callback --> Store[原SkillStore / McpStore]
    Store --> Core[原AiCore API]
    Core -->|Result成功| Refresh[Store按原流程刷新]
    Refresh --> Close[成功关闭弹窗]
    Core -->|Result失败| Error[保留草稿/目标，显示共同ErrorBoard]
    Error -->|再次提交| Guard
    Guard -->|在途| Disable[禁用字段/确认/取消及Escape外部关闭]
```

安装、目录保存、MCP新增/编辑保持原API与trim边界，MCP JSON内部内容原样传递Core。Skill卸载原回调忽略Result，现回传Result给共用提交协调器：成功关闭、失败留在共同危险确认内显示错误，精确技能名称由Overview原目标传入。局部提交scope随弹窗释放，取消异常不转成失败提示；没有新业务Store或服务端契约。目录挑选取消不保存；挑选期间禁用操作但不冒充正在保存。压缩跳过提示只换共同表现，原单确定/事件路由保持。


### 统一动效偏好与表现生命周期（2026-10-30）

```mermaid
flowchart TD
    Pref[设备 PreferencesStore ui.motion.reduced] --> Hydrate[AppState.hydrate]
    Choice[外观设置 标准 / 减弱] --> Set[AppState.setReducedMotion]
    Set --> Pref
    Hydrate --> Flow[reducedMotion StateFlow]
    Set --> Flow
    Flow --> App[App collect → AppTheme]
    App --> Policy[LocalWorkspaceMotion]
    Policy --> Finite[反馈120 / 展开180 / 面板200；减弱即时]
    Policy --> Loop{running 且可见面积 且非减弱}
    Bounds[布局裁剪后 boundsInWindow] --> Loop
    Loop -->|是| Animate[任务2400单色alpha / 请求1000线性旋转]
    Loop -->|否| Static[静态状态与文字/数量；不创建循环]
```

显隐/终态/设备动效偏好只控制表现，不触发停止任务/阻塞输入/切会话/改工作计时。组件移出组合释放动画；移出裁剪区停止循环，再出现重新开始视觉周期，不把视觉相位当真实进度。此链不经过AiCore/Server，两个设备连接同Core可分别选择动效。窗口失焦与系统偏好自动检测未实现；第三方/原生控件内部不宣称统一。


### 设置 S5：宿主控制与局部草稿（2026-10-30）

```mermaid
flowchart TD
    API[AiCore 项目权限API] --> Projection[AppState.ProjectPermissionStore 每项目投影]
    Projection --> VM[SandboxSettingsViewModel.bindProject]
    Projection --> Composer[输入框权限与计划图标菜单]
    VM -->|真实设置及后端能力| Sandbox[SandboxSettingsContent 两档及四组规则]
    Composer -->|切换档位| Write
    Sandbox -->|用户选择，提交后回显| Write[AiCore.updateSandboxSettings]
    Write --> Store[SandboxApi → SandboxManager → SettingsStore]
    Remote[AppState遥控/隧道流 + 宿主地址] --> Content[RemoteSettingsContent]
    Content -->|密码草稿随原开关提交| Toggle[AppState.setRemoteControl]
    Content -->|Token/domain原值即时提交| Setter[AppState原setter]
    Content -->|开始/停止/失败重试| Actions[AppState原服务/隧道动作]
    Content -->|页面隐藏/切换| None[仅释放表现，无服务动作]
```

沙盒设置已迁移AiCore，遥控端读写执行宿主，读取失败不伪造设置或乐观放权；RemoteControlHooks仍是遥控宿主能力。遥控缺LAN地址只说明，不构造假LAN；隧道没有URL但已运行时仍允许原停止动作。密码显隐不保存/重启，密码编辑仍需关闭再开启生效；连接器 Token 和域名即时保存，API Token 在启动隧道时单独保存。内嵌 server 端口回退和密码门沿用原机制，隧道配置和自动恢复见 §10。设置View验证使用fake AiCore/callbacks，不启动产品server。


### R03a：一次性效果路由（2026-10-30）

```mermaid
flowchart TD
    VM[WorkspaceViewModel既有UI命令入口] --> Ch[Channel UiEffect · 稳定receiveAsFlow]
    Ch --> Host[MainScreen Route唯一rememberWorkspaceEffectState]
    Host --> Settings[settingsVisible → SettingsDialog]
    Host --> Notice[compactionNotice → 原提示]
    Host --> Menu[projectMenuExpanded]
    Menu --> Workspace[Workspace三种布局]
    Workspace --> Composer[ChatInputCard欢迎/有消息分支]
    Composer --> Selector[受控ProjectSelectorMenu]
    Selector -->|打开/关闭、选择或目录入口| Local[updateProjectMenuExpanded]
    Local --> Menu
    Settings -->|关闭| Close[仅改Route本地状态，不发命令]
    Notice -->|确定/关闭| Close
```

输入框不再与MainScreen竞争receiveAsFlow，也不再用递增openRequest重开菜单。原先计数大于0的菜单关闭后，重建输入分支仍可能再次执行LaunchedEffect并重开；现在同一bool已经false，重建叶子保持关闭，只有新命令或按钮才打开。Route重组不换收集器，切会话不重播已消费命令；窗口卸载取消收集，新的未消费缓冲命令仍按原Channel语义交给下次Route。目录选择前先关闭菜单，再发原回调。Core/会话/输入/压缩业务生命周期与原生目录选择机制不变。


### R03b：后台任务查询订阅、会话与停止隔离（2026-10-30）

```mermaid
flowchart TD
    Route[Workspace Route · 概览偏好已加载且可见] --> Lease[observe租约；最后释放只暂停查询]
    Attach[WorkspaceViewModel.attach] --> Bind[Presenter.bind session]
    Lease --> Job[唯一当前poll Job]
    Bind --> Job
    Job --> Ready[等待Core ready]
    Ready --> Read[listBackgroundTasks session · 串行]
    Read --> Guard{session与generation仍有效?}
    Guard -->|否| Ignore[丢弃迟到结果]
    Guard -->|是| State[对应会话任务快照/错误]
    State --> Wait[等待2秒或合流刷新信号]
    Wait --> Read
    State --> UI[纯概览Content]
    UI -->|用户停止精确running任务| Stop[捕获session+taskId，逐ID去重]
    Stop --> Core[原AiCore.stopBackgroundTask]
    Core -->|成功| Refresh[当前仍同会话时刷新；不造终态]
    Refresh --> Wait
    Core -->|失败| Err[原会话逐ID stopErrors，直到重试成功或关闭]
    Err --> UI
```

取消查询/隐藏概览/切会话不调用Core停止。旧请求即使NonCancellable晚返回也被代际拒绝；同会话隐藏再显示也形成新代际。用户明确发出的停止不受query租约取消影响，结果只回原session；新会话不能发出旧任务ID停止。成功读取不清停止错误。查询失败保留最近成功任务快照并显示错误，不假空成功；取消不伪装失败。首次加载用共同等待指示，有快照后定期刷新静默以避免周期布局跳动。对话输入/主turn生命周期与后台任务执行不变。

### R03c：点击报告后的本地读取流（2026-10-30）

```mermaid
flowchart TD
    Event[事件卡点击，只传title] --> VM[VM按session+event构造ReportRequest]
    VM --> Kind{后台事件且无独立报告?}
    Kind -->|是| Text[按原事件正文打开Text]
    Kind -->|否| Tab[Report产物立即打开]
    Tab --> Loader[ReportLoadPresenter.select]
    Loader --> Cached{请求和来源身份匹配缓存?}
    Cached -->|是| Display[纯ReportReaderContent]
    Cached -->|否| Read[Default dispatcher宿主readTextResult]
    Read --> Guard{活动目标和Entry代际仍有效?}
    Guard -->|否| Ignore[忽略旧返回，不改标签或选择]
    Guard -->|是| Result[Content / Missing / Error]
    Result --> Display
    Display -->|显式重读| Retry[强制新代际读取]
    Retry --> Read
    Switch[换文档/隐藏面板/换会话] --> Cancel[取消读取，Loading回Idle]
    Cancel --> Guard
```

报告完成不触发文档选择，不阻塞主对话和后台任务。关闭只取消本地读取，重新打开复用缓存或原来源继续读取；旧会话标签不误用新项目根。异常与缺失明确区分，摘要单独标明来源并保留原值，不当全文；后台任务原始事件正文不经过报告缺失分支。原复制/导出流程保持。

### R02a/b阅读上下文切换（2026-10-30）

```mermaid
flowchart TD
    Intent[打开/选择文档] --> Owner{当前阅读归属}
    Owner -->|已有会话| Session[ReaderOwner.Session]
    Owner -->|新对话| Draft[ReaderOwner.Draft 当前project]
    Session --> Store[VM不可变ReaderPresentationState]
    Draft --> Store
    Store --> Projection[当前活动Text叠加Core实时投影，Report叠加读取状态]
    Projection --> View[纯ReaderPanelContent]
    View -->|选择/重读| Intent
    Switch[切会话/项目] --> Cancel[使请求序号失效，清待确认，暂停报告读取]
    Cancel --> Owner
    File[异步文件读取捕获owner与provider] --> Guard{owner与序号仍匹配?}
    Guard -->|是| Store
    Guard -->|否| Ignore[忽略，不打开文档/确认]
    First[首发创建成功且仍在原草稿] --> Promote[Draft标签移交新Session，删除旧draft条目]
    Promote --> Store
```

Core快照不参与本地文档列表/选中ID合并，因此不冲掉用户选择。明确关闭Dock不丢文档，切回恢复原会话选择，报告仅在阅读器可见时继续加载；主对话与后台工作互不阻塞。本批保留原Dock兼容归属及导出流程，不把纯View接口误称为全部Route/Screen迁移。

### R02a/b diff查询的可见性与范围（2026-10-31）

```mermaid
flowchart TD
    Open[打开全会话或指定messageId的变更] --> Dock[立即打开DIFF面板]
    Open --> Request[DiffPresenter记录session+messageId与初始文件路径]
    Dock --> Visible[setVisible true]
    Visible --> Load[Core getFileDiffs 原查询契约]
    Request --> Load
    Load --> Guard{仍为当前session/代际且可见?}
    Guard -->|否| Ignore[忽略返回，不打开Dock]
    Guard -->|是| State[成功快照/真实空结果/错误反馈]
    State --> UI[纯DiffQueryContent]
    UI -->|刷新/重试| Same[保留当前messageId与有效选择]
    Same --> Load
    Leave[关闭/其它面板/切会话] --> Cancel[取消查询并推进代际]
    Cancel --> Guard
    Return[切回同会话] --> Cache[恢复范围/选择/内容]
    Cache -->|此前未完成且面板可见| Load
```

查询完成不调用updateActiveDockPanel，避免关闭后回弹或新会话被旧结果覆盖。同范围刷新保留最近快照，新范围清旧内容；失败不当成成功空结果，取消不当失败。停止/回滚/任务执行链路不变，后台工作与主对话不受影响。主对话错误归属另批处理。

### R02a/b主对话错误与操作反馈（2026-10-31）

```mermaid
flowchart TD
    Core[会话Core快照错误事实] --> Accept[按Session接受ErrorState投影]
    Op[发送/创建/回滚的用户操作] --> Ticket[捕获原Session或Draft与sequence]
    Ticket --> Await[原Core接口照常执行]
    Await -->|失败| Guard{原目标sequence仍有效?}
    Guard -->|是| Local[仅写原目标本地错误]
    Guard -->|否| Ignore[忽略过时反馈，不取消Core结果]
    Accept --> State[当前owner只读错误投影]
    Local --> State
    State --> UI[原ErrorBoard与ErrorDetailDialog]
    UI -->|关闭| Dismiss[记录具体Core错误身份，清本地提示/详情，递增sequence]
    Dismiss --> State
    Core -->|同一错误快照| Keep[保留用户关闭]
    Core -->|不同非空错误| Fresh[新错误可见，旧票据失效，旧详情关闭]
    Fresh --> State
    Switch[切会话或新对话项目] --> Bind[换owner，关闭离开目标的详情]
    Bind --> State
```

本地失败不继承Core诊断/ID/断流“继续”能力；Core为运行错误事实唯一来源，关闭不修改Core。创建失败归原项目Draft，创建后的发送失败归新Session。回滚成功仅在原会话/输入上下文、票据、草稿文本与附件都仍匹配时恢复编辑，避免迟到结果覆盖新会话或后来输入；Core回滚本身不受UI守卫取消。发送接纳/稳定ID/对账与后台异步工作机制保持。


### Linux 命令沙盒准备与执行（2026-10-31）

```mermaid
flowchart TD
    Shell[ShellTools 前台/后台/验证命令] --> Permission[ExecutionPermissions 按当前模式授权]
    Permission -->|default 或批准network| Wrap[CommandSandbox.wrap]
    Permission -->|完全访问或批准off| Plain[有黑名单仍强制后端 否则裸跑 + 进程组包装]
    Wrap --> Version[LinuxCommandSandbox: bwrap 版本探测]
    Version --> Roots[canonical 白名单校验及精确创建缺失目录]
    Roots --> Probe[只读根/可写bind/保护ro-bind/dev/proc + 默认net namespace及seccomp完整烟测]
    Version -->|失败/超时| Error[保留原始错误；命令不执行]
    Roots -->|非法路径或创建失败| Error
    Probe -->|失败/超时| Error
    Probe -->|通过；本次后端实例缓存配置| Exec[setsid + 同一挂载配置 + shell 命令]
    Exec --> Registry[ProcessRegistry 登记与原有回收链]
    Error --> Foreground[前台返回 exitCode=-1]
    Error --> Background[后台返回启动错误；不创建任务]
```

版本探测与完整烟测各限 10 秒。Linux 不再降级裸跑，不把失败统一归因于 AppArmor；安装或修正宿主配置后，下个 turn 重新探测。macOS使用可信内联Seatbelt profile，默认无命令网络；Windows受限后端未实现，失败即停，仅显式off批准/完全访问可无沙盒运行。


### 宿主权限与并发批准（2026-11-01）

```mermaid
sequenceDiagram
    participant UI as 设置或对话UI
    participant Core as AiCore / SandboxApi
    participant M as SandboxManager
    participant T as 文件/命令/验证工具
    participant OS as OS沙盒
    UI->>Core: updateSandboxSettings(projectId, 两档/四组规则/version)
    Core->>M: 校验→SettingsStore持久化→内存与代次提交
    M-->>UI: 设置变更事件；旧待批SETTINGS_CHANGED
    T->>M: 当前配置+代次 / 必要时注册独立requestId
    M-->>UI: EXECUTION_APPROVAL_REQUESTED（子代理归父会话）
    Note over M,T: 多请求独立等待，状态锁不跨await
    UI->>Core: resolveExecutionApproval(原conversationId,requestId,approved)
    Core->>M: 校验归属/活体/代次，仅处理此ID
    M-->>UI: EXECUTION_APPROVAL_RESOLVED
    M-->>T: 唤醒原调用
    T->>T: 核对代次、canonical目标与取消状态
    T->>OS: 按已授权边界执行
    Note over M,UI: 快照取活体表；重启不从历史恢复授权
```

主turn finally仅cancelExecution自身；abort/rollback清理本会话子代理与全部待批，新用户输入仍走统一sendMessage接纳入口。后台子代理仍有待批时，主turn阶段交付/其它delta/解除另一交互都不能撤销WaitingUser或折叠审批卡。文件批准前不mkdir；补丁整体收齐源/移动目标再申请；network仅打开该命令网络，off/FULL解除默认文件沙盒，但显式项目黑名单仍禁止读写。


### 项目权限控制与窄屏输入栏（2026-11-01）

项目侧栏三点菜单或执行权限下拉 → OpenProjectSettings(projectId) → 窗口路由 ProjectSettingsPanel → SandboxSettingsViewModel.bindProject → ProjectPermissionStore.state(projectId)。输入栏用当前对话所属项目（新对话用选中项目；已有对话归属尚未加载时不回退到其它项目），共享同一投影；无需依赖打开设置页才能加载。模式/四组规则提交经 AiCore 带 version 保存，成功才回显；SANDBOX_SETTINGS_CHANGED 按 payload.projectId 回查，不会使其它项目配置或草稿失效。

输入框顶栏按空间折行，分别显示项目、实时工作区标签、沙盒档位和计划审批状态。两个权限各自打开菜单并沿原业务链路保存；手机输入选项 sheet 直接显示相同选项。自动档根据键盘安全区和文本实际折行限制高度，最大档复用同一编辑器并占满对话区，缩放窗口跟随新约束；底栏的单一动作用向上、向下箭头和「展开」「收起」切换。项目设置在窄屏占满可用区域，规则编辑器随可用宽度回流。

切换到尚未收到首帧快照的会话时，尚未 attach 的状态只占用实际对话区域来显示加载占位。输入框和概览均在首帧提交后挂载；可直接使用缓存快照的会话跳过占位。

执行工具先读取所属项目快照 → 路径/命令显式拒绝则失败 → default受限执行或匹配允许前缀免提升审批 → 其余network/off/越界写注册一次申请。设置变化仅取消该项目申请、递增该项目代次；启动/落盘前复核。不同项目保持独立。


### Worktree 创建、Handoff 与崩溃恢复流程（2026-11-02）

```mermaid
sequenceDiagram
    participant UI as 会话UI / Presenter
    participant Core as MederiAiCore / WorkspaceApi
    participant WM as WorkspaceManager
    participant Git as GitWorkspaceDriver
    participant DB as WorkspaceStore / DataDatabase
    participant Turn as TurnExecutor

    Note over UI,WM: 1. Durable-first 首次消息接纳
    UI->>Core: createConversation(input with WorkspaceDraftSelection)
    Core->>DB: 持久化 Session (REQUESTED) + 第一条用户消息
    DB-->>UI: 消息成功落盘（防止断线丢失用户意图）
    Core->>WM: prepareWorkspace(workspaceId, ...)
    WM->>Git: 校验baseCommit / 锁定仓库
    WM->>Git: 创建独立工作树检出 (CREATE_CHECKOUT)
    WM->>WM: 复制环境与包含文件 (COPY_CONTENT)
    WM->>WM: 执行环境 setup (SETUP，若需审批则等待审批门禁)
    WM->>DB: 原子 CAS 提交绑定 (COMMIT_BINDING)
    WM-->>Core: 工作区 READY
    Core->>Turn: 启动主模型执行 Turn

    Note over UI,WM: 2. 双向 Handoff 事务流程
    UI->>Core: previewHandoff(sessionId, targetKind, targetBranch)
    Core->>WM: 生成 HandoffPreview（含改动量、冲突、受影响会话，60s 过期）
    WM-->>UI: HandoffPreview
    UI->>Core: executeHandoff(previewToken, stopAffectedSessions)
    WM->>WM: 校验 previewToken 与 dirty 目标（脏目标硬拒绝）
    WM->>Git: 转移分支检出所有权与暂存/未跟踪状态
    WM->>DB: 原子提交新会话工作区绑定与操作记录
    WM-->>UI: 成功切换工作区

    Note over UI,WM: 3. 崩溃恢复与取消
    Core->>WM: 初始化扫描未决操作
    alt 目标工作区与后像一致
        WM->>DB: 幂等提交绑定并清理操作
    else 存在未知外部变动或损坏
        WM->>UI: 报告 RECOVERY_REQUIRED
        UI->>Core: executeRecovery(KEEP_VERIFIED_CURRENT 或 RESTORE_TO_NEW_MANAGED)
    end
```

**执行租约与操作日志（RF-04/RF-06/RF-07，2026-11-02 整改）**：
- **Turn 执行租约（RF-07）**：`TurnExecutor.runTurn` 对解析出的执行工作区 checkout 调用 `WorkspaceLeaseManager.acquireExecutionLease`，为**整个 turn 时长**持有执行租约，`finally` 中释放（不早于工具/子代理/收尾清理）；子代理 TurnExecutor 继承同一 `leaseManager`。归档/配额经 `withManagementIntent` 先设置管理意图并**等待 active 执行租约归零**后再快照——快照包含等待期间的 late writes；等待超时抛 `WORKSPACE_BUSY`（turn 正确启动失败，不静默降级）。
- **Archive 流程（持久 RUNNING 日志，任意点崩溃可恢复）**：持久化 RUNNING + `ArchivePlan`（phase=SNAPSHOT）→ `captureSnapshot`（PREIMAGE 含 ignored）→ 回填 `snapshotId`（phase=CLEAN_SOURCE）→ `git worktree remove --force` → remove 后、数据库提交 ARCHIVED 前先持久 COMPLETE 阶段日志 → 提交 `ARCHIVED`（generation+1）+ `SUCCEEDED`。崩溃恢复（`recoverSingleOperation` ARCHIVE 处理器）：checkout 已删 + snapshot → 幂等完成；checkout 仍在 + snapshot → 重试 remove；无 snapshot → 安全回滚 READY；未知态 → RECOVERY_REQUIRED。
- **Handoff 流程（持久 RUNNING 日志）**：`withManagementIntent`（QUIESCE）→ 持久化 RUNNING + 完整 `HandoffPlan`（phase=SNAPSHOT）→ 捕获源转移/源 preimage/目标 preimage 快照 → 回填三个 `snapshotId`（phase=SWITCH_TARGET）→ 物化转移快照到目标 → 核验目标后像（verifyTargetMatchesTransfer + 源清源核验）→ CLEAN_SOURCE（先持久 phase=COMMIT_BINDING 再提交绑定）→ `SUCCEEDED`。恢复：目标与 `acceptedTargetSnapshot` 完全匹配且源 clean → 幂等 COMMIT_BINDING；CLEAN_SOURCE 前中断且无外部篡改 → 双端 `rollbackCheckout` 回滚 preimage；未知外部变化 → RECOVERY_REQUIRED（保留双方快照）。
- **Restore 流程（持久 RUNNING 日志）**：持久化 RUNNING + `RestorePlan`（phase=CREATE_CHECKOUT）→ `restoreToLinkedWorktree`：在原仓库 common-dir 以 `git worktree add --detach <target> <headOid>` 注册 detached linked worktree（非 `git init` 独立仓库），再 `materializeSnapshotIntoCheckout` 物化文件/index/符号链接 → 核验原 common-dir、HEAD、暂存区和快照条目后提交 `READY`（generation+1）与 `SUCCEEDED`。重启恢复复用同一核验，失败则标记 RECOVERY_REQUIRED。用户选择从快照恢复到新副本时，在配置的受管根下注册新副本，核验后以 CAS 提交会话绑定，保留两边原目录。

工作区执行约束：
- 零隐式回退：Managed 准备失败绝不静默回退到 Local 执行。
- 稳定产物根：`.mederi/plans` 与 Notebook 等产物根独立于工作副本路径，跨工作区与 Handoff 保持稳定。
- 子代理继承：子代理会话完全继承父会话的工作区根与执行世代。
- 权限只读投影（第四轮 N01）：沙盒重映射使用纯内存投影（VerifiedWorkspaceRoot + SandboxPaths），绝不持久化污染项目 config.db 黑名单配置。
- 租约严格先于进程启动（第四轮 N02）：后台命令启动前必须 acquireExecutionLease，租约被拒绝时进程绝不启动。受租约保护的前台命令及环境脚本在返回前收割进程组。需要跨 turn 运行的命令使用显式后台任务。shell 先退出时，后台任务等待其进程组结束或超时收割，再归还租约。
- 显式管理所有权（第四轮 N02）：管理操作独占持有不可伪造的内部 ManagementPermit，常规 action 遇管理意图硬拒绝为 BUSY。
- 取消管理操作或环境脚本时，先停止并等待运行协程收尾，再重读持久日志。在管理意图内决定完成既有提交、取消或隔离；已完成终态不被旧取消请求覆盖。
- 环境动作携带当前发起会话。缺少会话且需要提升权限时返回失败，审批不会挂到虚构会话上。
- 归档先比较从已捕获内容计算的 PREIMAGE 指纹与当前磁盘状态，发布快照后、移除副本前再比较。采集期间或之后的未知修改都会阻止移除。
- 完整恢复与防写穿（第四轮 N03/N04）：归档快照前像完整覆盖 ignored/symlink/mode；安全物化统一原语防 symlink 写穿并支持类型互换；恢复扫描不重放旧成功历史，崩溃后根据写入日志判定 RECOVERY_REQUIRED，严格核验 index、墓碑与工作树注册完整性。
- 窄屏与代次安全（第四轮 N06）：320dp/280dp 触达 $\ge 44\text{dp}$，所有工作区对话框请求受代次守卫保护，失效请求绝不写入状态。


### LLM 临时故障重试（2026-11）

`TurnExecutor.retryWrapped` 统一包装主 turn、子代理与压缩请求（子代理并非无重试）：先经 `ProviderRetryPolicy.inspect` 分类（余额/消费限额、明确日配额与服务端false等停止），可重试且尚未输出首帧时无限重试。等待优先级为 `retry-after-ms` → `Retry-After` 数字秒/HTTP-date → Google `RetryInfo.retryDelay`，采用服务端下限加 0～1 秒抖动；无有效指令才每次独立均匀随机 0～30 秒（无指数退避，server 可覆盖兜底等待边界）。每次请求局部 Long 计数，从 1 开始；`STATUS{scope=provider,code=RETRYING,attempt,message,delayMs}` 不含次数总额。恢复首帧（非流式为请求返回）或异常/取消退出发 `RETRY_FINISHED`，同一跨平台 reducer 清 statusHint、收起输入框上方重试条；下次请求重新计数。停止按钮原链路取消 turn Job（含子代理级联取消），可取消 delay；零延迟循环每轮显式 ensureActive。首帧后失败、鉴权/参数等确定性错误仍直接上抛，避免重复输出与无效请求。 具体网络根因包含 cause 链中的 EOFException/ClosedChannelException，首帧前允许重试；显式HTTP永久拒绝优先于这些IO根因。首帧后不重放原请求；TurnExecutor 对 PREMATURE_CLOSE / NETWORK_ERROR（含静默缺结束标记）在已有正文或推理时最多追加一次 Continue，从保留的历史继续。恢复耗尽、长度截断及空交付均发 MESSAGE_ERROR，不能发成功完成事件。

```mermaid
flowchart TD
    H[Chat/Responses/Google HTTP失败] --> M[唯一HTTP工厂保留白名单headers/body到异常cause链]
    M --> P[统一ProviderRetryPolicy解析结构化失败]
    P -->|明确不可恢复/长期配额/x-should-retry=false| E[原异常上抛，错误面板反馈]
    P -->|可重试且未输出首帧| A{有效retry-after-ms?}
    A -->|是| W[服务端下限 + 0~1s抖动]
    A -->|否| B{有效Retry-After秒/日期?}
    B -->|是| W
    B -->|否| C{有效Google RetryInfo?}
    C -->|是| W
    C -->|否| R[独立随机0~30s]
    W --> S[STATUS RETRYING含实际delayMs]
    R --> S
    S --> D[可取消delay后重发；仍失败重新解析本次指令]
    D -->|恢复首帧/结束| F[RETRY_FINISHED清条，下一请求从1计数]
    D -->|失败| P
```

### 新会话子代理设置与首发保存（2026-11-04）

```mermaid
flowchart TD
    A[点击常驻子代理设置齿轮] --> B{已有会话ID?}
    B -->|是| C[读写会话配置 即时保存]
    B -->|否| D[读系统默认 合并内存草稿覆盖]
    D --> E[修改或恢复默认 只改草稿 不创建会话]
    E --> F[首次发送]
    F --> G[按现有流程创建会话 获得ID]
    G --> H[写入首发时捕获的子代理覆盖]
    H --> I[发送主消息 清理已移交草稿设置]
```

### 子代理错误保真传递（2026-11-04）

```mermaid
flowchart TD
    A[TurnExecutor失败] --> B[ErrorCollector ErrorRecord]
    B --> C[MESSAGE_ERROR error/errorId/fullDiagnostic]
    C --> D[Runner仅返回一行失败原因给父模型]
    C --> E[Manager记录并转发标准子事件]
    F[Runner外部异常] --> G[Manager统一收集ErrorRecord]
    G --> E
    E --> H[SubagentTracker 聚合/快照重放保留诊断]
    H --> I[子代理ErrorBoard 详细报告]
    I --> J[共用ErrorDetailDialog 完整日志与Bug反馈]
    E --> K[getReport供人读取完整诊断]
```

子代理失败的模型通道只携带简短错误类别/原因，`formatSubagentEventMessage` 不注入 errorId/fullDiagnostic/堆栈；UI 事件、快照和人的 getReport 接口保留完整诊断，通过“查看详情”展示。历史对话中的旧诊断不在此流程中自动修改。


### 工作过程显示投影（2026-11-04）

`computeChatItems` 先按 Core 既有交付标记分出交付、提问和审批，再将过程交给 `WorkTraceCard`。处理顺序为原始步骤 → 普通进展、推理、文档或连续明细组 → 折叠明细组 → 按原顺序展开单项参数与结果。首行 `<!-- mederi:work-note -->` 只标识可选旁白，普通文本保持可见，不执行额外模型请求或改写历史。工作过程含可见进展时，在等待子代理和交付后继续默认展开；只有明细时沿用原默认收起规则。用户仍可手动收起整个过程。思考头只显示状态，完整推理在展开区；工具失败可在所属组的计数与单项详情查阅。


### 首响应前即时反馈（2026-11-04）

发送建立本会话乐观输入 → 现有 `TurnStatus.Sending` → `computeChatItems` 在用户气泡后直接显示空步骤等待行；Core Working 已确认而尚无 assistant 时也显示。assistant 到达后由实际过程接续，不重复占位；发送失败按 ID 清除乐观输入后撤掉等待行。此投影不写入历史、不伪造 Core Working、不参与接纳或调度。等待期间使用输入提交时间，Core 提供工作起点后使用 Core 起点；空步骤栏保留加载图标，无空展开区。


### 主动取消反馈（2026-11-04）

Core 保留 MESSAGE_ERROR/CANCELLED 事件与内部审计诊断 → 公共 reducer 结束流式与计时、会话回 Idle → 清错误展示字段；不将取消投影为故障、断流继续或最终答案。JVM 最近错误快照同样过滤取消的展示字段，遥端重连/切回会话不再出现取消报告。真实故障仍通过单行 ErrorBoard 提示，详情和恢复入口在同一行。

### 推理中断恢复与失败终态（2026-11-05）

```mermaid
flowchart TD
    A[主/子 turn 推理或正文输出] --> B{网络中断或缺结束标记?}
    B -->|是| C{已有输出且本 turn 未续写?}
    C -->|是| D[保留历史并追加 Continue，最多一次]
    D --> A
    C -->|否| E[MESSAGE_ERROR 保留原始诊断]
    B -->|否| F{有完整正文交付?}
    F -->|是| G[MESSAGE_COMPLETED + finalMessageId]
    F -->|否：length/incomplete/空回复| E
    E --> H[子 Runner 返回失败摘要]
    H --> I[Manager 根据 MESSAGE_ERROR 或失败协议标记 ERROR]
    I --> J[SUBAGENT_ERROR，UI 显示失败]
```

图节点对纯推理 delta 安全重建；流抛错时先持久化已生成正文/推理再抛原异常，确保续写历史包含中断内容，不执行中断的工具调用。

Runner 兼容旧 MESSAGE_COMPLETED 中已有的 error/errorId/fullDiagnostic，不用通用“无完整响应”错误覆盖原始诊断；Manager 不仅依赖返回字符串前缀，还读取标准 MESSAGE_ERROR，禁止失败事件被普通返回文本误判为成功。

### 原始供应商错误的主/子代理传播（2026-11-05）

```mermaid
flowchart LR
    W["HTTP 成功响应 / SSE data"] --> P["错误信封预检：Chat / Responses"]
    P -->|供应商错误| E["LLMClientException + KoogHttpClientException
保留原始 errorBody 与可用错误码"]
    E --> R["既有首帧前重试判断"]
    R -->|不可重试或已输出| C["ErrorCollector
完整错误体 + 分类 + 人用诊断"]
    C --> M["MESSAGE_ERROR"]
    M --> S["子代理进度 / SUBAGENT_ERROR"]
    S --> F["父事件：摘要 + 原始供应商错误体"]
    M --> U["客户端完整诊断报告"]
```

错误帧不再作为正常 End(error) 留到 response_completion 生成抽象 STATE 错误。无供应商错误详情时保留原始失败响应并明确缺失，不推测原因。该改动不改变已消费流的重放及有限续写边界。读取/地图策略由三个 turn 角色共用系统提示词引导，按既有项目地图定位、批量读取，并在代码变更交付前增量维护相关条目；只读研究员向父代理报告待更新条目，不写盘。

### 批量读取减少模型往返（2026-11-05）

```mermaid
sequenceDiagram
    participant L as LLM
    participant B as batch
    participant T as 原有文件/命令工具
    L->>B: 一次调用，多个独立 calls
    par 独立成员
        B->>T: read_file / list_directory
    and 独立成员
        B->>T: foreground bash（原沙盒/审批）
    end
    T-->>B: 每项输出或错误
    B-->>L: 全部结果按输入顺序一次返回
    Note over L: 收齐后再发起下一轮推理
```

工具可用性取本角色及请求工具列表交集。主/子代理先列齐当前步骤的已知操作，多个受支持的独立操作集中用一次 batch，其他独立工具可在同一响应并发。子项失败仅补缺失结果，取消传播至整批。固定顺序且只检查退出码的前台命令可由一次 bash 执行，依赖结果内容的决策仍分轮。正式计划中，已就绪的独立 spec 和无资源冲突的验证分别合并到同一响应，保留单发 write_plan、先保存 spec 后派工的边界。请求执行不加入人工延迟。

本轮模型在构建静态提示词前从供应商目录解析。模型启用「按请求次数计费」时，静态提示词改用按次成本说明和更宽的批读范围，整批读取后再筛选证据。未开启的模型使用常规批读。主代理、执行器和研究员根据各自本轮模型选择策略，动态环境段不承担上下文预算注入。

### 本地空闲超时自动续写（2026-11-05）

```mermaid
flowchart TD
    IDLE["连续 5 分钟无 SSE 活动"] --> STOP["本地超时取消当前请求 / 清理流"]
    STOP --> ESCAPE["RetryableLLMClient 不重放原请求"]
    ESCAPE --> TURN["TurnExecutor 捕获本地超时信号"]
    TURN --> BUDGET{还有自动恢复预算?}
    BUDGET -->|是，即使尚无正文或推理| CONT["同会话持久化英文 Continue"]
    CONT --> RESUME["从历史继续，保留已完成工具结果"]
    BUDGET -->|否| ERROR["MESSAGE_ERROR / 子代理错误，保留原始诊断"]
```

OpenAI Chat/Responses 按原始行重置，Google 原生接口按 SSE 事件重置，两者均计入心跳注释。与已有断流/网络恢复共享一次预算；本地等待超时不再卡在首帧前请求级重试，也不因无输出直接失败。用户取消仍原样传播，不触发 Continue；非本地超时的重试与续写条件保持既有行为。

Google 原生 SSE 正常结束却没有 End 时，适配器补充观察到的分块数和可用的响应 ID。ErrorCollector 将缺帧归为可恢复断流，TurnExecutor 即使未收到首帧也可消耗同一个一次性 Continue 预算。若 Google 已返回 promptFeedback 拦截或流内 error，直接保留原始错误体并按供应商错误处理。

### 模型响应数据非法：Harness 反馈 + 自动重试一次（2026-12）

```mermaid
flowchart TD
    REQ["对话模型流式请求（首轮或工具结果后的后续请求）"] --> DECODED{"响应数据解码失败?"}
    DECODED -->|否| NORMAL["正常继续"]
    DECODED -->|是，SSE 事件或响应体类型| MARK["策略采集入口包装为模型响应数据错误"]
    DECODED -->|是，工具参数或压缩等辅助调用| OTHER["保持现状：工具参数自纠循环或如实报错"]
    MARK --> BUDGET{"本轮数据重试预算（独立 1 次）尚可用?"}
    BUDGET -->|是，首次| DIAG["记录首次失败诊断（ErrorCollector）+ 保留已流出的半截回复"]
    DIAG --> FEEDBACK["追加英文 Harness notice 反馈消息（明确非用户消息、不含原始响应值）"]
    FEEDBACK --> RERUN["自动重跑本轮一次"]
    RERUN --> REQ
    BUDGET -->|否，第二次失败| ERROR["会话 ERROR + MESSAGE_ERROR，保留原始完整诊断"]
```

该恢复只覆盖主代理/子代理对话轮次内的模型响应数据解析失败；工具参数坏 JSON 沿用既有同轮自纠机制，压缩、自动改名等辅助调用仍按原有错误出口处理。重试成功时不向用户报错，但首次失败保留诊断记录；重试耗尽才如实报错。与断流/空回复的 `Continue` 续写预算各自独立。

### stop 但没有有效正文的恢复（2026-11-05）

```mermaid
flowchart TD
    E["模型响应结束"] --> R{"正常结束标记 stop/completed/end_turn?"}
    R -->|否| OTHER["既有截断/错误/断流处理"]
    R -->|是| B{"存在非空正文且无工具调用?"}
    B -->|是| DONE["正常确认交付"]
    B -->|否| T{"无有效正文且无工具调用?"}
    T -->|否| FAIL["不把待执行工具伪装成交付"]
    T -->|是| DIAG["记录正文/推理长度、工具数量、结束原因"]
    DIAG --> BUDGET{"统一的一次恢复预算尚可用?"}
    BUDGET -->|是| CONT["同会话追加英文 Continue，保留历史继续"]
    BUDGET -->|否| ERROR["保留具体诊断，汇报失败"]
```

流式图在无工具调用时直接检查 Steering 并结束本次执行，无需生成空正文占位符。TurnExecutor 根据实际正文与结束原因判断是否已交付，纯推理、空响应可自动索取正文一次。恢复不依赖“供应商故意截断”的假设，不对 length、content_filter 或已提供有效正文的正常回复盲目续写。

### batch 的显示展开（2026-11-05）

Core 历史与事件仍保留一次 batch 调用及聚合 JSON 结果。客户端 commonMain 的 computeChatItems → expandBatchToolCall 将 calls 与索引化 results 对账，生成多个普通 ToolCallUi → ToolCallsBlock 按成员展示原工具行。父调用参数未完整到达时暂不显示外壳，运行时按父阶段显示成员。完成结果按成员映射成功或失败，保留独立输出。无法展开的失败调用显示「调用工具（失败）」并保留原始诊断。子代理详情复用同一条投影与渲染链。该显示展开不会触发任何工具或模型请求。

### 结构化验收闭环

```mermaid
flowchart LR
    Draft["计划草案<br/>子任务 cases（输入→观测点→预期）+ checkCommand + baselines"] --> Approval["批准计划版本"]
    Approval --> Spec["生成 Spec 并执行"]
    Spec --> Verify["无条件执行 checkCommand，stdout JSON 逐 case 比对机器 case<br/>声明 PASS 而机器 FAIL 则拒存 PASS 落 FAIL<br/>存量全 MANUAL 直接收口 COMPLETED，legacy 拒验"]
    Verify --> Log["追加逐 case 运行与观测记录；机器全过而模型非 PASS 标 machineMismatch"]
    Log --> Report["独立验收证据报告"]
    Log -- "实现偏差" --> Remedy["修实现后按原 cases 重试<br/>converge_plan 追加补救子任务（契约/legacy 均开放）"]
    Remedy --> Spec
    Log -- "方案或 I/O 契约需要改变" --> Draft
```

任务完成以批准 case 的逐条实测为依据：Exact 严格相等、Range 闭区间可单边；2026-12-12 终裁计划层签认退役，存量全 MANUAL 子任务直接收口为 COMPLETED，人工验收归看板。失败后可对同一计划按原 cases 重试；要改预期或取证命令则提交 write_plan 同 ID 新版（revisionSummary、version+1），由当前 AgentMode 决定审批方式。报告可在进行中读取，按任务、case、运行记录关联并标注参照来源（DERIVED·BASELINE·CLARIFIED·MANUAL）。Desktop 与 Server 共用 Core 逻辑。

## 16. 关闭时序（手动关闭 + SIGTERM 兜底，2026-11 存储层重构）

```mermaid
sequenceDiagram
    participant U as 用户/系统
    participant UI as main.kt requestClose
    participant AC as MederiAiCore
    participant TE as TurnExecutor 在飞 turn
    participant B as DatabaseManager（单写队列）

    alt 手动关闭（窗口关闭 / Cmd+Q → QuitHandler → requestClose）
        U->>UI: 关闭
        UI->>U: 退出确认对话框（取消 / 退出）
        U->>UI: 确认退出
        UI->>UI: stopRemoteControl / terminal / browser shutdown
        UI->>UI: flushAll（草稿/compose state）
        UI->>AC: (aiCore as? MederiAiCore)?.shutdown()
    else SIGTERM（kill 无 -9 / Ctrl+C）
        U->>AC: JVM 退出
        Note over AC: Runtime.addShutdownHook（initialize() 注册，desktop/独立 server 两宿主都生效）
        AC->>AC: shutdown()
    end
    AC->>AC: shutdownOnce CAS（幂等，双触发只执行一次）
    AC->>TE: abortAndJoin 全部 RUNNING 会话
    Note over TE: 流式取消路径先落半截正文<br/>（collectAssistantPreservingPartial persist-then-rethrow）
    AC->>B: drainAndClose(2000)——排干单写队列 + 幂等拒绝后续写
```

**语义**：窗口关闭按钮与 macOS Cmd+Q 共用退出确认对话框（展示当前主题与语言，确认后才执行关闭善后；取消/点击外部/Esc 保持窗口打开）。写穿透（每次写 commit 成功才确认）+ WAL busy_timeout——已提交数据在 kill -9 / 断电下都存活；关闭钩子只做善后（abort 在飞 turn + drain 写队列），不承担"保存"。流式中的半截正文由取消路径的 persist-then-rethrow 落库（"手动关闭一定保存"）。SIGTERM 下 UI 草稿 flush 不经此路径（AppState 层持有，手动关闭已覆盖）。


### ArUI 顶栏与设置交互（2026-11）

顶栏「设置」打开外观分类，系统/资源入口直达系统分类，项目和会话路由保持当前值。

```mermaid
flowchart LR
    V["顶栏 / 设置 / 供应商详情"] --> I["ArWorkspaceIntent"]
    I --> R["ArWorkspaceReducer"]
    I -->|设置写入或通知关闭| F["ArSettingsRepository / ArCoreSettingsRepository"]
    F --> S["observeSettings"]
    S -->|SettingsReceived| R
    R --> U["ArWorkspaceUiState"]
    U --> V
```

供应商列表和详情以供应商 ID 隔离，密钥增删和设默认只作用于该端点。模型刷新通知为空时顶栏隐藏入口。项目权限按设置内选中的项目 ID 经 `ArCoreSettingsRepository` 写入真 core，应用时保持当前工作台项目；遥控与系统资源展示经真仓储 / 静态文案提供（Fake 假仓储已退役）。

### ArUI 内联提问与计划审批

`observeMessages(sessionId)` 投影带 `QuestionRequest` 或 `PlanApprovalRequest` 的消息。问答发送完整答案列表，取消发送空列表；批准与拒绝提交布尔决定。ViewModel 按请求自己的会话 ID 和请求 ID 提交，Reducer 禁止将在途或失败状态借给其他卡片。假仓储更新原消息，终态保留在聊天流。阅读计划是独立 Intent，单独拉取 Markdown 并在阅读对话框展示，关闭或替换阅读请求时取消旧读取。

### ArUI 子代理派发与回报

示例计划批准后，假仓储将本批子任务注册为后台任务并追加不可变派发快照。运行完成或手动停止在同一串行转移中检查任务仍为运行态，更新概览任务，并向所属会话追加一次终态回报。派发历史保持原批次，报告展示事件自身的任务与终态。聊天流和概览均经 ViewModel 订阅快照；这些动作只运行假仓储。

### ArUI 对话流排序与交付折叠

```mermaid
flowchart LR
    API["ArRepository.observeMessages · 有序消息快照"] --> P["ViewModel · 时间线投影"]
    P --> I["TimelineReceived"]
    I --> R["Reducer · 当前会话"]
    R --> V["ArMessageStreamList"]
```

本轮未确认交付时，按事件出现顺序平铺文本、交互卡、子代理事件和工具。相邻工具调用合成一个默认收起的工具组。收到同轮次的正式交付标记且交付行结束流式输出后，交付前各段连续的本轮内容在原位收进工作过程，正式交付整条保留在主流。用户插话、其他轮次和已交付后的独立子代理回报切开过程段。等待回答或审批、取消和中断均不产生正式交付标记。迟到回报追加至主流，旧记录缺少标记时保留原有顺序。

（Fake 时代历史：假仓储发送消息后分阶段追加用户输入、阶段说明、连续工具和流式回复；Fake 已退役，现由真 core 快照/事件驱动。）工具状态更新原行，确认交付时使用同一回复行 ID 写回正式标记。实际接入时，仓储为流式正文、工具、卡片和异步事件提供稳定行 ID，按出现顺序发快照，并保留交付标记与轮次归属。

### ArUI 首页首发乐观回显（2026-12）

```mermaid
sequenceDiagram
    participant U as 用户（首页输入框）
    participant VM as ArWorkspaceViewModel
    participant Core as core（createConversation / sendMessage）
    participant UI as ArMessageStreamList

    U->>VM: SubmitHomePrompt(text)
    VM->>VM: 生成稳定 messageId（"msg_<uuid>"）
    VM->>Core: createConversation（WORK 空标题 / 助理旁聊非空标题）
    Core-->>VM: 新会话
    VM->>VM: PostOptimisticUserMessage(newSessionId, 气泡) —— 立即
    VM->>Core: sendMessage(ChatPromptInput.messageId = 同一 ID)
    Note over UI: 工作区解析 / 落库 / 首帧快照回查期间，气泡已可见（骨架屏让位）
    Core-->>VM: 快照包含同 ID 用户消息
    VM->>VM: settledOptimisticIds → SettleOptimisticUserMessage（本地副本撤下，显示层零重复）
```

首页点发送时先建会话再发送；用户气泡由 ViewModel 本地乐观插入，不再等 core 落库（新建会话首条消息的等待包含建会话、工作区解析、落库与全量快照回查，此前这段时间界面只有一个「工作中」指示）。乐观气泡携带发送时即定的稳定消息 ID，core 落库沿用同一 ID，因此显示层按 ID 去重（同一 ID 只出现一次）与撤下都是确定性对账，不依赖正文比较；发送失败即撤下，错误反馈仍是现有 toast + 输入框上方错误条。已有会话的普通发送不在本机制内，仍只由 core 快照驱动。

### ArUI 工作台底栏试版

工作模式底栏显示文件、终端和浏览器。终端沿对话列宽向上展开。文件按钮只开关左侧目录树；选中文件后，右侧容器才显示文件或 Diff。对话的本轮变更摘要携文件路径列表进入同一 Diff 面板。关闭右侧工具后，左侧目录树可继续使用。右侧容器可拖动左边界调整宽度，中央对话持续挂载。窄幅时目录树和工具从各自侧边滑出。`ArWorkspaceReducer` 分别保存资源管理器、工具及文件状态；浏览器导航、文件快照和终端记录的 Fake 假仓储实现已退役（dock 子域接口除名 + VM「实现中」空态）。

### ArUI 单次执行审批、停止及断流续写

执行申请按出现顺序渲染在消息流。仍在等待批准的申请保持可操作，折叠本轮过程时不移入折叠层。批准和拒绝以原会话及请求 ID 提交，提交中禁用相同申请的按钮（Fake 时代「假仓储只接受一次决定」已退役，现走真 core 契约）。

会话运行时空输入框显示停止；有内容则走统一发送，作为当前轮次插话。停止结束模拟播放，保留已收到的消息且不确认交付。示例输入 `/demo interrupt` 在部分回复后发布断流反馈。详情与关闭按反馈 ID 处理，「继续」发出 `Continue`，在原轮次继续并更新最终交付。更换会话后，诊断和运行状态以新会话快照为准。

### ArUI 消息一键复制（2026-12）

`ArMessageStreamList` 的用户气泡与助手气泡在正文非空时常显复制按钮 → 点击 `ArMessageCopyButton` 经 `rememberCopyFeedback` 把该条 `ArMessageItem.content` 原文写入 `LocalClipboard`（跨平台，wasm 保持用户手势上下文）→ 图标切 Check / 无障碍描述变「已复制」，1.5s 自动复位。助手工具条目无正文时不渲染按钮；用户粘贴大文本卡片与图片不并入复制内容。数据流不经过 ViewModel/core，不改变消息投影、交付标记与运行状态。

### ArUI browser OPEN → 消费链与覆盖层布局（2026-12）

```mermaid
sequenceDiagram
    participant AI as AI 工具 browser(action=OPEN, url)
    participant Core as core（校验 + 发 BROWSER_OPENED）
    participant Repo as ArCoreSessionRepository / ArCoreRepository
    participant VM as ArWorkspaceViewModel（guardedRead）
    participant Red as ArWorkspaceReducer
    participant Screen as ArMainScreen
    participant Host as UiBrowserHost（KBrowser BrowserContent）

    AI->>Core: browser(action=OPEN, url)
    Core->>Core: 校验 URL 并发布 CoreEvent(BROWSER_OPENED, sessionId, payload.url)
    Core-->>Repo: aiCore.events()
    Repo-->>VM: observeBrowserOpenRequests(currentSessionId)（按 sessionId 过滤）
    VM->>VM: payload["url"] → BrowserOpenReceived(sessionId, url)
    VM->>Red: processIntent(BrowserOpenReceived)
    Red-->>VM: 仅当前会话置 dock.tool = BROWSER（后台会话不改面板）
    alt url 非空
        VM-->>Screen: Effect OpenBrowserInHost(sessionId, url)
        Screen->>Host: appState.uiBrowserHost?.loadUrl(sessionId, url)
        Host->>Host: BrowserContent 容器开新 tab 加载 URL
    else url 为空
        Note over VM,Host: 只切 BROWSER 面板，不发加载 Effect
    end
    alt 宿主不可用（wasm / 遥控 / jvmTest 无 JCEF）
        Note over Screen,Host: uiBrowserHost == null → ArDockBrowserHost 渲染诚实占位 ar-dock-browser-unavailable
    end
    alt 后台会话的 BROWSER_OPENED
        Note over Repo,Red: selectedSessionIdFlow.flatMapLatest 只订阅当前会话流，且 Reducer 二次校验 sessionId，后台事件不打断当前面板
    end
```

工作模式覆盖层布局结构：对话层恒满窗宽并锚定窗口几何中心（列中心 = 窗口中心，左右面板开合不改变 `ar-conversation-anchor` 中心 x），左右项目/概览与工具面板贴窗口边缘作为覆盖层盖在其上（`Box` 分层替代原 Row 三同层，宽屏 `defaultToolWidth = min(屏宽 45%, 640dp)`、`toolMaxWidth = 屏宽 - 360dp`）；滚动容器 `ar-scroll-area` 全宽、内容列 `ar-stream-column` 按 `ChatMaxWidth` 居中。`< 1080dp` 沿用 `ArResizableDrawer(scrim = true)` 遮罩抽屉（右工具面板 / 左文件抽屉从对应方向滑入，点遮罩关闭），助理模式分支未动。验收见 `ArOverlayAnchorTest` / `ArScrollAreaTest` / `ArLayoutScreenshotTest`（截图落 `app/shared/build/outputs/ui-verify/`）。
