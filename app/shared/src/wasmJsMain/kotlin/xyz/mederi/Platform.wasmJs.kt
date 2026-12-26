package xyz.mederi

class WasmPlatform : Platform {
    override val name: String = "Web (Wasm)"
}

actual fun getPlatform(): Platform = WasmPlatform()

actual val isDesktopPlatform: Boolean = false

actual val isMacPlatform: Boolean = false

actual val isWindowsPlatform: Boolean = false

actual val isDomTextInput: Boolean = true

// 无磁盘，setBaseDirectory 为 no-op；actual 仅用于编译齐全。
internal actual fun mermaidCacheDirUnder(workingDir: String): String = workingDir + "/cache/mermaid"

// 遥控端不走桌面端注入分支（isDesktopPlatform = false），旧落点清理无需存在。
internal actual fun cleanupLegacyMermaidCacheDirs(legacyBaseDirs: List<String>) {}
