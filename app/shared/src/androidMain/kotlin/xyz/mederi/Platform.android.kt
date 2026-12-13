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
