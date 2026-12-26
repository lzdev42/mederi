package xyz.mederi

import java.io.File

class JVMPlatform : Platform {
    override val name: String = "Java ${System.getProperty("java.version")}"
}

actual fun getPlatform(): Platform = JVMPlatform()

actual val isDesktopPlatform: Boolean = true

actual val isMacPlatform: Boolean = System.getProperty("os.name")?.contains("Mac", ignoreCase = true) == true

actual val isWindowsPlatform: Boolean = System.getProperty("os.name")?.contains("Windows", ignoreCase = true) == true

actual val isDomTextInput: Boolean = false

internal actual fun mermaidCacheDirUnder(workingDir: String): String =
    File(File(workingDir, "cache"), "mermaid").absolutePath

internal actual fun cleanupLegacyMermaidCacheDirs(legacyBaseDirs: List<String>) {
    legacyBaseDirs.filter { it.isNotBlank() }.forEach { base ->
        // 只删旧落点 <base>/mermaid（旧版 inkcompose 自拼的子目录），绝不碰 base 下别的目录
        val legacy = File(base, "mermaid")
        if (legacy.isDirectory && legacy.deleteRecursively()) {
            println("[MermaidCache] removed legacy cache dir: ${legacy.absolutePath}")
        }
    }
}
