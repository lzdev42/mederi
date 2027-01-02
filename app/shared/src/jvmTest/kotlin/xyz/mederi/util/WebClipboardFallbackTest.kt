package xyz.mederi.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * wasm 复制兜底通道决策 + 写入结果 Boolean 传播契约：
 * - 安全上下文走 Clipboard API，非安全上下文走 execCommand 兜底；
 * - Desktop(jvm) 维持原 setClipEntry 路径并返回 true（行为零变化）。
 */
class WebClipboardFallbackTest {

    @Test
    fun resolveCopyChannelSelectsChannelBySecureContext() {
        assertEquals(CopyChannel.ASYNC_API, resolveCopyChannel(true))
        assertEquals(CopyChannel.EXEC_COMMAND, resolveCopyChannel(false))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun jvmWriteClipboardTextKeepsSetClipEntryPathAndReportsSuccess() = runTest {
        val recorded = RecordingClipboard()
        val ok = recorded.writeClipboardText("hello wasm fallback")
        assertTrue(ok)
        assertEquals("hello wasm fallback", recorded.text)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private class RecordingClipboard : Clipboard {
        var text: String? = null
        var entry: ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            entry = clipEntry
            text = readPlainTextFromClip(clipEntry)
        }

        override suspend fun getClipEntry(): ClipEntry? = entry
    }
}
