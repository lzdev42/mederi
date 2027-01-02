package xyz.mederi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import xyz.mederi.api.McpMarketApi
import xyz.mederi.api.McpServerApi
import xyz.mederi.api.ModelApi
import xyz.mederi.api.ProjectApi
import xyz.mederi.api.ProviderApi
import xyz.mederi.api.SessionApi
import xyz.mederi.api.SandboxApi
import xyz.mederi.api.SkillApi
import xyz.mederi.api.SubagentConfigApi
import xyz.mederi.api.impl.McpMarketApiImpl
import xyz.mederi.api.impl.McpServerApiImpl
import xyz.mederi.api.impl.ModelApiImpl
import xyz.mederi.api.impl.ProjectApiImpl
import xyz.mederi.api.impl.ProviderApiImpl
import xyz.mederi.api.impl.SessionApiImpl
import xyz.mederi.api.impl.SandboxApiImpl
import xyz.mederi.api.impl.SkillApiImpl
import xyz.mederi.api.impl.SubagentConfigApiImpl
import xyz.mederi.artifact.ArtifactMaterializer
import xyz.mederi.artifact.ArtifactEnvelopeRestore
import xyz.mederi.artifact.ArtifactReferenceGuard
import xyz.mederi.artifact.DocumentFileStore
import xyz.mederi.artifact.DocumentStore
import xyz.mederi.artifact.ProjectDocumentSummary
import xyz.mederi.artifact.SqliteDocumentCascade
import xyz.mederi.doccenter.ProjectDocCenterDoc
import xyz.mederi.doccenter.ProjectDocCenterItem
import xyz.mederi.doccenter.ProjectDocStore
import xyz.mederi.tools.subagent.SubagentConfigManager
import xyz.mederi.config.ConfigMigrationRequester
import xyz.mederi.config.MederiConfig
import xyz.mederi.config.MederiIdentity
import xyz.mederi.config.MederiPaths
import xyz.mederi.domain.model.ModelRequestRecord
import xyz.mederi.mcp.McpHealthMonitor
import xyz.mederi.mcp.market.McpMarketManagerImpl
import xyz.mederi.mcp.market.infrastructure.OfficialRegistrySource
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.McpServerManagerImpl
import xyz.mederi.project.ProjectManager
import xyz.mederi.project.ProjectManagerImpl
import xyz.mederi.provider.ProviderManager
import xyz.mederi.provider.ProviderManagerImpl
import xyz.mederi.session.SessionManager
import xyz.mederi.session.SessionManagerImpl
import xyz.mederi.skills.BuiltinSkillSync
import xyz.mederi.skills.SkillsRoot
import xyz.mederi.skills.SkillManager
import xyz.mederi.skills.SkillManagerImpl
import xyz.mederi.store.ApiKeyStore
import xyz.mederi.store.DiffStore
import xyz.mederi.store.HistoryStore
import xyz.mederi.store.InMemoryApiKeyStore
import xyz.mederi.store.InMemoryDiffStore
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryModelRequestStore
import xyz.mederi.store.InMemoryMcpServersStore
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.store.InMemoryProviderStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.store.McpServersStore
import xyz.mederi.store.ProjectStore
import xyz.mederi.store.ProviderStore
import xyz.mederi.store.SessionStore
import xyz.mederi.store.SettingsStore
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteApiKeyStore
import xyz.mederi.store.sqlite.SqliteDiffStore
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteModelRequestStore
import xyz.mederi.store.sqlite.SqliteMcpServersStore
import xyz.mederi.store.sqlite.SqliteProjectStore
import xyz.mederi.store.sqlite.SqliteProviderStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import xyz.mederi.store.sqlite.SqliteSettingsStore

/**
 * Mederi 核心入口。
 *
 * 两种使用模式：
 * 1. [local]：本地应用模式，所有数据存在指定目录（SQLite + JSON）。
 * 2. [backend]：后端服务模式，调用方提供所有 Store（PostgreSQL/MySQL/MongoDB 等）。
 *
 * 两种模式创建后，都通过 [providers] / [projects] / [sessions] / [models] 子 API 操作，使用方式完全一致。
 *
 * 示例：
 * ```kotlin
 * // 本地应用
 * val mederi = Mederi.local(config = "/home/user/.mederi")
 *
 * // 后端服务
 * val mederi = Mederi.backend(
 *     historyStore = MyHistoryStore(db),
 *     sessionStore = MySessionStore(db),
 *     apiKeyStore = MyApiKeyStore(db),
 *     providerStore = MyProviderStore(db),
 *     projectStore = MyProjectStore(db)
 * )
 * ```
 */
