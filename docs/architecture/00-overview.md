# 00 · 总体架构

## 1. 仓库模块结构图

```
mederi/                                  ← git 仓库根 = /Users/liuzhe/Projects/mederi/mederi
├── core/                                ← 领域核心（Gradle 模块 :core，当前仅 jvm 目标）
│   └── src/commonMain/kotlin/xyz/mederi/
│       ├── Mederi.kt                    ← DI 装配唯一入口
│       ├── model/                       ← 领域模型（纯 Kotlin，@Serializable）
│       ├── api/ + api/impl/             ← API 层（DTO 转换 + MederiException 包装）
│       ├── session/ project/ provider/  ← Manager 层（唯一真理源）
│       ├── store/ + store/sqlite/       ← Store 层（纯持久化，InMemory + Sqlite 双实现）
│       ├── koog/ + infrastructure/koog/ ← Koog 执行引擎适配（TurnExecutor 等）
│       ├── tools/                       ← 工具系统（FS/Shell/Plan/Verify/Subagent/Sandbox/Diff/Office/Process(list_processes, stop_process)/Browser 单入口）
│       ├── browser/                    ← 浏览器任务接口和注册表、JVM 桌面浏览器适配与运行时
│       ├── office/                      ← Office 工具（OfficeTools/OfficeConverter，docx/xlsx/pptx ↔ markdown）
│       ├── skills/ + skills/domain/     ← 技能发现/解析（SkillManager/SkillDiscovery/SkillFrontmatterParser + 领域模型）
│       ├── http/                        ← HTTP 客户端工厂（MederiHttpClientFactory/SseIdleTimeoutException）
│       ├── plan/                        ← 计划系统（Plan/PlanStore/Notebook/审批）
│       ├── workspace/                   ← 工作区管理（Git Worktree驱动、快照恢复、VerifiedWorkspaceRoot、包含规则、双向Handoff、崩溃恢复、环境脚本）
│       ├── mcp/{servers,engine,market}/ ← MCP 配置管理 + 内核引擎（McpConnector；目录只读、连接按服务名懒加载）+ MCP 市场；懒加载工具面 tools/McpLazyTools（mcp_catalog/mcp_call）
│       ├── provider/                    ← Provider 领域模型 + Koog client 适配
│       ├── metadata/                    ← models.dev 模型目录（ModelCatalog）
│       ├── prompt/                      ← 系统提示词（SystemPrompts profile×section 注册表：静态骨架→skills→AGENTS.md→动态段；MCP 目录段/活跃计划段/EnvironmentInfoProvider / SteeringPrompt；工具用法归工具描述）
│       ├── question/                    ← ask_user 挂起-恢复机制
│       ├── config/ debug/               ← 配置容器/路径/迁移审批；调试日志/进程监控
│       └── sqldelight/{config,data}/    ← 双库 schema（.sq）
├── app/
│   ├── shared/                          ← 跨平台 UI + AiCore 契约桥（模块 :app:shared）
│   │   ├── commonMain/kotlin/xyz/mederi/
│   │   │   ├── core/contract/           ← AiCore 接口 + models/ dto/ + SnapshotReducer + preferences/
│   │   │   ├── core/bridge/             ← ServerAiCore（REST/SSE 遥控端实现）+ BuiltinAgents
│   │   │   ├── core/mock/               ← MockAiCore（UI 开发/预览）
│   │   │   ├── ui/aeroui/               ← 唯一现行 UI（ArUI，MVI 单向数据流）
│   │   │   ├── ui/appstate/             ← AppState + McpStore + SkillStore
│   │   │   ├── ui/common/               ← 跨 UI/宿主复用：纯逻辑助手、通用组件、UiBrowserHost/ProjectFileTreeProvider 宿主接口
│   │   │   ├── ui/components/atoms/     ← 仅保留 Dialogs.kt + MederiButtons.kt；ui/DebugLog.kt
│   │   │   ├── App.kt MederiApp.kt      ← 全平台唯一 App 入口组合链
│   │   │   └── theme/ util/             ← 主题；平台工具 expect/actual
│   │   ├── jvmMain/.../core/
│   │   │   ├── bridge/MederiAiCore.kt   ← core 的唯一封装（进程内直调）
│   │   │   ├── server/Server.kt         ← 内嵌遥控 server（desktop 与 server 共用）
│   │   │   ├── remote/terminal/PtyTerminalHub.kt ← pty 终端（JVM-only）
│   │   │   └── autotitle/SessionTitleService.kt  ← 会话自动命名
│   │   └── {androidMain,iosMain,wasmJsMain}/ ← 平台 actual（ServerAiCore 接线、preferences、剪贴板等）
│   ├── desktopApp/src/main/kotlin/xyz/mederi/    ← main.kt + DesktopRemoteControlHooks.kt
│   ├── androidApp/.../MainActivity.kt   ← Android 壳
│   ├── webApp/.../main.kt               ← wasmJs 壳（RemoteGate 密码门）
│   └── iosApp/                          ← Xcode 工程（SwiftUI → ComposeUIViewController）
├── server/                              ← :server，headless 独立部署（JVM-only 薄壳）
│   └── src/main/kotlin/xyz/mederi/Application.kt
├── scripts/                             ← e2e 冒烟/审批/收敛测试脚本（正式测试资产）
├── docs/                                ← 设计文档（本目录 architecture/ 在其中）
└── AGENTS.md                            ← 业务规则唯一权威
```

