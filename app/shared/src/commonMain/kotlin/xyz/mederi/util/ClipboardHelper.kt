package xyz.mederi.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.copy_failed
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.DebugLog

data class ClipboardImage(
    val bytes: ByteArray,
    val mimeType: String,
    val width: Int = 0,
    val height: Int = 0
) {
    override fun equals(other: Any?): Boolean = other is ClipboardImage &&
        mimeType == other.mimeType && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * mimeType.hashCode() + bytes.contentHashCode()
}

/** 平台文件选择器返回的文件载荷（[bytes] 需手写内容比较，参照 [ClipboardImage]）。 */
data class PickedFile(
    val bytes: ByteArray,
    val mimeType: String,
    val fileName: String
) {
    override fun equals(other: Any?): Boolean = other is PickedFile &&
        mimeType == other.mimeType && fileName == other.fileName && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int {
        var result = mimeType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

object PlatformClipboard {
    fun getImage(): ClipboardImage? = platformClipboardGetImage()
    fun getText(): String? = platformClipboardGetText()
    suspend fun getImageAsync(): ClipboardImage? = platformClipboardGetImageAsync()
    suspend fun getTextAsync(): String? = platformClipboardGetTextAsync()
}

internal expect fun platformClipboardGetImage(): ClipboardImage?
internal expect fun platformClipboardGetText(): String?
internal expect suspend fun platformClipboardGetImageAsync(): ClipboardImage?
internal expect suspend fun platformClipboardGetTextAsync(): String?
internal expect fun plainTextClipEntry(text: String): ClipEntry?
internal expect suspend fun readPlainTextFromClip(clipEntry: ClipEntry?): String?

/** wasm 平台 paste 事件桥（其它平台返回 false 表示通道不可用，调用方回落既有逻辑）。 */
internal expect fun setPlatformPasteHandler(onPaste: (List<ClipboardImage>, String?) -> Boolean): Boolean
internal expect fun clearPlatformPasteHandler()

/**
 * 平台原生文件选择器：用户点按钮后打开系统/浏览器文件选择器，选中文件读为字节。
 * wasm 走隐藏 <input type="file">（浏览器原生通道）；jvm/desktop 暂不支持（返回空——Desktop 按钮仍走剪贴板路径，不消费本通道）。
 * @param accept 文件类型过滤（如 "image/png" 或 ".txt,.md"，也支持 image 通配符），浏览器忽略时不过滤
 * @param multiple 是否允许多选
 * @return 读到的文件载荷列表；用户取消返回空列表（不是错误）
 */
internal expect suspend fun platformPickFiles(accept: String, multiple: Boolean): List<PickedFile>

/** 平台语义文件选择器：选图片文件（wasm 转调 [platformPickFiles]；其它平台返回空列表）。 */
internal expect suspend fun platformPickImageFiles(): List<ClipboardImage>

/** 平台语义文件选择器：选文本文件并按 UTF-8 读取内容（wasm 转调 [platformPickFiles]；其它平台返回 null）。 */
internal expect suspend fun platformPickTextFile(): String?

/** 复制通道决策：安全上下文→Clipboard API；否则→execCommand 兜底（wasm 专用，桌面不走此分支）。 */
internal fun resolveCopyChannel(isSecureContext: Boolean): CopyChannel =
    if (isSecureContext) CopyChannel.ASYNC_API else CopyChannel.EXEC_COMMAND

internal enum class CopyChannel { ASYNC_API, EXEC_COMMAND }

/** 平台实际写入纯文本；返回 false 表示复制失败（不再静默写空）。 */
internal expect suspend fun Clipboard.writeClipboardText(text: String): Boolean

/** 复制失败 UI 提示通道（aeroui 顶层接入既有 Toast；未提供的宿主仅 DebugLog）。 */
internal val LocalCopyFailureToast = staticCompositionLocalOf<(String) -> Unit> { {} }

/** 写入纯文本（UNDISPATCHED 保持 Web 用户手势上下文；失败经 DebugLog 与 [onFailure] 上浮）。 */
fun Clipboard.copyText(
    scope: CoroutineScope,
    text: String,
    onFailure: (() -> Unit)? = null,
) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        val ok = writeClipboardText(text)
        if (!ok) {
            DebugLog.data("UI", "copyText: failed", text.take(50))
            onFailure?.invoke()
        }
    }
}

/** 记忆化的纯文本复制回调（基于 [LocalClipboard]）。 */
@Composable
fun rememberClipboardCopy(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val showFailure = LocalCopyFailureToast.current
    val failureMessage = stringResource(Res.string.copy_failed)
    return remember(clipboard, scope, showFailure, failureMessage) {
        { text -> clipboard.copyText(scope, text, onFailure = { showFailure(failureMessage) }) }
    }
}
