package xyz.mederi.config

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * 契约测试：Mermaid 缓存落点固定在 `<workingRoot>/cache/mermaid/`，且桌面端注入根
 * `<workingRoot>/cache` 经 inkcompose 自拼 `mermaid/` 后恰等于该落点。
 *
 * [MederiPaths] 构造无副作用（只算路径），本测试不建目录、不调用 ensureDirectories()。
 */
class MeriPathsMermaidCacheRootTest {

    @Test
    fun mermaidCacheRootUnderWorkingRoot() {
        val base = File(System.getProperty("java.io.tmpdir"), "meri-paths-mermaid-${System.nanoTime()}")
        val configRoot = File(base, "cfg")
        val workingRoot = File(base, "work")
        assertFalse(configRoot.exists())
        assertFalse(workingRoot.exists())

        val paths = MederiPaths(configRoot, workingRoot)

        assertEquals(
            File(workingRoot, "cache/mermaid").canonicalPath,
            paths.mermaidCacheDir.canonicalPath,
        )
    }

    @Test
    fun mermaidCacheBaseJoinDerivesFinalSlot() {
        val base = File(System.getProperty("java.io.tmpdir"), "meri-paths-mermaid-${System.nanoTime()}")
        val configRoot = File(base, "cfg")
        val workingRoot = File(base, "work")
        val paths = MederiPaths(configRoot, workingRoot)

        // 注入值 = <workingRoot>/cache；inkcompose 自拼 mermaid/ 后 == paths.mermaidCacheDir。
        val injectedBase = File(workingRoot, "cache")
        assertEquals(
            paths.mermaidCacheDir.canonicalPath,
            File(injectedBase, "mermaid").canonicalPath,
        )
    }
}