富文本渲染库 inkcompose 不在本仓库：按 Maven 依赖引入（`libs.inkcompose` = `io.github.lzdev42:inkcompose`，
包 `xyz.emuci.*`，与 KBrowser 同引用方式）；源码与设计文档在 `lzdev42/inkcompose` 仓库。

## 1.1 发布构建

`build_release.sh` 在 macOS/Linux/Windows 本机分别产出 Desktop、Server 完整版（JVM + 内嵌 wasmJs 页面）、
Server API 版（无 JVM/页面），不交叉编译。Desktop 使用 `createReleaseDistributable`，macOS 交付 `Mederi.app` 与 DMG，
Linux 为 tar.gz、Windows 为 ZIP。`mederi.releaseJavaHome` 为两个发行包指定同一套 JBR 25 SDK。独立构建 Server 时可通过 `mederi.serverJavaHome` 另选 Java 25。

`server/build.gradle.kts` 的 `installServerBundled` 组合标准 `installDist` 与 Java 25 运行时。输入是 JBR/JCEF 时，`linkServerRuntime` 用 `jlink` 排除 JCEF；
`apiJar` 仅取类和源资源（排除 `static/**`），`apiStartScripts` + `installServerApi` 组成无 JVM/API-only 分发，
与默认 `processResources → wasmJsBrowserDistribution` 路径分离，避免旧页面污染 API 包。
发布脚本增加根目录启动器并压缩；macOS 补全 Desktop CEF Frameworks，默认对 CEF、Java runtime 和 `.app` 由内向外做 ad-hoc 签名，验签后生成 DMG。
完整说明与验证入口见 [`../release-build.md`](../release-build.md)。

## 2. 模块依赖关系图

```mermaid
flowchart TB
    subgraph hosts["宿主入口（只做平台注入）"]
        desktop["app:desktopApp<br/>main.kt"]
        android["app:androidApp<br/>MainActivity"]
        web["app:webApp (wasmJs)<br/>main.kt + RemoteGate"]
        ios["app:iosApp<br/>SwiftUI壳"]
    end
    subgraph shared["app:shared（KMP）"]
        contract["core/contract/AiCore.kt<br/>（唯一契约接口）"]
        mac["MederiAiCore (jvmMain)<br/>进程内直调 core"]
        sac["ServerAiCore (commonMain)<br/>REST + SSE 遥控"]
        rs["Server (jvmMain)<br/>内嵌遥控 server 路由"]
        ui["ui/ + AppState + VMs<br/>+ SnapshotReducer"]
        mock["MockAiCore"]
    end
    subgraph coreM[":core（JVM）"]
        mederi["Mederi.kt DI 装配"]
        layers["Api → Manager → Store"]
        koog["Koog 执行引擎<br/>TurnExecutor / Tools / Plan"]
    end
    serverM[":server<br/>Application.kt 薄壳"]
    ink["app:shared 依赖 io.github.lzdev42:inkcompose<br/>（MarkdownView 渲染 AI 回复）"]
    kooglib["Koog 框架（LLM 引擎）"]
    sqldelight["SQLDelight（双库 driver）"]
    ktor["Ktor（server + 遥控 + 遥控客户端）"]

    desktop --> shared
    android --> shared
    web --> shared
    ios --> shared
    serverM --> shared
    shared --> coreM
    shared --> ink
    mac --> mederi
    mederi --> layers
    mederi --> koog
    koog --> kooglib
    layers --> sqldelight
    rs --> ktor
    sac --> ktor
    serverM -.创建并复用.-> mac
    desktop -.创建并复用.-> mac
```

