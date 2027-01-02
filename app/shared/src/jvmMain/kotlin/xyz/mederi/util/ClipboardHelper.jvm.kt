package xyz.mederi.util

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import xyz.mederi.ui.DebugLog

internal actual fun platformClipboardGetImage(): ClipboardImage? {
    return try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
            val image = clipboard.getData(DataFlavor.imageFlavor) as? Image ?: return null
            val bufferedImage = if (image is BufferedImage) {
                image
            } else {
                val width = image.getWidth(null).coerceAtLeast(1)
                val height = image.getHeight(null).coerceAtLeast(1)
                val bImg = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
                val g = bImg.createGraphics()
                g.drawImage(image, 0, 0, null)
                g.dispose()
                bImg
            }
            val baos = ByteArrayOutputStream()
            ImageIO.write(bufferedImage, "PNG", baos)
            val bytes = baos.toByteArray()
            ClipboardImage(
                bytes = bytes,
                mimeType = "image/png",
                width = bufferedImage.width,
                height = bufferedImage.height
            )
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }
}

internal actual suspend fun platformClipboardGetImageAsync(): ClipboardImage? =
    platformClipboardGetImage()

internal actual fun platformClipboardGetText(): String? {
    return try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            clipboard.getData(DataFlavor.stringFlavor) as? String
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }
}

internal actual suspend fun platformClipboardGetTextAsync(): String? =
    platformClipboardGetText()

@OptIn(ExperimentalComposeUiApi::class)
internal actual fun plainTextClipEntry(text: String): ClipEntry? =
    ClipEntry(StringSelection(text))

/** Desktop 维持原 setClipEntry 路径，行为零变化。 */
@OptIn(ExperimentalComposeUiApi::class)
internal actual suspend fun Clipboard.writeClipboardText(text: String): Boolean {
    val failed = runCatching { setClipEntry(plainTextClipEntry(text)) }.isFailure
    if (failed) DebugLog.data("UI", "writeClipboardText: jvm setClipEntry failed", text.take(50))
    return true
}

@OptIn(ExperimentalComposeUiApi::class)
internal actual suspend fun readPlainTextFromClip(clipEntry: ClipEntry?): String? {
    val transferable = clipEntry?.nativeClipEntry as? Transferable
    if (transferable != null && transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
        return runCatching { transferable.getTransferData(DataFlavor.stringFlavor) as? String }.getOrNull()
    }
    return platformClipboardGetText()
}

internal actual fun setPlatformPasteHandler(onPaste: (List<ClipboardImage>, String?) -> Boolean): Boolean = false

internal actual fun clearPlatformPasteHandler() = Unit

/** Desktop 按钮走剪贴板路径，不消费文件选择器通道；桌面 AWT FileDialog 归 req-2bcdf304。 */
internal actual suspend fun platformPickFiles(accept: String, multiple: Boolean): List<PickedFile> =
    emptyList()

internal actual suspend fun platformPickImageFiles(): List<ClipboardImage> = emptyList()

internal actual suspend fun platformPickTextFile(): String? = null
