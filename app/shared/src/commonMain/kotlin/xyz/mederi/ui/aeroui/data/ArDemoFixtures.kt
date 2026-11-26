package xyz.mederi.ui.aeroui

import xyz.mederi.core.contract.models.FileDiffSummaryUi
import xyz.mederi.core.contract.models.TurnDiffSummaryUi

/**
 * 原型基准种子数据源（开发期 Fake Repository 使用）
 */
object ArDemoFixtures {
    val sampleWorkspaces = listOf(
        ArWorkspaceItem(
            id = "mederi",
            name = "Mederi 开发",
            path = "~/Projects/Mederi",
            hint = "最近 · 浏览器事件映射",
            branch = "main",
            sandboxMode = "full",
            planApprovalMode = "manual",
            apiKey = "default",
            model = "nex-n2.6",
            reasoning = "最大",
            totalRequirements = 8,
            completedRequirements = 5
        ),
        ArWorkspaceItem(
            id = "documents",
            name = "产品规范与交付件",
            path = "~/Documents/Mederi-Docs",
            hint = "立项书 · 方案设计归档",
            branch = "doc/v0.5",
            sandboxMode = "controlled",
            planApprovalMode = "manual",
            apiKey = "default",
            model = "nex-n2.6",
            reasoning = "高",
            totalRequirements = 4,
            completedRequirements = 2
        ),
        ArWorkspaceItem(
            id = "engine-bridge",
            name = "KMP 引擎桥接",
            path = "~/Sources/engine-bridge",
            hint = "跨端通信 · 序列化",
            branch = "feat/kmp-bridge",
            sandboxMode = "full",
            planApprovalMode = "auto",
            apiKey = "default",
            model = "gemini-3.8-flash",
            reasoning = "中",
            totalRequirements = 6,
            completedRequirements = 4
        )
    )

    val sampleSessions = listOf(
        ArSessionItem(
            id = "s1",
            projectId = "mederi",
            title = "概览面板用量与计费优化",
            updatedAt = "刚刚",
            statusText = "运行中",
            isRunning = true,
            tokenUsage = "184.2k",
            maxTokens = "1.08M",
            usedPercent = 17,
            type = ArSessionType.WORK
        ),
        ArSessionItem(
            id = "s2",
            projectId = "mederi",
            title = "浏览器事件映射方案",
            updatedAt = "昨天",
            statusText = "已完成",
            isRunning = false,
            tokenUsage = "48.2k",
            maxTokens = "1.08M",
            usedPercent = 4
        ),
        ArSessionItem(
            id = "s3",
            projectId = "mederi",
            title = "计划修订机制",
            updatedAt = "3 天前",
            statusText = "已完成",
            isRunning = false,
            tokenUsage = "92.1k",
            maxTokens = "1.08M",
            usedPercent = 8
        )
    )

    val sampleAssistantSessions = listOf(
        ArSessionItem(
            id = "main_chat",
            projectId = "",
            title = "主要聊天",
            updatedAt = "刚刚",
            type = ArSessionType.ASSISTANT_MAIN
        ),
        ArSessionItem(
            id = "side-0",
            projectId = "",
            title = "四岁女孩专属聊天",
            updatedAt = "5分钟前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-1",
            projectId = "",
            title = "AWS Quick是否用于写作与分析",
            updatedAt = "10分钟前",
            type = ArSessionType.ASSISTANT_SIDE,
            hasUnread = true
        ),
        ArSessionItem(
            id = "side-2",
            projectId = "",
            title = "主聊旁聊设计理念探讨",
            updatedAt = "1小时前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-3",
            projectId = "",
            title = "自动化 网页 操作 UI 演示",
            updatedAt = "昨天",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-4",
            projectId = "",
            title = "测试 Cloud Flyer 的机器人防护机制",
            updatedAt = "昨天",
            type = ArSessionType.ASSISTANT_SIDE,
            hasUnread = true
        ),
        ArSessionItem(
            id = "side-5",
            projectId = "",
            title = "京东3000元儿童绘画平板推荐对比",
            updatedAt = "2天前",
            type = ArSessionType.ASSISTANT_SIDE,
            hasUnread = true
        ),
        ArSessionItem(
            id = "side-6",
            projectId = "",
            title = "选中国能刷国际版安卓平板",
            updatedAt = "3天前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-7",
            projectId = "",
            title = "测试 Boss直聘 自动化监控",
            updatedAt = "4天前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-8",
            projectId = "",
            title = "德国H姓云商AI API进展",
            updatedAt = "5天前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-9",
            projectId = "",
            title = "测试商汤AI翻译清史稿并发",
            updatedAt = "1周前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-10",
            projectId = "",
            title = "Aws 账号注册与信用卡验证",
            updatedAt = "1周前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-11",
            projectId = "",
            title = "KBrowser 低调宣传方案",
            updatedAt = "2周前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-12",
            projectId = "",
            title = "生成弓里八旗 3D 服饰发型",
            updatedAt = "2周前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-13",
            projectId = "",
            title = "筛选 Outlook 无价值邮件",
            updatedAt = "3周前",
            type = ArSessionType.ASSISTANT_SIDE
        ),
        ArSessionItem(
            id = "side-14",
            projectId = "",
            title = "收集Boss直聘软件工程师JD",
            updatedAt = "1个月前",
            type = ArSessionType.ASSISTANT_SIDE
        )
    )

