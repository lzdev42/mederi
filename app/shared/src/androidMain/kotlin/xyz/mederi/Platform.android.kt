package xyz.mederi

import android.os.Build

class AndroidPlatform : Platform {
    override val name: String = "Android ${Build.VERSION.SDK_INT}"
}

actual fun getPlatform(): Platform = AndroidPlatform()

actual val isDesktopPlatform: Boolean = false

actual val isMacPlatform: Boolean = false

actual val isWindowsPlatform: Boolean = false

actual val isDomTextInput: Boolean = false

// 遥控端走不到桌面端注入分支（isDesktopPlatform = false），仅用于编译齐全。
internal actual fun mermaidCacheDirUnder(workingDir: String): String = workingDir + "/cache/mermaid"

// 遥控端不走桌面端注入分支（isDesktopPlatform = false），旧落点清理无需存在。
internal actual fun cleanupLegacyMermaidCacheDirs(legacyBaseDirs: List<String>) {}
