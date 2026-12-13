package xyz.mederi

class JVMPlatform : Platform {
    override val name: String = "Java ${System.getProperty("java.version")}"
}

actual fun getPlatform(): Platform = JVMPlatform()

actual val isDesktopPlatform: Boolean = true

actual val isMacPlatform: Boolean = System.getProperty("os.name")?.contains("Mac", ignoreCase = true) == true

actual val isWindowsPlatform: Boolean = System.getProperty("os.name")?.contains("Windows", ignoreCase = true) == true

actual val isDomTextInput: Boolean = false
