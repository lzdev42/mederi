package xyz.mederi

import web.navigator.navigator

class JsPlatform : Platform {
    private val userAgent = navigator.userAgent
    private val browserList = listOf("Chrome", "Firefox", "Safari", "Edge")

    override val name: String = userAgent.findAnyOf(browserList, ignoreCase = true)
        ?.let { (startIndex) -> userAgent.substring(startIndex).substringBefore(" ") }
        ?: "Unknown"
}

actual fun getPlatform(): Platform = JsPlatform()

actual val isDesktopPlatform: Boolean = false

actual val isMacPlatform: Boolean = false

actual val isWindowsPlatform: Boolean = false

actual val isDomTextInput: Boolean = true

// 遥控端走不到桌面端注入分支（isDesktopPlatform = false），仅用于编译齐全。
internal actual fun mermaidCacheDirUnder(workingDir: String): String = workingDir + "/cache/mermaid"

// 遥控端不走桌面端注入分支（isDesktopPlatform = false），旧落点清理无需存在。
internal actual fun cleanupLegacyMermaidCacheDirs(legacyBaseDirs: List<String>) {}
