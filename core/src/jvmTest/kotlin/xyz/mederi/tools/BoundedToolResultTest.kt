package xyz.mederi.tools

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolRegistry
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.office.OfficeConverter
import xyz.mederi.office.OfficeTools
import xyz.mederi.store.InMemoryHistoryStore
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 注册表统一有界装饰器契约观测。
 *
 * registry_decorates_all：经 ToolFactory.build 注册表执行 read_file(max_lines=0)，并覆盖 office_read 与
 * MCP formatResult 两个无界源；batch_path_bounded：经注册表 batch 分发 read_file，验证 lambda 层包装。
 * 真实长度落盘 `core/build/contract-observations-bounded.json`。
 */
class BoundedToolResultTest {

    /** 契约观测值落盘：主代理验收命令直接读取该文件作为机器可比对的标量。 */
    private fun writeObservation(key: String, length: Int) {
        val file = File("build/contract-observations-bounded.json")
        val merged = linkedMapOf<String, JsonElement>()
        if (file.exists()) {
            runCatching {
                (Json.parseToJsonElement(file.readText()) as JsonObject).forEach { (k, v) -> merged[k] = v }
            }
        }
        merged[key] = JsonPrimitive(length)
        file.apply { parentFile?.mkdirs() }.writeText(Json.encodeToString(JsonObject(merged)), Charsets.UTF_8)
    }

    private fun registry(dir: File): ToolRegistry = ToolFactory.build(
        toolNames = listOf(ToolName.READ_FILE, ToolName.OFFICE_READ, ToolName.BATCH),
        directories = listOf(dir.absolutePath),
        sessionId = "bounded-tool-result-contract",
        historyStore = InMemoryHistoryStore(),
        eventBus = MutableSharedFlow<MederiEvent>(),
        modelContextWindow = null,
        newContextWindowFlag = AtomicBoolean(false),
    )

    /** 私有纯函数无需真连 MCP server：反射直测 formatResult 的文本分支与 raw fallback 分支。 */
    private fun formatMcpResult(result: CallToolResult): String {
        val method = McpLazyTools::class.java.getDeclaredMethod("formatResult", CallToolResult::class.java)
        check(method.trySetAccessible()) { "formatResult must be reflectively callable in tests" }
        return method.invoke(McpLazyTools(null), result) as String
    }

    private fun assertBounded(value: String, context: String) {
        assertTrue("tool result truncated" in value, "$context must carry the truncation note")
        assertTrue("\\d+ chars omitted".toRegex().containsMatchIn(value), "$context must report omitted chars")
        assertTrue(value.length in 64000..65600, "$context expected 64000..65600 chars, got ${value.length}")
    }

    /** POI 的 zip-bomb 防护会拒绝高度可压缩的重复字符文档，office fixture 用确定性伪随机文本。 */
    private fun incompressibleText(length: Int): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        val random = Random(42)
        return buildString(length) { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    @Test
    fun registry_decorates_all() = runBlocking {
        val dir = Files.createTempDirectory("bounded-tool-result").toFile()
        try {
            val big = File(dir, "big.txt").apply { writeText("x".repeat(120_000)) }
            val registry = registry(dir)

            // 挂载点：FileSystemTools.ReadFileTool max_lines=0（注册表内实际执行的工具实例）。
            @Suppress("UNCHECKED_CAST")
            val readTool = registry.getTool(ToolName.READ_FILE.value) as Tool<FileSystemTools.ReadFileArgs, String>
            val readResult = readTool.execute(FileSystemTools.ReadFileArgs(path = big.absolutePath, maxLines = 0))
            assertBounded(readResult, "read_file(max_lines=0)")
            writeObservation("registry_decorates_all", readResult.length)

            // 挂载点：OfficeTools.OfficeReadTool（真实 docx，toMarkdown 原文远超上限）。
            val docx = File(dir, "big.docx")
            OfficeConverter.writeDocx(docx.absolutePath, incompressibleText(120_000))
            @Suppress("UNCHECKED_CAST")
            val officeTool = registry.getTool(ToolName.OFFICE_READ.value) as Tool<OfficeTools.OfficeReadArgs, String>
            val officeResult = officeTool.execute(OfficeTools.OfficeReadArgs(path = docx.absolutePath))
            assertBounded(officeResult, "office_read")

            // 挂载点：McpLazyTools.formatResult 的文本分支 + raw fallback JSON 编码分支。
            val mcpText = formatMcpResult(
                CallToolResult(content = listOf(TextContent(text = "z".repeat(120_000))), isError = false)
            )
            assertBounded(mcpText, "mcp_call text result")
            val mcpRawFallback = formatMcpResult(
                CallToolResult(
                    content = listOf(ImageContent(data = "q".repeat(120_000), mimeType = "image/png")),
                    isError = false,
                )
            )
            assertBounded(mcpRawFallback, "mcp_call raw fallback")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun batch_path_bounded() = runBlocking {
        val dir = Files.createTempDirectory("bounded-batch").toFile()
        try {
            val big = File(dir, "big.txt").apply { writeText("x".repeat(120_000)) }
            val registry = registry(dir)

            // 挂载点：ToolFactory.batchOperations 的 lambda 包装（batch 直调工具 execute 的路径）。
            @Suppress("UNCHECKED_CAST")
            val batchTool = registry.getTool(ToolName.BATCH.value) as Tool<BatchTool.Args, String>
            val response = batchTool.execute(
                BatchTool.Args(
                    listOf(
                        BatchTool.Call(
                            tool = ToolName.READ_FILE.value,
                            parameters = BatchTool.Parameters(path = big.absolutePath, maxLines = 0),
                        )
                    )
                )
            )
            val results = Json.decodeFromString<List<BatchTool.Result>>(response)
            assertEquals(1, results.size)
            val output = checkNotNull(results.single().output) { "batch call failed: ${results.single().error}" }
            assertBounded(output, "batch -> read_file output")
            assertBounded(response, "batch JSON response")
            writeObservation("batch_path_bounded", response.length)
        } finally {
            dir.deleteRecursively()
        }
    }
}
