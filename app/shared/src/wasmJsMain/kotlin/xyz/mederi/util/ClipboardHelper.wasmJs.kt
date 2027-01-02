@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package xyz.mederi.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import kotlinx.browser.window
import kotlinx.coroutines.await
import xyz.mederi.ui.DebugLog
import kotlin.io.encoding.Base64
import kotlin.js.JsString
import kotlin.js.Promise

internal actual fun platformClipboardGetImage(): ClipboardImage? = null

internal actual fun platformClipboardGetText(): String? = null

internal actual suspend fun platformClipboardGetImageAsync(): ClipboardImage? {
    return try {
        DebugLog.event("UI", "PlatformClipboard.getImageAsync: reading navigator.clipboard.read()")
        val payload = readClipboardImagePromise().await<JsString>().toString()
        if (payload.isEmpty()) {
            DebugLog.event("UI", "PlatformClipboard.getImageAsync: no image found in clipboard")
            return null
        }
        val colon = payload.indexOf(':')
        if (colon <= 0) {
            DebugLog.event("UI", "PlatformClipboard.getImageAsync: invalid image payload format")
            return null
        }
        val mimeType = payload.substring(0, colon)
        val b64 = payload.substring(colon + 1)
        val bytes = Base64.Default.decode(b64)
        DebugLog.data("UI", "PlatformClipboard.getImageAsync: success", "mime=$mimeType, size=${bytes.size}")
        ClipboardImage(
            bytes = bytes,
            mimeType = mimeType
        )
    } catch (e: Throwable) {
        DebugLog.data("UI", "PlatformClipboard.getImageAsync: error", "${e.message}")
        null
    }
}

internal actual suspend fun platformClipboardGetTextAsync(): String? =
    runCatching {
        DebugLog.event("UI", "PlatformClipboard.getTextAsync: reading navigator.clipboard.readText()")
        val text = window.navigator.clipboard.readText().await<JsString>().toString()
        DebugLog.data("UI", "PlatformClipboard.getTextAsync: success", "len=${text.length}")
        text
    }.onFailure {
        DebugLog.data("UI", "PlatformClipboard.getTextAsync: error", "${it.message}")
    }.getOrNull()

internal actual suspend fun platformPickImageFiles(): List<ClipboardImage> =
    platformPickFiles("image/*", multiple = true).map { ClipboardImage(it.bytes, it.mimeType) }

internal actual suspend fun platformPickTextFile(): String? =
    platformPickFiles(".txt,.md,.markdown", multiple = false).firstOrNull()?.let {
        it.bytes.decodeToString()
    }

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun plainTextClipEntry(text: String): ClipEntry? =
    ClipEntry.withPlainText(text)

/**
 * wasm 复制通道：安全上下文优先 navigator.clipboard.writeText（手势窗口内 UNDISPATCHED 直入）；
 * 非安全上下文（http）回退隐藏 textarea + document.execCommand('copy')。
 */
internal actual suspend fun Clipboard.writeClipboardText(text: String): Boolean =
    when (resolveCopyChannel(isSecureContext())) {
        CopyChannel.ASYNC_API -> runCatching {
            writeClipboardTextPromise(text).await<JsString>().toString() == "true"
        }.onFailure {
            DebugLog.data("UI", "writeClipboardText: navigator.clipboard.writeText failed", "${it.message}")
        }.getOrDefault(false)
        CopyChannel.EXEC_COMMAND -> execCommandCopy(text).also { ok ->
            if (!ok) DebugLog.data("UI", "writeClipboardText: execCommand copy failed", text.take(50))
        }
    }

/** 安全上下文写入：Clipboard API 成功 resolve 'true'，拒绝/无 API resolve 'false'（避免未捕获 Promise 拒绝）。 */
private fun writeClipboardTextPromise(text: String): Promise<JsString> = js("""
    (() => {
        try {
            if (!window.navigator || !window.navigator.clipboard || !window.navigator.clipboard.writeText) {
                return Promise.resolve('false');
            }
            return window.navigator.clipboard.writeText(text).then(() => 'true', () => 'false');
        } catch (e) {
            return Promise.resolve('false');
        }
    })()
""")

private fun isSecureContext(): Boolean = js("window.isSecureContext === true")

/** 非安全上下文复制兜底：创建隐藏 textarea、选中、execCommand('copy')、finally 移除并回传真实结果。 */
private fun execCommandCopy(text: String): Boolean = js("""
    (() => {
        let area = null;
        try {
            area = document.createElement('textarea');
            area.value = text;
            area.style.position = 'fixed';
            area.style.left = '-1000px';
            area.style.top = '0';
            area.style.opacity = '0';
            document.body.appendChild(area);
            area.select();
            return document.execCommand('copy');
        } catch (e) {
            return false;
        } finally {
            if (area) area.remove();
        }
    })()
""")

@OptIn(ExperimentalComposeUiApi::class)
internal actual suspend fun readPlainTextFromClip(clipEntry: ClipEntry?): String? =
    platformClipboardGetTextAsync()

private fun readClipboardImagePromise(): Promise<JsString> = js("""
    new Promise((resolve) => {
        try {
            if (!window.navigator || !window.navigator.clipboard || !window.navigator.clipboard.read) {
                resolve('');
                return;
            }
            window.navigator.clipboard.read().then((items) => {
                for (let i = 0; i < items.length; i++) {
                    const item = items[i];
                    for (let t = 0; t < item.types.length; t++) {
                        const type = item.types[t];
                        if (type.startsWith('image/')) {
                            item.getType(type).then((blob) => {
                                const reader = new FileReader();
                                reader.onload = () => {
                                    const res = reader.result;
                                    if (typeof res === 'string') {
                                        const comma = res.indexOf(',');
                                        const b64 = comma >= 0 ? res.substring(comma + 1) : res;
                                        resolve(type + ':' + b64);
                                    } else {
                                        resolve('');
                                    }
                                };
                                reader.onerror = () => resolve('');
                                reader.readAsDataURL(blob);
                            }).catch(() => resolve(''));
                            return;
                        }
                    }
                }
                resolve('');
            }).catch(() => resolve(''));
        } catch (e) {
            resolve('');
        }
    })
""")

