package xyz.mederi.skills

import ai.koog.rag.base.files.JVMFileSystemProvider
import ai.koog.skills.discovery.discoverSkills
import ai.koog.skills.model.Skill
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.api.exception.MederiNotFoundException
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.config.MederiIdentity
import xyz.mederi.skills.domain.SkillInfo
import xyz.mederi.store.SettingsStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * [SkillManager] 默认实现。
 *
 * - 扫描/发现：Mederi `SkillDiscovery` 为主（支持块标量/空值块）+ Koog `discoverSkills()` 兜底，
 *   扫根目录下的 SKILL.md（目录里放了就是已安装，天然自动发现）
 * - 根目录：当前软件工作目录下的 `skills/`（settings `app.workingDirectory` 是唯一真理源，
 *   运行中切换工作目录立即跟随）；键未设置时（纯内存模式且无显式工作目录）用
 *   [defaultSkillsRoot] 兜底。绝不落在配置根 `~/.mederi`，也不支持自定义根目录。
 * - 安装：Ktor 下载 zip → ZipInputStream 解压到临时目录 → 扫描验证有 SKILL.md → 移入根目录
 * - 卸载：删除根目录下对应目录
 *
 * core 当前仅 jvm 目标，java.io / ZipInputStream 属 JVM 侧实现。
 */