    val sampleChats = listOf(
        ArChatItem("c1", "探讨 KMP 跨端渲染与 WebAssembly", "Wasm 内存管理已对齐...", "刚刚"),
        ArChatItem("c2", "MVI 状态流与纯函数 Reducer 规范", "单一真理源状态模式...", "昨天"),
        ArChatItem("c3", "桌面端与宿主桥接协议梳理", "IPC 通信消息协议...", "3 天前")
    )

    val sampleRequirements = listOf(
        ArRequirementItem(
            id = "req-1",
            projectId = "mederi",
            title = "排查三端通信的重复请求映射",
            status = ArRequirementStatus.IN_PROGRESS,
            category = "方案",
            description = "梳理 HostBridge 与 EventMapper 间重复请求映射的消除方案，收敛键盘/鼠标事件序列化入口。"
        ),
        ArRequirementItem(
            id = "req-2",
            projectId = "mederi",
            title = "浏览器事件映射方案定稿",
            status = ArRequirementStatus.IN_REVIEW,
            category = "交付物",
            description = "已定稿远程浏览器事件协议、坐标缩放公式与调用端点。"
        ),
        ArRequirementItem(
            id = "req-3",
            projectId = "mederi",
            title = "统一极简顶栏与分段选择器",
            status = ArRequirementStatus.DONE,
            category = "规范",
            description = "实现 Sage Green 顶栏，首页居中 SegmentControl 与工作台面包屑导航。"
        ),
        ArRequirementItem(
            id = "req-4",
            projectId = "mederi",
            title = "用量面板累计计费口径修正",
            status = ArRequirementStatus.BACKLOG,
            category = "方案",
            description = "修复未命中输入、缓存写入、缓存命中与输出费用的累计汇总量。"
        )
    )

    val sampleDocuments = listOf(
        ArDocumentItem(
            id = "doc-m1",
            title = "项目架构与跨端协作规范.md",
            category = ArDocCategory.GUIDELINE,
            pinned = true,
            description = "核心分层、KMP 跨平台规范与 AiCore 契约不变量说明。",
            content = "# 项目架构与跨端协作规范\n\n## 1. 系统核心分层\n- core: JVM 领域引擎，涵盖 SessionManager、ProviderManager、SQLite 存储与 Koog 适配。\n- app/shared: 跨平台 UI 与 AiCore 契约桥（MederiAiCore / ServerAiCore）。\n- server: Ktor 远程控制接口，无头进程模式。\n\n## 2. 跨端设计不变量\n1. Manager 为唯一真理源，禁止绕过 Manager 直接写 DB。\n2. 业务逻辑统一收敛入 AiCore 契约。"
        ),
        ArDocumentItem(
            id = "doc-m2",
            title = "三端事件映射与 HostBridge 方案 (RFC).md",
            category = ArDocCategory.SPEC,
            pinned = false,
            description = "梳理 HostBridge 与 EventMapper 间重复请求映射的消除方案。",
            content = "# 三端事件映射与 HostBridge 方案 (RFC)\n\n## 背景\n排查 UI 到 Rust Host 的映射时，发现 EventMapper 和 InputBridge 存在两处重复转换。\n\n## 方案\n- 统一将键盘/鼠标事件序列化入口收敛到 HostAdapter。\n- 移除遗留的兼容层事件转发分支。"
        ),
        ArDocumentItem(
            id = "doc-m3",
            title = "浏览器事件映射与远程输入接口说明.md",
            category = ArDocCategory.DELIVERABLE,
            pinned = false,
            description = "已定稿的远程浏览器事件协议、坐标缩放公式与调用端点。",
            content = "# 浏览器事件映射与远程输入接口说明\n\n- POST /v1/browser/event/pointer: 鼠标移动、点击、拖拽事件\n- POST /v1/browser/event/key: 键盘输入与快捷键转发\n\ntargetX = rawX * (viewportWidth / clientWidth)\ntargetY = rawY * (viewportHeight / clientHeight)"
        )
    )

