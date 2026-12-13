package xyz.mederi

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform

/**
 * 是否为桌面平台（JVM）。
 * 用于键盘行为差异：桌面端 Enter=发送、Ctrl/Cmd+Enter=换行；非桌面端 Enter=换行。
 */
expect val isDesktopPlatform: Boolean

/**
 * 是否为 macOS 平台（用于顶部标题栏留白避让系统红黄绿按钮）。
 */
expect val isMacPlatform: Boolean

/**
 * 是否为 Windows 平台（工作目录 C 盘警示等平台相关提示；判定逻辑本身是注入布尔的纯函数）。
 */
expect val isWindowsPlatform: Boolean

/**
 * wasmJs 使用 DOM textarea 接管文本渲染，需要把 Compose TextField 文字设透明、placeholder 设 null。
 */
expect val isDomTextInput: Boolean
