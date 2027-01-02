package xyz.mederi.ui.common

import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException

/** 桌面 java.io 实现：跳过隐藏文件与 .git；目录优先、名称排序；懒列子项。 */
class ProjectFileTreeProviderJvm(private val root: File) : ProjectFileTreeProvider {
    private fun resolveFile(path: String): File {
        val f = File(path)
        return if (f.isAbsolute) f else File(root, path)
    }

    override fun listChildren(dirPath: String): List<FileNode> {
        val dir = resolveFile(dirPath).takeIf { it.isDirectory } ?: return emptyList()
        return dir.listFiles()?.asSequence()
            ?.filter { !it.name.startsWith(".") && it.name != ".git" }
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            ?.map { FileNode(name = it.name, path = it.absolutePath, isDirectory = it.isDirectory) }
            ?.toList() ?: emptyList()
    }

    override fun readText(path: String): String? = runCatching {
        resolveFile(path).takeIf { it.isFile }?.readText()
    }.getOrNull()

    override fun readTextResult(path: String): Result<String?> = try {
        Result.success(Files.readString(resolveFile(path).toPath()))
    } catch (_: NoSuchFileException) {
        Result.success(null)
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    override fun isDirectory(path: String): Boolean = runCatching {
        resolveFile(path).isDirectory
    }.getOrDefault(false)

    override fun resolvePath(path: String): String = resolveFile(path).absolutePath

    override fun rootNode(): FileNode = FileNode(name = root.name.ifBlank { root.absolutePath }, path = root.absolutePath, isDirectory = true)
}