    val sampleAgentJobs = listOf(
        ArAgentJob(
            id = "a-401",
            name = "Rust 通信链路检查",
            role = "RESEARCHER",
            status = ArAgentStatus.RUNNING,
            description = "扫描 Rust Host 序列化路径，确认事件派发入口。",
            durationText = "24s",
            tokensUsed = "4.2k"
        ),
        ArAgentJob(
            id = "a-402",
            name = "Compose 事件映射分析",
            role = "RESEARCHER",
            status = ArAgentStatus.SUCCESS,
            description = "发现 EventMapper 与 InputBridge 存在两处重复转换。",
            durationText = "8s",
            resultSummary = "已定位 2 处重复调用，已输出建议补丁。",
            tokensUsed = "2.8k"
        ),
        ArAgentJob(
            id = "a-403",
            name = "Xvfb 测试环境启动检查",
            role = "RESEARCHER",
            status = ArAgentStatus.FAILED,
            description = "测试无头环境启动，exit code 127：Xvfb command not found。",
            durationText = "3s",
            resultSummary = "环境缺少 xvfb 依赖。",
            tokensUsed = "420"
        ),
        ArAgentJob(
            id = "a-404",
            name = "清理旧版兼容层",
            role = "EXECUTOR",
            status = ArAgentStatus.CANCELLED,
            description = "随测试失败级联取消。"
        )
    )

    val sampleBgTasks = listOf(
        ArBgTaskItem("bg-1", "Gradle 守护进程", "pid: 48921", "running", "3m 12s", "Starting Daemon..."),
        ArBgTaskItem("bg-2", "Ktor 远程控制接口", "pid: 48935", "running", "12m 40s", "Responding at :8080")
    )

    val samplePlans = listOf(
        ArPlanOverviewItem(
            id = "plan-1",
            title = "消除通信链路冗余与补丁验证",
            status = "in_progress",
            createdAt = 1_795_492_800_000,
            subtasks = listOf(
                ArSubtaskOverview(0, "分析 Compose 与 HostBridge 事件重合点", "completed", true),
                ArSubtaskOverview(1, "编写统一事件派发收敛补丁", "in_progress", true),
                ArSubtaskOverview(2, "清理旧版兼容层并回归验证", "pending", false)
            )
        ),
        ArPlanOverviewItem(
            id = "overview-resources-plan",
            title = "统一会话概览的资源用量展示",
            status = "pending",
            createdAt = 1_795_496_400_000,
            subtasks = listOf(
                ArSubtaskOverview(0, "核对当前资源用量的数据来源"),
                ArSubtaskOverview(1, "调整展示并验证窄屏布局"),
            )
        ),
    )

    val sampleTodos = listOf(
        ArTodoItem("td-1", "核对 Compose EventMapper 映射表", "completed"),
        ArTodoItem("td-2", "排查 Rust Host 序列化路径", "in_progress"),
        ArTodoItem("td-3", "补充多模型切换用例", "pending"),
        ArTodoItem("td-4", "复现 Xvfb 测试环境启动问题", "failed")
    )

    val sampleMcps = listOf(
        ArMcpItem("idea-mcp", true, 18, "JetBrains IDE 工具桥"),
        ArMcpItem("context7", true, 4, "第三方库文档查询"),
        ArMcpItem("playwright", false, 0, "已禁用")
    )

    val sampleSkills = listOf(
        ArSkillItem("compose-ui", "Compose Multiplatform UI 规范与排查"),
        ArSkillItem("architecture-sync", "架构文档同步检查"),
        ArSkillItem("e2e-smoke", "桌面端与服务端端到端冒烟验证")
    )

