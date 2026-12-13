package xyz.mederi.core.contract

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.artifact.DocumentStore
import xyz.mederi.artifact.StoredDocument
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.server.serverModule
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ST2 项目文档读取：Ktor 路由 + 临时 Mederi/data.db，projectId 不匹配的 docId 一律 404。 */
class ProjectDocumentHttpTest {

    private companion object {
        const val PROJECT = "proj-1"
        const val OTHER_PROJECT = "proj-2"
        const val DOC_ID = "doc-1"
        const val BODY = "# 设计说明\n\n正文内容"

        val json = Json { ignoreUnknownKeys = true }

        fun record(caseId: String, observed: String) {
            val file = File("build/document-st2-observations.json").apply { parentFile?.mkdirs() }
            val existing = if (file.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            file.writeText(json.encodeToString(existing + (caseId to observed)), Charsets.UTF_8)
        }

        /** 临时 Mederi + documents 索引：一条正文走 content_md 备份，一条走索引 path 的文件。 */
        fun tempMederiWithDocuments(root: File): Mederi {
            val configFile = File(root, "config")
            val workFile = File(root, "workdir")
            val mederi = Mederi.create {
                configDir = configFile.path
                workingDirectory = workFile.path
            }
            val store = requireNotNull(mederi.documentStore)
            val files = requireNotNull(mederi.documentFileStore)
            runBlocking {
                store.insert(
                    StoredDocument(
                        docId = DOC_ID,
                        projectId = PROJECT,
                        sessionId = "sess-1",
                        messageId = "msg-1",
                        blockIndex = 0,
                        title = "设计说明",
                        path = files.relativePath(PROJECT, DOC_ID),
                        mimeType = "text/markdown",
                        contentHash = "hash-1",
                        sizeBytes = BODY.toByteArray().size.toLong(),
                        lineCount = BODY.lines().size.toLong(),
                        charCount = BODY.length.toLong(),
                        status = DocumentStore.STATUS_WRITTEN,
                        contentMd = BODY,
                        createdAt = "2026-12-12T09:00:00Z",
                    ),
                )
                // 备份为空时按 DB path 读文件：证明 reader 不依赖消息里的绝对 path
                files.write(PROJECT, "doc-from-file", BODY)
                store.insert(
                    StoredDocument(
                        docId = "doc-from-file",
                        projectId = PROJECT,
                        sessionId = "sess-1",
                        messageId = "msg-2",
                        blockIndex = 0,
                        title = "文件正文",
                        path = files.relativePath(PROJECT, "doc-from-file"),
                        mimeType = "text/markdown",
                        contentHash = "hash-2",
                        sizeBytes = BODY.toByteArray().size.toLong(),
                        lineCount = BODY.lines().size.toLong(),
                        charCount = BODY.length.toLong(),
                        status = DocumentStore.STATUS_WRITTEN,
                        contentMd = "",
                        createdAt = "2026-12-12T09:00:00Z",
                    ),
                )
            }
            check(runBlocking { mederi.readProjectDocument(PROJECT, "doc-from-file") } == BODY)
            return mederi
        }
    }

    @Test
    fun routeReturnsMarkdownForOwningProject() = testApplication {
        val root = createTempDirectory("mederi-project-doc").toFile()
        try {
            val mederi = tempMederiWithDocuments(root)
            val core = object : AiCore by MockAiCore() {
                override suspend fun getProjectDocument(projectId: String, docId: String): Result<String> =
                    runCatching { mederi.readProjectDocument(projectId, docId) }
            }
            application { serverModule(aiCore = core, ready = ReadyInfo(ready = true, configDir = root.path)) }

            val response = client.get("/v1/projects/$PROJECT/documents/$DOC_ID")
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(ContentType.parse("text/markdown"), response.contentType()?.withoutParameters())
            val markdown = response.bodyAsText()
            assertEquals(BODY, markdown)
            assertTrue(markdown.contains("设计说明"))
            val fromFile = client.get("/v1/projects/$PROJECT/documents/doc-from-file")
            assertEquals(BODY, fromFile.bodyAsText())
            record("S3_http_get", "status=${response.status.value},contentType=${response.contentType()},body=${markdown.lines().first()}")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun crossProjectDocumentIsNotFound() = testApplication {
        val root = createTempDirectory("mederi-project-doc-404").toFile()
        try {
            val mederi = tempMederiWithDocuments(root)
            val core = object : AiCore by MockAiCore() {
                override suspend fun getProjectDocument(projectId: String, docId: String): Result<String> =
                    runCatching { mederi.readProjectDocument(projectId, docId) }
            }
            application { serverModule(aiCore = core, ready = ReadyInfo(ready = true, configDir = root.path)) }

            val response = client.get("/v1/projects/$OTHER_PROJECT/documents/$DOC_ID")
            assertEquals(HttpStatusCode.NotFound, response.status)
            record("S3_cross_project", "status=${response.status.value},body=${response.bodyAsText()}")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun S3_http_get() = routeReturnsMarkdownForOwningProject()

    @Test
    fun S3_cross_project() = crossProjectDocumentIsNotFound()
}
