package xyz.mederi.core.bridge

import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 自动压缩阈值持久化回归（重启不回默认 20）：
 * - [MederiAiCore.setCompactionThresholdPercent] 写 config.db settings
 *   （[MederiAiCore.COMPACTION_THRESHOLD_KEY]）；
 * - 新实例 [MederiAiCore.initialize] 回填该值；
 * - 未设置过的 config.db 首开仍为默认 20（首开行为不变）。
 *
 * 装配照抄 [MederiAiCoreAssistantTest]（真实 Mederi + MederiAiCore，临时 configDir）。
 * 阈值属于全局压缩配置（`TurnExecutor` 判定用），非会话级，不需要设工作目录。
 */
class MederiAiCoreCompactionThresholdTest {

    private fun withBridge(
        configDir: File,
        block: suspend (core: MederiAiCore, setup: Mederi) -> Unit,
    ) {
        runBlocking {
            val setup = Mederi.create { this.configDir = configDir.path }
            val core = MederiAiCore(configDir.path, disableStartupNetwork = true)
            try {
                core.initialize().getOrThrow()
                block(core, setup)
            } finally {
                core.shutdown()
                setup.dataDatabaseManager?.drainAndClose(2000)
            }
        }
    }

    @Test
    fun `设置阈值后新实例回填持久值`() {
        val scratch = Path.of("../../temp").createDirectories()
        val root = createTempDirectory(scratch, "compaction-threshold-").toFile()
        val configDir = File(root, "config")
        try {
            // 第一代实例：默认 20 → 写 85
            withBridge(configDir) { core, _ ->
                assertEquals(20, core.compactionThresholdPercent.value)
                core.setCompactionThresholdPercent(85)
                assertEquals(85, core.compactionThresholdPercent.value)
            }
            // 第二代实例（同 configDir = 重启）：回填 85，不回 20
            withBridge(configDir) { core, _ ->
                assertEquals(85, core.compactionThresholdPercent.value)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `越界值收敛到合法区间`() {
        val scratch = Path.of("../../temp").createDirectories()
        val root = createTempDirectory(scratch, "compaction-threshold-").toFile()
        val configDir = File(root, "config")
        try {
            withBridge(configDir) { core, _ ->
                core.setCompactionThresholdPercent(500)
                assertEquals(100, core.compactionThresholdPercent.value)
                core.setCompactionThresholdPercent(0)
                assertEquals(1, core.compactionThresholdPercent.value)
                // 最后一次写入 0 经收敛落库 1，下代实例回填同值（1，而非原始越界 0）
            }
            withBridge(configDir) { core, _ ->
                assertEquals(1, core.compactionThresholdPercent.value)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `坏持久值不挡启动静默回默认`() {
        val scratch = Path.of("../../temp").createDirectories()
        val root = createTempDirectory(scratch, "compaction-threshold-").toFile()
        val configDir = File(root, "config")
        try {
            // 直接向 config.db 塞不可解析的坏值（模拟历史脏数据）
            withBridge(configDir) { _, setup ->
                setup.settingsStore.set(
                    MederiAiCore.COMPACTION_THRESHOLD_KEY,
                    "not-a-number",
                )
            }
            withBridge(configDir) { core, _ ->
                assertEquals(20, core.compactionThresholdPercent.value)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
