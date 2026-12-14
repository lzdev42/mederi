package xyz.mederi.skills

import xyz.mederi.api.exception.MederiValidationException
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** skill 压缩包解压（zip-slip 防护统一收口）。 */
internal object SkillZip {

    fun unzip(zipBytes: ByteArray, targetDir: File) {
        ZipInputStream(zipBytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val entryPath = entry.name
                val outFile = File(targetDir, entryPath).normalize()
                // zip slip 防护：解压路径必须落在目标目录内
                if (!outFile.absolutePath.startsWith(targetDir.absolutePath)) {
                    throw MederiValidationException("压缩包包含非法路径: $entryPath")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out -> zip.copyTo(out) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }
}