**关键事实**：
- desktop 与 server **共享同一个 `MederiAiCore` 实例语义**：desktop 进程直调 + 内嵌 Server；server 进程创建 MederiAiCore + 同一套 `serverModule()` 路由。二者只是两个 interface（宿主入口）。
- android/ios/wasm 的 `AiCoreProvider` 默认返回 **ServerAiCore**（遥控端），不直连 core（core 当前仅声明 jvm 目标）。
- core 的实际实现（Koog/JDBC SQLite/java.io）是 JVM 侧逻辑；core 真正 KMP 化前不假设其跨平台。

## 3. 平台注入矩阵（AiCoreProvider 与平台能力）

| 关注点 | desktop (jvm) | server (jvm) | android | ios | wasmJs |
|---|---|---|---|---|---|
| `AiCoreProvider.default()` | `MederiAiCore("~/.mederi")` | （main 直接 new MederiAiCore） | `ServerAiCore`（baseUrl/密码读 SharedPrefs） | `ServerAiCore`（暂硬编码 127.0.0.1:8081） | `ServerAiCore`（origin 自身，密码 localStorage，dev 可 `?server=`） |
| preferences 实现 | `JsonFilePreferencesStore(~/.mederi/preferences.json)` | —（headless） | `SharedPrefsPreferencesStore` | 沙盒 Documents `preferences.json` | `WasmJsPreferencesStore`（localStorage，前缀 `mederi.pref.`，禁用时降级内存） |
| 终端 TerminalManager | `PtyTerminalHub`（pty4j） | `PtyTerminalHub` | null（遥控） | null（遥控） | null（遥控） |
| 浏览器自动化 BrowserControl | 可由宿主注册自定义后端 | 可由宿主注册自定义后端 | 经契约遥控 | 经契约遥控 | 经契约遥控 |
| InkCompose Mermaid 渲染 | Desktop `main.kt` 初始化 JCEF 并注入 InkCompose，同时提供 Markdown PDF 导出 | 托管 Web UI 静态资源 | 系统 WebView | 系统 WKWebView | 浏览器 Canvas |
| RemoteControlHooks | `DesktopRemoteControlHooks`（Server + cloudflared 隧道） | 本身即 server | — | — | — |
| Mermaid 缓存目录 | `<workingRoot>/cache/mermaid/`（`mermaidCacheDirUnder(workDir)`） | — | `cacheDir/mermaid`（MainActivity 注入） | NSCachesDirectory/inkcompose/mermaid | no-op（同文档 DOM 渲染） |
| RemoteGate 密码门 | 无 | 无 | 无 | 无 | **有**（包在 MederiApp 外层） |
| `AppInfo.platformInfo()`（UA 平台信息） | `System.getProperty(os.name/version/arch)` | 同 desktop | `Build.VERSION.RELEASE` + `SUPPORTED_ABIS` | `UIDevice.systemVersion` + `kotlin.native.Platform.cpuArchitecture` | 解析 `navigator.userAgent` |
| `Platform.isWindowsPlatform`（工作目录 C 盘警示） | `os.name.contains("Windows")` | 同 desktop | `false` | `false` | `false` |
| UI 布局 | `ArMainScreen`（ArUI MVI，见 `02-app-shared.md` §7.3） | — | 同 shared 逻辑 | 同 shared 逻辑 | 同 shared 逻辑 |
| `ui.common` 宿主接口注入 | `AppState.uiBrowserHost = JcefBrowserHost`、`AppState.fileTreeProvider = ProjectFileTreeProviderJvm` | — | null（遥控渲染） | null（遥控渲染） | null（遥控渲染） |

## 4. 分层架构与依赖方向（core）

```mermaid
flowchart TD
    A["API 层<br/>ProviderApi / ProjectApi / SessionApi / ModelApi / McpServerApi / McpMarketApi / SkillApi / SubagentConfigApi / SandboxApi<br/>职责 = DTO 转换 + mederiCall 异常包装（只抛 MederiException）"]
    M["Manager 层（唯一真理源）<br/>ProviderManager / ProjectManager / SessionManager / McpServerManager / McpMarketManager / SkillManager / SubagentConfigManager / SandboxManager"]
    S["Store 层（纯持久化，可注入）<br/>ProviderStore / ApiKeyStore / ProjectStore / SessionStore / HistoryStore / DiffStore / McpServersStore / SettingsStore"]
    T["Koog 执行引擎（被 SessionManager 创建）<br/>TurnExecutor → ToolFactory / Strategies / ChatHistoryProvider / Compression"]
    P["Plan/Notebook（项目 .mederi/ 目录，不走 DB）"]
    DB[("config.db<br/>providers/api_keys/projects/mcp_servers/settings")]
    DB2[("data.db<br/>sessions/message_history/diffs")]

    A --> M
    M --> S
    M -.SessionManager 依赖.-> M2["ProjectManager / ProviderManager"]
    M --> T
    T --> P
    S --> DB
    S --> DB2
```

