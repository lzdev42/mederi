package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow

/**
 * 助理模式「任务」模型。
 *
 * 字段设计为「要做什么 + 如何判定成功 + 计划」三元组：
 * - [title]：任务标题；
 * - [what]：要做什么（自然语言描述）；
 * - [successCriteria]：如何判定成功（自然语言描述，AI 据此自检结果）；
 * - 计划时间：**立即执行标志 [runImmediately] + 可空时间戳 [scheduledAt]**（epoch 毫秒，null = 未定时间）；
 * - [isRecurring]：是否重复执行；
 * - [isRunning]：当前是否正在执行（Demo/Fake 期由仓储模拟；真实现由 core 任务调度驱动）；
 * - [executionLogs]：执行日志（时间、结果成功/失败、失败原因可空但每次失败必填）。
 *
 * [status] 为**派生**状态（仅 UI 显示用，不入库）：
 * 未开始（无日志）/ 执行中（[isRunning]）/ 成功 / 失败（取最近一次日志结果）。
 */
data class ArAssistantTask(
    val id: String,
    val title: String,
    val what: String,
    val successCriteria: String,
    val runImmediately: Boolean = false,
    val scheduledAt: Long? = null,
    val isRecurring: Boolean = false,
    val isRunning: Boolean = false,
    val executionLogs: List<ArTaskExecutionLog> = emptyList(),
) {
    /** 派生状态：执行中 > 最近一次日志结果 > 未开始（仅 UI 显示用） */
    val status: ArTaskStatus
        get() = when {
            isRunning -> ArTaskStatus.RUNNING
            executionLogs.isEmpty() -> ArTaskStatus.NOT_STARTED
            else -> if (executionLogs.last().success) ArTaskStatus.SUCCESS else ArTaskStatus.FAILED
        }
}

/** 任务执行日志条目。每次**失败**必须有原因（[failureReason] 非空），成功时 [failureReason] 为 null。 */
data class ArTaskExecutionLog(
    val time: Long,
    val success: Boolean,
    val failureReason: String?,
)

/** 任务状态（派生，仅 UI 显示用） */
enum class ArTaskStatus {
    NOT_STARTED,
    RUNNING,
    SUCCESS,
    FAILED,
}

/**
 * 助理模式「身份」——人设（Persona）。
 *
 * 真实现落 core 的会话记忆/人设存储；Fake 期内存编辑。
 */
data class ArAssistantPersona(
    val name: String,
    val description: String,
)

/**
 * 助理模式「身份」——记忆条目（只读列表，本轮不开放编辑）。
 *
 * 真实现对应后续任务的会话总结（session_summaries）记忆系统；
 * [sessionTitle] 为来源会话标题，[lastActiveAt] 为最近活跃时间（epoch 毫秒）。
 */
data class ArAssistantMemory(
    val id: String,
    val title: String,
    val summary: String,
    val sessionTitle: String,
    val lastActiveAt: Long,
)

/**
 * 助理模式「密码」——站点（网站/app 条目）。
 *
 * 每个网站或应用可能有多组用户名密码（如「工作号」/「个人号」），
 * 站点是这些凭证的归属容器，也是 AI 自动填入工具按当前页面匹配的第一级标识（siteKey）。
 */
data class ArCredentialSite(
    /** 稳定站点标识（siteKey，AI 自动填入工具 `fill_credentials(siteKey, credentialId)` 的第一参） */
    val id: String,
    /** 站点名称（网站或应用名，用户可见；软件内不可重名） */
    val name: String,
    /** 站点备注（可选，如「公司主站」） */
    val remark: String = "",
)

/**
 * 助理模式「密码」——凭证条目（归属某站点，用户可见可编辑，AI 绝对不可见）。
 *
 * **安全设计（真实现时 core 必须遵守，Fake 期仅占位）**：
 * - 真实现密码经**系统钥匙串**（如 macOS Keychain）加密落盘，仓储层只存加密**引用**，
 *   `observeCredentials` 返回的 [password] 应为掩码/空串，明文只存在于钥匙串与自动填入瞬间；
 * - AI 只能调用「**按站点 + 凭证自动填入**」工具 `fill_credentials(siteKey, credentialId)`：
 *   siteKey = 所属 [ArCredentialSite.id]，credentialId = 本条目 [id]。
 *   AI 看得到站点列表与某站点下有哪些账号（如「工作号」/「个人号」备注），按当前页面匹配站点后
 *   在该站点下选择凭证，**永远不可读取密码本身**——读取明文对 AI 工具契约不可达；
 * - 自动填入工具契约与钥匙串加密方案为后续 core 任务，本模型 `password` 明文存储仅为 Fake 演示占位。
 */
