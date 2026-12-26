package xyz.emuci.diagram.mermaid

import androidx.compose.ui.graphics.ImageBitmap
import java.util.Collections

/**
 * JVM 桌面端 Mermaid ImageBitmap 内存 LRU 缓存。
 *
 * - 单条大小按 RGBA8 估算：`width * height * 4` 字节，总预算默认 128 MB；
 * - accessOrder=true 的 LinkedHashMap 使 get 命中即为"最近使用"，put 超预算时从最旧端逐出；
 * - 单张图自身超预算时允许保留（避免空缓存反复解码），下一条 put 前优先逐出；
 * - 复合操作统一在 map 监视器上同步，保证并发原子性。
 */
internal object MermaidBitmapMemoryCache {

    const val DEFAULT_BUDGET_BYTES: Long = 128L * 1024 * 1024

    private data class CacheEntry(val bitmap: ImageBitmap, val bytes: Long)

    private val map = Collections.synchronizedMap(LinkedHashMap<String, CacheEntry>(16, 0.75f, true))

    private var budgetBytes: Long = DEFAULT_BUDGET_BYTES
    private var totalBytes: Long = 0L

    fun get(key: String): ImageBitmap? = synchronized(map) {
        map[key]?.bitmap
    }

    fun put(key: String, bitmap: ImageBitmap) {
        val bytes = bitmap.width.toLong() * bitmap.height.toLong() * 4L
        synchronized(map) {
            map.remove(key)?.let { totalBytes -= it.bytes }
            while (totalBytes + bytes > budgetBytes && map.isNotEmpty()) {
                val oldestKey = map.keys.first()
                map.remove(oldestKey)?.let { totalBytes -= it.bytes }
            }
            map[key] = CacheEntry(bitmap, bytes)
            totalBytes += bytes
        }
    }

    fun remove(key: String) {
        synchronized(map) {
            map.remove(key)?.let { totalBytes -= it.bytes }
        }
    }

    /** 与 MermaidDiskCache.clearSession 共用同一套 sessionKey 前缀清洗规则。 */
    fun removeSession(sessionKey: String) {
        if (sessionKey.isBlank()) return
        val prefix = MermaidDiskCache.sanitizeSessionPrefix(sessionKey) + "_"
        synchronized(map) {
            map.keys.filter { it.startsWith(prefix) }.forEach { key ->
                map.remove(key)?.let { totalBytes -= it.bytes }
            }
        }
    }

    fun clear() {
        synchronized(map) {
            map.clear()
            totalBytes = 0L
        }
    }

    fun entryCount(): Int = synchronized(map) { map.size }

    /** 仅测试使用：调整预算以观察逐出行为。 */
    fun setBudgetForTest(maxBytes: Long) {
        synchronized(map) { budgetBytes = maxBytes }
    }
}
