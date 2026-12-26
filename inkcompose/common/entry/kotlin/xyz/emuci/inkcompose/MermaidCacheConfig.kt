package xyz.emuci.inkcompose

/**
 * Mermaid 磁盘缓存全局配置。
 * 缓存目录可由宿主应用（如 ViewModel）动态注入；[setBaseDirectory] 的入参即**最终缓存目录**，
 * 库不做任何子目录拼接、不管理目录结构——目录布局完全由开发者决定，库只在该目录里读写 PNG 文件
 * （目录不存在时会自动创建）。未注入时默认使用系统临时缓存目录下的 `inkcompose/mermaid`。
 */
object MermaidCacheConfig {
    fun setBaseDirectory(path: String) = platformMermaidSetBaseDirectory(path)
    fun getBaseDirectory(): String? = platformMermaidGetBaseDirectory()
    fun clearSessionCache(sessionKey: String) = platformMermaidClearSessionCache(sessionKey)
}

internal expect fun platformMermaidSetBaseDirectory(path: String)
internal expect fun platformMermaidGetBaseDirectory(): String?
internal expect fun platformMermaidClearSessionCache(sessionKey: String)
