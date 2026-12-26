package xyz.mederi.artifact

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mederi.config.MederiPaths
import xyz.mederi.debug.DebugLog
import xyz.mederi.db.data.DataDatabaseQueries
import xyz.mederi.store.db.DatabaseManager

/** documents 表的一行：artifact 物化后的文档元数据 + 正文（contentMd 是唯一正文存档）。 */
data class StoredDocument(
    val docId: String,
    val projectId: String?,
    val sessionId: String,
    val messageId: String,
    val blockIndex: Long,
    val title: String,
    val path: String,
    val mimeType: String,
    val contentHash: String,
    val sizeBytes: Long,
    val lineCount: Long,
    val charCount: Long,
    val status: String,
    val contentMd: String,
    val createdAt: String,
)

/**
 * 消息/会话删除时清理 documents 索引的钩子。
 *
 * [SqliteHistoryStore][xyz.mederi.store.sqlite.SqliteHistoryStore] 在自己的 `db.write` 事务内
 * 调 `deleteRowsFor*Tx`——这些方法必须直接使用传入的 queries，**不得再调 `db.write`**（单写队列
 * 不可重入）。文件删除只能在事务提交后由 [deleteFilesAfterCommit] 执行，失败只记日志。
 */
interface DocumentCascade {
    /** 索引级删除（供不持有 queries 事务上下文的调用方使用）；不删文件。 */
    suspend fun deleteRowsForMessages(sessionId: String, messageIds: List<String>): List<String>
    suspend fun deleteRowsForSession(sessionId: String): List<String>

    /** 单写事务内只删行、返回待清理的 path；sessionId/messageIds 由历史存储提供。 */
    fun deleteRowsForMessagesTx(
        queries: DataDatabaseQueries,
        sessionId: String,
        messageIds: List<String>,
    ): List<String>
    fun deleteRowsForSessionTx(queries: DataDatabaseQueries, sessionId: String): List<String>

    /** 事务提交后按 path 删文件；删除失败只记录，留给后续孤儿清理。 */
    fun deleteFilesAfterCommit(paths: List<String>)
}

/**
 * documents 索引的 SQLDelight 存储。
 *
 * 与 [xyz.mederi.store.sqlite.SqliteHistoryStore] 同款模式：写全部经 [DatabaseManager.write]
 * 单写队列；读在 [Dispatchers.IO] 上直查，不占写队列。path 只作为存储结果原样保存，
 * 解析/校验由后续文件存储层负责。
 */
class DocumentStore(private val db: DatabaseManager) {

    private val queries: DataDatabaseQueries = db.database.dataDatabaseQueries

    companion object {
        const val STATUS_WRITTEN = "WRITTEN"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_MISSING = "MISSING"
    }

    /**
     * 写入一行。同一 `(message_id, block_index)` 已存在时：内容哈希相同视为幂等重放并返回
     * 已存行，哈希不同则抛冲突（绝不覆盖不同正文）。
     */
    suspend fun insert(document: StoredDocument): StoredDocument = db.write {
        val existing = findByMessageBlockUnsafe(document.messageId, document.blockIndex)
        if (existing != null) {
            require(existing.contentHash == document.contentHash) {
                "Document conflict at ${document.messageId}#${document.blockIndex}: " +
                    "existing hash=${existing.contentHash}, new hash=${document.contentHash}"
            }
            existing
        } else {
            queries.insertDocument(
                doc_id = document.docId,
                project_id = document.projectId,
                session_id = document.sessionId,
                message_id = document.messageId,
                block_index = document.blockIndex,
                title = document.title,
                path = document.path,
                mime_type = document.mimeType,
                content_hash = document.contentHash,
                size_bytes = document.sizeBytes,
                line_count = document.lineCount,
                char_count = document.charCount,
                status = document.status,
                content_md = document.contentMd,
                created_at = document.createdAt,
            )
            document
        }
    }

    suspend fun findByMessageBlock(messageId: String, blockIndex: Long): StoredDocument? =
        withContext(Dispatchers.IO) { findByMessageBlockUnsafe(messageId, blockIndex) }

    suspend fun findByMessageBlock(messageId: String, blockIndex: Int): StoredDocument? =
        findByMessageBlock(messageId, blockIndex.toLong())

    suspend fun findByProjectDoc(projectId: String, docId: String): StoredDocument? =
        withContext(Dispatchers.IO) {
            queries.getDocumentByProjectDoc(projectId, docId, ::StoredDocument).executeAsOneOrNull()
        }

    /** 按全局唯一 docId 定位（projectId 缺失或与索引不一致时的第二把钥匙）。 */
    suspend fun findByDoc(docId: String): StoredDocument? = withContext(Dispatchers.IO) {
        queries.getDocumentByDoc(docId, ::StoredDocument).executeAsOneOrNull()
    }

    suspend fun listByProject(projectId: String): List<StoredDocument> = withContext(Dispatchers.IO) {
        queries.listDocumentsByProject(projectId, ::StoredDocument).executeAsList()
    }

    /** 删除一条消息的所有文档索引，返回删除前保存的 path 列表供文件层级联清理。 */
    suspend fun deleteByMessage(messageId: String): List<String> = db.write {
        queries.transactionWithResult {
            val paths = queries.documentPathsByMessage(messageId).executeAsList()
            queries.deleteDocumentsByMessage(messageId)
            paths
        }
    }

