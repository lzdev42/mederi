package xyz.mederi.ui.aeroui

import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.Mederi
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import kotlin.test.Test

/**
 * 自动压缩默认阈值契约采集器：采集桥层（MederiAiCore 未持久化时的默认值）
 * 与 ArUI 状态默认值，写入 `app/shared/build/compaction-defaults-observations.json`，
 * 由计划 checkCommand 与期望值比对（机器判定）。
 */
class CompactionDefaultsContractTest {

    @Test
    fun collectCompactionDefaultObservations() = runBlocking {
        val scratch = Path.of("../../temp").createDirectories()
        val root = createTempDirectory(scratch, "compaction-defaults-").toFile()
        val configDir = File(root, "config")
        val setup = Mederi.create { this.configDir = configDir.path }
        val core = MederiAiCore(configDir.path)
        try {
            core.initialize().getOrThrow()
            val bridgeDefault = core.compactionThresholdPercent.value
            val aruiDefault = ArWorkspaceUiState(currentWorkspace = ArWorkspaceItem(id = "ws", name = "ws", path = "/tmp/ws")).thresholdPercent
            val observations = buildJsonObject {
                put("bridge_default", bridgeDefault)
                put("arui_default", aruiDefault)
            }
            val out = File("build/compaction-defaults-observations.json")
            out.parentFile?.mkdirs()
            out.writeText(observations.toString())
            println("[COMPACTION-DEFAULTS] observations=${observations}")
        } finally {
            core.shutdown()
            setup.dataDatabaseManager?.drainAndClose(2000)
            root.deleteRecursively()
        }
    }
}
