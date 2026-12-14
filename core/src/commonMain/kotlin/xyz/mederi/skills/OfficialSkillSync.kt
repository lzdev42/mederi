package xyz.mederi.skills

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.http.MederiHttpClientFactory
import xyz.mederi.skills.domain.SkillInfo
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** 官方引用的类型：tag（release）或 commit（无 release 的仓库）。 */
enum class OfficialRefKind { TAG, COMMIT }

data class OfficialSkillRef(val ref: String, val kind: OfficialRefKind)

/** null = 仓库不可用（空仓库 / 断网 / 限流），本轮不动本地目录。 */
fun interface OfficialSkillRefResolver {
    suspend fun resolveLatest(source: OfficialSkillSource): OfficialSkillRef?
}

fun interface OfficialSkillArchiveDownloader {
    suspend fun download(url: String): ByteArray
}

@Serializable
internal data class OfficialStateFile(val repos: Map<String, OfficialRepoState> = emptyMap())

@Serializable
data class OfficialRepoState(val ref: String, val skills: List<String> = emptyList())

enum class OfficialSyncOutcome { INSTALLED, UPDATED, SKIPPED, FAILED }

data class OfficialSyncResult(
    val repo: String,
    val outcome: OfficialSyncOutcome,
    val skills: List<String>,
    val detail: String? = null,
)

/**
 * 官方 skill 自动安装/更新引擎：按最新引用（tag 优先、commit 兜底）同步每个来源仓库。
 * 每个来源独立失败隔离；任何失败都不删本地已有技能。
 */
class OfficialSkillSync internal constructor(
    private val skillsRoot: SkillsRoot,
    private val sources: List<OfficialSkillSource>,
    private val refResolver: OfficialSkillRefResolver,
    private val downloader: OfficialSkillArchiveDownloader,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    /** 已记录的官方技能名（下一个子任务据此判定内置、禁止用户删除/覆盖）。 */
    suspend fun builtinSkillNames(): Set<String> =
        readState(File(skillsRoot.resolve())).repos.values.flatMap { it.skills }.toSet()

    suspend fun sync(): List<OfficialSyncResult> = mutex.withLock {
        val root = File(skillsRoot.resolve()).also { it.mkdirs() }
        var state = readState(root)
        val results = mutableListOf<OfficialSyncResult>()

        for (source in sources) {
            val result = try {
                val ref = refResolver.resolveLatest(source)
                if (ref == null) {
                    OfficialSyncResult(source.slug, OfficialSyncOutcome.SKIPPED, emptyList(), "unavailable")
                } else {
                    val previous = state.repos[source.slug]
                    if (previous?.ref == ref.ref && previous.skills.all { File(root, it).isDirectory }) {
                        OfficialSyncResult(source.slug, OfficialSyncOutcome.SKIPPED, previous.skills)
                    } else {
                        val url = when (ref.kind) {
                            OfficialRefKind.TAG ->
                                "https://github.com/${source.owner}/${source.repo}/archive/refs/tags/${ref.ref}.zip"
                            OfficialRefKind.COMMIT ->
                                "https://github.com/${source.owner}/${source.repo}/archive/${ref.ref}.zip"
                        }
                        val bytes = downloader.download(url)
                        val tempRoot = Files.createTempDirectory(
                            MederiIdentity.PRODUCT_NAME + "-official-skills",
                        ).toFile()
                        // 临时目录必须活到全部技能复制完成后再删：discovered.location 指向其中文件。
                        try {
                            SkillZip.unzip(bytes, tempRoot)
                            val discovered = SkillDiscovery.discover(tempRoot.absolutePath)
                            if (discovered.isEmpty()) {
                                OfficialSyncResult(
                                    source.slug,
                                    OfficialSyncOutcome.FAILED,
                                    emptyList(),
                                    "压缩包内未找到有效的 SKILL.md",
                                )
                            } else {
                                discovered.forEach { replaceSkill(root, it) }
                                val names = discovered.map { it.name }
                                // 仓库已移除的技能：只删状态文件记录过的目录，绝不碰用户自建技能。
                                previous?.skills?.minus(names.toSet())?.forEach { removed ->
                                    runCatching { File(root, removed).deleteRecursively() }
                                }
                                state = state.copy(
                                    repos = state.repos + (source.slug to OfficialRepoState(ref.ref, names)),
                                )
                                writeState(root, state)
                                OfficialSyncResult(
                                    source.slug,
                                    if (previous == null) OfficialSyncOutcome.INSTALLED else OfficialSyncOutcome.UPDATED,
                                    names,
                                )
                            }
                        } finally {
                            runCatching { tempRoot.deleteRecursively() }
                        }
                    }
                }
            } catch (e: Exception) {
                DebugLog.error("OfficialSkills", "官方 skill 同步失败（${source.slug}）: ${e.message}", e)
                OfficialSyncResult(source.slug, OfficialSyncOutcome.FAILED, emptyList(), e.message)
            }
            results += result
        }
        results
    }

    /** 先复制暂存 → 旧目录改名备份 → 新目录上位 → 删除备份；任一步失败都恢复旧目录。 */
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
                if (!target.renameTo(backup)) {
                    throw IllegalStateException("备份旧 skill 失败: ${skill.name}")
                }
                backedUp = true
            }
            if (!staging.renameTo(target)) {
                if (backedUp && !backup.renameTo(target)) {
                    DebugLog.error("OfficialSkills", "旧 skill 恢复失败: ${backup.absolutePath}")
                }
                throw IllegalStateException("安装 skill 失败: ${skill.name}")
            }
            if (backedUp) runCatching { backup.deleteRecursively() }
        } finally {
            if (staging.exists()) runCatching { staging.deleteRecursively() }
        }
    }

    private fun stateFile(root: File): File = File(root, ".official-state.json")

    private fun readState(root: File): OfficialStateFile {
        val file = stateFile(root)
        if (!file.isFile) return OfficialStateFile()
        return runCatching { json.decodeFromString(OfficialStateFile.serializer(), file.readText()) }
            .onFailure { DebugLog.error("OfficialSkills", "读取官方 skill 状态失败: ${it.message}", it) }
            .getOrDefault(OfficialStateFile())
    }

    /** 同目录临时文件 + rename 原子替换，避免半截 JSON 被下次启动读到。 */
    private fun writeState(root: File, state: OfficialStateFile) {
        root.mkdirs()
        val temp = File(root, ".official-state.json.tmp-${UUID.randomUUID()}")
        try {
            temp.writeText(json.encodeToString(OfficialStateFile.serializer(), state), Charsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    stateFile(root).toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), stateFile(root).toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) runCatching { temp.delete() }
        }
    }
}

