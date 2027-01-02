package xyz.mederi.skills

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.http.MederiHttpClientFactory
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.skills.domain.SkillInfo
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * 内置技能同步引擎（单通道，2027-01 收敛）。
 *
 * 唯一内置来源 = [source] 指向的技能仓库（默认 lzdev42/mederi-skills）：
 * - 清单 `skills.json`（version + skills 名单）经 jsDelivr 条件 GET 获取，304 = 零流量跳过；
 * - version 未变 → SKIPPED（不下载）；
 * - version 变了 → codeload.github.com 拉 main 分支 zip（非 API，无限流），
 *   按清单技能名整目录替换（单文件/多文件技能统一），删名单外旧官方技能目录；
 * - 状态写回 `.official-state.json`（repo 键 = source.slug），builtin = 该文件派生
 *   （SkillManagerImpl.officialSkillNames 读全部 repos 的并集——本通道是唯一写入方）。
 *
 * 失败语义：清单拉取失败/解析失败 → 沿用本地（SKIPPED）；zip 下载/解压失败 → 本地原样保留。
 * 用户自装技能（不在状态名单里）绝不删除。
 */
class BuiltinSkillSync internal constructor(
    private val skillsRoot: SkillsRoot,
    private val source: OfficialSkillSource = OfficialSkillSources.MEDERI_SKILLS,
    private val fetcher: ConditionalFileFetcher = JsDelivrConditionalFileFetcher,
    private val downloader: OfficialSkillArchiveDownloader = GitHubArchiveDownloader,
) {
    companion object {
        private const val LOG_TAG = "BuiltinSkills"
        private const val MANIFEST_FILE = "skills.json"
        private const val MANIFEST_ETAG_FILE = ".manifest.etag"
        private const val STATE_FILE = ".official-state.json"
    }

    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    /** 仓库清单：version 变了才重新拉整包；skills 是同步的技能目录名单。 */
    @Serializable
    internal data class SkillsManifest(val version: String = "", val skills: List<String> = emptyList())

    suspend fun sync(): BuiltinSyncResult = mutex.withLock {
        val root = File(skillsRoot.resolve()).also { it.mkdirs() }
        val state = readState(root)
        val recorded = state.repos[source.slug]

        // ① 清单条件 GET：304 / 网络失败 → 沿用本地记录，本轮零下载。
        val manifest = fetchManifest(root)
        if (manifest == null) {
            DebugLog.info(LOG_TAG, "清单未变或拉取失败，沿用本地（${recorded?.skills?.joinToString(",") ?: "无"}）")
            return BuiltinSyncResult(BuiltinSyncOutcome.SKIPPED, recorded?.skills ?: emptyList(), "manifest unchanged/unavailable")
        }
        val names = manifest.skills.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        // ② version 未变且技能目录齐全 → 跳过下载。
        if (recorded != null && recorded.ref == manifest.version && names.all { File(root, it).isDirectory }) {
            return BuiltinSyncResult(BuiltinSyncOutcome.SKIPPED, names, "version unchanged")
        }

        // ③ version 变了（或首次）：拉整包解压，按名单逐技能整目录替换。
        try {
            val bytes = downloader.download(archiveUrl())
            val tempRoot = Files.createTempDirectory(MederiIdentity.PRODUCT_NAME + "-builtin-skills").toFile()
            try {
                SkillZip.unzip(bytes, tempRoot)
                val discovered = SkillDiscovery.discover(tempRoot.absolutePath).associateBy { it.name }
                val missing = names.filter { it !in discovered }
                if (names.isEmpty() || missing.isNotEmpty()) {
                    DebugLog.error(LOG_TAG, "压缩包缺少清单声明的技能: ${missing.joinToString(",")}")
                    return BuiltinSyncResult(BuiltinSyncOutcome.FAILED, emptyList(), "missing in archive: ${missing.joinToString(",")}")
                }
                names.forEach { name -> replaceSkill(root, discovered.getValue(name)) }
                // 名单外旧官方技能：删目录（状态文件记录过的才删，用户自装不受影响）。
                recorded?.skills?.minus(names.toSet())?.forEach { removed ->
                    runCatching { File(root, removed).deleteRecursively() }
                        .onFailure { DebugLog.error(LOG_TAG, "删除已移除技能失败（$removed）: ${it.message}", it) }
                        .onSuccess { DebugLog.info(LOG_TAG, "仓库已移除技能，删除本地目录: $removed") }
                }
                writeState(root, state.copy(repos = state.repos + (source.slug to OfficialRepoState(manifest.version, names))))
                BuiltinSyncResult(
                    if (recorded == null) BuiltinSyncOutcome.INSTALLED else BuiltinSyncOutcome.UPDATED,
                    names,
                )
            } finally {
                runCatching { tempRoot.deleteRecursively() }
            }
        } catch (e: Exception) {
            DebugLog.error(LOG_TAG, "内置技能同步失败（${source.slug}）: ${e.message}", e)
            BuiltinSyncResult(BuiltinSyncOutcome.FAILED, emptyList(), e.message)
        }
    }

    /** codeload 直链（非 GitHub API，无限流）。 */
    private fun archiveUrl(): String =
        "https://codeload.github.com/${source.owner}/${source.repo}/zip/refs/heads/${source.branch}"

    private fun manifestUrl(): String =
        "https://cdn.jsdelivr.net/gh/${source.owner}/${source.repo}@${source.branch}/$MANIFEST_FILE"

    /** 清单条件 GET：304/失败/解析失败 → null（本轮沿用本地）；200 → 新清单（写 etag 边车）。 */
    private suspend fun fetchManifest(root: File): SkillsManifest? = try {
        val etagFile = File(root, MANIFEST_ETAG_FILE)
        val localEtag = if (etagFile.isFile) etagFile.readText(Charsets.UTF_8).trim().takeIf { it.isNotBlank() } else null
        val fetched = fetcher.fetch(manifestUrl(), localEtag)
        if (fetched == null) {
            null
        } else {
            val manifest = runCatching {
                json.decodeFromString(SkillsManifest.serializer(), fetched.body.toString(Charsets.UTF_8))
            }.getOrElse { e ->
                DebugLog.error(LOG_TAG, "清单解析失败: ${e.message}", e)
                return null
            }
            if (manifest.version.isBlank()) {
                DebugLog.error(LOG_TAG, "清单缺少 version 字段")
                null
            } else {
                runCatching { etagFile.writeText(fetched.etag.orEmpty(), Charsets.UTF_8) }
                manifest
            }
        }
    } catch (e: Exception) {
        DebugLog.error(LOG_TAG, "拉取清单失败: ${e.message}", e)
        null
    }

    /** 先复制暂存 → 旧目录改名备份 → 新目录上位 → 删备份；任一步失败恢复旧目录。 */
    private fun replaceSkill(root: File, skill: SkillInfo) {
        val sourceDir = File(skill.location).parentFile
            ?: throw IllegalStateException("skill 目录不可解析: ${skill.name}")
        val target = File(root, skill.name)
        val staging = File(root, ".${skill.name}.new-${UUID.randomUUID()}")
        val backup = File(root, ".${skill.name}.old-${UUID.randomUUID()}")
        var backedUp = false
        try {
            if (!sourceDir.copyRecursively(staging, overwrite = true)) {
                throw IllegalStateException("暂存 skill 失败: ${skill.name}")
            }
            if (target.exists()) {
                if (!target.renameTo(backup)) throw IllegalStateException("备份旧 skill 失败: ${skill.name}")
                backedUp = true
            }
            if (!staging.renameTo(target)) {
                if (backedUp && !backup.renameTo(target)) {
                    DebugLog.error(LOG_TAG, "旧 skill 恢复失败: ${backup.absolutePath}")
                }
                throw IllegalStateException("安装 skill 失败: ${skill.name}")
            }
            if (backedUp) runCatching { backup.deleteRecursively() }
        } finally {
            if (staging.exists()) runCatching { staging.deleteRecursively() }
        }
    }

    private fun stateFile(root: File): File = File(root, STATE_FILE)

    private fun readState(root: File): OfficialStateFile {
        val file = stateFile(root)
        if (!file.isFile) return OfficialStateFile()
        return runCatching { json.decodeFromString(OfficialStateFile.serializer(), file.readText()) }
            .onFailure { DebugLog.error(LOG_TAG, "读取状态文件失败: ${it.message}", it) }
            .getOrDefault(OfficialStateFile())
    }

    /** 同目录临时文件 + rename 原子替换。 */
    private fun writeState(root: File, state: OfficialStateFile) {
        val temp = File(root, "$STATE_FILE.tmp-${UUID.randomUUID()}")
        try {
            temp.writeText(json.encodeToString(OfficialStateFile.serializer(), state), Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), stateFile(root).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), stateFile(root).toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) runCatching { temp.delete() }
        }
    }
}

enum class BuiltinSyncOutcome { INSTALLED, UPDATED, SKIPPED, FAILED }

data class BuiltinSyncResult(
    val outcome: BuiltinSyncOutcome,
    val skills: List<String>,
    val detail: String? = null,
)

/** jsDelivr 条件 GET 生产实现。 */
object JsDelivrConditionalFileFetcher : ConditionalFileFetcher {
    private val client = HttpClient()

    override suspend fun fetch(url: String, ifNoneMatch: String?): FetchedFile? {
        val response = client.get(url) {
            header("User-Agent", userAgent())
            if (!ifNoneMatch.isNullOrBlank()) header("If-None-Match", ifNoneMatch)
        }
        if (response.status == HttpStatusCode.NotModified) return null
        if (!response.status.isSuccess()) {
            throw IllegalStateException("CDN 请求失败: HTTP ${response.status.value} $url")
        }
        return FetchedFile(response.body<ByteArray>(), response.headers["ETag"])
    }

    private fun userAgent(): String =
        MederiHttpClientFactory.userAgent.takeIf { it.isNotBlank() } ?: MederiIdentity.displayName + "/dev"
}
