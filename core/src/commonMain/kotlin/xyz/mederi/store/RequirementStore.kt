package xyz.mederi.store

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.store.db.DatabaseManager

/**
 * 需求看板条目存储接口（data.db，项目级）。
 *
 * 存储即真相：`payload` 列存 [Requirement] 全量 JSON；常用查询列（type/title/status/
 * created_at/updated_at）独立提升供筛选排序。修订记录（[RequirementRevision]）独立表。
 *
 * 本接口只做持久化与派生数据访问，**不含业务门禁**——修订记录强制门禁（一切 update 必带
 * revisionNote、changedFields 自动派生、无实际变更拒绝）在 [xyz.mederi.kanban.RequirementManager]。
 */
interface RequirementStore {
    /** 项目下全部条目，updated_at 降序。 */
    suspend fun listByProject(projectId: String): List<Requirement>

    /** 项目下 DONE 条目，updated_at 降序，分页。page/pageSize < 1 抛 [IllegalArgumentException]。 */
    suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement>

    /** 按 id 查询；不存在返回 null。 */
    suspend fun get(id: String): Requirement?

    /** 插入（upsert）。 */
    suspend fun insert(requirement: Requirement)

    /** 全量覆盖写（调用方保证修订行已/将写入）。 */
    suspend fun update(requirement: Requirement)

    /** 删除单个条目并连带删其修订行（原子）。 */
    suspend fun delete(id: String)

    /** 删除项目下全部条目及其修订行（原子）。 */
    suspend fun deleteByProject(projectId: String)

    /** 追加一条修订记录。 */
    suspend fun insertRevision(requirementId: String, revision: RequirementRevision)

    /** 条目的修订记录，createdAt 升序。 */
    suspend fun listRevisions(requirementId: String): List<RequirementRevision>
}

/**
 * 基于 SQLDelight + SQLite 的 RequirementStore 实现（data.db）。
 *
 * 写操作经 [DatabaseManager] 单写队列串行执行；读操作保持并发（WAL 读写不互斥）。
 *
 * @param db 数据库管理器（由 Mederi 装配层创建并共享，写操作唯一串行入口）。
 * @param json JSON 序列化器。
 */
class SqliteRequirementStore(
    private val db: DatabaseManager,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
) : RequirementStore {

    private val queries = db.database.dataDatabaseQueries

    override suspend fun listByProject(projectId: String): List<Requirement> = withContext(Dispatchers.IO) {
        queries.listRequirementsByProject(projectId).executeAsList()
            .map { row -> json.decodeFromString(Requirement.serializer(), row.payload) }
    }

    override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> {
        require(page >= 1) { "page must be >= 1" }
        require(pageSize >= 1) { "pageSize must be >= 1" }
        val offset = (page - 1) * pageSize
        return withContext(Dispatchers.IO) {
            queries.listDoneByProject(projectId, pageSize.toLong(), offset.toLong()).executeAsList()
                .map { row -> json.decodeFromString(Requirement.serializer(), row.payload) }
        }
    }

    override suspend fun get(id: String): Requirement? = withContext(Dispatchers.IO) {
        queries.getRequirement(id).executeAsOneOrNull()
            ?.let { row -> json.decodeFromString(Requirement.serializer(), row.payload) }
    }

    override suspend fun insert(requirement: Requirement): Unit = db.write {
        queries.insertRequirement(
            id = requirement.id,
            project_id = requirement.projectId,
            type = requirement.type.name,
            title = requirement.title,
            status = requirement.status.name,
            created_at = requirement.createdAt.toString(),
            updated_at = requirement.updatedAt.toString(),
            payload = json.encodeToString(Requirement.serializer(), requirement)
        )
    }

    override suspend fun update(requirement: Requirement): Unit = db.write {
        queries.updateRequirement(
            project_id = requirement.projectId,
            type = requirement.type.name,
            title = requirement.title,
            status = requirement.status.name,
            created_at = requirement.createdAt.toString(),
            updated_at = requirement.updatedAt.toString(),
            payload = json.encodeToString(Requirement.serializer(), requirement),
            id = requirement.id
        )
    }

    override suspend fun delete(id: String): Unit = db.write {
        db.database.transactionWithResult {
            queries.deleteRevisionsByRequirement(id)
            queries.deleteRequirement(id)
            Unit
        }
    }

    override suspend fun deleteByProject(projectId: String): Unit = db.write {
        db.database.transactionWithResult {
            queries.deleteRevisionsByProject(projectId)
            queries.deleteRequirementsByProject(projectId)
            Unit
        }
    }

    override suspend fun insertRevision(requirementId: String, revision: RequirementRevision): Unit = db.write {
        queries.insertRevision(
            requirement_id = requirementId,
            revision_note = revision.revisionNote,
            created_at = revision.createdAt.toString(),
            payload = json.encodeToString(RequirementRevision.serializer(), revision)
        )
    }

    override suspend fun listRevisions(requirementId: String): List<RequirementRevision> = withContext(Dispatchers.IO) {
        queries.listRevisions(requirementId).executeAsList()
            .map { row -> json.decodeFromString(RequirementRevision.serializer(), row.payload) }
    }
}
