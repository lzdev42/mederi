package xyz.emuci.diagram.mermaid

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File
import java.security.MessageDigest

/**
 * JVM 桌面端 Mermaid 磁盘持久化缓存管理（具备全自愈能力）。
 *
 * 特性：
 * 1. 动态目录：由宿主应用注入（注入的即最终缓存目录，库不管理目录结构），
 *    未指定时使用系统临时目录中的 inkcompose/mermaid；
 * 2. 目录自愈：任何读写均探测注入目录，若被外部误删自动 mkdirs() 重建；
 * 3. 坏文件自愈：读取时校验长度与 Skia 解码合法性，若遇 0 字节或损坏图片自动 delete 坏文件并重新触发生成；
 * 4. 原子安全写入：先写临时文件 .tmp 再原子 renameTo，避免写入中途崩溃产生坏文件。
 */
internal object MermaidDiskCache {

    private val defaultBaseDir: File by lazy {
        val tmp = System.getProperty("java.io.tmpdir") ?: "."
        val dir = File(tmp, "inkcompose/mermaid")
        println("[MermaidDiskCache] defaultBaseDir initialized to: ${dir.absolutePath}")
        dir
    }

    @Volatile
    private var baseDir: File = defaultBaseDir

    fun setBaseDir(path: String) {
        val expanded = if (path.startsWith("~")) {
            val userHome = System.getProperty("user.home") ?: "."
            userHome + path.removePrefix("~")
        } else path
        baseDir = File(expanded)
        ensureDir()
        println("[MermaidDiskCache] baseDir updated to: ${baseDir.absolutePath}")
    }

    fun getBaseDir(): String = baseDir.absolutePath

    /** 缓存目录（注入值本身，带目录自愈）：库不做任何子目录拼接。 */
    fun getMermaidDir(): File {
        val dir = baseDir
        if (!dir.exists()) {
            val created = dir.mkdirs()
            if (created) {
                println("[MermaidDiskCache] Directory self-healed: created ${dir.absolutePath}")
            }
        }
        return dir
    }

    fun ensureDir(): Boolean = getMermaidDir().exists()

    /** 计算内容指纹作为图片唯一文件名（支持消息/会话 ID 前缀，避免冲突并便于追溯） */
    fun computeKey(source: String, themeKey: Int, sessionKey: String? = null): String {
        val prefix = if (!sessionKey.isNullOrBlank()) {
            "${sanitizeSessionPrefix(sessionKey)}_"
        } else ""
        val input = "$source\n__THEME__:$themeKey"
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(input.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it) }.take(20)
        return "$prefix$hash"
    }

    fun getCacheFile(key: String): File {
        return File(getMermaidDir(), "$key.png")
    }

    /** sessionKey → 文件名前缀的清洗规则（非法字符替换为 _，最多 32 字符）。 */
    internal fun sanitizeSessionPrefix(sessionKey: String): String =
        sessionKey.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(32)

    /** 统一渲染链路打点格式，便于 grep。 */
    internal fun timingLog(stage: String, key: String, ms: Long) {
        println("[MermaidTiming] key=$key stage=$stage ms=$ms")
    }

    /**
     * 从磁盘读取有效位图。
     * 若文件不存在、为 0 字节或内容损坏无法解码，自动执行自愈清理并返回 null。
     */
    fun readValidBitmap(key: String): ImageBitmap? {
        val memoryBitmap = MermaidBitmapMemoryCache.get(key)
        if (memoryBitmap != null) {
            timingLog("memory_hit", key, 0)
            return memoryBitmap
        }

        val readStart = System.currentTimeMillis()
        val file = getCacheFile(key)
        if (!file.exists()) return null

        if (file.length() == 0L) {
            println("[MermaidDiskCache] Corrupted 0-byte file detected: ${file.name}. Self-healing: deleting...")
            MermaidBitmapMemoryCache.remove(key)
            file.delete()
            return null
        }

        return try {
            val bytes = file.readBytes()
            val skiaImage = Image.makeFromEncoded(bytes)
            val bitmap = skiaImage.toComposeImageBitmap()
            MermaidBitmapMemoryCache.put(key, bitmap)
            timingLog("disk_read_decode", key, System.currentTimeMillis() - readStart)
            bitmap
        } catch (e: Throwable) {
            println("[MermaidDiskCache] Failed to decode ${file.name} (${e.message}). Self-healing: deleting corrupted file...")
            MermaidBitmapMemoryCache.remove(key)
            file.delete()
            null
        }
    }

    /** 异步版本：磁盘 IO + Skia 解码切到 IO 调度器，不占用组合/主线程。 */
    suspend fun readValidBitmapAsync(key: String): ImageBitmap? =
        withContext(Dispatchers.IO) { readValidBitmap(key) }

    /**
     * 原子安全写入 PNG 字节。
     */
    fun savePng(key: String, bytes: ByteArray) {
        try {
            val dir = getMermaidDir()
            val targetFile = File(dir, "$key.png")
            val tempFile = File(dir, "$key.tmp.${System.currentTimeMillis()}")

            tempFile.writeBytes(bytes)
            if (tempFile.renameTo(targetFile)) {
                println("[MermaidDiskCache] Successfully cached diagram: ${targetFile.name} (${bytes.size} bytes)")
            } else {
                // 如果 rename 失败（如跨文件系统挂载点），回退直接覆写
                targetFile.writeBytes(bytes)
                tempFile.delete()
                println("[MermaidDiskCache] Cached diagram via direct write: ${targetFile.name} (${bytes.size} bytes)")
            }
        } catch (e: Throwable) {
            println("[MermaidDiskCache] Error writing cache for $key: ${e.message}")
            try {
                // 异常时再次确保目录并直接写入
                getMermaidDir().mkdirs()
                File(getMermaidDir(), "$key.png").writeBytes(bytes)
            } catch (ignored: Throwable) {}
        }
    }

    /**
     * 清理指定会话关联的所有缓存 PNG 图片。
     */
    fun clearSession(sessionKey: String) {
        if (sessionKey.isBlank()) return
        val prefix = "${sanitizeSessionPrefix(sessionKey)}_"
        val dir = getMermaidDir()
        if (dir.exists() && dir.isDirectory) {
            val files = dir.listFiles { _, name -> name.startsWith(prefix) && name.endsWith(".png") }
            files?.forEach { file ->
                val deleted = file.delete()
                println("[MermaidDiskCache] Deleted session diagram cache: ${file.name}, success=$deleted")
            }
        }
        MermaidBitmapMemoryCache.removeSession(sessionKey)
    }
}
