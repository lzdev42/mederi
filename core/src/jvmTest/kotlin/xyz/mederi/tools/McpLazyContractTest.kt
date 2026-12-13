package xyz.mederi.tools

import ai.koog.agents.core.tools.ToolRegistry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.domain.McpConnection
import xyz.mederi.mcp.servers.domain.McpServerConfig
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.skills.domain.SkillInfo
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryMcpServersStore
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MCP 懒加载 + skills 目录全员化的契约观测。
 *
 * 假 MCP 服务只落在配置存储里（不建立真连接），验证三不：不预连、不整包并 schema、目录不列工具。
 * 输出 `core/build/mcp-lazy-observations.json` 的固定键：
 * ML1_registry_has_mcp_call / ML2_no_raw_mcp_tools_merged / ML3_catalog_all_work_roles /
 * ML4_researcher_skills_catalog。
 */
class McpLazyContractTest {

    companion object {
        private const val SERVER = "fake-contract"
        private const val FAKE_TOOL_PREFIX = "${SERVER}_"
        private val observationFile = File("build/mcp-lazy-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        private fun fakeStore(): InMemoryMcpServersStore = InMemoryMcpServersStore().apply {
            // 与 McpConnectionFeedbackTest 同款假服务：不启动真进程/服务，连接失败也不影响装配。
            runBlocking {
                save(
                    McpServerConfig(
                        name = SERVER,
                        raw = JsonObject(mapOf("description" to JsonPrimitive("Contract fake MCP service"))),
                        connection = McpConnection.Stdio(command = "uvx", args = listOf("example-mcp")),
                    )
                )
            }
        }

        private fun buildRegistry(isAssistant: Boolean = false): ToolRegistry = ToolFactory.build(
            directories = listOf("."),
            sessionId = "ml_contract_session",
            historyStore = InMemoryHistoryStore(),
            eventBus = MutableSharedFlow<MederiEvent>(extraBufferCapacity = 16),
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(false),
            projectId = "ml_project",
            isAssistantSession = isAssistant,
            mcpLazyTools = McpLazyTools(McpConnector(fakeStore())),
        )
    }

    @Test
    fun ml1_mainRegistryHasMcpCallAndRawMcpToolsAreNotMerged() {
        val registry = buildRegistry()
        val names = registry.tools.map { it.descriptor.name }
        assertTrue("mcp_call" in names, "主代理 registry 必须含 mcp_call，实际: $names")
        assertTrue("mcp_catalog" in names, "主代理 registry 必须含 mcp_catalog，实际: $names")
        record("ML1_registry_has_mcp_call", "true")

        val rawCount = names.count { it.startsWith(FAKE_TOOL_PREFIX) }
        assertEquals(0, rawCount, "不得把 MCP server 的 schema 整包并入工具表，实际: $names")
        record("ML2_no_raw_mcp_tools_merged", rawCount.toString())

        // 助理主代理纯聊天面：MCP 工具一律不挂。
        val assistantNames = buildRegistry(isAssistant = true).tools.map { it.descriptor.name }
        assertFalse("mcp_call" in assistantNames, "助理主代理必须无 mcp_call，实际: $assistantNames")
    }

    @Test
    fun ml3CatalogAppearsForAllWorkRolesAndNotForAssistant() = runBlocking {
        val servers = McpConnector(fakeStore()).catalog()
        assertEquals(1, servers.size, "假服务应出现在目录数据源里")
        assertEquals("Contract fake MCP service", servers.first().description)
        val entries = servers.map { SystemPrompts.McpCatalogEntry(it.name, it.description) }

        val assembled = linkedMapOf<String, String>()
        assembled["main"] = SystemPrompts.composeSystemPrompt(
            base = SystemPrompts.build(AgentMode.AUTONOMOUS),
            kanban = "", environment = "", planTodo = "", planLast = false,
            mcpCatalog = SystemPrompts.mcpCatalogSuffix(entries, isAssistantMain = false),
        )
        listOf(SubagentRole.EXECUTOR, SubagentRole.RESEARCHER).forEach { role ->
            assembled[role.name] = SystemPrompts.composeSystemPrompt(
                base = SystemPrompts.forSubagent(role),
                kanban = "", environment = "", planTodo = "", planLast = true,
                mcpCatalog = SystemPrompts.mcpCatalogSuffix(entries, isAssistantMain = false),
            )
        }
        val withCatalog = assembled.values.count { "# MCP Servers" in it }
        assertEquals(3, withCatalog, "主代理/EXECUTOR/RESEARCHER 都应含 MCP 目录，实际: ${assembled.mapValues { "# MCP Servers" in it.value }}")

        // 目录不列工具：只有服务名那一行，不能出现假工具名。
        assertTrue(assembled["main"]!!.contains("- $SERVER: Contract fake MCP service"))
        assertFalse(assembled["main"]!!.contains(FAKE_TOOL_PREFIX), "目录不得列工具")

        val assistant = SystemPrompts.composeSystemPrompt(
            base = SystemPrompts.forAssistantMain(),
            kanban = "", environment = "", planTodo = "", planLast = false,
            mcpCatalog = SystemPrompts.mcpCatalogSuffix(entries, isAssistantMain = true),
        )
        assertFalse("# MCP Servers" in assistant, "助理主代理不得注入 MCP 目录")
        record("ML3_catalog_all_work_roles", withCatalog.toString())
    }

    @Test
    fun ml4ResearcherGetsSkillsCatalog() {
        val skill = SkillInfo(name = "csv-analysis", description = "Parse CSV files", location = "/skills/csv/SKILL.md")
        val prompt = SystemPrompts.withSkillsForRole(
            SystemPrompts.forSubagent(SubagentRole.RESEARCHER),
            listOf(skill),
            emptyList(),
            isAssistantMain = false,
        )
        assertTrue("# Available Skills" in prompt, "RESEARCHER 必须拿到 skills 目录，实际: $prompt")
        assertTrue("**csv-analysis**" in prompt)
        record("ML4_researcher_skills_catalog", "true")

        val assistant = SystemPrompts.withSkillsForRole("BASE", listOf(skill), emptyList(), isAssistantMain = true)
        assertFalse("# Available Skills" in assistant, "助理主代理不得拿 skills 目录")
    }
}
