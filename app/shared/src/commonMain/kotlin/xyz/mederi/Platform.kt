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

/**
 * 桌面端 Mermaid 磁盘缓存的最终目录：`<workingDir>/cache/mermaid`。
 * inkcompose 语义为「注入即落盘目录」，不再自拼子目录。
 * commonMain 不能用 java.io.File，故 expect/actual 拼路径。
 */
internal expect fun mermaidCacheDirUnder(workingDir: String): String

/**
 * 一次性清理旧版 Mermaid 缓存落点：语义翻转前 inkcompose 会在宿主注入根下自拼 `mermaid/`
 * 子目录，历史版本把注入根设为项目工作目录 / 配置根（`~/.mederi`），于是在这些目录下留下了
 * `<baseDir>/mermaid/`。软件未发布，旧缓存全部可删。桌面端真实删除，其他平台 no-op。
 */
internal expect fun cleanupLegacyMermaidCacheDirs(legacyBaseDirs: List<String>)
