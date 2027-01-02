package xyz.mederi.plan

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiIdentity
import xyz.mederi.config.MederiPaths
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.debug.DebugLog
import java.io.File
/**
 * 从项目目录列表中查找 `.mederi/` 工作目录。
 * 多目录项目取第一个找到的 `.mederi/`。
 * 只读语义：不存在返回 null，绝不创建。仅供 Notebook 等非计划用途使用——
 * 计划根目录由装配层注入，PlanStore 不再从项目目录派生。
 */
internal fun findMederiDir(projectDirectories: List<String>): File? =
    projectDirectories.firstNotNullOfOrNull { dir ->
        val d = File(dir, MederiIdentity.projectWorkdirName)
        if (d.isDirectory) d else null
    }

/**
 * 确保 `.mederi/` 工作目录存在，不存在时自动初始化（Notebook 写路径自愈）。
 * 计划目录不在这里创建：计划只走装配层注入的项目计划根。
 */
internal fun ensureMederiDir(projectDirectories: List<String>): File? {
    findMederiDir(projectDirectories)?.let { return it }
    val main = projectDirectories.firstOrNull() ?: return null
    val mederi = File(main, MederiIdentity.projectWorkdirName)
    mederi.mkdirs()
    val notebook = File(mederi, "notebook.md")
    if (!notebook.exists()) notebook.writeText("# 工作日志\n")
    return mederi
}

/**
 * 计划存储根 = `<workingRoot>/projects/<projectId>/plans/`（由装配层注入）。
 * plans-done / plans-voided 与 plans 同级，均挂在同一项目计划根下。
 * 计划唯一真理源就是这里的 plan.json；不再双写 plan-evidence / 项目仓库 `.mederi/`。
 */