class Mederi private constructor(
    /** 双根存储注册表；纯内存模式（无 configDir）为 null。 */
    val paths: MederiPaths?,
    val historyStore: HistoryStore?,
    val settingsStore: SettingsStore,
    val sandboxManager: xyz.mederi.tools.sandbox.SandboxManager,
    val sandbox: SandboxApi,
    private val apiKeyStore: ApiKeyStore?,
    val sessionStore: SessionStore?,
    val workspaceStore: xyz.mederi.store.WorkspaceStore,
    val workspaceManager: xyz.mederi.workspace.WorkspaceManager,
    val workspaces: xyz.mederi.api.WorkspaceApi,
    val providers: ProviderApi,
    val projects: ProjectApi,
    val providerManager: ProviderManager,
    /** Host-owned ChatGPT OAuth lifecycle; credentials never enter provider DTOs. */
    val chatGptAuth: xyz.mederi.provider.oauth.ChatGptOAuthManager,
    val projectManager: ProjectManager,
    val sessionManager: SessionManager,
    val sessions: SessionApi,
    val models: ModelApi,
    /**
     * MCP 市场：搜索 / 详情 / 生成安装配置（实时直连官方 registry，cursor 翻页，无状态）。
     */
    val mcpMarket: McpMarketApi,
    /**
     * MCP 配置管理：安装（标准 mcpServers JSON 进）/ 列表 / 编辑 / 启停 / 删除 / 可用性验证。
     */
    val mcpServers: McpServerApi,
    /**
     * Skill 管理：列表 / 设根目录 / 安装（下载+解压）/ 卸载。UI 薄触发，文件操作全在 core。
     */
    val skills: SkillApi,
    /**
     * 子代理模型配置：列表 / 设置独立模型 / 推理等级 / 恢复继承。
     */
    val subagentConfigs: SubagentConfigApi,
    /**
     * models.dev 模型元数据目录（内存索引，启动后调用 [ModelCatalog.start] 开始
     * 立即拉取 + 每小时刷新；不 start 也可用，查询返回空）。
     */
    val modelCatalog: xyz.mederi.metadata.ModelCatalog,
    /** data.db 存储管理器（单写队列宿主）；纯内存模式（无 configDir）为 null。 */
    val dataDatabaseManager: DatabaseManager? = null,
    /** 需求看板 Manager（data.db 项目级，含修订记录强制门禁）；纯内存模式（无 configDir）为 null。 */
    val kanban: xyz.mederi.kanban.RequirementManager? = null,
    /** artifact 物化器（data.db + 项目文档根齐备时创建；纯内存模式为 null）。 */
    val artifactMaterializer: ArtifactMaterializer? = null,
    /** 存量 DocumentRef → 紧凑标签的启动迁移器（与物化器同源 Store；物化器为 null 时也为 null）。 */
    val artifactEnvelopeRestore: ArtifactEnvelopeRestore? = null,
    /** documents 索引（data.db）；纯内存模式为 null。 */
    val documentStore: DocumentStore? = null,
    /** 项目文档正文文件存储；纯内存模式为 null。 */
    val documentFileStore: DocumentFileStore? = null,
    /** 项目文档中心存储（docs/ 目录即真理源）；纯内存模式（无 paths）为 null。 */
    val projectDocStore: ProjectDocStore? = null,
    /** 内置技能同步引擎（清单+整包单通道）；纯内存模式（无 paths）为 null。 */
    val builtinSkills: BuiltinSkillSync? = null
) {
    /**
     * 设置软件工作目录（真持久化：settings [ProjectManager.WORKING_DIRECTORY_KEY]）。
     *
     * 建目标骨架（工作根 + core 自管槽位 + `assistant/`）+ 写 settings + 重绑既有助理隐藏项目
     * （ID / 会话 projectId 不动）。后续助理会话挂 `<path>/assistant/`。
     *
     * 不搬移、不删除任何存量数据，也不伪装即时迁移：运行中的 config.db / data.db 句柄仍指向
     * 旧路径，新写入（含助理项目与后续会话数据）生效于下次重启。目标目录不可创建/不可写时
     * 抛 [xyz.mederi.api.exception.MederiValidationException]，绝不静默回退到旧目录。
     */
    suspend fun setWorkingDirectory(path: String) {
        require(path.isNotBlank()) { "Working directory must not be blank" }
        val dir = java.io.File(path)
        fun requireWritable(directory: java.io.File) {
            if (!(directory.exists() || directory.mkdirs()) || !directory.isDirectory || !directory.canWrite()) {
                throw xyz.mederi.api.exception.MederiValidationException(
                    "Working directory is not writable: ${directory.absolutePath}"
                )
            }
        }
        requireWritable(dir)
        val skeleton = MederiPaths(paths?.configRoot ?: dir, dir)
        skeleton.ensureCoreDirectories()
        listOf(
            skeleton.dataDir, skeleton.skillsDir, skeleton.authDir, skeleton.debugDir,
            skeleton.planEvidenceDir, skeleton.projectsDir, skeleton.worktreesDir, skeleton.workspaceSnapshotsDir,
        ).forEach(::requireWritable)
        val assistantDir = java.io.File(dir, ProjectManager.ASSISTANT_PROJECT_DIR_NAME)
        requireWritable(assistantDir)
        settingsStore.set(ProjectManager.WORKING_DIRECTORY_KEY, dir.absolutePath)
        projectManager.rebindAssistantProject(dir.absolutePath)
    }

    /** 只读当前工作目录：settings 键是唯一真理源，未设置返回 null。 */
    suspend fun getWorkingDirectory(): String? = settingsStore.get(ProjectManager.WORKING_DIRECTORY_KEY)

    /** 同步内置技能（清单比对 + 整包替换）。失败记日志不外抛，启动链不会崩。 */
    suspend fun syncBuiltinSkills() {
        val sync = builtinSkills ?: return
        try {
            val result = sync.sync()
            xyz.mederi.debug.DebugLog.info(
                "BuiltinSkills",
                "${result.outcome} skills=${result.skills.joinToString(",")}" +
                    (result.detail?.let { "; $it" } ?: ""),
            )
        } catch (e: Exception) {
            xyz.mederi.debug.DebugLog.error("AiCore", "内置技能同步失败: ${e.message}", e)
        }
    }

    /**
     * 按项目 + docId 读取已物化的文档正文：只信 documents 索引里的 (projectId, path)，
     * 绝不采用消息里的绝对/展示路径。优先 content_md 备份，备份为空时读索引中的项目文档文件；
     * 两者都取不到按 NotFound 处理（含文件已被删除或索引路径不可信）。
     */
    suspend fun readProjectDocument(projectId: String, docId: String): String {
        // docId 全局唯一：projectId 缺失（旧标签/快照未就绪）或与索引不一致时按唯一键定位；
        // 文件读取用行内真实 project_id，不信任调用方参数。
        val document = documentStore?.findByProjectDoc(projectId, docId)
            ?: documentStore?.findByDoc(docId)
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Document not found: $docId")
        val content = document.contentMd.takeIf { it.isNotBlank() }
            ?: documentFileStore?.let { files ->
                runCatching { files.read(document.projectId.orEmpty(), document.path).takeIf { it.isNotBlank() } }.getOrNull()
            }
            ?: throw xyz.mederi.api.exception.MederiNotFoundException("Document content unavailable: $docId")
        return content
    }

    /** 项目文档列表（只读概要，不含正文/内部路径）；纯内存模式无 documents 索引时为空列表。 */
    suspend fun listProjectDocuments(projectId: String): List<ProjectDocumentSummary> =
        withContext(Dispatchers.IO) {
            documentStore?.listByProject(projectId).orEmpty().map { doc ->
                ProjectDocumentSummary(
                    docId = doc.docId,
                    title = doc.title,
                    status = doc.status,
                    mimeType = doc.mimeType,
                    sizeBytes = doc.sizeBytes,
                    lineCount = doc.lineCount,
                    charCount = doc.charCount,
                    createdAt = doc.createdAt,
                )
            }
        }

    // === 文档中心（目录即真理源；已读状态在 data.db，不进 meta.json） ===

    /** 文档中心列表：最新版元数据 + 已读投影（read_at < 更新时间 = 未读）。纯内存模式为空。 */
    suspend fun listProjectDocCenter(projectId: String): List<ProjectDocCenterItem> =
        withContext(Dispatchers.IO) {
            val store = projectDocStore ?: return@withContext emptyList()
            store.list(projectId).map { item ->
                val readAt = documentStore?.projectDocReadAt(projectId, item.docId) ?: 0L
                ProjectDocCenterItem(
                    docId = item.docId,
                    title = item.title,
                    category = item.category,
                    version = item.version,
                    updatedAt = item.updatedAt,
                    author = item.author,
                    description = item.description,
                    unread = readAt < item.updatedAt,
                    readOnly = item.readOnly,
                )
            }
        }

    /** 打开文档中心文档：最新版正文 + meta 修订记录（展示层拼接）。 */
    suspend fun readProjectDocCenterDoc(projectId: String, docId: String): ProjectDocCenterDoc =
        withContext(Dispatchers.IO) {
            val store = projectDocStore ?: throw xyz.mederi.api.exception.MederiStateException(
                "Project doc center unavailable (in-memory mode)"
            )
            val doc = store.read(projectId, docId) ?: throw xyz.mederi.api.exception.MederiNotFoundException(
                "Project doc not found: $docId"
            )
            val latest = doc.meta.revisions.lastOrNull()
            ProjectDocCenterDoc(
                docId = doc.docId,
                title = doc.meta.title,
                category = doc.meta.category,
                description = doc.meta.description,
                version = doc.meta.currentVersion,
                updatedAt = latest?.time ?: 0L,
                author = latest?.author.orEmpty(),
                content = doc.content,
                readOnly = doc.readOnly,
                revisions = doc.meta.revisions,
            )
        }

    /** 标记文档中心文档已读（按项目键控，upsert；重复标记幂等）。 */
    suspend fun markProjectDocRead(projectId: String, docId: String) = withContext(Dispatchers.IO) {
        val store = documentStore ?: throw xyz.mederi.api.exception.MederiStateException(
            "Project doc center unavailable (in-memory mode)"
        )
        store.markProjectDocRead(projectId, docId, System.currentTimeMillis())
    }

    /** 标记会话已读到当前时间（最后已读消息时间 epoch 毫秒）。 */
    suspend fun markSessionRead(conversationId: String) = withContext(Dispatchers.IO) {
        val store = sessionStore ?: throw xyz.mederi.api.exception.MederiStateException(
            "Session store unavailable (in-memory mode)"
        )
        store.markRead(conversationId, System.currentTimeMillis())
    }

    /**
     * 项目账本记录：会话 ID 集来自 [sessionManager]，用量条目来自 [sessions] 全库账本，
     * 按 ownerSessionId（子代理请求归父会话）过滤后交给桥层与全局统计同一聚合管线。
     */
    suspend fun listModelRequestsForProject(projectId: String): List<ModelRequestRecord> =
        withContext(Dispatchers.IO) {
            val sessionIds = sessionManager.listByProject(projectId).map { it.id }.toSet()
            if (sessionIds.isEmpty()) emptyList()
            else sessions.listAllModelRequests().filter { it.ownerSessionId in sessionIds }
        }

    companion object {

        /**
         * 本地应用模式。
         *
         * 在指定目录下自动创建：
         * - `config/providers.json`  供应商配置
         * - `config/projects.json`   项目配置
         * - `data/mederi.db`         SQLite 数据库（对话历史 + API Key + 会话列表）
         *
         * @param config 配置目录路径。
         * @return Mederi 实例。
         */
        fun local(config: String): Mederi = create {
            configDir = expandUserHome(config)
        }

        /**
         * 后端服务模式。
         *
         * 调用方提供所有 Store，Mederi 不做任何本地文件/默认数据库假设。
         * 适用于把 Mederi 作为互联网后端 Agent 服务部署的场景。
         *
         * @param historyStore 对话历史存储。
         * @param sessionStore Session 元数据存储。
         * @param apiKeyStore API 密钥存储。
         * @param providerStore 供应商配置存储。
         * @param projectStore 项目配置存储。
         * @return Mederi 实例。
         */
        fun backend(
            historyStore: HistoryStore,
            sessionStore: SessionStore,
            apiKeyStore: ApiKeyStore,
            providerStore: ProviderStore,
            projectStore: ProjectStore
        ): Mederi = create {
            this.historyStore = historyStore
            this.sessionStore = sessionStore
            this.apiKeyStore = apiKeyStore
            this.providerStore = providerStore
            this.projectStore = projectStore
        }

        /**
         * 自定义模式。
         *
         * 通过 [MederiConfig] 显式配置所有组件。本地模式和后端模式最终都调用此方法。
         *
         * @param block 配置块。
         * @return Mederi 实例。
         */
        fun create(block: MederiConfig.() -> Unit): Mederi {
            val config = MederiConfig().apply(block)

            // 出站 HTTP User-Agent：装配层注入的版本 + 平台身份统一下发到 HTTP 工厂
            xyz.mederi.http.MederiHttpClientFactory.userAgent = config.userAgent

            val configDir = config.configDir?.let { expandUserHome(it) }
            val configRoot = configDir?.let { java.io.File(it) }
            // config.db 必须先打开：工作目录（settings 键）就存在这张库里。
            configRoot?.mkdirs()

            // === 双库 driver：config.db（配置）/ data.db（会话数据） ===
            // driver 由装配层创建并共享；store 实现只接收 driver。
            // Schema.create 必须在此处执行（store 不再自建连接），.sq 全部用 IF NOT EXISTS，重复调用安全。
            val configDriver = configRoot?.let { root ->
                createDriver(MederiPaths.configDatabaseFile(root).absolutePath)
                    .also { driver -> MederiConfigDatabase.Schema.create(driver) }
            }

            // === 配置库 store（config.db） ===
            val apiKeyStore = config.apiKeyStore
                ?: configDriver?.let { SqliteApiKeyStore(it) }
                ?: InMemoryApiKeyStore()

            val providerStore = config.providerStore
                ?: configDriver?.let { SqliteProviderStore(it) }
                ?: InMemoryProviderStore()

            val projectStore = config.projectStore
                ?: configDriver?.let { SqliteProjectStore(it) }
                ?: InMemoryProjectStore()

            val mcpServerStore = config.mcpServerStore
                ?: configDriver?.let { SqliteMcpServersStore(it) }
                ?: InMemoryMcpServersStore()

            val settingsStore = config.settingsStore
                ?: configDriver?.let { SqliteSettingsStore(it) }
                ?: InMemorySettingsStore()

            // === 软件工作目录解析：显式配置 > config.db settings 键 > 默认 <user.home>/Mederi ===
            // SettingsStore 契约是 suspend；create 是同步工厂（与旧文件清理同例），在启动路径阻塞读取。
            val storedWorkingDirectory = kotlinx.coroutines.runBlocking {
                settingsStore.get(ProjectManager.WORKING_DIRECTORY_KEY)
            }
            val workingDirectory = config.workingDirectory
                ?.takeIf { it.isNotBlank() }
                ?.let(::expandUserHome)
                ?: storedWorkingDirectory?.takeIf { it.isNotBlank() }
                ?: MederiPaths.defaultWorkingRoot().absolutePath
            val workingRoot = java.io.File(workingDirectory)
            if (configRoot != null) {
                // 自动落位：首次启动（键未设置）建目录并把选择持久化，后续重启沿用同一目录。
                if (storedWorkingDirectory.isNullOrBlank()) {
                    workingRoot.mkdirs()
                    kotlinx.coroutines.runBlocking {
                        settingsStore.set(ProjectManager.WORKING_DIRECTORY_KEY, workingRoot.absolutePath)
                    }
                }
            }

            val paths = configRoot?.let { MederiPaths(it, workingRoot).also { p -> p.ensureDirectories() } }
            val skillsRoot = paths?.let {
                SkillsRoot(settingsStore, java.io.File(workingRoot, MederiPaths.SKILLS_DIR_NAME).absolutePath)
            }
            val builtinSkills = skillsRoot?.let {
                config.builtinSkillSource?.let { source ->
                    BuiltinSkillSync(
                        skillsRoot = it,
                        source = source,
                        fetcher = config.skillManifestFetcher,
                        downloader = config.skillArchiveDownloader,
                    )
                }
            }
            // 诊断落盘目录由装配层单点注入；纯内存模式清空注入，不写家目录。
            xyz.mederi.debug.DebugLog.logDirectory = paths?.debugDir

            // === 旧版存储文件清理（须经用户批准，绝不擅删） ===
            if (paths != null) {
                handleLegacyFiles(paths, config.configMigrationRequester)
            }

            val dataDriver = paths?.let {
                createDriver(it.dataDatabaseFile.absolutePath)
                    .also { driver ->
                        MederiDataDatabase.Schema.create(driver)
                        migrateDataDb(driver)
                    }
            }
            // data.db 存储管理器（B）：driver 经 Schema/迁移初始化后收口进 DatabaseManager，
            // 四个 data store 共享其单写队列（写操作唯一串行入口，写竞争在构造上消失）。
            val dataDbm = dataDriver?.let { DatabaseManager(it) }

            // artifact 物化：documents 索引随 data.db，正文随项目文档根；两者缺一即纯内存语义。
            // 必须先于 historyStore 建好，才能把级联注入其删除事务（无循环依赖）。
            val documentStore = dataDbm?.let(::DocumentStore)
            val documentFileStore = paths?.projectsDir?.let(::DocumentFileStore)
            val projectDocStore = paths?.projectsDir?.let(::ProjectDocStore)
            val documentCascade = dataDbm?.let { db ->
                documentStore?.let { SqliteDocumentCascade(db, it, documentFileStore) }
            }

            // === 数据库 store（data.db） ===
            val historyStore = config.historyStore
                ?: dataDbm?.let { SqliteHistoryStore(it, documentCascade = documentCascade) }
                ?: InMemoryHistoryStore()

            val sessionStore = config.sessionStore
                ?: dataDbm?.let { SqliteSessionStore(it) }
                ?: InMemorySessionStore()

            // Ledger rows reference the same database's owner session.
            val modelRequestStore = dataDbm?.takeIf { config.sessionStore == null }?.let(::SqliteModelRequestStore)
                ?: InMemoryModelRequestStore()

            val diffStore = config.diffStore
                ?: dataDbm?.let { SqliteDiffStore(it) }
                ?: InMemoryDiffStore()

            val workspaceStore = config.workspaceStore
                ?: dataDbm?.let { xyz.mederi.store.sqlite.SqliteWorkspaceStore(it) }
                ?: xyz.mederi.store.InMemoryWorkspaceStore(sessionStore)

            // === 元数据目录（内存，UI 启动后调用 modelCatalog.start() 开始刷新） ===
            val modelCatalog = xyz.mederi.metadata.ModelCatalog()

            // === Manager 层装配 ===
            val mcpConnector = McpConnector(mcpServerStore)
            val chatGptAuth = xyz.mederi.provider.oauth.ChatGptOAuthManager(
                paths?.authDir
            )
            val providerManager = ProviderManagerImpl(providerStore, apiKeyStore, chatGptAuth)
            // 影子仓服务必须单例复用（内部 knownRepos/repoLocks 依赖同实例）；纯内存/测试模式（无 paths）不装配。
            val shadowRepoService = paths?.let { xyz.mederi.shadow.ShadowRepoService(it.shadowDir) }
            // settingsStore 供隐藏助理项目惰性读取软件工作目录（[ProjectManager.getOrCreateAssistantProject]）。
            val projectManager = ProjectManagerImpl(
                projectStore, sessionStore, historyStore, diffStore, modelRequestStore,
                settingsStore = settingsStore, shadowRepoService = shadowRepoService,
            )
            val mcpMarketManager = McpMarketManagerImpl(OfficialRegistrySource())
            // skills 需在 sessionManager 构造前就绪（注入系统提示词：所有工作角色一律挂目录清单）
            val skillManager = SkillManagerImpl(
                settingsStore = settingsStore,
                // 兜底根 = 装配时解析出的工作目录 skills/。正常路径由 SkillManagerImpl 按
                // settings `app.workingDirectory` 每次现读（切工作目录立即跟随）；本参数只在
                // 该键也未设置（纯内存模式且无显式工作目录）时兜底，绝不回落到配置根 ~/.mederi。
                defaultSkillsRoot = java.io.File(workingRoot, MederiPaths.SKILLS_DIR_NAME).absolutePath
            )

            // 同一宿主的所有会话/子代理共用配置与授权表，事件沿现有 session 总线外显。
            val sessionEvents = kotlinx.coroutines.flow.MutableSharedFlow<xyz.mederi.domain.model.MederiEvent>(
                extraBufferCapacity = 256,
                onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
            )
            // MCP 域变更：manager 变更与定时体检结果变化共用同一发射器，UI 收到即重拉列表。
            val mcpEventEmitter: suspend (String, String) -> Unit = { serverName, change ->
                sessionEvents.tryEmit(
                    xyz.mederi.domain.model.MederiEvent(
                        type = xyz.mederi.domain.model.EventType.MCP_CHANGED,
                        sessionId = "",
                        payload = mapOf("serverName" to serverName, "change" to change),
                        timestamp = Instant.now().toString(),
                    )
                )
            }
            val mcpServerManager = McpServerManagerImpl(mcpServerStore, mcpConnector, onEvent = mcpEventEmitter)
            // MCP 定时体检（默认 10 分钟周期）：scope 与 SandboxManager 事件发布器一致。
            val mcpHealthMonitor = McpHealthMonitor(
                manager = mcpServerManager,
                onEvent = mcpEventEmitter,
                period = 10.minutes,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            )
            mcpHealthMonitor.start()
            // 需求看板：data.db 项目级存储 + Manager（修订记录强制门禁），事件走同一 session 总线。
            // 纯内存模式（无 configDir，dataDbm 为 null）时为 null。
            val kanban = dataDbm?.let { xyz.mederi.store.SqliteRequirementStore(it) }
                ?.let { store -> xyz.mederi.kanban.RequirementManager(store, sessionEvents, sessionStore) }
            val sandboxManager = xyz.mederi.tools.sandbox.SandboxManager(settingsStore, sessionEvents,
                protectedDirectories = listOfNotNull(paths?.configRoot?.canonicalPath), projectManager = projectManager)
            val worktreesRoot = paths?.worktreesDir?.absolutePath
                ?: java.io.File(System.getProperty("java.io.tmpdir"), MederiIdentity.PRODUCT_NAME + "-worktrees").absolutePath
            // 文件 API 必须能查询当前有效项目黑名单并过滤拒绝条目，故装配层把同一 SandboxManager 注入 WorkspaceManager。
            val workspaceManager = xyz.mederi.workspace.WorkspaceManager(
                workspaceStore = workspaceStore,
                sessionStore = sessionStore,
                historyStore = historyStore,
                worktreesRoot = worktreesRoot,
                snapshotsRoot = paths?.workspaceSnapshotsDir?.absolutePath
                    ?: xyz.mederi.workspace.WorkspaceManager.defaultSnapshotsRoot(worktreesRoot),
                projectStore = projectStore,
                settingsStore = settingsStore,
                sandboxManager = sandboxManager,
                // T09：工作区状态/操作提交点经同一 session 事件总线外显，供 UI 实时投影与快照水合。
                eventBus = sessionEvents,
            )
            val subagentConfigManager = SubagentConfigManager(
                settingsStore = settingsStore,
                providerManager = providerManager,
                sessionStore = sessionStore
            )
            val artifactMaterializer = if (documentStore != null && documentFileStore != null) {
                ArtifactMaterializer(historyStore, documentStore, documentFileStore, sessionStore, projectDocStore)
            } else null
            // 引用守卫与物化器同源：纯内存/测试（无 documents Store）时保持 null。
            val artifactReferenceGuard = if (documentStore != null && documentFileStore != null) {
                ArtifactReferenceGuard(documentStore, documentFileStore)
            } else null
            val artifactEnvelopeRestore = if (artifactMaterializer != null && documentStore != null) {
                ArtifactEnvelopeRestore(historyStore, sessionStore, documentStore)
            } else null
            val sessionManager = SessionManagerImpl(
                // RF-02：workspaceResolver 在本构造前创建，注入 TurnExecutor 解析 managed 工作区。
                workspaceResolver = xyz.mederi.workspace.ExecutionWorkspaceResolver(
                    workspaceStore = workspaceStore,
                    projectStore = projectStore,
                    sessionStore = sessionStore,
                ),
                eventBus = sessionEvents,
                sandboxManager = sandboxManager,
                sessionStore = sessionStore,
                historyStore = historyStore,
                projectManager = projectManager,
                modelRequestStore = modelRequestStore,
                providerManager = providerManager,
                diffStore = diffStore,
                // 需求看板：纯内存模式（无 configDir）时 kanban 为 null，kanban_tool 不注册。
                requirementManager = kanban,
                mcpConnector = mcpConnector,
                // 连接失败先停用该服务（全局生效），再触发一次全量体检并重置倒计时。
                mcpOnConnectionFailure = { name ->
                    mcpServerManager.markUnavailable(name)
                    mcpHealthMonitor.resetAndRunNow()
                },
                // 新会话成功落库触发一次全量体检并重置倒计时。
                onSessionCreated = { mcpHealthMonitor.resetAndRunNow() },
                skills = skillManager,
                subagentConfigManager = subagentConfigManager,
                compactionThresholdPercent = config.compactionThresholdPercent,  // 新增
                // RF-02：首次 send 准备门禁——把会话绑定的 REQUESTED managed 工作区准备到 READY。
                workspacePreparer = workspaceManager::prepareSessionWorkspace,
                // RF-07：turn 执行持工作区租约，归档/配额等待活跃执行结束后才快照。
                leaseManager = workspaceManager.leaseManager,
                // 项目计划根来自软件工作目录注册表，执行链与 UI 链共用同一 projectsDir。
                projectsDir = paths?.projectsDir,
                artifactMaterializer = artifactMaterializer,
                artifactReferenceGuard = artifactReferenceGuard,
                shadowRepoService = shadowRepoService,
            )

            // === API 层装配 ===
            val providerApi = ProviderApiImpl(providerManager, modelCatalog)
            val modelApi = ModelApiImpl(providerManager)
            val projectApi = ProjectApiImpl(projectManager)
            val sessionApi = SessionApiImpl(sessionManager)
            val sandboxApi = SandboxApiImpl(sandboxManager)
            val mcpServerApi = McpServerApiImpl(mcpServerManager)
            val mcpMarketApi = McpMarketApiImpl(mcpMarketManager)
            val skillApi = SkillApiImpl(skillManager)
            val subagentConfigApi = SubagentConfigApiImpl(subagentConfigManager, providerManager)
            val workspaceApi = xyz.mederi.api.impl.WorkspaceApiImpl(workspaceManager, projectManager, sessionManager::resumeWorkspaceInput)

            return Mederi(
                paths = paths,
                historyStore = historyStore,
                settingsStore = settingsStore,
                sandboxManager = sandboxManager,
                sandbox = sandboxApi,
                apiKeyStore = apiKeyStore,
                sessionStore = sessionStore,
                workspaceStore = workspaceStore,
                workspaceManager = workspaceManager,
                workspaces = workspaceApi,
                providers = providerApi,
                projects = projectApi,
                providerManager = providerManager,
                chatGptAuth = chatGptAuth,
                projectManager = projectManager,
                sessionManager = sessionManager,
                sessions = sessionApi,
                models = modelApi,
                mcpMarket = mcpMarketApi,
                mcpServers = mcpServerApi,
                skills = skillApi,
                subagentConfigs = subagentConfigApi,
                modelCatalog = modelCatalog,
                dataDatabaseManager = dataDbm,
                kanban = kanban,
                artifactMaterializer = artifactMaterializer,
                artifactEnvelopeRestore = artifactEnvelopeRestore,
                documentStore = documentStore,
                documentFileStore = documentFileStore,
                projectDocStore = projectDocStore,
                builtinSkills = builtinSkills
            )
        }

        private fun expandUserHome(path: String): String {
            return when {
                path == "~" -> System.getProperty("user.home")
                path.startsWith("~/") -> System.getProperty("user.home") + path.substring(1)
                else -> path
            }
        }

        /**
         * data.db 版本化迁移。
         *
         * 用 SQLite 的 PRAGMA user_version 追踪 schema 版本。启动时读版本号，
         * 低于当前版本则按顺序跑迁移脚本（每条幂等 ALTER，列已存在时 SQLite 抛错被 runCatching 吞掉），
         * 跑完写新版本号。全新库由 Schema.create 建表带全列，ALTER 会因列已存在跳过，版本号照样设对。
         *
         * 新增 schema 变更时：① 改 .sq（全新库用）② 这里加一条迁移脚本 ③ 递增 [DATA_DB_VERSION]。
         */
        internal fun migrateDataDb(driver: app.cash.sqldelight.db.SqlDriver) {
            val currentVersion = driver.executeQuery(
                null,
                "PRAGMA user_version",
                { cursor ->
                    app.cash.sqldelight.db.QueryResult.Value(
                        if (cursor.next().value) cursor.getLong(0)?.toInt() ?: 0 else 0
                    )
                },
                0
            ).value

            if (currentVersion >= DATA_DB_VERSION) return

            // 迁移脚本：版本号 → SQL 列表。新列仅吞“列已存在”，新表 CREATE IF NOT EXISTS。
            // 注：v1–v7 保留（现有迁移测试依赖其从旧版本升级；用户库已跑到 v7，全新库由
            // Schema.create 建表带全列，幂等 ALTER 对全新库是 no-op）。
            val migrations = linkedMapOf(
                1 to listOf("ALTER TABLE sessions ADD COLUMN api_key_id TEXT"),
                2 to listOf("ALTER TABLE sessions ADD COLUMN draft_text TEXT"),
                3 to listOf("ALTER TABLE sessions ADD COLUMN active_skills TEXT NOT NULL DEFAULT '[]'"),
                4 to listOf(
                    "ALTER TABLE sessions ADD COLUMN workspace_id TEXT",
                    "ALTER TABLE sessions ADD COLUMN associated_worktree_id TEXT",
                    "ALTER TABLE sessions ADD COLUMN archived_at TEXT",
                    "ALTER TABLE sessions ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE diffs ADD COLUMN workspace_id TEXT",
                    "ALTER TABLE diffs ADD COLUMN checkout_root_at_creation TEXT",
                    "ALTER TABLE diffs ADD COLUMN project_relative_path_at_creation TEXT",
                    "ALTER TABLE diffs ADD COLUMN workspace_generation INTEGER",
                    "CREATE TABLE IF NOT EXISTS workspaces (id TEXT NOT NULL PRIMARY KEY, project_id TEXT NOT NULL, kind TEXT NOT NULL, state TEXT NOT NULL, associated_session_id TEXT, updated_at TEXT NOT NULL, payload TEXT NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS idx_workspaces_project ON workspaces(project_id)",
                    "CREATE INDEX IF NOT EXISTS idx_workspaces_session ON workspaces(associated_session_id)",
                    "CREATE TABLE IF NOT EXISTS workspace_operations (id TEXT NOT NULL PRIMARY KEY, idempotency_key TEXT NOT NULL UNIQUE, project_id TEXT NOT NULL, workspace_id TEXT NOT NULL, state TEXT NOT NULL, updated_at TEXT NOT NULL, payload TEXT NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS idx_workspace_operations_project ON workspace_operations(project_id)",
                    "CREATE INDEX IF NOT EXISTS idx_workspace_operations_workspace ON workspace_operations(workspace_id)"
                ),
                5 to listOf(
                    "ALTER TABLE sessions ADD COLUMN subagent_configs TEXT NOT NULL DEFAULT '{}'",
                    "ALTER TABLE sessions ADD COLUMN subagent_max_concurrent INTEGER"
                ),
                6 to listOf(
                    "CREATE TABLE IF NOT EXISTS model_requests (sequence INTEGER NOT NULL PRIMARY KEY, owner_session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE, request_id TEXT NOT NULL, execution_session_id TEXT NOT NULL, started_at TEXT NOT NULL, usage_payload TEXT, completed INTEGER NOT NULL DEFAULT 0, UNIQUE (owner_session_id, request_id))",
                    "CREATE INDEX IF NOT EXISTS idx_model_requests_owner_sequence ON model_requests(owner_session_id, sequence)"
                ),
                7 to listOf(
                    "ALTER TABLE sessions ADD COLUMN session_type TEXT NOT NULL DEFAULT 'WORK'"
                ),
                8 to listOf(
                    "CREATE TABLE IF NOT EXISTS requirements (id TEXT NOT NULL PRIMARY KEY, project_id TEXT NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, payload TEXT NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS idx_requirements_project ON requirements(project_id)",
                    "CREATE TABLE IF NOT EXISTS requirement_revisions (requirement_id TEXT NOT NULL, revision_note TEXT NOT NULL, created_at TEXT NOT NULL, payload TEXT NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS idx_requirement_revisions_req ON requirement_revisions(requirement_id)"
                ),
                9 to listOf(
                    "CREATE TABLE IF NOT EXISTS documents (doc_id TEXT PRIMARY KEY, project_id TEXT, session_id TEXT NOT NULL, message_id TEXT NOT NULL, block_index INTEGER NOT NULL, title TEXT NOT NULL, path TEXT NOT NULL, mime_type TEXT NOT NULL, content_hash TEXT NOT NULL, size_bytes INTEGER NOT NULL, line_count INTEGER NOT NULL, char_count INTEGER NOT NULL, status TEXT NOT NULL, content_md TEXT NOT NULL, created_at TEXT NOT NULL, UNIQUE (message_id, block_index))",
                    "CREATE INDEX IF NOT EXISTS idx_documents_project_doc ON documents(project_id, doc_id)",
                    "CREATE INDEX IF NOT EXISTS idx_documents_session ON documents(session_id)",
                    "CREATE INDEX IF NOT EXISTS idx_documents_message ON documents(message_id)"
                ),
                10 to listOf(
                    // 文档中心已读状态：artifact documents 与会话各加一列（列已存在时 ALTER 报错被吞）；
                    // 文档中心文档按 (project_id, doc_id) 单独键控，不污染 artifact 文档索引。
                    "ALTER TABLE documents ADD COLUMN read_at INTEGER NOT NULL DEFAULT 0",
                    "ALTER TABLE sessions ADD COLUMN last_read_at INTEGER NOT NULL DEFAULT 0",
                    "CREATE TABLE IF NOT EXISTS doc_center_reads (project_id TEXT NOT NULL, doc_id TEXT NOT NULL, read_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (project_id, doc_id))"
                )
            )

            for (v in (currentVersion + 1)..DATA_DB_VERSION) {
                migrations[v]?.forEach { sql ->
                    try {
                        driver.execute(null, sql, 0)
                    } catch (e: Exception) {
                        val msg = e.message.orEmpty().lowercase()
                        if (msg.contains("duplicate column name") || msg.contains("already exists")) {
                            xyz.mederi.debug.DebugLog.info(MederiIdentity.displayName, "data.db 迁移 v$v 已存在跳过: ${e.message}")
                        } else {
                            throw e
                        }
                    }
                }
                if (v == 4) {
                    verifyV4Schema(driver)
                }
                driver.execute(null, "PRAGMA user_version = $v", 0)
            }

            xyz.mederi.debug.DebugLog.event(MederiIdentity.displayName, "data.db 迁移完成: v$currentVersion → v$DATA_DB_VERSION")
        }

        private fun verifyV4Schema(driver: app.cash.sqldelight.db.SqlDriver) {
            val checkTable = { table: String ->
                driver.executeQuery(
                    null,
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name='$table'",
                    { cursor -> app.cash.sqldelight.db.QueryResult.Value(cursor.next().value) },
                    0
                ).value
            }
            if (!checkTable("workspaces") || !checkTable("workspace_operations")) {
                throw IllegalStateException("Migration to v4 failed: missing tables")
            }
        }

        /** 当前 data.db schema 版本（每次改 .sq schema 递增 + 加迁移脚本）。 */
        internal const val DATA_DB_VERSION = 10

        /** 创建 SQLite driver（WAL + 外键约束），建表。 */
        private fun createDriver(dbPath: String): app.cash.sqldelight.db.SqlDriver {
            runCatching { Class.forName("org.sqlite.JDBC") }
            val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(
                url = "jdbc:sqlite:$dbPath",
                properties = java.util.Properties().apply {
                    put("foreign_keys", "true")
                    put("journal_mode", "WAL")
                    // 跨进程/外部 sqlite3 兜底：撞写锁等待而非立即失败（进程内由单写队列根治）
                    put("busy_timeout", "5000")
                }
            )
            return driver
        }

        /**
         * 旧版存储文件（JSON 时代）检测与清理。
         *
         * 检测到旧文件时，只有 [ConfigMigrationRequester] 存在且用户批准后才删除；
         * 没有审批器 → 仅打日志提示、保留不动（绝不擅自删除用户数据）。
         * 未发布产品不做数据迁移——旧文件批准删除后，新库从空开始。
         */
        private fun handleLegacyFiles(paths: MederiPaths, requester: ConfigMigrationRequester?) {
            val candidates = listOf(
                java.io.File(paths.configRoot, "config/providers"),
                java.io.File(paths.configRoot, "config/projects.json"),
                java.io.File(paths.configRoot, "config/mcp-servers.json"),
                java.io.File(paths.configRoot, "config/providers.json"),
                java.io.File(paths.dataDir, MederiIdentity.PRODUCT_NAME + ".db"),
                java.io.File(paths.dataDir, MederiIdentity.PRODUCT_NAME + ".db-wal"),
                java.io.File(paths.dataDir, MederiIdentity.PRODUCT_NAME + ".db-shm")
            ).filter { it.exists() }
            if (candidates.isEmpty()) return

            val names = candidates.joinToString { it.name }
            if (requester == null) {
                println("[Mederi] 检测到旧版存储文件（$names），未配置审批器，保留不动。")
                return
            }

            kotlinx.coroutines.runBlocking {
                val approved = runCatching { requester.requestDeletion(candidates.map { it.absolutePath }) }
                    .getOrElse { e ->
                        println("[Mederi] 审批请求失败（$e），保留旧文件。")
                        false
                    }
                if (!approved) {
                    println("[Mederi] 用户拒绝删除旧版存储文件，保留不动。")
                    return@runBlocking
                }
                candidates.forEach { file ->
                    runCatching {
                        if (file.isDirectory) file.deleteRecursively() else file.delete()
                    }.onFailure { e ->
                        println("[Mederi] 删除失败 ${file.name}: ${e.message}")
                    }
                }
                println("[Mederi] 旧版存储文件已清理。")
            }
        }
    }
}
