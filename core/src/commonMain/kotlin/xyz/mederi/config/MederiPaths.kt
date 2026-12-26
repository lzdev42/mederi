package xyz.mederi.config

import java.io.File

/**
 * Mederi 存储路径注册表（双根）。
 *
 * - [configRoot]：软件配置根，只放 `config.db`（providers / api_keys / projects / mcp_servers / settings）。
 *   由 `Mederi.create { configDir = ... }` 指定；一个文件即全部配置，可单独备份迁移。
 * - [workingRoot]：软件工作目录，除配置库外的一切数据落在这里。由显式配置、config.db 的
 *   `app.workingDirectory` 键或默认 `<user.home>/Mederi` 解析。
 *
 * ```
 * configRoot/
 * └── config.db              配置库（低频写、事务一致）
 *
 * workingRoot/
 * ├── data/data.db           data.db（sessions / message_history / diffs，高频写）
 * ├── skills/                skill 根目录（固定归属工作目录，不支持自定义根）
 * ├── auth/                  ChatGPT OAuth 凭据（宿主侧，core 只提供目录）
 * ├── debug/                 诊断留痕（provider HTTP 失败转储等）
 * ├── projects/              项目级数据根；计划落 `projects/<projectId>/plans/`（唯一真理源）
 * │                          artifact 文档落 `projects/<projectId>/documents/`（按项目懒创建）
 * │                          文档中心落 `projects/<projectId>/docs/`（目录即真理源，按项目懒创建）
 * ├── worktrees/             managed 工作区 checkout 根
 * ├── workspace-snapshots/   工作区快照
 * ├── shadow/                 零拷贝 git 影子仓库（按项目 id + 工作目录 hash 分仓）
 * ├── browser/               应用层浏览器槽位（宿主自理，core 只提供路径值）
 * └── cache/mermaid/         应用层渲染缓存槽位（宿主自理，core 只提供路径值）
 * ```
 *
 * 不指定 configDir = 不持久化（纯内存模式）；此时不构造本注册表，也不注入任何落盘目录。
 */
class MederiPaths(val configRoot: File, val workingRoot: File) {

    /** 配置库（config.db）：providers / api_keys / projects / mcp_servers / settings。 */
    val configDatabaseFile: File = File(configRoot, CONFIG_DATABASE_NAME)

    /** 数据目录（data.db 所在，core 自管）。 */
    val dataDir: File = File(workingRoot, "data")

    /** 数据库（data.db）：sessions / message_history / diffs。 */
    val dataDatabaseFile: File = File(dataDir, "data.db")

    /**
     * skill 根目录。Koog `discoverSkills()` 扫描此目录下的 SKILL.md。
     * 固定归属工作目录（不支持自定义根）；运行中切换工作目录由 SkillManagerImpl 现读 settings 跟随。
     */
    val skillsDir: File = File(workingRoot, SKILLS_DIR_NAME)

    /** ChatGPT OAuth 凭据目录（core 自管槽位，权限由凭据存储自行收紧）。 */
    val authDir: File = File(workingRoot, "auth")

    /** 诊断日志/失败转储目录（core 自管槽位）。 */
    val debugDir: File = File(workingRoot, DEBUG_DIR_NAME)

    /** 契约计划证据根（core 自管槽位，按工作区 key 再分一级）。 */
    val planEvidenceDir: File = File(workingRoot, PLAN_EVIDENCE_DIR_NAME)

    /** 项目级数据根：计划及 plans-done / plans-voided 归档挂在项目 id 下。 */
    val projectsDir: File = File(workingRoot, PROJECTS_DIR_NAME)

    /** 该注册表对应的项目计划根 `<projectsDir>/<projectId>`（其下挂 plans / plans-done / plans-voided）。 */
    fun projectPlansRoot(projectId: String): File = projectPlansRoot(projectsDir, projectId)

    /** 该项目的 artifact 文档根 `<projectsDir>/<projectId>/documents`（按项目懒创建）。 */
    fun projectDocumentsRoot(projectId: String): File = File(projectsDir, "$projectId/documents")

