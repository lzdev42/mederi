package xyz.mederi.skills

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import kotlinx.serialization.Serializable
import xyz.mederi.config.MederiIdentity
import xyz.mederi.debug.DebugLog
import xyz.mederi.http.MederiHttpClientFactory

// —— 内置技能同步的网络契约类型（实现在 BuiltinSkillSync.kt）——

fun interface ConditionalFileFetcher {
    /** null = 304 Not Modified；非 null = 200 的 (body, etag)。 */
    suspend fun fetch(url: String, ifNoneMatch: String?): FetchedFile?
}

data class FetchedFile(val body: ByteArray, val etag: String?)

fun interface OfficialSkillArchiveDownloader {
    suspend fun download(url: String): ByteArray
}

@Serializable
internal data class OfficialStateFile(val repos: Map<String, OfficialRepoState> = emptyMap())

@Serializable
data class OfficialRepoState(val ref: String, val skills: List<String> = emptyList())

/** codeload zip 下载；异常由 [BuiltinSkillSync.sync] 捕获隔离。 */
object GitHubArchiveDownloader : OfficialSkillArchiveDownloader {
    private val client = HttpClient()

    override suspend fun download(url: String): ByteArray = client.get(url) {
        header(HttpHeaders.UserAgent, userAgent())
    }.body()

    private fun userAgent(): String =
        MederiHttpClientFactory.userAgent.takeIf { it.isNotBlank() }
            ?: MederiIdentity.displayName + "/dev"
}
