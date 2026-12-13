package xyz.mederi.tools

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.store.InMemoryHistoryStore

/** 工具名过滤、角色裁剪和模型可见教程必须同时接通，避免实现存在但模型无法使用。 */
class ApplyPatchRegistrationTest {
    private fun registry(role: SubagentRole? = null, mode: AgentMode = AgentMode.AUTONOMOUS) =
        ToolFactory.build(
            directories = listOf(java.io.File(".").absolutePath),
            sessionId = "apply-patch-registration",
            historyStore = InMemoryHistoryStore(),
            eventBus = MutableSharedFlow(),
            modelContextWindow = null,
            newContextWindowFlag = AtomicBoolean(),
            subagentRole = role,
            agentMode = mode,
        )

    @Test
    fun registeredForBothModesAndExecutor() {
        assertTrue(ToolName.APPLY_PATCH in ToolFactory.FS_TOOL_NAMES)
        for (mode in AgentMode.entries) {
            assertNotNull(registry(mode = mode).getToolOrNull("apply_patch"))
            assertNotNull(registry(SubagentRole.EXECUTOR, mode).getToolOrNull("apply_patch"))
        }
    }

    @Test
    fun researcherRemainsReadOnly() {
        val tools = registry(SubagentRole.RESEARCHER)
        assertNull(tools.getToolOrNull("apply_patch"))
        assertNull(tools.getToolOrNull("write_file"))
        assertNull(tools.getToolOrNull("edit_file"))
        assertNotNull(tools.getToolOrNull("read_file"))
    }

    @Test
    fun mainAndExecutorLearnActualCallEnvelopeAndFailureRecovery() {
        // 用法已从系统提示词迁移到 apply_patch 工具描述：描述必须教会信封与失败恢复。
        val description = registry().getTool(ToolName.APPLY_PATCH.value).descriptor.description
        assertTrue(description.contains("*** Begin Patch"))
        assertTrue(description.contains("*** End Patch"))
        assertTrue(description.contains("FREEFORM takes raw patch"))
        assertTrue(description.contains("JSON object with a patch string"))
        assertTrue(description.contains("re-read the reported file and correct the patch"))
        assertTrue(description.contains("rollback/remaining changes before retrying"))
        assertTrue(description.contains("never write the same paths concurrently"))

        val prompts = AgentMode.entries.map { SystemPrompts.build(it) } +
            SystemPrompts.forSubagent(SubagentRole.EXECUTOR)
        prompts.forEach {
            assertFalse(it.contains("apply_patch:"))
        }
        assertFalse(SystemPrompts.forSubagent(SubagentRole.RESEARCHER).contains("apply_patch:"))
    }
}
