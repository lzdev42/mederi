package xyz.mederi.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import xyz.mederi.ui.DebugLog

internal actual fun platformClipboardGetImage(): ClipboardImage? = null

internal actual suspend fun platformClipboardGetImageAsync(): ClipboardImage? = null

internal actual fun platformClipboardGetText(): String? = null

internal actual suspend fun platformClipboardGetTextAsync(): String? = null

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun plainTextClipEntry(text: String): ClipEntry? =
    ClipEntry.withPlainText(text)

@OptIn(ExperimentalComposeUiApi::class)
internal actual suspend fun Clipboard.writeClipboardText(text: String): Boolean {
    val failed = runCatching { setClipEntry(plainTextClipEntry(text)) }.isFailure
    if (failed) DebugLog.data("UI", "writeClipboardText: ios setClipEntry failed", text.take(50))
    return true
}

@OptIn(ExperimentalComposeUiApi::class)
internal actual suspend fun readPlainTextFromClip(clipEntry: ClipEntry?): String? =
    clipEntry?.getPlainText()

internal actual fun setPlatformPasteHandler(onPaste: (List<ClipboardImage>, String?) -> Boolean): Boolean = false

internal actual fun clearPlatformPasteHandler() = Unit

/** iOS 占位：文件选择器通道暂未接入，按钮仍走剪贴板路径。 */
internal actual suspend fun platformPickFiles(accept: String, multiple: Boolean): List<PickedFile> =
    emptyList()

internal actual suspend fun platformPickImageFiles(): List<ClipboardImage> = emptyList()

internal actual suspend fun platformPickTextFile(): String? = null
