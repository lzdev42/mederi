package xyz.mederi.skills

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mederi.config.MederiIdentity
import xyz.mederi.http.MederiHttpClientFactory
import xyz.mederi.debug.DebugLog
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** 条件 GET 客户端：null = 304 Not Modified；非 null = 200 的 (body, etag)。 */
fun interface ConditionalFileFetcher {
    suspend fun fetch(url: String, ifNoneMatch: String?): FetchedFile?
}

data class FetchedFile(val body: ByteArray, val etag: String?)

enum class CdnSyncOutcome { UPDATED, SKIPPED, FAILED }

data class CdnSyncResult(
    val skill: String,
    val outcome: CdnSyncOutcome,
    val detail: String? = null,
)

/**
 * CDN 逐文件条件 GET 同步：每个技能独立请求、独立失败隔离。
 * 200 合法正文原子覆盖 SKILL.md 并更新 .etag 边车；304 不落盘；非法正文/网络异常保留本地。
 * 与 [OfficialSkillSync] 的 archive 路径完全分离，互不影响。
 */
class CdnSkillFileSync internal constructor(
    private val skillsRoot: SkillsRoot,
    private val source: OfficialSkillSource = OfficialSkillSources.MEDERI_SKILLS,
    private val skillNames: List<String> = DEFAULT_SKILL_NAMES,
    private val fetcher: ConditionalFileFetcher = JsDelivrConditionalFileFetcher,
) {
    companion object {
        /** 官方 CDN 技能名单（硬编码，不扫仓库推断）。 */
        val DEFAULT_SKILL_NAMES = listOf(
            "prd-writing",
            "plan-writing",
            "spec-writing",
            "test-engineering",
            "verification",
        )
        private const val LOG_TAG = "CdnSkills"
        private const val SKILL_FILE = "SKILL.md"
        private const val ETAG_FILE = ".etag"
    }

    private val mutex = Mutex()

    suspend fun sync(): List<CdnSyncResult> = mutex.withLock {
        val root = File(skillsRoot.resolve())
        skillNames.map { skill -> syncOne(root, skill) }
    }

    private suspend fun syncOne(root: File, skill: String): CdnSyncResult = try {
        val skillDir = File(root, skill)
        val target = File(skillDir, SKILL_FILE)
        val etagFile = File(skillDir, ETAG_FILE)
        val localEtag = if (etagFile.isFile) {
            etagFile.readText(Charsets.UTF_8).trim().takeIf { it.isNotBlank() }
        } else {
            null
        }
        val fetched = fetcher.fetch(url(skill), localEtag)
        if (fetched == null) {
            CdnSyncResult(skill, CdnSyncOutcome.SKIPPED, "304 Not Modified")
        } else {
            val parsed = SkillFrontmatterParser.parse(fetched.body.toString(Charsets.UTF_8))
            if (parsed.name?.isNotBlank() != true || parsed.description?.isNotBlank() != true) {
                // 校验失败绝不落盘，也不建目录：本地旧版原样保留。
                DebugLog.error(LOG_TAG, "CDN skill frontmatter 非法，保留本地: $skill")
                CdnSyncResult(skill, CdnSyncOutcome.FAILED, "invalid frontmatter")
            } else {
                writeAtomic(skillDir, target, etagFile, fetched)
                CdnSyncResult(skill, CdnSyncOutcome.UPDATED)
            }
        }
    } catch (e: Exception) {
        // 失败不抛到启动路径：单个技能失败不影响名单里其他技能。
        DebugLog.error(LOG_TAG, "CDN skill 同步失败（$skill）: ${e.message}", e)
        CdnSyncResult(skill, CdnSyncOutcome.FAILED, e.message)
    }

    private fun url(skill: String): String =
        "https://cdn.jsdelivr.net/gh/${source.owner}/${source.repo}@${source.branch}/$skill/$SKILL_FILE"

    /** 同目录临时文件 + rename；先挪边车再挪正文，正文挪失败时旧 ETag 会让下轮重新下载。 */
    private fun writeAtomic(skillDir: File, target: File, etagFile: File, fetched: FetchedFile) {
        skillDir.mkdirs()
        val etagTemp = File(skillDir, "$ETAG_FILE.tmp-${UUID.randomUUID()}")
        val bodyTemp = File(skillDir, ".$SKILL_FILE.tmp-${UUID.randomUUID()}")
        try {
            etagTemp.writeText(fetched.etag.orEmpty(), Charsets.UTF_8)
            bodyTemp.writeBytes(fetched.body)
            atomicMove(etagTemp, etagFile)
            atomicMove(bodyTemp, target)
        } finally {
            if (etagTemp.exists()) runCatching { etagTemp.delete() }
            if (bodyTemp.exists()) runCatching { bodyTemp.delete() }
        }
    }

    private fun atomicMove(from: File, to: File) {
        try {
            Files.move(
                from.toPath(),
                to.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/** jsDelivr 条件 GET 生产实现；异常由 [CdnSkillFileSync.sync] 逐技能隔离捕获。 */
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
        MederiHttpClientFactory.userAgent.takeIf { it.isNotBlank() }
            ?: MederiIdentity.displayName + "/dev"
}
