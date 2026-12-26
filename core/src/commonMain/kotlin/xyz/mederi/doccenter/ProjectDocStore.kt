package xyz.mederi.doccenter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiPaths
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * 文档中心存储（设计定稿 docs/design/project-docs-and-plan-registry.md §4）。
 *
 * **目录即真理源，无 DB 索引**：`<projectsDir>/<projectId>/docs/<category>/<docId>/` 下
 * `meta.json`（标题/分类/描述/当前版本/修订记录数组）是元数据真理源，`v1.md v2.md ...`
 * 是每次修订的全量快照（创建即 v1）。正文与修订记录分开存，展示层按需拼接。
 *
 * 与 artifact 旧链路 `<projectsDir>/<projectId>/documents/` 并存，互不干扰；`plans` 分类由
 * plans/ 注册表投影，不在本 Store 物理目录范围（UI 层另行投影）。
 *
 * 所有公开 API 都是 suspend + [Dispatchers.IO]；写盘先落同目录临时文件再原子 move，
 * 目标路径 canonicalize 后校验仍在本项目 docs 根内，拒绝 `..` / symlink 逃逸。
 * 结构化元数据一律 @Serializable DTO + kotlinx.serialization，禁止手拼 JSON。
 */
class ProjectDocStore(
    private val projectsDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 5L * 1024 * 1024

        /** 四个物理分类目录（英文 id）；plans 是 plans/ 注册表投影，不在物理 docs 范围。 */
        val PHYSICAL_CATEGORIES = listOf("guideline", "spec", "deliverable", "log")

        private const val META_FILE = "meta.json"
        private const val MARKDOWN_EXT = ".md"
        private val SAFE_PROJECT_ID = Regex("[A-Za-z0-9_-]{1,128}")
        private val SAFE_SLUG = Regex("[a-z0-9][a-z0-9_-]{0,79}")
        private val SAFE_DOC_ID = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}-[a-z0-9][a-z0-9_-]{0,79}(-[0-9]+)?")
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    }

    @Serializable
    data class ProjectDocRevision(
        val version: Int,
        val time: Long,
        val author: String,
        val note: String,
    )

    /** meta.json 的 DTO 形状（真理源；不含正文、不含已读状态——已读落 data.db）。 */
    @Serializable
    data class ProjectDocMeta(
        val docId: String,
        val title: String,
        val category: String,
        val description: String,
        val currentVersion: Int,
        val revisions: List<ProjectDocRevision>,
    )

    /** 列表投影：最新版元数据 + 是否需要修订说明必填门禁的普通文档标记。 */
    data class ProjectDocSummary(
        val docId: String,
        val title: String,
        val category: String,
        val version: Int,
        val updatedAt: Long,
        val author: String,
        val description: String,
        /** 用户散置的 Markdown：以文件名为标题、原文件只读展示，不改写磁盘结构。 */
        val readOnly: Boolean = false,
    )

    /** 打开文档：最新版正文 + meta（含修订记录，由 UI 层拼接展示）。 */
    data class ProjectDocContent(
        val docId: String,
        val meta: ProjectDocMeta,
        val content: String,
        val readOnly: Boolean = false,
    )

    /**
     * 新建文档：创建即 v1。docId = `YYYY-MM-DD-短名`（短名由调用方传入或按标题生成，
     * 同类同日重复时追加 `-2`、`-3` 后缀）；标题改名只改 meta.json，目录名不再变。
     */
    suspend fun create(
        projectId: String,
        category: String,
        title: String,
        description: String,
        content: String,
        slug: String? = null,
        author: String = "手动",
    ): ProjectDocMeta = withContext(Dispatchers.IO) {
        require(title.isNotBlank()) { "Project doc title must not be blank" }
        require(category in PHYSICAL_CATEGORIES) {
            "Unsupported doc category: $category. Valid: ${PHYSICAL_CATEGORIES.joinToString(", ")}"
        }
        requireSafeProjectId(projectId)
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= maxBytes) { "Document body too large: ${bytes.size} bytes > $maxBytes" }

        val dir = categoryDir(projectId, category)
        val docId = allocateDocId(dir, slug, title)
        val docDir = File(dir, docId)
        if (!docDir.mkdirs() && !docDir.isDirectory) {
            throw IllegalStateException("Cannot create project doc directory: ${docDir.absolutePath}")
        }
        require(docDir.canonicalFile.startsWith(root(projectId).canonicalFile)) {
            "Document directory escaped project docs root: ${docDir.absolutePath}"
        }

        val now = System.currentTimeMillis()
        val meta = ProjectDocMeta(
            docId = docId,
            title = title.trim(),
            category = category,
            description = description,
            currentVersion = 1,
            revisions = listOf(ProjectDocRevision(1, now, author, "创建文档")),
        )
        writeAtomically(File(docDir, versionFile(1)), bytes)
        writeAtomically(File(docDir, META_FILE), json.encodeToString(meta).toByteArray(StandardCharsets.UTF_8))
        meta
    }

    /**
     * 修订文档：说明必填（空白直接抛错、不落盘）。落一个新版本快照 + 更新 meta.json。
     * 作者是字符串快照（会话名 / 「手动」），不是会话引用，会话删除后修订记录仍完整。
     */
    suspend fun revise(
        projectId: String,
        docId: String,
        newContent: String,
        revisionNote: String,
        author: String = "手动",
    ): ProjectDocMeta = withContext(Dispatchers.IO) {
        require(revisionNote.isNotBlank()) {
            "Revision note is required and must not be blank — every revision must leave a record"
        }
        requireSafeProjectId(projectId)
        requireSafeDocId(docId)
        val bytes = newContent.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= maxBytes) { "Document body too large: ${bytes.size} bytes > $maxBytes" }

        val docDir = standardDocDir(projectId, docId)
            ?: throw NoSuchElementException("Project doc not found: $docId")
        val metaFile = File(docDir, META_FILE)
        val meta = readMeta(metaFile)
        val next = meta.currentVersion + 1
        val updated = meta.copy(
            currentVersion = next,
            revisions = meta.revisions + ProjectDocRevision(next, System.currentTimeMillis(), author, revisionNote.trim()),
        )
        writeAtomically(File(docDir, versionFile(next)), bytes)
        writeAtomically(metaFile, json.encodeToString(updated).toByteArray(StandardCharsets.UTF_8))
        updated
    }

    /** 目录扫描：四个物理分类下各文档的最新版元数据 + 用户散置 Markdown（只读）。 */
    suspend fun list(projectId: String): List<ProjectDocSummary> = withContext(Dispatchers.IO) {
        requireSafeProjectId(projectId)
        val root = root(projectId)
        if (!root.isDirectory) return@withContext emptyList()
        val result = mutableListOf<ProjectDocSummary>()
        for (category in PHYSICAL_CATEGORIES) {
            val catDir = File(root, category)
            val entries = catDir.listFiles() ?: continue
            for (entry in entries) {
                if (entry.isDirectory) {
                    val metaFile = File(entry, META_FILE)
                    if (!metaFile.isFile) continue
                    val meta = runCatching { readMeta(metaFile) }.getOrNull() ?: continue
                    val latest = meta.revisions.lastOrNull()
                    result += ProjectDocSummary(
                        docId = meta.docId,
                        title = meta.title,
                        category = meta.category,
                        version = meta.currentVersion,
                        updatedAt = latest?.time ?: 0L,
                        author = latest?.author.orEmpty(),
                        description = meta.description,
                    )
                } else if (entry.isFile && entry.name.endsWith(MARKDOWN_EXT)) {
                    result += ProjectDocSummary(
                        docId = entry.name,
                        title = entry.name.removeSuffix(MARKDOWN_EXT),
                        category = category,
                        version = 1,
                        updatedAt = Files.getLastModifiedTime(entry.toPath()).toMillis(),
                        author = "",
                        description = "",
                        readOnly = true,
                    )
                }
            }
        }
        result.sortedByDescending { it.updatedAt }
    }

    /**
     * 打开文档：标准文档返回最新版正文 + meta；散置 Markdown 返回原文件 + 合成 meta（只读）。
     * 找不到返回 null（调用方映射为 NotFound，绝不造假正文）。
     */
    suspend fun read(projectId: String, docId: String): ProjectDocContent? = withContext(Dispatchers.IO) {
        requireSafeProjectId(projectId)
        requireSafeDocId(docId)
        val root = root(projectId)
        if (!root.isDirectory) return@withContext null

        val docDir = standardDocDir(projectId, docId)
        if (docDir != null) {
            val metaFile = File(docDir, META_FILE)
            if (metaFile.isFile) {
                val meta = readMeta(metaFile)
                val body = File(docDir, versionFile(meta.currentVersion))
                if (!body.isFile) return@withContext null
                val content = String(Files.readAllBytes(body.toPath()), StandardCharsets.UTF_8)
                return@withContext ProjectDocContent(docId, meta, content)
            }
        }
        // 散置 Markdown：docId 即文件名（含 .md），原文件只读展示。
        for (category in PHYSICAL_CATEGORIES) {
            val scattered = File(File(root, category), docId)
            if (scattered.isFile && docId.endsWith(MARKDOWN_EXT)) {
                val content = String(Files.readAllBytes(scattered.toPath()), StandardCharsets.UTF_8)
                val title = docId.removeSuffix(MARKDOWN_EXT)
                val meta = ProjectDocMeta(docId, title, category, "", 1, emptyList())
                return@withContext ProjectDocContent(docId, meta, content, readOnly = true)
            }
        }
        null
    }

    /** 项目文档中心根 `<projectsDir>/<projectId>/docs`（与注册表共用同一路径来源）。 */
    fun root(projectId: String): File = MederiPaths.projectDocCenterRoot(projectsDir, projectId)

    private fun categoryDir(projectId: String, category: String): File = File(root(projectId), category)

    /** 标准文档目录：docId 是磁盘目录名；校验 canonical 路径仍在本项目 docs 根内。 */
    private fun standardDocDir(projectId: String, docId: String): File? {
        val root = root(projectId).canonicalFile
        for (category in PHYSICAL_CATEGORIES) {
            val dir = File(File(root, category), docId)
            if (dir.isDirectory && dir.canonicalFile.startsWith(root)) return dir
        }
        return null
    }

    private fun readMeta(file: File): ProjectDocMeta =
        json.decodeFromString(ProjectDocMeta.serializer(), String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
            .also { require(it.docId == file.parentFile?.name) { "meta.json docId mismatch: ${file.absolutePath}" } }

    private fun allocateDocId(dir: File, slug: String?, title: String): String {
        val base = (slug?.takeIf { it.isNotBlank() } ?: slugify(title)).let {
            require(SAFE_SLUG.matches(it)) { "Unsafe doc slug: $it" }
            it
        }
        val date = LocalDate.now().toString()
        val stem = "$date-$base"
        if (!File(dir, stem).exists()) return stem
        var n = 2
        while (File(dir, "$stem-$n").exists()) n++
        return "$stem-$n"
    }

    /** 标题 → 小写 ASCII slug；无可用字符时回退 `doc`（不造假标题，仅生成目录短名）。 */
    private fun slugify(title: String): String {
        val raw = title.lowercase().map { ch ->
            when {
                ch.isAsciiLetterOrDigit() -> ch
                else -> '-'
            }
        }.joinToString("").trim('-').replace(Regex("-+"), "-")
        return raw.ifEmpty { "doc" }.take(80).trim('-').ifEmpty { "doc" }
    }

    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in '0'..'9'

    private fun versionFile(version: Int): String = "v$version.md"

    private fun requireSafeProjectId(projectId: String) {
        require(SAFE_PROJECT_ID.matches(projectId)) { "Unsafe project id: $projectId" }
    }

    /**
     * 标准 docId 必须匹配人类可读格式（含重复序号后缀）；散置文件 docId 即文件名（`*.md`），
     * 允许 Unicode 等用户自定义文件名，但必须挡住路径分隔符 / 相对跳转 / NUL。
     */
    private fun requireSafeDocId(docId: String) {
        val safe = docId.isNotBlank() && docId != "." && docId != ".." &&
            !docId.contains('/') && !docId.contains('\\') && !docId.contains('\u0000') &&
            (SAFE_DOC_ID.matches(docId) || docId.endsWith(MARKDOWN_EXT))
        require(safe) { "Unsafe project doc id: $docId" }
    }

    /** 同目录临时文件 + fd.sync() + 原子 move；不支持原子 move 时同目录 move 兜底。 */
    private fun writeAtomically(target: File, bytes: ByteArray) {
        val dir = checkNotNull(target.parentFile) { "Document path has no parent: ${target.absolutePath}" }
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IllegalStateException("Cannot create document directory: ${dir.absolutePath}")
        }
        val tmp = Files.createTempFile(dir.toPath(), ".doccenter-", ".tmp")
        try {
            java.io.FileOutputStream(tmp.toFile()).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp, target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            val written = Files.readAllBytes(target.toPath())
            require(written.contentEquals(bytes)) { "Document write verification failed: ${target.absolutePath}" }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
