package xyz.emuci.diagram.mermaid

import kotlinx.coroutines.runBlocking
import xyz.emuci.inkcompose.MermaidCacheConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MermaidMemoryCacheTest {

    private lateinit var tempDir: File

    // 合法 1x1 PNG（与 MermaidDiskCacheTest.valid1x1Png 一致）
    private val valid1x1Png = byteArrayOf(
        0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte(),
        0x0D.toByte(), 0x0A.toByte(), 0x1A.toByte(), 0x0A.toByte(),
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(), 0x89.toByte(),
        0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
        0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
        0x0D, 0x0A, 0x2D, 0xB4.toByte(),
        0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
        0xAE.toByte(), 0x42, 0x60, 0x82.toByte()
    )

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("inkcompose-mermaid-memory-test").toFile()
        MermaidCacheConfig.setBaseDirectory(tempDir.absolutePath)
        MermaidBitmapMemoryCache.clear()
    }

    @AfterTest
    fun tearDown() {
        // 全局单例：复位预算与内容，避免污染 MermaidDiskCacheTest（同一 JVM 进程串行执行）
        MermaidBitmapMemoryCache.setBudgetForTest(MermaidBitmapMemoryCache.DEFAULT_BUDGET_BYTES)
        MermaidBitmapMemoryCache.clear()
        tempDir.deleteRecursively()
    }

    /** st1_memory_hit_no_disk：内存命中后即使磁盘文件被删，仍可拿到位图。 */
    @Test
    fun st1_memory_hit_no_disk() {
        MermaidBitmapMemoryCache.clear()
        val key = "memory_hit_no_disk"
        MermaidDiskCache.savePng(key, valid1x1Png)
        val first = MermaidDiskCache.readValidBitmap(key)
        assertNotNull(first, "首次从磁盘解码应成功")

        assertTrue(MermaidDiskCache.getCacheFile(key).delete(), "测试前置：删除磁盘文件")

        val fromMemory = MermaidDiskCache.readValidBitmap(key)
        assertNotNull(fromMemory, "磁盘文件已删，位图必须来自内存缓存")
        assertEquals(1, fromMemory.width)
        assertEquals(1, fromMemory.height)
    }

    /** st1_lru_evicts_oldest：极小预算下，最旧条目应被逐出。 */
    @Test
    fun st1_lru_evicts_oldest() {
        MermaidBitmapMemoryCache.clear()
        MermaidBitmapMemoryCache.setBudgetForTest(1L)
        val keys = listOf("lru_key_1", "lru_key_2", "lru_key_3")
        keys.forEach { key ->
            MermaidDiskCache.savePng(key, valid1x1Png)
            assertNotNull(MermaidDiskCache.readValidBitmap(key), "$key 应成功解码并入内存")
        }

        assertTrue(MermaidBitmapMemoryCache.entryCount() <= 1, "极小预算下最多保留一条")
        assertNull(MermaidBitmapMemoryCache.get(keys[0]), "最旧条目必须已被逐出")
    }

    /** st1_async_decode_returns_bitmap：异步读取返回有效位图。 */
    @Test
    fun st1_async_decode_returns_bitmap() {
        MermaidBitmapMemoryCache.clear()
        val key = "async_decode"
        MermaidDiskCache.savePng(key, valid1x1Png)

        val bitmap = runBlocking { MermaidDiskCache.readValidBitmapAsync(key) }
        assertNotNull(bitmap, "异步读取应返回位图")
        assertEquals(1, bitmap.width)
        assertEquals(1, bitmap.height)
    }

    /** st1_clear_session_evicts_memory：清理会话同时清掉磁盘文件与内存条目。 */
    @Test
    fun st1_clear_session_evicts_memory() {
        MermaidBitmapMemoryCache.clear()
        val sessionKey = "sess-evict"
        val key = MermaidDiskCache.computeKey("graph", 1, sessionKey)
        MermaidDiskCache.savePng(key, valid1x1Png)
        assertNotNull(MermaidDiskCache.readValidBitmap(key), "清理前应能读到并填充内存")

        MermaidDiskCache.clearSession(sessionKey)

        assertNull(MermaidBitmapMemoryCache.get(key), "内存中的会话条目必须被逐出")
        assertNull(MermaidDiskCache.readValidBitmap(key), "磁盘与内存均被清理后应读到 null")
    }
}