    val sampleRawMessages = listOf(
        ArRawMessageItem(
            seq = 12,
            role = "assistant",
            time = "09:49",
            tokens = "1.42k",
            json = "{\n  \"seq\": 12,\n  \"role\": \"assistant\",\n  \"model\": \"gemini-3.8-flash\",\n  \"usage\": { \"input\": 58200, \"cached\": 39600, \"output\": 3420 }\n}"
        ),
        ArRawMessageItem(
            seq = 11,
            role = "system:agent-return",
            time = "09:48",
            tokens = "420",
            json = "{\n  \"seq\": 11,\n  \"type\": \"SUBAGENT_FAILED\",\n  \"agentId\": \"a-403\",\n  \"error\": \"exit code 127 · Xvfb: command not found\"\n}"
        ),
        ArRawMessageItem(
            seq = 10,
            role = "assistant:tool",
            time = "09:44",
            tokens = "890",
            json = "{\n  \"seq\": 10,\n  \"tool\": \"subagent\",\n  \"action\": \"SPAWN\",\n  \"agents\": [\"a-401\", \"a-402\", \"a-403\", \"a-404\"]\n}"
        )
    )

    val sampleMessages = listOf(
        ArMessageItem(
            id = "m-1",
            isUser = true,
            authorName = "You",
            content = "检查一下三端通信的重复逻辑。可以派几个子 Agent 并行分析，先不要动主体实现。",
            timestamp = "09:42"
        ),
        ArMessageItem(
            id = "m-2",
            isUser = false,
            authorName = "Mederi",
            content = "我先定位主流程，再把独立的检查交给子 Agent。它们会在后台运行，我可以继续和你讨论方案。",
            timestamp = "09:43"
        ),
        ArMessageItem(
            id = "m-3",
            isUser = false,
            authorName = "Mederi",
            content = "已读完事件序列化规范。我先比对 EventMapper 与 HostBridge 的事件流转。",
            timestamp = "09:43",
        ),
        ArMessageItem(
            id = "m-4",
            isUser = false,
            authorName = "Mederi",
            content = "",
            timestamp = "09:44",
            subagentEvent = ArSubagentEvent.Dispatched(sampleAgentJobs.map { ArAgentDispatchItem(it.id, it.name, it.role) })
        ),
        ArMessageItem(
            id = "m-5",
            isUser = true,
            authorName = "You",
            content = "你先继续梳理，不用等它们全结束。",
            timestamp = "09:45"
        ),
        ArMessageItem(
            id = "m-6",
            isUser = false,
            authorName = "Mederi",
            content = "",
            timestamp = "09:46",
            subagentEvent = ArSubagentEvent.Reported(sampleAgentJobs.first { it.id == "a-402" })
        ),
        ArMessageItem(
            id = "m-6-failure",
            isUser = false,
            authorName = "Mederi",
            content = "",
            timestamp = "09:46",
            subagentEvent = ArSubagentEvent.Reported(sampleAgentJobs.first { it.id == "a-403" })
        ),
        ArMessageItem(
            id = "m-6-cancelled",
            isUser = false,
            authorName = "Mederi",
            content = "",
            timestamp = "09:46",
            subagentEvent = ArSubagentEvent.Reported(sampleAgentJobs.first { it.id == "a-404" })
        ),
        ArMessageItem(
            id = "m-7",
            isUser = false,
            authorName = "Mederi",
            content = "Compose 分支的结果收到了，已经找到两处重复映射。我先记入当前分析，不会直接覆盖主分支。",
            timestamp = "09:47",
        ),
        ArMessageItem(
            id = "m-8",
            isUser = false,
            authorName = "Mederi",
            content = "资源用量的展示已统一，顶栏和文档都可以一起审阅。",
            timestamp = "09:48",
            turnDiffSummary = TurnDiffSummaryUi(
                files = listOf(
                    FileDiffSummaryUi("ui/ArTopBar.kt", "modified", 2, 1),
                    FileDiffSummaryUi("docs/resources.md", "modified", 1, 1),
                ),
                totalAdditions = 3,
                totalDeletions = 2,
            ),
        )
    )

    val sampleRuntimeTools = listOf(
        ArRuntimeToolItem("t-git", "Git", "git", "版本控制与项目历史追踪", "2.44.0", ArToolInstallStatus.READY),
        ArRuntimeToolItem("t-python", "Python", "python3", "脚本执行与依赖管理", "3.12.0", ArToolInstallStatus.READY),
        ArRuntimeToolItem("t-node", "Node.js", "node", "前端运行时与 MCP 工具链", "22.11.0", ArToolInstallStatus.MISSING),
        ArRuntimeToolItem("t-uv", "uv", "uv", "极速 Python 包与虚拟环境管理", "0.5.2", ArToolInstallStatus.MISSING)
    )
}
