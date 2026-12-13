package xyz.mederi.artifact

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.LocalDate

/**
 * 项目可见的文档文件存储：`<projectsDir>/<projectId>/documents/<yyyy>/<docId>.md`。
 *
 * 写盘先落同目录临时文件并 `fd.sync()`，再用原子 move 覆盖目标；不支持原子 move 的
 * 文件系统退回同目录 move（仍在同一目录内，不会跨设备产生半截文件）。目标路径一律
 * canonicalize 后校验仍在本项目 documents 根内，拒绝 `..` 与 symlink 逃逸。
 * 本类只管文件，不写 documents 索引——索引由 [ArtifactMaterializer] 在文件写成功后插入。
 */
class DocumentFileStore(
    private val projectsDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 5L * 1024 * 1024

        private const val DOCUMENTS_DIR = "documents"
        private const val MARKDOWN_EXT = ".md"
        private val SAFE_DOC_ID = Regex("[A-Za-z0-9_-]{1,128}")
        private val SAFE_YEAR = Regex("[0-9]{4}")
        private val HEX = "0123456789abcdef".toCharArray()
    }

    /** 项目文档根（与 [xyz.mederi.config.MederiPaths.projectDocumentsRoot] 同构）。 */
    fun root(projectId: String): File = File(projectsDir, "$projectId/$DOCUMENTS_DIR")

    /**
     * 写一份新 artifact 正文到当年目录，返回实际落盘文件。docId 只允许安全字符。
     */
    fun write(projectId: String, docId: String, content: String): File =
        writeAt(projectId, relativePath(projectId, docId, LocalDate.now().year), content)

    /**
     * 按已存相对路径重写（文件丢失时由 documents.content_md 恢复）。路径必须仍属于
     * 该项目的 documents 根，避免索引里的坏路径把文件写到别处。
     */
    fun writeAt(projectId: String, relativePath: String, content: String): File {
        val target = resolve(projectId, relativePath)
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= maxBytes) { "Artifact body too large: ${bytes.size} bytes > $maxBytes" }
        val dir = checkNotNull(target.parentFile) { "Document path has no parent: $relativePath" }
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            throw IllegalStateException("Cannot create document directory: ${dir.absolutePath}")
        }

        val tmp = Files.createTempFile(dir.toPath(), ".artifact-", ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp,
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                // 同目录 fallback：目标与临时文件在同一目录，move 仍是单次目录项替换。
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }

            val written = Files.readAllBytes(target.toPath())
            require(written.size == bytes.size && sha256Hex(written) == sha256Hex(bytes)) {
                "Document write verification failed: ${target.absolutePath}"
            }
            require(target.canonicalFile.startsWith(root(projectId).canonicalFile)) {
                "Document escaped project root after write: ${target.absolutePath}"
            }
            return target
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    fun read(projectId: String, relativePath: String): String {
        val bytes = Files.readAllBytes(resolve(projectId, relativePath).toPath())
        return String(bytes, StandardCharsets.UTF_8)
    }

    fun exists(projectId: String, relativePath: String): Boolean =
        resolve(projectId, relativePath).isFile

    fun delete(projectId: String, relativePath: String): Boolean =
        Files.deleteIfExists(resolve(projectId, relativePath).toPath())

    /** 存进 documents 索引与 DocumentRef 的相对路径（不含绝对路径，跨机器可读）。 */
    fun relativePath(projectId: String, docId: String, year: Int = LocalDate.now().year): String {
        requireSafeProjectId(projectId)
        requireSafeDocId(docId)
        require(SAFE_YEAR.matches(year.toString())) { "Unsafe document year: $year" }
        return "${xyz.mederi.config.MederiPaths.PROJECTS_DIR_NAME}/$projectId/$DOCUMENTS_DIR/$year/$docId$MARKDOWN_EXT"
    }

    /** 校验相对路径并把 symlink/`..` 逃逸挡在读写之前，返回已解析的规范文件。 */
    fun resolve(projectId: String, relativePath: String): File {
        requireSafeProjectId(projectId)
        val parts = relativePath.split('/')
        require(
            parts.size == 5 &&
                parts[0] == xyz.mederi.config.MederiPaths.PROJECTS_DIR_NAME &&
                parts[1] == projectId &&
                parts[2] == DOCUMENTS_DIR &&
                SAFE_YEAR.matches(parts[3]) &&
                parts[4].endsWith(MARKDOWN_EXT) &&
                SAFE_DOC_ID.matches(parts[4].removeSuffix(MARKDOWN_EXT))
        ) { "Unsafe document path: $relativePath" }

        val root = root(projectId).canonicalFile
        require(root.startsWith(projectsDir.canonicalFile)) {
            "Document root escaped projects dir: ${root.absolutePath}"
        }
        val yearDir = File(root, parts[3]).canonicalFile
        require(yearDir.startsWith(root)) { "Document year dir escaped project root: ${yearDir.absolutePath}" }
        val file = File(yearDir, parts[4]).canonicalFile
        require(file.startsWith(root)) { "Document escaped project root: ${file.absolutePath}" }
        return file
    }

    private fun requireSafeProjectId(projectId: String) {
        require(
            projectId.isNotBlank() &&
                projectId != "." && projectId != ".." &&
                !projectId.contains('/') && !projectId.contains('\\') &&
                !projectId.contains('\u0000')
        ) { "Unsafe project id: $projectId" }
    }

    private fun requireSafeDocId(docId: String) {
        require(SAFE_DOC_ID.matches(docId)) { "Unsafe document id: $docId" }
    }
}

/** SHA-256 十六进制，供正文指纹与写后校验共用（core 为 JVM-only）。 */
internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(HEX_DIGITS[value shr 4])
            append(HEX_DIGITS[value and 0x0f])
        }
    }
}

private val HEX_DIGITS = "0123456789abcdef".toCharArray()
