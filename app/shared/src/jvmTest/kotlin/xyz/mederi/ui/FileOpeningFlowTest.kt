package xyz.mederi.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.host.ProjectFileTreeProviderJvm
import xyz.mederi.util.defaultAppNameFor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileOpeningFlowTest {

    @Test
    fun testDefaultAppNameForMacAndFallback() {
        val isMac = System.getProperty("os.name", "").lowercase().contains("mac")
        if (isMac) {
            val readme = File("README.md").absolutePath
            if (File(readme).exists()) {
                val app = defaultAppNameFor(readme)
                println("defaultAppNameFor(README.md) -> '$app'")
                assertNotNull(app, "macOS 上 README.md 应查询到系统关联应用（如 Xcode 或 文本编辑）")
                assertTrue(app.isNotBlank(), "应用名不能为空白")
            }

            // 未知后缀或不存在的文件必须返回 null
            val unknown = defaultAppNameFor("/tmp/nonexistent-file-${System.nanoTime()}.unknown_ext_xyz")
            assertNull(unknown, "不存在或未关联应用的文件必须返回 null")
        }
    }

}
