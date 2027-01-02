@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.io.encoding.ExperimentalEncodingApi::class)

package xyz.mederi.util

import kotlinx.coroutines.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import xyz.mederi.ui.DebugLog
import kotlin.io.encoding.Base64
import kotlin.js.JsString
import kotlin.js.Promise

/**
 * 浏览器原生文件选择器通道：创建隐藏 <input type="file"> 并 click()，
 * 由浏览器弹出原生文件选择器，change 事件把文件读为 base64 交回 Kotlin。
 * 全程不访问 navigator.clipboard，因此不受 https / 剪贴板权限 / Firefox 版本限制。
 */
internal actual suspend fun platformPickFiles(accept: String, multiple: Boolean): List<PickedFile> {
    return try {
        val payload = pickFilesPromise(accept, multiple).await<JsString>().toString()
        if (payload.isEmpty()) return emptyList()
        Json.parseToJsonElement(payload).jsonArray.mapNotNull { item ->
            val parts = item.jsonArray
            if (parts.size != 3) return@mapNotNull null
            PickedFile(
                mimeType = parts[0].jsonPrimitive.content,
                fileName = parts[1].jsonPrimitive.content,
                bytes = Base64.Default.decode(parts[2].jsonPrimitive.content)
            )
        }
    } catch (e: Throwable) {
        DebugLog.data("UI", "WebFilePicker: error", "${e.message}")
        emptyList()
    }
}

/** 用 js() 构造 DOM 选择流程：change/cancel 后统一 resolve 并移除 input，用户取消返回空 JSON 数组。 */
private fun pickFilesPromise(accept: String, multiple: Boolean): Promise<JsString> = js("""
    new Promise((resolve) => {
        try {
            const input = document.createElement('input');
            input.type = 'file';
            input.accept = accept;
            input.multiple = multiple;
            input.style.position = 'fixed';
            input.style.left = '-1000px';
            input.style.opacity = '0';
            document.body.appendChild(input);
            let settled = false;
            const finish = (result) => {
                if (settled) return;
                settled = true;
                input.remove();
                resolve(result);
            };
            input.addEventListener('change', () => {
                const files = Array.from(input.files || []);
                if (files.length === 0) {
                    finish('[]');
                    return;
                }
                const pending = [];
                for (let i = 0; i < files.length; i++) {
                    const file = files[i];
                    pending.push(new Promise((one) => {
                        const reader = new FileReader();
                        reader.onload = () => {
                            const res = reader.result;
                            if (typeof res === 'string') {
                                const comma = res.indexOf(',');
                                const b64 = comma >= 0 ? res.substring(comma + 1) : res;
                                one([file.type || '', file.name || '', b64]);
                            } else {
                                one(null);
                            }
                        };
                        reader.onerror = () => one(null);
                        reader.readAsDataURL(file);
                    }));
                }
                Promise.all(pending).then((items) => {
                    finish(JSON.stringify(items.filter(Boolean)));
                });
            });
            input.addEventListener('cancel', () => finish('[]'));
            input.click();
        } catch (e) {
            resolve('[]');
        }
    })
""")
