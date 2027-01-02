@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package xyz.mederi.util

import kotlinx.browser.document
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.w3c.dom.events.Event
import xyz.mederi.ui.DebugLog
import kotlin.io.encoding.Base64
import kotlin.js.JsString
import kotlin.js.Promise

/**
 * wasm 粘贴桥：document 捕获阶段 paste 监听，把 clipboardData（图片文件 + 文本）递给订阅者。
 *
 * 通道语义：
 * - 含图片文件时必消费：先同步 preventDefault，再用 FileReader 异步读取 base64 后回调订阅者；
 * - 仅文本时把文本同步回调给订阅者，返回 true 才 preventDefault（长文本卡片化消费），
 *   返回 false 则回落 CMP 原生粘贴（短文本直接进入输入框）。
 * - capture 阶段挂在 document 上，保证 canvas 焦点或 CMP 隐藏 textarea 获得焦点时都能收到事件。
 *
 * 使用 W3C paste 用户手势事件，零权限、兼容 Firefox/Safari/http；不经 navigator.clipboard 同步 API。
 */
internal object WebPasteBridge {
    private var subscriber: ((List<ClipboardImage>, String?) -> Boolean)? = null
    private var listenerAttached = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // 持有稳定引用，确保 removeEventListener 能准确移除同一个回调
    private val pasteListener: (Event) -> Unit = { event -> handlePasteEvent(event) }

    /** 注册粘贴订阅者；重复订阅覆盖旧回调，监听只挂一次。 */
    fun subscribe(onPaste: (List<ClipboardImage>, String?) -> Boolean) {
        subscriber = onPaste
        if (!listenerAttached) {
            // capture=true：覆盖 Compose canvas / 隐藏 clipTarget textarea 的派发路径
            document.addEventListener("paste", pasteListener, true)
            listenerAttached = true
            DebugLog.event("UI", "WebPasteBridge: document paste listener installed (capture)")
        }
    }

    /** 注销订阅者并移除 document 监听。 */
    fun unsubscribe() {
        if (listenerAttached) {
            document.removeEventListener("paste", pasteListener, true)
            listenerAttached = false
        }
        subscriber = null
        DebugLog.event("UI", "WebPasteBridge: document paste listener removed")
    }

    private fun handlePasteEvent(event: Event) {
        val onPaste = subscriber ?: return
        val text = readPasteText(event).toString()
        val imageCount = countPasteImages(event)
        if (imageCount > 0) {
            // 图片必消费：FileReader 异步，必须在事件同步阶段先 preventDefault
            event.preventDefault()
            DebugLog.event("UI", "WebPasteBridge: paste has $imageCount image(s), preventing default")
            scope.launch {
                val json = readPasteImagesPromise(event).await<JsString>().toString()
                val payloads = runCatching { Json.decodeFromString<List<String>>(json) }
                    .onFailure { DebugLog.data("UI", "WebPasteBridge: payload parse error", "${it.message}") }
                    .getOrDefault(emptyList())
                val images = payloads.mapNotNull { decodeImagePayload(it) }
                // 图片分支已同步 preventDefault，订阅者返回值仅用于日志
                val consumed = onPaste(images, text)
                DebugLog.event("UI", "WebPasteBridge: image paste delivered, consumed=$consumed")
            }
        } else {
            // 仅文本：同步回调决定是否消费，false 时回落 CMP 原生处理
            val consumed = onPaste(emptyList(), text)
            if (consumed) {
                event.preventDefault()
                DebugLog.event("UI", "WebPasteBridge: text paste consumed by subscriber")
            } else {
                DebugLog.event("UI", "WebPasteBridge: text paste falls back to native")
            }
        }
    }

    private fun decodeImagePayload(payload: String): ClipboardImage? = runCatching {
        val colon = payload.indexOf(':')
        if (colon <= 0) return null
        val mimeType = payload.substring(0, colon)
        val b64 = payload.substring(colon + 1)
        val bytes = Base64.Default.decode(b64)
        DebugLog.data("UI", "WebPasteBridge: image decoded", "mime=$mimeType, size=${bytes.size}")
        ClipboardImage(bytes = bytes, mimeType = mimeType)
    }.onFailure {
        DebugLog.data("UI", "WebPasteBridge: image decode error", "${it.message}")
    }.getOrNull()
}

/** wasm 平台 paste 事件桥入口：委托 [WebPasteBridge]。 */
internal actual fun setPlatformPasteHandler(onPaste: (List<ClipboardImage>, String?) -> Boolean): Boolean {
    WebPasteBridge.subscribe(onPaste)
    return true
}

internal actual fun clearPlatformPasteHandler() {
    WebPasteBridge.unsubscribe()
}

/** 取 clipboardData 的纯文本（可能为空串）。 */
private fun readPasteText(event: Event): JsString = js("""
    (() => {
        try {
            const data = event.clipboardData || window.clipboardData;
            return data ? (data.getData('text/plain') || '') : '';
        } catch (e) {
            return '';
        }
    })()
""")

/** 统计 clipboardData.files 中 image/ 前缀类型文件数量。 */
private fun countPasteImages(event: Event): Int = js("""
    (() => {
        try {
            const data = event.clipboardData || window.clipboardData;
            const files = data && data.files ? data.files : null;
            let count = 0;
            for (let i = 0; i < (files ? files.length : 0); i++) {
                if (files[i] && files[i].type && files[i].type.startsWith('image/')) count++;
            }
            return count;
        } catch (e) {
            return 0;
        }
    })()
""")

/** FileReader.readAsDataURL 异步读取所有 image/ 前缀类型文件，resolve JSON 数组（mime:base64）。 */
private fun readPasteImagesPromise(event: Event): Promise<JsString> = js("""
    new Promise((resolve) => {
        const payloads = [];
        try {
            const data = event.clipboardData || window.clipboardData;
            const files = data && data.files ? data.files : null;
            const images = [];
            for (let i = 0; i < (files ? files.length : 0); i++) {
                const f = files[i];
                if (f && f.type && f.type.startsWith('image/')) images.push(f);
            }
            let remaining = images.length;
            if (remaining === 0) {
                resolve(JSON.stringify(payloads));
                return;
            }
            for (let i = 0; i < images.length; i++) {
                const file = images[i];
                const reader = new FileReader();
                reader.onload = () => {
                    const res = reader.result;
                    if (typeof res === 'string') {
                        const comma = res.indexOf(',');
                        const b64 = comma >= 0 ? res.substring(comma + 1) : res;
                        payloads[i] = file.type + ':' + b64;
                    }
                    remaining--;
                    if (remaining === 0) resolve(JSON.stringify(payloads));
                };
                reader.onerror = () => {
                    remaining--;
                    if (remaining === 0) resolve(JSON.stringify(payloads));
                };
                reader.readAsDataURL(file);
            }
        } catch (e) {
            resolve(JSON.stringify(payloads));
        }
    })
""")