class PlanStore(
    val projectId: String,
    private val projectPlansRoot: File,
) {

    init {
        require(projectId.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid project id: $projectId" }
    }

    private companion object {
        /** 项目级汇报已读表：与 plans/、plans-done/、plans-voided/ 同级，不属于任何单个计划。 */
        const val REPORTS_READ_FILE_NAME = "plans-reports-read.json"

        /**
         * 跨实例共享的 plan 写锁：同一进程内即使存在多个 PlanStore 实例，
         * load→copy→save 也不会互相覆盖（parallel 工具调用场景，见 updatePlan）。
         */
        private val planWriteLock = Any()
    }

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    /**
     * 正文内容指纹：只投影人审的正文性字段；子任务 status、验证结果、验收记录、执行进度、
     * spec（批准后生成的 HOW，属执行态）、specChanges（审计追加记录）与时间戳一律不参与，
     * 避免 verify_subtask 状态写入或 generate_spec 修正被误判为需要重新批准的内容修订。
     */
    @Serializable
    private data class ContentFingerprint(
        val title: String,
        val summary: String,
        val goal: List<String>,
        val approach: String,
        val testMethod: String,
        val inScope: List<String>,
        val outScope: List<String>,
        val userReviewRequired: List<String>,
        val openQuestions: List<String>,
        val keyDecisions: List<Decision>,
        val changes: List<PlannedChange>,
        val dataAndParams: List<String>,
        val risks: List<String>,
        val successCriteria: List<String>,
        val architecture: String?,
        val researchNotes: String,
        val appendix: String?,
        val baselines: Map<String, BaselineRecord>,
        val subtasks: List<SubtaskFingerprint>,
    )

    @Serializable
    private data class SubtaskFingerprint(
        val index: Int,
        val name: String,
        val planDetail: String,
        val targetFiles: List<String>,
        val decisions: List<Decision>,
        val cases: List<ContractCase>,
        val check: CheckSpec?,
        val dependsOn: List<Int>,
        val parallelizable: Boolean,
        val appendix: String?,
    )

    private fun contentFingerprint(plan: Plan): String = json.encodeToString(
        ContentFingerprint.serializer(),
        ContentFingerprint(
            title = plan.title,
            summary = plan.summary,
            goal = listOf(plan.background, plan.problemAnalysis, plan.expectedOutcome),
            approach = plan.approach,
            testMethod = plan.testMethod,
            inScope = plan.inScope,
            outScope = plan.outScope,
            userReviewRequired = plan.userReviewRequired,
            openQuestions = plan.openQuestions,
            keyDecisions = plan.keyDecisions,
            changes = plan.changes,
            dataAndParams = plan.dataAndParams,
            risks = plan.risks,
            successCriteria = plan.successCriteria,
            architecture = plan.architecture,
            researchNotes = plan.researchNotes,
            appendix = plan.appendix,
            baselines = plan.baselines,
            subtasks = plan.subtasks.map { st ->
                SubtaskFingerprint(
                    index = st.index,
                    name = st.name,
                    planDetail = st.planDetail,
                    targetFiles = st.targetFiles,
                    decisions = st.decisions,
                    cases = st.cases,
                    check = st.check,
                    dependsOn = st.dependsOn,
                    parallelizable = st.parallelizable,
                    appendix = st.appendix,
                )
            },
        )
    )

    private fun decodePlan(file: File): Plan =
        try {
            json.decodeFromString(Plan.serializer(), file.readText())
        } catch (failure: Exception) {
            // 损坏计划不得静默变 null（调用方只会误报 "Plan not found"，真实损坏原因丢失）
            // —— 抛出带文件路径上下文的 SerializationException，沿统一异常体系如实报错。
            throw SerializationException("无法解析计划文件 ${file.path}：${failure.message}", failure)
        }

    private fun writePlanFile(file: File, payload: String) {
        file.parentFile.mkdirs()
        val temp = File.createTempFile(".plan-", ".tmp", file.parentFile)
        try {
            temp.writeText(payload)
            java.nio.file.Files.move(temp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private val plansDir: File get() = File(projectPlansRoot, "plans")
    private val plansDoneDir: File get() = File(projectPlansRoot, "plans-done")
    private val plansVoidedDir: File get() = File(projectPlansRoot, "plans-voided")
    private val reportsReadFile: File get() = File(projectPlansRoot, REPORTS_READ_FILE_NAME)

    /** 无锁读表，供两个公开方法在 [planWriteLock] 内复用（不依赖可重入 synchronized）。 */
    private fun readReportsUnlocked(): Set<String> {
        val file = reportsReadFile
        if (!file.isFile) return emptySet()
        return try {
            json.decodeFromString(ListSerializer(String.serializer()), file.readText()).toSet()
        } catch (failure: Exception) {
            // 损坏按空表处理，后续标记会重写（不抛：已读态不是真理源，不能挡住标记操作）。
            emptySet()
        }
    }

    /**
     * 读取项目级「计划汇报已读」集合（planId 集合）。
     *
     * 已读不等于已完成：本表只记「用户/UI 已看过该计划的汇报」，与计划状态无关。
     * 不改 plan.json/plan.md；归档计划（plans-done/）同样可标记、同样可读。
     */
    fun readPlanReports(): Set<String> = synchronized(planWriteLock) {
        readReportsUnlocked()
    }

    /**
     * 幂等标记一条计划汇报已读，返回标记后的完整集合。
     *
     * 已读不等于已完成；不改 plan.json/plan.md；归档计划同样可标记（故不复用只认 plans/ 的
     * updatePlan）。非法 planId 直接 no-op。读取时若表损坏则按空表处理，本次标记会原子重写整表。
     */
    fun markPlanReportRead(planId: String): Set<String> = synchronized(planWriteLock) {
        if (!planId.matches(Regex("[A-Za-z0-9_-]+"))) return@synchronized readReportsUnlocked()
        val updated = (readReportsUnlocked() + planId).sorted()
        writePlanFile(reportsReadFile, json.encodeToString(ListSerializer(String.serializer()), updated))
        updated.toSet()
    }

    /**
     * 计划目录：`plans/{planId}/`。一个计划一个目录，下面挂 plan.json / plan.md /
     * research.md / reports/ / walkthrough.md。聚合根真理源 = plan.json，其余为工作文件。
     */
    private fun planDir(planId: String): File? =
        if (planId.matches(Regex("[A-Za-z0-9_-]+"))) File(plansDir, planId) else null

    private fun writePlanDir(planId: String): File? {
        val dir = planDir(planId) ?: return null
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * 原地写 `plans/{planId}/plan.json` + `plan.md`：
     * - `plan.json` 是机器可读真理源（load 全走它）
     * - `plan.md` 是唯一一份纯人读正文；修订历史不落盘，只在展示期拼装
     */
    fun save(plan: Plan) {
        val payload = json.encodeToString(Plan.serializer(), plan)
        val dir = checkNotNull(writePlanDir(plan.id)) { "Could not create the plan directory for ${plan.id}." }
        writePlanFile(File(dir, "plan.md"), buildMarkdown(plan))
        writePlanFile(File(dir, "plan.json"), payload)
    }

    fun load(planId: String): Plan? {
        val file = planDir(planId)?.let { File(it, "plan.json") } ?: return null
        return if (file.exists()) decodePlan(file) else null
    }

    /** 精确读取用户选中的计划，包含已归档或作废的版本。 */
    fun loadPlanForDocument(sessionId: String, planId: String): Plan? = synchronized(planWriteLock) {
        if (!planId.matches(Regex("[A-Za-z0-9_-]+"))) return null
        val plan = load(planId) ?: listOf(plansDoneDir, plansVoidedDir).firstNotNullOfOrNull { folder ->
            File(folder, "$planId/plan.json").takeIf { it.isFile }?.let(::decodePlan)
        }
        plan?.takeIf { it.sessionId == sessionId && it.id == planId }
    }

    /** 优先加载正在执行或已获批准的版本；没有可执行计划时返回最近的待批草案。 */
    fun loadBySession(sessionId: String): Plan? {
        val plans = listBySession(sessionId)
        return executablePlan(plans) ?: plans.firstOrNull { it.status == PlanStatus.PENDING_APPROVAL }
    }

    internal data class PlanLifecycleChange(val plan: Plan, val path: String, val voidedPlanIds: List<String>)

    /**
     * 提交 write_plan / converge_plan / generate_spec 修订：同一个 planId 原地更新。
     *
     * [revisionSummary] 是 AI 写的一行简述，只有正文内容指纹变化时写入修订档；
     * 纯执行态提交只落 plan.json/plan.md，不递增 version、不落修订档。
     * 内容修订一律回到 PENDING_APPROVAL 等待重批（ AUTONOMOUS 亦不跳过，ST2 适配审批链）。
     *
     * 无隐式命中（2026-12-11，req-804a375c）：previous 只认 draft.id 精确命中的既有计划——
     * 盘上不存在的 id 一律走新建，绝不隐式改道去修订会话活跃计划。
     * 曾因「planId 空 + 会话有活跃计划」被隐式顶掉旧计划正文造成覆盖事故；
     * 要修订必须显式携带 planId（草案 id 必在上一条工具返回里，刷新草案同样显式）。
     */
    internal fun submitDraft(draft: Plan, revisionSummary: String = ""): PlanLifecycleChange? = synchronized(planWriteLock) {
        val priorPlans = listBySession(draft.sessionId)
        val explicit = load(draft.id)?.takeIf { it.sessionId == draft.sessionId }
        val previous = explicit
        if (previous != null) require(revisionSummary.isNotBlank()) {
            "Supply revisionSummary when revising plan ${previous.id} '${previous.title}' (current status: ${previous.status})."
        }
        if (previous == null) {
            val created = draft.copy(
                projectId = projectId,
                version = 1,
                status = if (draft.agentMode == AgentMode.AUTONOMOUS) PlanStatus.APPROVED else PlanStatus.PENDING_APPROVAL,
            )
            save(created)
            val path = getPlanAbsolutePath(created.id) ?: return null
            val superseded = if (created.status == PlanStatus.APPROVED) priorPlans.filterNot { it.isTerminal }
                else priorPlans.filter { it.status == PlanStatus.PENDING_APPROVAL }
            return PlanLifecycleChange(created, path, voidPlans(superseded, "被新建计划 ${created.id} 作废（write_plan 创建）"))
        }

        val next = draft.copy(id = previous.id, projectId = projectId, version = previous.version)
        if (contentFingerprint(previous) == contentFingerprint(next)) {
            // 执行态提交：只更新机器真理源 plan.json；plan.md/版本/修订档都不动。
            val statusOnly = next.copy(status = previous.status)
            val dir = checkNotNull(planDir(statusOnly.id)) { "Could not find the plan directory for ${statusOnly.id}." }
            writePlanFile(File(dir, "plan.json"), json.encodeToString(Plan.serializer(), statusOnly))
            val path = getPlanAbsolutePath(statusOnly.id) ?: return null
            return PlanLifecycleChange(statusOnly, path, emptyList())
        }

        val oldMarkdown = buildMarkdown(previous)
        // 修订回待批：APPROVAL 模式等用户重批；AUTONOMOUS 模式自动批准立即执行（设计定案）。
        val revised = next.copy(
            version = previous.version + 1,
            status = if (draft.agentMode == AgentMode.AUTONOMOUS) PlanStatus.APPROVED else PlanStatus.PENDING_APPROVAL,
        )
        save(revised)
        writeRevisionFile(revised.id, revisionSummary.trim(), oldMarkdown, buildMarkdown(revised))
        val path = getPlanAbsolutePath(revised.id) ?: return null
        return PlanLifecycleChange(revised, path, emptyList())
    }

    /** 待批内容仍与磁盘一致时激活该计划（同 ID 原地修订不产生旧版残本）。 */
    internal fun approveDraft(draft: Plan): PlanLifecycleChange? = synchronized(planWriteLock) {
        if (draft.status != PlanStatus.PENDING_APPROVAL || load(draft.id) != draft) return null
        val path = getPlanAbsolutePath(draft.id) ?: return null
        val plans = listBySession(draft.sessionId)
        val superseded = plans.filter { it.id != draft.id && !it.isTerminal }
        val plan = draft.copy(status = PlanStatus.APPROVED)
        save(plan)
        PlanLifecycleChange(plan, path, voidPlans(superseded, "被计划 ${plan.id} 批准取代（approveDraft）"))
    }

    /**
     * 2026-12-12 用户拍板：拒绝=作废+终态事件。跨 turn 拒绝单个待批计划的终态写入：
     * status→VOIDED 原地写 plan.json，不递增 version、不写修订档、不改 plan.md 正文。
     * 与 [voidActivePlans] 不同，这里不把目录搬去 plans-voided/——拒绝后必须由 [load]
     * 立即读到 VOIDED；水合只映射 PENDING_APPROVAL，故审批卡不会重建。
     */
    internal fun voidPlan(draft: Plan, reason: String): Plan? = synchronized(planWriteLock) {
        if (draft.status != PlanStatus.PENDING_APPROVAL || load(draft.id) != draft) return null
        val dir = planDir(draft.id) ?: return null
        val voided = draft.copy(
            status = PlanStatus.VOIDED,
            voidedAt = java.time.Instant.now().toString(),
            voidReason = reason,
        )
        writePlanFile(File(dir, "plan.json"), json.encodeToString(Plan.serializer(), voided))
        voided
    }

    private fun executablePlan(plans: List<Plan>): Plan? =
        plans.firstOrNull { it.status == PlanStatus.APPROVED || it.status == PlanStatus.IN_PROGRESS }

    /**
     * 按 sessionId 加载该会话的所有历史与活跃计划（涵盖 plans/、plans-done/、plans-voided/），
     * 按 createdAt 降序排列。
     */
    fun listBySession(sessionId: String): List<Plan> {
        val all = mutableListOf<Plan>()
        for (dir in listOf(plansDir, plansDoneDir, plansVoidedDir)) {
            if (!dir.isDirectory) continue
            dir.listFiles { f -> f.isDirectory }?.forEach { subDir ->
                val file = File(subDir, "plan.json")
                if (file.exists()) {
                    val plan = try {
                        decodePlan(file)
                    } catch (failure: Exception) {
                        // 列表读取容忍单个坏文件：记日志并跳过，其余计划照常返回（与 allPlans 同语义）。
                        DebugLog.error("PlanStore", "plan.json 无法解析，跳过: ${file.path}: ${failure.message}", failure)
                        null
                    }
                    plan?.let {
                        if (it.sessionId == sessionId) all.add(it)
                    }
                }
            }
        }
        return all.sortedByDescending { it.createdAt }
    }

    fun acceptanceReport(sessionId: String, planId: String): String? = synchronized(planWriteLock) {
        if (!planId.matches(Regex("[A-Za-z0-9_-]+"))) return null
        val plan = load(planId) ?: listOf(plansDoneDir, plansVoidedDir).firstNotNullOfOrNull { folder ->
            decodePlan(File(folder, "$planId/plan.json"))
        }
        plan?.takeIf { it.sessionId == sessionId && it.id == planId }?.let(::buildAcceptanceReport)
    }

    fun loadActive(): Plan? =
        allPlans()
            .filter { !it.isTerminal }
            .maxByOrNull { it.createdAt }

    /** 读取 plans/ 目录全部可解析计划（每个计划一个子目录，读 plan.json）。 */
    fun allPlans(): List<Plan> = plansIn(listOf(plansDir))

    /**
     * 项目级只读全量列表：活跃 plans/ + 归档 plans-done/ + 作废 plans-voided/。
     * 与 [allPlans] 同样容忍单个坏 plan.json（记日志跳过，其余照常返回）。
     */
    fun allPlansIncludingArchived(): List<Plan> =
        plansIn(listOf(plansDir, plansDoneDir, plansVoidedDir))

    private fun plansIn(dirs: List<File>): List<Plan> = dirs.flatMap { dir ->
        dir.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { subDir ->
            val file = File(subDir, "plan.json")
            if (!file.exists()) return@mapNotNull null
            try {
                decodePlan(file)
            } catch (failure: Exception) {
                // 列表读取容忍单个坏目录：记日志并跳过该计划，其余计划照常返回。
                DebugLog.error("PlanStore", "plan.json 无法解析，跳过: ${file.path}: ${failure.message}", failure)
                null
            }
        }
    }

    /**
     * 作废某会话全部非终态计划（含执行中）：状态置 VOIDED 落盘后连同整个 {planId}/ 目录
     * 移入 `plans-voided/`（与 [archive] 的 plans-done/ 对称，作废计划留痕可查、不删文件）。
     *
     * @return 被作废的计划 id列表（由调用方用于发 PLAN_PROGRESS(voided) 事件）。
     */
    fun voidActivePlans(sessionId: String, reason: String = "作废（voidActivePlans 调用方未说明原因）"): List<String> = synchronized(planWriteLock) {
        voidPlans(listBySession(sessionId).filterNot { it.isTerminal }, reason)
    }

    /**
     * 作废单个非终态计划（不限状态，IN_PROGRESS / APPROVED / PENDING_APPROVAL 均可）。
     * 与 [voidPlans] 同构：status→VOIDED，落盘 voidedAt / voidReason，
     * 不递增 version、不写修订档、不改 plan.md 正文，并把整个 {planId}/ 目录移入
     * `plans-voided/`（留痕不删文件）。
     *
     * @return 作废后的 Plan；计划不存在或已是终态（COMPLETED / VOIDED）时返回 null（作废被拒绝）。
     */
    fun voidPlanById(planId: String, reason: String): Plan? = synchronized(planWriteLock) {
        val existing = load(planId) ?: return null
        if (existing.isTerminal) return null
        val voided = updatePlan(planId) {
            if (it.isTerminal) null else it.copy(
                status = PlanStatus.VOIDED,
                voidedAt = java.time.Instant.now().toString(),
                voidReason = reason,
                voidRequestStatus = VoidRequestStatus.APPROVED,
            )
        } ?: return null
        moveToVoided(planId)
        voided
    }

    private fun voidPlans(plans: List<Plan>, reason: String): List<String> =
        plans.mapNotNull { plan ->
            val voided = updatePlan(plan.id) {
                if (it.isTerminal) null else it.copy(
                    status = PlanStatus.VOIDED,
                    voidedAt = java.time.Instant.now().toString(),
                    voidReason = reason,
                )
            }
            voided?.id?.also(::moveToVoided)
        }

    /** 把整个 `plans/{planId}/` 目录移入 `plans-voided/{planId}/`（作废留痕，对称 archive）。 */
    private fun moveToVoided(planId: String) {
        val dst = plansVoidedDir.apply { mkdirs() }
        val src = planDir(planId) ?: return
        if (src.exists()) {
            // copyRecursively：copyTo 对目录只创建空壳不递归；plan.json/research.md/reports/ 必须整树搬走
            src.copyRecursively(File(dst, planId), overwrite = true)
            src.deleteRecursively()
        }
    }

    /**
     * 返回 plan 文件相对软件工作目录的路径，如 `projects/proj_x/plans/plan_abc/plan.md`。
     */
    fun getPlanRelativePath(planId: String): String? {
        for (dir in listOf(plansDir, plansDoneDir, plansVoidedDir)) {
            val file = File(dir, "$planId/plan.md")
            if (file.exists()) return "${MederiPaths.PROJECTS_DIR_NAME}/$projectId/${dir.name}/$planId/plan.md"
        }
        return null
    }

    /**
     * 返回 plan 文件绝对路径。事件 payload 用绝对路径，
     * 调用方（UI/桥接层）无需项目目录上下文即可直接读取文件。
     */
    fun getPlanAbsolutePath(planId: String): String? {
        for (dir in listOf(plansDir, plansDoneDir, plansVoidedDir)) {
            val file = File(dir, "$planId/plan.md")
            if (file.exists()) return file.absolutePath
        }
        return null
    }

    /**
     * 返回计划目录的绝对路径（用于落盘 research.md / reports/ 等工作文件）。
     * 不存在则创建（写入语义）。
     */
    fun getPlanDirAbsolutePath(planId: String): String? =
        writePlanDir(planId)?.absolutePath

    fun archive(planId: String): Unit = synchronized(planWriteLock) {
        val dst = plansDoneDir.apply { mkdirs() }
        val src = planDir(planId) ?: return
        if (src.exists()) {
            // copyRecursively：copyTo 对目录只创建空壳不递归；plan.json/walkthrough.md/reports/ 必须整树搬走
            src.copyRecursively(File(dst, planId), overwrite = true)
            src.deleteRecursively()
        }
    }

    /**
     * 计划完成（全部子任务 PASS）时自动装配 Walkthrough（结果总结，给人看），
     * 写入 `plans/{planId}/walkthrough.md`（archive 时随之移动到 plans-done/{planId}/）。
     *
     * 三块定死内容全部来自 Plan 已有数据（零额外 token）：改动内容（计划改动 + 各子任务
     * 实际触碰文件）、测试内容（各子任务验证命令）、验证结果（各子任务状态与证据）。
     * 尾部备注段留空，由 AI 在计划完成后按提示词自行补充（过程要点、UI 截图等）。
     * 代码级装配、无 AI 参与——验证结果即写即真，不经过模型转述。
     */
    fun writeWalkthrough(plan: Plan) {
        val dir = writePlanDir(plan.id) ?: return
        writePlanFile(File(dir, "walkthrough.md"), buildWalkthrough(plan))
        writePlanFile(File(dir, "acceptance-report.md"), buildAcceptanceReport(plan))
    }

    /**
     * 落盘 researcher 报告到 `plans/{planId}/research.md`。
     *
     * 触发时机：researcher 子代理在活跃 plan 上下文中完成时调用。
     * 用途：executor 需要调研结论时 read_file 此路径（替代旧 briefing 全文注入）。
     * 返回：写入文件的绝对路径（调用方据此告知父 agent 报告位置）；plan 不存在返回 null。
     */
    fun writeResearchReport(planId: String, text: String): String? {
        val dir = writePlanDir(planId) ?: return null
        File(dir, "research.md").writeText(text)
        return File(dir, "research.md").absolutePath
    }

    /**
     * 落盘独立研究报告到 `projects/<projectId>/research/{timestamp}.md`（无活跃 plan 时）。
     *
     * 触发时机：researcher 子代理完成、但无活跃 plan（分诊阶段调研）。
     * 用途：研究报告始终落盘——父上下文只收摘要+路径，需要详情时 read_file。
     * 返回：写入文件的绝对路径；写盘失败返回 null。
     */
    fun writeStandaloneResearchReport(text: String): String? {
        val dir = File(projectPlansRoot.parentFile, "research").apply { mkdirs() }
        val fileName = "${java.time.Instant.now().toString().replace(":", "-").replace(".", "-")}.md"
        val file = File(dir, fileName)
        file.writeText(text)
        return file.absolutePath
    }

    /**
     * 落盘 executor 报告到 `plans/{planId}/reports/{NN}-executor.md`。
     *
     * 触发时机：executor 子代理完成时调用（per-subtask 一份）。
     * 用途：父上下文只收摘要+此路径，需要详情时 read_file（替代旧 result 全文回灌）。
     * NN = subtaskIndex 两位零填充（00/01/...），保证目录排序与子任务序一致。
     * 返回：写入文件的绝对路径；plan 不存在返回 null。
     */
    fun writeExecutorReport(planId: String, subtaskIndex: Int, text: String): String? {
        val dir = writePlanDir(planId) ?: return null
        val reportsDir = File(dir, "reports").apply { mkdirs() }
        val fileName = "${subtaskIndex.toString().padStart(2, '0')}-executor.md"
        val file = File(reportsDir, fileName)
        file.writeText(text)
        return file.absolutePath
    }

    private fun buildWalkthrough(plan: Plan): String {
        val sb = StringBuilder()
        sb.appendLine("# 完成总结（Walkthrough）：${plan.title}")
        sb.appendLine()
        if (plan.summary.isNotBlank()) {
            sb.appendLine("> ${plan.summary}")
            sb.appendLine()
        }

        sb.appendLine("## 改动内容（Changes Made）")
        if (plan.changes.isNotEmpty()) {
            sb.appendLine("### 计划改动（Planned Changes）")
            plan.changes.groupBy { it.module }.forEach { (module, changes) ->
                sb.appendLine()
                sb.appendLine("**$module**")
                changes.forEach { c ->
                    sb.appendLine("- **[${c.action}]** `${c.filePath}`：${c.description}")
                }
            }
            sb.appendLine()
        }
        val touched = plan.subtasks.flatMap { it.executorTouchedFiles }.distinct().sorted()
        if (touched.isNotEmpty()) {
            sb.appendLine("### 实际修改的文件（Files Actually Modified）")
            touched.forEach { sb.appendLine("- `$it`") }
            sb.appendLine()
        }
        if (plan.changes.isEmpty() && touched.isEmpty()) {
            sb.appendLine("（无文件改动记录）")
            sb.appendLine()
        }

        sb.appendLine("## 测试内容（What Was Tested）")
        plan.subtasks.forEach { st ->
            sb.appendLine()
            sb.appendLine("### 子任务 ${st.index + 1}：${st.name}")
            sb.appendLine("```")
            // 契约计划取 check 命令；legacy 子任务保持原 verification 命令输出。
            sb.appendLine(st.check?.command?.takeIf { it.isNotBlank() } ?: st.verification?.command.orEmpty())
            sb.appendLine("```")
            if (st.cases.isNotEmpty()) {
                st.cases.forEach { case ->
                    sb.appendLine("- 用例 ${case.id}：输入 ${case.input} · 观测 ${case.observationSource} · " +
                        "预期 ${case.expected.shapeLabel()}·${case.expected.asText()} · 来源 ${case.referenceLabel()}")
                }
            } else if (st.verification?.expected?.isNotBlank() == true) {
                sb.appendLine("- 预期结果：${st.verification?.expected}")
            }
        }
        sb.appendLine()

        sb.appendLine("## 验证结果（Validation Results）")
        plan.subtasks.forEach { st ->
            val r = st.verificationResult
            val status = r?.status?.name ?: st.status.name
            sb.appendLine()
            sb.appendLine("- **$status** — 子任务 ${st.index + 1}（${st.name}）")
            r?.evidence?.let { sb.appendLine("  - 证据：$it") }
            // 契约维度聚合：每 case 列出预期 / 实测 / 判定 / 参照来源。
            appendCaseVerdicts(sb, st, prefix = "  - ")
        }
        sb.appendLine()

        sb.appendLine("## 备注（Notes）")
        sb.appendLine()
        sb.appendLine("（本段由 AI 在计划完成后补充：过程要点、未尽事项；UI 改动可附截图说明。）")
        return sb.toString().trimEnd()
    }

    fun update(plan: Plan) = save(plan)

    /**
     * 原子读-改-写：加锁执行 [transform]，返回非 null 的 plan 时落盘并返回，返回 null 则放弃写。
     *
     * 需要改 plan 的工具（spawn_agent 的 IN_PROGRESS 标记、generate_spec 的 spec 写入、
     * verify_subtask 的验证结果）必须走这里，不能用 load→copy→save——
     * 工具现已支持并行调度，裸 RMW 会互相覆盖（A.load → B.load → A.save → B.save 把 A 写丢）。
     * [transform] 必须是纯内存操作（不得执行命令/IO/挂起），锁才不会被长操作占住。
     *
     * @return 写盘后的新 plan；planId 不存在或 transform 返回 null 时为 null。
     */
    fun updatePlan(planId: String, transform: (Plan) -> Plan?): Plan? = synchronized(planWriteLock) {
        val plan = load(planId) ?: return null
        val updated = transform(plan) ?: return null
        save(updated)
        updated
    }

    fun planMarkdown(plan: Plan): String = buildMarkdown(plan)

    /**
     * 页尾仅供用户阅读：把该计划目录里的修订档拼成「修订历史」。
     * 拼装只发生在返回文本里，磁盘上的 plan.md 永远是正文单份、不含附录。
     */
    fun planDocumentMarkdown(plan: Plan): String {
        val body = planMarkdown(plan)
        val files = synchronized(planWriteLock) { revisionFiles(plan.id) }
        if (files.isEmpty()) return body
        val entries = files.mapIndexed { index, file ->
            val stamp = revisionFileNamePattern.matchEntire(file.name)?.groupValues?.get(1)
                ?: file.nameWithoutExtension
            val summary = file.readText().lineSequence().first { it.isNotBlank() }.trim()
            // 每次实质修订恰好 +1，按文件名排序即可还原每份修订档写入时的版本号。
            val version = plan.version - (files.size - 1 - index)
            "$stamp —— $summary（v$version）"
        }
        return "$body\n\n---\n\n## 修订历史\n\n${entries.joinToString("\n")}"
    }

    private val revisionFileNamePattern = Regex("^(\\d{4}-\\d{2}-\\d{2}-\\d{4})(-\\d+)?\\.md$")

    /** 单计划目录内的修订档，按文件名（时间 + 同分钟序号）升序。 */
    private fun revisionFiles(planId: String): List<File> {
        val dir = planDir(planId)?.takeIf { it.isDirectory }
            ?: listOf(plansDoneDir, plansVoidedDir).firstNotNullOfOrNull { root ->
                File(root, planId).takeIf { it.isDirectory }
            }
            ?: return emptyList()
        return dir.listFiles { f -> f.isFile && revisionFileNamePattern.matches(f.name) }
            ?.sortedBy { it.name }
            ?: emptyList()
    }

    /** 第一段是 AI 简述；其后是代码对修订前后 plan.md 正文逐处比对的改动清单。 AI 不碰清单。 */
    private fun writeRevisionFile(planId: String, summary: String, before: String, after: String) {
        val dir = checkNotNull(writePlanDir(planId)) { "Could not create the revision directory for $planId." }
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm"))
        var file = File(dir, "$stamp.md")
        var suffix = 2
        while (file.exists()) file = File(dir, "$stamp-${suffix++}.md")
        val oneLineSummary = summary.lines().joinToString(" ") { it.trim() }.trim()
        writePlanFile(file, "$oneLineSummary\n\n${renderPlanRevisionMarkdown(before, after)}\n")
    }

    private fun buildMarkdown(plan: Plan): String {
        val sb = StringBuilder()
        // 契约计划（有 cases）渲染 I/O 契约段；存量计划仍按 legacy verification 段渲染（仅供归档阅读）。
        val usesContract = plan.subtasks.any { it.cases.isNotEmpty() }
        // ===== Part 1: Implementation Plan（给人读，纯 Markdown）=====
        // 段名规范化：用户语言（中文）+ 英文括注；正文内容由 AI 按提示词规则用用户语言撰写
        sb.appendLine("# 计划（Plan）：${plan.title}")
        sb.appendLine()
        // 内部状态（Status/Created/AgentMode）由 UI 卡片与侧边栏呈现，不写进文档
        sb.appendLine("## 项目背景（Project Context）")
        sb.appendLine(
            if (plan.projectContext == ProjectContextType.GREENFIELD) "- 类型：GREENFIELD（全新项目）"
            else "- 类型：BROWNFIELD（迭代现有工程）"
        )
        if (plan.languageStack.isNotBlank()) sb.appendLine("- 技术栈：${plan.languageStack}")
        sb.appendLine()

        if (plan.summary.isNotBlank()) {
            sb.appendLine("> ${plan.summary}")
            sb.appendLine()
        }

        if (plan.openQuestions.isNotEmpty()) {
            sb.appendLine("## 默认决策（Open Questions）")
            sb.appendLine("以下默认选择未经你确认——不同意直接在对话里说即可。")
            plan.openQuestions.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }

        // Goal：background + problemAnalysis + expectedOutcome 合并为单段叙事（A 类，任一非空才渲染）
        if (plan.background.isNotBlank() || plan.problemAnalysis.isNotBlank() || plan.expectedOutcome.isNotBlank()) {
            sb.appendLine("## 目标（Goal）")
            if (plan.background.isNotBlank()) {
                sb.appendLine(plan.background)
                sb.appendLine()
            }
            if (plan.problemAnalysis.isNotBlank()) {
                sb.appendLine(plan.problemAnalysis)
                sb.appendLine()
            }
            if (plan.expectedOutcome.isNotBlank()) {
                sb.appendLine(plan.expectedOutcome)
                sb.appendLine()
            }
        }

        sb.appendLine("## 实现方案（Approach）")
        sb.appendLine(plan.approach)
        sb.appendLine()

        if (!usesContract && plan.testMethod.isNotBlank()) {
            sb.appendLine("## 验证计划（Verification Plan）")
            sb.appendLine(plan.testMethod)
            sb.appendLine()
        }

        if (plan.inScope.isNotEmpty()) {
            sb.appendLine("## 范围（Scope）")
            sb.appendLine("### 本次做（In Scope）")
            plan.inScope.forEach { sb.appendLine("- $it") }
            sb.appendLine()
            if (plan.outScope.isNotEmpty()) {
                sb.appendLine("### 本次不做（Out of Scope）")
                plan.outScope.forEach { sb.appendLine("- $it") }
                sb.appendLine()
            }
        }

        if (plan.risks.isNotEmpty()) {
            sb.appendLine("## 风险（Risks）")
            plan.risks.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }

        if (plan.successCriteria.isNotEmpty()) {
            sb.appendLine("## 成功标准（Success Criteria）")
            plan.successCriteria.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }

        sb.appendLine("---")
        sb.appendLine()

        // ===== Part 2: 子任务（Brief 批准时可见；Spec 批准后由 generate_spec 派生）=====
        sb.appendLine("## 子任务（Subtasks）")
        sb.appendLine()
        if (usesContract && plan.keyDecisions.isNotEmpty()) {
            sb.appendLine("### 关键决策")
            plan.keyDecisions.forEach { decision ->
                sb.appendLine("- ${decision.question} · ${decision.choice} · ${decision.rationale}")
            }
            sb.appendLine()
        }
        plan.subtasks.forEach { st ->
            sb.appendLine("### 子任务 ${st.index + 1}：${st.name}")
            sb.appendLine("**状态**：${st.status}")
            if (st.targetFiles.isNotEmpty()) sb.appendLine("**文件**：${st.targetFiles.joinToString(", ")}")
            if (st.dependsOn.isNotEmpty()) sb.appendLine("**依赖**：${st.dependsOn.joinToString(", ") { "T-${it + 1}" }}")
            if (st.cases.isNotEmpty())
                sb.appendLine("**任务 ID**：T-${st.index + 1} · **验收用例**：${st.cases.joinToString { it.id }}")
            if (st.parallelizable) sb.appendLine("**可并行**：是")
            sb.appendLine()
            sb.appendLine("#### 简述（Brief）")
            sb.appendLine(st.planDetail)
            sb.appendLine()
            // 子任务级技术附录：论证版（为什么），spec 是执行清单（怎么做），层次递进；空则不渲染
            if (!st.appendix.isNullOrBlank()) {
                sb.appendLine("#### 技术附录（Technical Appendix）")
                sb.appendLine(st.appendix)
                sb.appendLine()
            }
            if (!st.spec.isNullOrBlank()) {
                sb.appendLine("#### 执行清单（Spec）")
                sb.appendLine(st.spec)
                sb.appendLine()
            }
            if (st.specChanges.isNotEmpty()) {
                // 严格 append-only：修正留痕（完整旧 spec 文本保存在 plan.json 的审计记录里）
                sb.appendLine("#### Spec 修正记录（append-only）")
                st.specChanges.forEachIndexed { i, c ->
                    val why = c.reason.takeIf { it.isNotBlank() } ?: "首次生成"
                    sb.appendLine("- #${i + 1}：$why — ${c.timestamp}")
                }
                sb.appendLine()
            }
            if (st.decisions.isNotEmpty()) {
                sb.appendLine("#### 决策（Decisions）")
                st.decisions.forEach { d ->
                    sb.appendLine("- ${d.question} -> ${d.choice}（${d.rationale}）")
                }
                sb.appendLine()
            }
            if (st.cases.isNotEmpty()) {
                if (st.verificationResult != null || st.acceptanceRuns.isNotEmpty()) {
                    sb.appendLine()
                    sb.appendLine("#### 验证结果（Verification Result）")
                    sb.appendLine("- 状态：${st.verificationResult?.status ?: st.status}")
                    st.verificationResult?.evidence?.takeIf { it.isNotBlank() }?.let { sb.appendLine("- 证据：$it") }
                    st.verificationResult?.rootCause?.let { sb.appendLine("- 根因：$it") }
                    st.verificationResult?.remediation?.let { sb.appendLine("- 补救：$it") }
                    st.verificationResult?.commandExitCode?.let { sb.appendLine("- 命令退出码：$it") }
                    if (st.verificationResult?.machineMismatch == true)
                        sb.appendLine("- ⚠ 机器判定与模型判定矛盾（异常态，已要求主代理告知用户）")
                    appendCaseVerdicts(sb, st)
                    st.verificationResult?.commandOutput?.takeIf { it.isNotBlank() }?.let {
                        sb.appendLine("- 命令真实输出（截断；plan.json 中也仅保留截断输出）：")
                        sb.appendLine("```")
                        sb.appendLine(it.take(800))
                        sb.appendLine("```")
                    }
                }
                sb.appendLine()
                return@forEach
            }
            sb.appendLine("#### 验证（Verification）")
            sb.appendLine(st.verification?.command.orEmpty())
            if (st.verification != null) sb.appendLine(
                "⚠ 旧格式计划（stdout 字面量契约）不可再 verify；如需验收请用 write_plan 重建 I/O 契约计划。"
            )
            if (st.verification?.expected?.isNotBlank() == true) sb.appendLine("预期结果：${st.verification?.expected}")
            if (st.verification?.expectStdoutContains?.isNotEmpty() == true)
                sb.appendLine("机器校验·输出必须包含：${st.verification?.expectStdoutContains?.joinToString(" | ")}")
            if (st.verification?.expectStdoutNotContains?.isNotEmpty() == true)
                sb.appendLine("机器校验·输出不得包含：${st.verification?.expectStdoutNotContains?.joinToString(" | ")}")
            if (st.verificationChanges.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("##### 验证契约修正记录（append-only）")
                st.verificationChanges.forEachIndexed { i, c ->
                    sb.appendLine("- #${i + 1} `${c.oldSpec.command}` → `${c.newSpec.command}`：${c.reason}（${c.timestamp}）")
                }
            }
            st.verificationResult?.let { r ->
                sb.appendLine()
                sb.appendLine("#### 验证结果（Verification Result）")
                sb.appendLine("- 状态：${r.status}")
                sb.appendLine("- 证据：${r.evidence}")
                r.rootCause?.let { sb.appendLine("- 根因：$it") }
                r.remediation?.let { sb.appendLine("- 补救：$it") }
                r.commandExitCode?.let { sb.appendLine("- 命令退出码：$it") }
                if (r.machineMismatch) sb.appendLine("- ⚠ 机器判定与模型判定矛盾（异常态，已要求主代理告知用户）")
                r.commandOutput?.takeIf { it.isNotBlank() }?.let {
                    sb.appendLine("- 命令真实输出（截断；plan.json 中也仅保留截断输出）：")
                    sb.appendLine("```")
                    sb.appendLine(it.take(800))
                    sb.appendLine("```")
                }
            }
            sb.appendLine()
        }

        sb.appendLine("---")
        sb.appendLine()

        if (usesContract) {
            if (plan.baselines.isNotEmpty()) {
                sb.appendLine("## 基线（Baselines）")
                plan.baselines.values.sortedBy { it.id }.forEach { baseline ->
                    sb.appendLine("- **${baseline.id}** · 流程：${baseline.flow} · 实测：${baseline.measured} · " +
                        "采集时间：${baseline.capturedAt}" +
                        (baseline.conditions.takeIf { it.isNotBlank() }?.let { " · 条件：$it" } ?: ""))
                }
                sb.appendLine()
            }
            sb.appendLine("## 契约用例（Contract Cases）")
            sb.appendLine()
            if (plan.testMethod.isNotBlank()) {
                sb.appendLine(plan.testMethod)
                sb.appendLine()
            }
            plan.subtasks.forEach { task ->
                if (task.cases.isEmpty()) return@forEach
                sb.appendLine("### 任务验收 · T-${task.index + 1} · ${task.name}")
                sb.appendLine()
                if (task.check?.command?.isNotBlank() == true) sb.appendLine("- 取证命令：${task.check?.command}")
                task.check?.cwd?.takeIf { it.isNotBlank() }?.let { sb.appendLine("- 取证工作目录：$it") }
                task.check?.timeoutSeconds?.let { sb.appendLine("- 取证超时：$it 秒") }
                task.cases.forEach { case -> appendAcceptanceCase(sb, case, plan.baselines[case.baselineId]) }
                sb.appendLine()
            }
            sb.appendLine("---")
            sb.appendLine()
        }

        // ===== Part 3: 计划级附录区域（给控制者看的技术深水区，顶部概要的可选项）=====
        // 计划级技术附录（自由文本，跨子任务共享技术上下文；空则不渲染）
        if (!plan.appendix.isNullOrBlank()) {
            sb.appendLine("## 计划级附录（Plan Appendix）")
            sb.appendLine(plan.appendix)
            sb.appendLine()
        }
        // Business Logic（降级：从顶部移到底部，非空才渲染）
        if (plan.businessLogic.isNotBlank()) {
            sb.appendLine("## 业务逻辑（Business Logic）")
            sb.appendLine(plan.businessLogic)
            sb.appendLine()
        }
        if (!usesContract && plan.keyDecisions.isNotEmpty()) {
            sb.appendLine("## 关键决策（Key Decisions）")
            plan.keyDecisions.forEach { d ->
                sb.appendLine("- **${d.question}** -> ${d.choice}")
                sb.appendLine("  - 理由：${d.rationale}")
                sb.appendLine("  - 备选：${d.alternatives}")
            }
            sb.appendLine()
        }
        if (plan.changes.isNotEmpty()) {
            sb.appendLine("## 改动清单（Changes）")
            plan.changes.groupBy { it.module }.forEach { (module, changes) ->
                sb.appendLine("### $module")
                changes.forEach { c ->
                    sb.appendLine("- **[${c.action}]** `${c.filePath}`：${c.description}")
                    sb.appendLine("  - 理由：${c.rationale}")
                }
            }
            sb.appendLine()
        }
        // 数据与参数段（可选，不涉及数据/参数的任务整段省略）
        if (plan.dataAndParams.isNotEmpty()) {
            sb.appendLine("## 数据与参数（Data & Parameters）")
            plan.dataAndParams.forEach { sb.appendLine("- $it") }
            sb.appendLine()
        }
        plan.architecture?.let {
            sb.appendLine("## 架构（Architecture）")
            sb.appendLine("```mermaid")
            sb.appendLine(it)
            sb.appendLine("```")
            sb.appendLine()
        }
        return sb.toString().trimEnd()
    }
}