    /** 删除一个会话的所有文档索引，返回删除前的 path 列表。 */
    suspend fun deleteBySession(sessionId: String): List<String> = db.write {
        queries.transactionWithResult {
            val paths = queries.documentPathsBySession(sessionId).executeAsList()
            queries.deleteDocumentsBySession(sessionId)
            paths
        }
    }

    /** 删除一个项目的所有文档索引，返回删除前的 path 列表。 */
    suspend fun deleteByProject(projectId: String): List<String> = db.write {
        queries.transactionWithResult {
            val paths = queries.documentPathsByProject(projectId).executeAsList()
            queries.deleteDocumentsByProject(projectId)
            paths
        }
    }

    /**
     * 事务内只删行版本：调用方必须已持有 [DatabaseManager.write] 的单写线程并把 [queries]
     * 放进同一个 SQLDelight 事务；此处绝不嵌套 `db.write`。
     */
    fun deleteRowsByMessageTx(queries: DataDatabaseQueries, messageId: String): List<String> {
        val paths = queries.documentPathsByMessage(messageId).executeAsList()
        queries.deleteDocumentsByMessage(messageId)
        return paths
    }

    /** 事务内只删行版本，语义同 [deleteBySession]。 */
    fun deleteRowsBySessionTx(queries: DataDatabaseQueries, sessionId: String): List<String> {
        val paths = queries.documentPathsBySession(sessionId).executeAsList()
        queries.deleteDocumentsBySession(sessionId)
        return paths
    }

    suspend fun updateStatus(docId: String, status: String): Unit = db.write {
        queries.updateDocumentStatus(status = status, doc_id = docId)
    }

    /** artifact 文档已读时间（epoch 毫秒；0 = 未读）。 */
    suspend fun markRead(docId: String, readAt: Long): Unit = db.write {
        queries.markDocumentRead(readAt, docId)
    }

    /**
     * 文档中心文档已读时间（epoch 毫秒）：按 (projectId, docId) 键控，与 artifact 文档索引分开，
     * meta.json 不存消费状态。已读记录 upsert，重复标记幂等。
     */
    suspend fun markProjectDocRead(projectId: String, docId: String, readAt: Long): Unit = db.write {
        queries.markDocCenterRead(projectId, docId, readAt)
    }

    /** 文档中心文档已读时间；0 = 未读（无记录时安全降级，不造假）。 */
    suspend fun projectDocReadAt(projectId: String, docId: String): Long = withContext(Dispatchers.IO) {
        queries.getDocCenterReadAt(projectId, docId).executeAsOneOrNull() ?: 0L
    }

    /** 在单写线程内直查，供 [insert] 的幂等判定使用（不额外切线程）。 */
    private fun findByMessageBlockUnsafe(messageId: String, blockIndex: Long): StoredDocument? =
        queries.getDocumentByMessageBlock(messageId, blockIndex, ::StoredDocument).executeAsOneOrNull()
}

/**
 * [DocumentCascade] 的 SQLite 适配：索引走同一 [DatabaseManager] 的单写队列；文件按索引里的
 * 相对路径解析到项目文档根后删除。装配层（Mederi.create）和测试共用这一个实现。
 */
class SqliteDocumentCascade(
    private val db: DatabaseManager,
    private val documents: DocumentStore,
    private val fileStore: DocumentFileStore? = null,
) : DocumentCascade {

    override suspend fun deleteRowsForMessages(
        sessionId: String,
        messageIds: List<String>,
    ): List<String> = db.write { deleteRowsForMessagesTx(db.database.dataDatabaseQueries, sessionId, messageIds) }

    override suspend fun deleteRowsForSession(sessionId: String): List<String> = db.write {
        deleteRowsForSessionTx(db.database.dataDatabaseQueries, sessionId)
    }

    override fun deleteRowsForMessagesTx(
        queries: DataDatabaseQueries,
        sessionId: String,
        messageIds: List<String>,
    ): List<String> = messageIds.flatMap { documents.deleteRowsByMessageTx(queries, it) }

    override fun deleteRowsForSessionTx(queries: DataDatabaseQueries, sessionId: String): List<String> =
        documents.deleteRowsBySessionTx(queries, sessionId)

    override fun deleteFilesAfterCommit(paths: List<String>) {
        for (path in paths) {
            val projectId = projectIdFromPath(path)
            if (projectId == null) {
                DebugLog.error("Document", "Cannot infer project id from document path: $path")
                continue
            }
            runCatching { fileStore?.delete(projectId, path) }
                .onFailure { DebugLog.error("Document", "Delete document file failed: $path", it) }
        }
    }

    /** path 格式由 DocumentFileStore.relativePath 固定：projects/<projectId>/documents/<year>/<docId>.md。 */
    private fun projectIdFromPath(path: String): String? {
        val parts = path.split('/')
        return if (
            parts.size == 5 &&
            parts[0] == MederiPaths.PROJECTS_DIR_NAME &&
            parts[2] == DOCUMENTS_DIR
        ) parts[1] else null
    }

    private companion object {
        const val DOCUMENTS_DIR = "documents"
    }
}