class SkillManagerImpl(
    private val settingsStore: SettingsStore,
    private val defaultSkillsRoot: String,
    private val downloader: suspend (String) -> ByteArray = SkillManagerImpl::downloadFromUrl,
) : SkillManager {

    /** name → (SKILL.md 全文, 文件 mtime)；mtime 变化即失效重读。 */
    private val fullTextCache = ConcurrentHashMap<String, Pair<String, Long>>()

    private companion object {
        const val SKILL_MD_FILE = "SKILL.md"
        const val DISABLED_KEY = "skills.disabled"
        const val OFFICIAL_STATE_FILE = ".official-state.json"
        val SKILL_NAME_PATTERN = Regex("^[a-zA-Z0-9_-]+$")
        val json = Json { ignoreUnknownKeys = true }

        // 静态复用；downloadFromUrl 可作默认参数引用（companion 函数先于实例构造）
        val httpClient = HttpClient()

        suspend fun downloadFromUrl(url: String): ByteArray =
            httpClient.get(url).body()
    }

    override suspend fun list(onlyEnabled: Boolean): List<SkillInfo> {
        val root = rootDirectory()
        if (!File(root).exists()) return emptyList()
        // Mederi 解析为主：SkillFrontmatterParser 支持块标量（description: > / |）与空值+缩进块，
        // 而 Koog discoverSkills 会把前者解析成字面 ">"、把后者整条忽略。
        val mederiDiscovered = SkillDiscovery.discover(root)
        // Koog 兜底：只补充 Mederi 未发现的同名 skill（Mederi 优先覆盖字段）。
        val koogDiscovered = discoverSkills(JVMFileSystemProvider.ReadOnly, listOf(root)).map { it.toSkillInfo() }
        val byName = linkedMapOf<String, SkillInfo>()
        koogDiscovered.forEach { byName.putIfAbsent(it.name, it) }
        mederiDiscovered.forEach { byName[it.name] = it }
        val builtinNames = builtinSkillNames(root)
        val disabled = disabledSkillNames()
        return byName.values.map { info ->
            info.copy(
                enabled = info.name !in disabled,
                builtin = info.name in builtinNames,
            )
        }.filter { !onlyEnabled || it.enabled }
    }

    override suspend fun setEnabled(name: String, enabled: Boolean) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) throw MederiValidationException("skill 名称不能为空")
        if (!SKILL_NAME_PATTERN.matches(trimmed)) {
            throw MederiValidationException("非法的 skill 名称: $trimmed")
        }
        if (list().none { it.name == trimmed }) {
            throw MederiNotFoundException("skill '$trimmed' 不存在")
        }
        val disabled = disabledSkillNames().toMutableSet()
        if (enabled) disabled.remove(trimmed) else disabled.add(trimmed)
        settingsStore.set(
            DISABLED_KEY,
            json.encodeToString(ListSerializer(String.serializer()), disabled.sorted()),
        )
    }

    override suspend fun install(url: String): SkillInfo {
        val trimmed = url.trim()
        if (trimmed.isBlank()) throw MederiValidationException("下载地址不能为空")
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            throw MederiValidationException("下载地址必须是 http(s) URL: $trimmed")
        }

        val root = rootDirectory()
        val zipBytes = download(trimmed)

        // 解压到临时目录，扫描验证内容，再逐个移入根目录
        val tempDir = createTempDirectory(MederiIdentity.PRODUCT_NAME + "-skill-install")
        try {
            SkillZip.unzip(zipBytes, tempDir)
            val discovered = SkillDiscovery.discover(tempDir.absolutePath)
            if (discovered.isEmpty()) {
                throw MederiValidationException("压缩包内未找到有效的 SKILL.md（缺少 name/description frontmatter）")
            }
            val conflicts = discovered.map { it.name }.filter { it in builtinSkillNames(root) }
            if (conflicts.isNotEmpty()) {
                throw MederiValidationException("与内置 skill 同名，无法手动安装: ${conflicts.joinToString(", ")}")
            }

            // 已存在同名 skill → 先删除再装（install 幂等，重新安装场景不报错）
            val installed = discovered.map { skill ->
                val targetDir = File(root, skill.name)
                if (targetDir.exists()) targetDir.deleteRecursively()
                targetDir.parentFile?.mkdirs()
                File(skill.location).parentFile.copyRecursively(targetDir, overwrite = true)
                SkillInfo(
                    name = skill.name,
                    description = skill.description,
                    location = File(targetDir, SKILL_MD_FILE).absolutePath,
                    license = skill.license,
                    compatibility = skill.compatibility,
                    allowedTools = skill.allowedTools,
                    enabled = true,
                    builtin = false,
                )
            }
            return installed.first()
        } catch (e: MederiValidationException) {
            throw e
        } catch (e: MederiNotFoundException) {
            throw e
        } finally {
            tempDir.deleteRecursively()
        }
    }

    override suspend fun uninstall(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) throw MederiValidationException("skill 名称不能为空")
        if (!SKILL_NAME_PATTERN.matches(trimmed)) {
            throw MederiValidationException("非法的 skill 名称: $trimmed")
        }
        val root = rootDirectory()
        val dir = File(root, trimmed)
        if (!dir.exists()) {
            throw MederiNotFoundException("skill '$trimmed' 不存在")
        }
        if (trimmed in builtinSkillNames(root)) {
            throw MederiValidationException("内置 skill 不能卸载，可以禁用: $trimmed")
        }
        dir.deleteRecursively()
    }

    override suspend fun loadFullText(name: String): String = withContext(Dispatchers.IO) {
        val info = list().find { it.name == name }
            ?: throw MederiNotFoundException("Skill not found: $name")
        if (!info.enabled) {
            throw MederiValidationException("Skill '$name' is disabled; enable it in skill management first")
        }
        val file = File(info.location)
        val mtime = file.lastModified()
        fullTextCache[name]?.let { (cached, cachedMtime) ->
            if (cachedMtime == mtime) return@withContext cached
        }
        val text = file.readText()
        fullTextCache[name] = text to mtime
        text
    }

    // ==================== 内部 ====================

    /** 官方已装记录按 skills 目录保存；读失败（缺失/坏 JSON）视为没有内置 skill。 */
    private fun builtinSkillNames(root: String): Set<String> {
        val stateFile = File(root, OFFICIAL_STATE_FILE)
        if (!stateFile.isFile) return emptySet()
        return runCatching {
            json.decodeFromString(OfficialStateFile.serializer(), stateFile.readText())
                .repos.values.flatMap { it.skills }.toSet()
        }.getOrDefault(emptySet())
    }

    /** 禁用集合是设备级 settings（JSON 字符串数组）；缺失/解析失败视为空集。 */
    private suspend fun disabledSkillNames(): Set<String> {
        val raw = runCatching { settingsStore.get(DISABLED_KEY) }.getOrNull() ?: return emptySet()
        return runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), raw).toSet()
        }.getOrDefault(emptySet())
    }

    private suspend fun rootDirectory(): String {
        return SkillsRoot(settingsStore, defaultSkillsRoot).resolve()
    }

    private suspend fun download(url: String): ByteArray {
        return try {
            downloader(url)
        } catch (e: MederiValidationException) {
            throw e
        } catch (e: Exception) {
            throw MederiValidationException("下载 skill 压缩包失败（$url）: ${e.message}", e)
        }
    }

    private fun createTempDirectory(prefix: String): File {
        val base = File(System.getProperty("java.io.tmpdir"))
        return java.nio.file.Files.createTempDirectory(base.toPath(), prefix).toFile()
    }

    private fun Skill.toSkillInfo() = SkillInfo(
        name = name,
        description = description,
        location = location,
        license = license,
        compatibility = compatibility,
        allowedTools = allowedTools,
        enabled = true,
        builtin = false,
    )
}