    /**
     * 该项目的文档中心根 `<projectsDir>/<projectId>/docs`（目录即真理源，按项目懒创建）。
     * 与 [projectDocumentsRoot] 并存：`documents/` 是 artifact 旧链路，`docs/` 是文档中心。
     */
    fun projectDocCenterRoot(projectId: String): File = projectDocCenterRoot(projectsDir, projectId)

    /** managed 工作区 checkout 根（core 自管槽位）。 */
    val worktreesDir: File = File(workingRoot, "worktrees")

    /** 工作区快照根（core 自管槽位）。 */
    val workspaceSnapshotsDir: File = File(workingRoot, WORKSPACE_SNAPSHOTS_DIR_NAME)

    /** 影子仓库根（core 自管槽位）：`<shadowDir>/<projectId>/<dirHash>/shadow.git`。 */
    val shadowDir: File = File(workingRoot, SHADOW_DIR_NAME)

    /** 应用层浏览器目录：只提供路径值，core 永不创建/写入，由宿主（KBrowser 等）自理。 */
    val browserDir: File = File(workingRoot, "browser")

    /** 应用层 Mermaid 缓存目录：只提供路径值，core 永不创建/写入，由渲染宿主自理。 */
    val mermaidCacheDir: File = File(workingRoot, "cache/mermaid")

    /**
     * 创建所有 core 自管目录（配置根 + [ensureCoreDirectories]）。
     * 在 Mederi 初始化时调用；应用层槽位 [browserDir] / [mermaidCacheDir] 永不创建。
     */
    fun ensureDirectories() {
        configRoot.mkdirs()
        ensureCoreDirectories()
    }

    /** 只创建工作目录下的 core 自管骨架（切换工作目录时用，不动存量数据）。 */
    fun ensureCoreDirectories() {
        workingRoot.mkdirs()
        listOf(
            dataDir, skillsDir, authDir, debugDir,
            planEvidenceDir, projectsDir, worktreesDir, workspaceSnapshotsDir, shadowDir,
        ).forEach { it.mkdirs() }
        // projects/ 是项目级数据根：其下 plans/（计划）、documents/（artifact）、docs/（文档中心）
        // 均按 projectId 懒创建，不在此处预建——core 只分配根路径，不替用户造项目目录。
    }

    companion object {
        private const val CONFIG_DATABASE_NAME = "config.db"

        /** 注册目录名唯一分配点：core 其它代码必须引用这些常量，不得散拼字面量。 */
        const val SKILLS_DIR_NAME = "skills"
        const val DEBUG_DIR_NAME = "debug"
        const val PLAN_EVIDENCE_DIR_NAME = "plan-evidence"
        const val PROJECTS_DIR_NAME = "projects"
        const val WORKSPACE_SNAPSHOTS_DIR_NAME = "workspace-snapshots"
        const val SHADOW_DIR_NAME = "shadow"
        /** 文档中心物理目录名（docs/ 与 artifact 的 documents/ 并存，互不干扰）。 */
        const val DOC_CENTER_DIR_NAME = "docs"

        /** 执行链与 UI 链共用的项目计划根解析：`<projectsDir>/<projectId>`。 */
        fun projectPlansRoot(projectsDir: File, projectId: String): File =
            File(projectsDir, projectId)

        /** 文档中心根解析：`<projectsDir>/<projectId>/docs`（Store 与测试共用同一路径来源）。 */
        fun projectDocCenterRoot(projectsDir: File, projectId: String): File =
            File(projectPlansRoot(projectsDir, projectId), DOC_CENTER_DIR_NAME)

        /** 配置库位置：config.db 先于工作目录解析就要打开，故提供单一来源的静态入口。 */
        fun configDatabaseFile(configRoot: File): File = File(configRoot, CONFIG_DATABASE_NAME)

        /** 默认软件工作目录 `<user.home>/Mederi`（产品名从 [MederiIdentity] 派生）。 */
        fun defaultWorkingRoot(): File = File(System.getProperty("user.home"), MederiIdentity.displayName)
    }
}