/** GitHub release / commit API 的生产实现：release tag 优先，404（无 release）才回退 commit。 */
object GitHubOfficialSkillResolver : OfficialSkillRefResolver {
    private val client = HttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class ReleaseDto(@SerialName("tag_name") val tagName: String? = null)

    @Serializable
    private data class CommitDto(val sha: String? = null)

    override suspend fun resolveLatest(source: OfficialSkillSource): OfficialSkillRef? = try {
        val release = client.get("https://api.github.com/repos/${source.owner}/${source.repo}/releases/latest") {
            header(HttpHeaders.UserAgent, userAgent())
            header(HttpHeaders.Accept, "application/vnd.github+json")
        }
        when {
            release.status == HttpStatusCode.NotFound -> {
                val commit = client.get(
                    "https://api.github.com/repos/${source.owner}/${source.repo}/commits/${source.branch}",
                ) {
                    header(HttpHeaders.UserAgent, userAgent())
                    header(HttpHeaders.Accept, "application/vnd.github+json")
                }
                if (!commit.status.isSuccess()) null else {
                    json.decodeFromString(CommitDto.serializer(), commit.body<String>())
                        .sha?.takeIf { it.isNotBlank() }
                        ?.let { OfficialSkillRef(it, OfficialRefKind.COMMIT) }
                }
            }
            release.status.value == 409 || !release.status.isSuccess() -> null
            else -> json.decodeFromString(ReleaseDto.serializer(), release.body<String>())
                .tagName?.takeIf { it.isNotBlank() }
                ?.let { OfficialSkillRef(it, OfficialRefKind.TAG) }
        }
    } catch (e: Exception) {
        DebugLog.error("OfficialSkills", "解析官方引用失败（${source.slug}）: ${e.message}", e)
        null
    }

    private fun userAgent(): String =
        MederiHttpClientFactory.userAgent.takeIf { it.isNotBlank() }
            ?: MederiIdentity.displayName + "/dev"
}

/** GitHub archive 下载；异常由 [OfficialSkillSync.sync] 按来源隔离捕获。 */
object GitHubArchiveDownloader : OfficialSkillArchiveDownloader {
    private val client = HttpClient()

    override suspend fun download(url: String): ByteArray = client.get(url) {
        header(HttpHeaders.UserAgent, userAgent())
    }.body()

    private fun userAgent(): String =
        MederiHttpClientFactory.userAgent.takeIf { it.isNotBlank() }
            ?: MederiIdentity.displayName + "/dev"
}