依赖方向无循环：`SessionManager → ProjectManager / ProviderManager`；Manager 方法签名只用领域类型。

## 5. 双库存储模型（§详见 01-core.md 存储节）

| 库 | 内容 | 特性 | store |
|---|---|---|---|
| `~/.mederi/config.db` | providers、api_keys、projects、mcp_servers、settings（skill 根目录、sandbox.projects.{projectId}.settings 项目权限等） | 极小、低频写、事务一致 | Sqlite*Store(configDriver) |
| `<工作目录>/data/data.db` | sessions、message_history、diffs | 高频 append、随使用增长 | Sqlite*Store(dataDriver) |
| `<工作目录>/skills/` | skill 包（每个 skill 一个子目录，含 SKILL.md） | 发现根固定 = 当前工作目录下 skills/（不支持自定义根），切换工作目录立即跟随 | SkillManagerImpl |
| `config.db/settings[sandbox.projects.{projectId}.settings]` | 每项目需要批准/完全访问、额外可写根、拒绝路径及命令规则 | SandboxManager 唯一真理，desktop/server/遥控同源；旧全局权限及设备偏好不迁移 | SettingsStore |
| `~/.mederi/preferences.json` | UI 偏好（theme、遥控端口、选中态、推理档位记忆） | **设备级语义**，app:shared 层管理，不进库 | PreferencesStore |
| `<工作目录>/projects/<projectId>/` | plans/{planId}/（plan.json/plan.md（唯一正文）/YYYY-MM-DD-HHmm.md 修订档/research.md/reports/NN-executor.md/walkthrough.md，一计划一目录）、plans-done/、plans-voided/ | 计划唯一真理源 = `<工作目录>/projects/<projectId>/plans/`；同 ID 修订原地落盘，plan-evidence 双写已退役、不写项目仓库 | PlanStore（执行链 / UI 链同源） |
| `<项目>/.mederi/` | notebook.md、research/（无活跃 plan 时 researcher 独立报告） | 非计划运行时产物；创建项目不允许生成 .mederi/plans | Notebook / WorkspaceSnapshotService |

## 6. 硬性规则速查索引（细节见 AGENTS.md）

| 规则 | 一句话 | 违反后果示例 |
|---|---|---|
| 契约四处同步 | AiCore.kt → MederiAiCore → ServerAiCore → Server 路由（+Mock） | 编译失败或运行期 404 |
| Manager=唯一真理源 | 业务状态只有 Manager 一处写 | 状态分叉 |
| 推理档位唯一真理源 | 显示与发送都走 `ReasoningMenu.resolve(effectiveThinkingLevel)` | "显示高实际没推理"（真实事故） |
| 模型元数据唯一写路径 | FETCHED 模型元数据只经 `ModelMerge.mergeFetched`，用户数据进存量模型唯一通道=`autoSetupProviderModels` | 用户开关被目录洗掉（真实事故） |
| 能力传导到引擎 | supportsImages/supportsReasoning → `KoogModelBuilder.buildCapabilities` 加 LLMCapability | 设置全通但引擎拒绝图片 |
| durable-first | 用户消息先落库再置 RUNNING | 回查/自动改名拿到旧状态 |
| 上下文挂载互斥 | todo-list 与 plan 解耦——todo-list 只由 update_todo 驱动（session.todos），plan 子任务展示由 planApprovals 投影表驱动，两者互不干涉 | 两份进度真理源 |
| 文件写白名单 | 需要批准模式按 SandboxPaths 自动放行范围，越界写申请本次批准；完全访问显式解除沙盒，读全盘 | 沙盒逃逸 |
| 不兜底原则 | 数据层面没有就是没有；程序层面报错不崩 | 默认值掩盖问题 |
| 禁手拼 JSON | 结构化数据一律 @Serializable + kotlinx.serialization | 解析脆弱 |
| 删库审批 | 删任何用户数据文件前必须经用户批准 | — |
| KMP 优先 | commonMain 优先，JVM 专属需 KMP 无替代品理由 | — |
