package xyz.mederi.domain.model

/**
 * 代理能力声明——子代理/主代理"继承父代理哪些能力"的**唯一中心化配置表**。
 *
 * 每种代理身份在此统一声明 `inheritMcp`（是否继承 MCP server 工具）与
 * `injectSkillCatalog`（是否在系统提示词里注入已安装 skills 的目录清单）。装配方
 * （[xyz.mederi.koog.TurnExecutor] 的 MCP 会话开启、[xyz.mederi.prompt.SystemPrompts] 的
 * skills 目录段注入）只读这张表，不再各自写 if/else。
 *
 * 已激活 skill 的 SKILL.md 正文与目录清单是两层语义：正文对所有角色一律注入（load_skill 的
 * 产出本体），本表的布尔值只控制目录清单是否自动挂载。主代理无目录清单时可通过
 * load_skill 的空 name（或 "?"）按需发现。
 *
 * **新增子代理角色时只需两步**，其余自动生效：
 * 1. 在 [SubagentRole] 加枚举值；
 * 2. 在本表加一个枚举值（声明继承策略）+ 在 [of] 加一个分支。
 */
enum class AgentCapabilities(
    /** 是否继承 MCP server 工具（合并进工具注册表）。 */
    val inheritMcp: Boolean,
    /** 是否在系统提示词注入已安装 skills 的目录清单（已激活 skill 正文不受此开关影响）。 */
    val injectSkillCatalog: Boolean
) {
    // 主代理大头是分析/推理/简单修改：每 turn 不开 MCP 会话、不合并 MCP schema，也不自动挂 skills
    // 目录清单（2026-12-09 用户成本裁定）；按需发现走 load_skill("?")。
    MAIN(inheritMcp = false, injectSkillCatalog = false),
    // 执行器只写代码：读写文件 + bash + skills，**不继承 MCP**（执行子任务用不到外部工具面，
    // 混入 MCP 只会分散执行面、放大误用空间——2026-12-09 用户裁定）；保留目录清单，写代码常需领域 skill。
    EXECUTOR(inheritMcp = false, injectSkillCatalog = true),
    // 研究员只读调研：read_file/list_directory + web_search/web_fetch，**不继承 MCP、不注入目录清单**
    // （纯调研不需要领域 skill 发现通道；web 检索是工具内部机制，非 bash 面开放）。
    RESEARCHER(inheritMcp = false, injectSkillCatalog = false),
    BROWSER(inheritMcp = true, injectSkillCatalog = true),
    /** WORKER（助理模式 D3）：任务级主 agent 化身——完整工作模式，继承 MCP 与 skills 目录清单。 */
    WORKER(inheritMcp = true, injectSkillCatalog = true);

    companion object {
        /** 主代理传 null；子代理按角色取。 */
        fun of(subagentRole: SubagentRole?): AgentCapabilities = when (subagentRole) {
            null -> MAIN
            SubagentRole.EXECUTOR -> EXECUTOR
            SubagentRole.RESEARCHER -> RESEARCHER
            SubagentRole.WORKER -> WORKER
            SubagentRole.BROWSER_OPERATOR -> BROWSER
            SubagentRole.BROWSER_BRAIN -> BROWSER
        }
    }
}