data class ArCredentialItem(
    /** 稳定凭证标识（credentialId，AI 自动填入工具 `fill_credentials(siteKey, credentialId)` 的第二参） */
    val id: String,
    /** 归属站点标识（[ArCredentialSite.id]） */
    val siteId: String,
    val username: String,
    val password: String,
    /** 凭证备注（可选，如「工作号」/「个人号」，AI 可见以辅助选择） */
    val remark: String = "",
)

/**
 * 助理模式专属仓储接口：任务 / 身份 / 密码三域（`ArRepository` 的第五个组合子仓储）。
 *
 * 全部方法均为 [Core不存在-新增]：core 当前无任务创建工具调用、记忆系统、密码钥匙箱契约。
 * 目前无实现，未纳入 [ArRepository] 契约；ViewModel 的对应调用点标记「实现中」。
 */
interface ArAssistantRepository {

    // ─────────────── 任务域 ───────────────

    /**
     * [Core不存在-新增] 助理任务列表流。
     * 真实现由 AI 任务创建工具调用（后续 core 任务）写入并随调度推进 [ArAssistantTask.isRunning]/日志。
     */
    fun observeAssistantTasks(): Flow<List<ArAssistantTask>>

    // ─────────────── 身份域 ───────────────

    /**
     * [Core不存在-新增] 人设流（名称 + 描述文本）。
     */
    fun observeAssistantPersona(): Flow<ArAssistantPersona>

    /**
     * [Core不存在-新增] 更新人设（Fake 内存存储；真实现落 core 记忆/人设存储）。
     */
    suspend fun updateAssistantPersona(name: String, description: String): Result<Unit>

    /**
     * [Core不存在-新增] 记忆列表流（只读）。
     * 真实现对接后续任务的会话总结（session_summaries）记忆系统，UI 层仅消费。
     */
    fun observeAssistantMemories(): Flow<List<ArAssistantMemory>>

    // ─────────────── 密码域（站点 → 凭证 层级） ───────────────

    /**
     * [Core不存在-新增] 站点列表流（有序）。站点是凭证的归属容器，
     * 也是 AI 自动填入工具按当前页面匹配的第一级标识（siteKey）。
     */
    fun observeCredentialSites(): Flow<List<ArCredentialSite>>

    /**
     * [Core不存在-新增] 凭证列表流（扁平，按 [ArCredentialItem.siteId] 归属站点，UI 按站点分组展示）。
     * 安全设计见 [ArCredentialItem] KDoc：真实现密码经系统钥匙串加密、仓储层只存引用、
     * AI 只能按 `fill_credentials(siteKey, credentialId)` 触发自动填入、永远不可读取明文。
     */
    fun observeCredentials(): Flow<List<ArCredentialItem>>

    /**
     * [Core不存在-新增] 新增站点。[name] 必填且软件内不可重名；[id]（siteKey）由仓储生成。
     */
    suspend fun addSite(name: String, remark: String): Result<ArCredentialSite>

    /**
     * [Core不存在-新增] 更新站点（按 [ArCredentialSite.id] 定位，id 不变）。重名校验排除自身。
     */
    suspend fun updateSite(site: ArCredentialSite): Result<Unit>

    /**
     * [Core不存在-新增] 按 [ArCredentialSite.id] 删除站点，并级联删除该站点下全部凭证。
     */
    suspend fun deleteSite(id: String): Result<Unit>

    /**
     * [Core不存在-新增] 在站点 [siteId] 下新增凭证。[password] 必填；[id]（credentialId）由仓储生成。
     */
    suspend fun addCredential(
        siteId: String,
        username: String,
        password: String,
        remark: String,
    ): Result<ArCredentialItem>

    /**
     * [Core不存在-新增] 更新凭证（按 [ArCredentialItem.id] 定位，siteId 归属不可变更）。
     */
    suspend fun updateCredential(credential: ArCredentialItem): Result<Unit>

    /**
     * [Core不存在-新增] 按 [ArCredentialItem.id] 删除凭证。
     */
    suspend fun deleteCredential(id: String): Result<Unit>
}

/**
 * 助理模式右侧面板的 Tab 标识（任务 / 身份 / 密码）统一使用
 * [xyz.mederi.ui.aeroui.mvi.ArAssistantPanelTab]（MVI 状态单一来源）。
 */
