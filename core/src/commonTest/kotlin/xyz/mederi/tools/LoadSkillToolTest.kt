package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.skills.SkillManager
import xyz.mederi.skills.domain.SkillInfo
import xyz.mederi.store.InMemoryHistoryStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * load_skill 的按需发现通道：主代理不自动挂 skills 目录清单时，空 name / "?" 列出已安装 skills。
 * 这是正常结果而不是 Error——错误路径只用于真正不存在的 skill 名。
 */
class LoadSkillToolTest {

    private val skills = object : SkillManager {
        override suspend fun list(): List<SkillInfo> = listOf(
            SkillInfo(name = "zeta", description = "Second skill", location = "/skills/zeta/SKILL.md"),
            SkillInfo(name = "alpha", description = "First skill", location = "/skills/alpha/SKILL.md")
        )

        override suspend fun getRootDirectory(): String = "/skills"
        override suspend fun setRootDirectory(path: String) = Unit
        override suspend fun install(url: String): SkillInfo = error("not used")
        override suspend fun uninstall(name: String) = Unit
        override suspend fun loadFullText(name: String): String = error("not used")
    }

    private fun loadSkillTool() = AgentTools(
        sessionId = "sess_skill_discovery",
        historyStore = InMemoryHistoryStore(),
        sessionStore = null, // 列目录不需要会话持久化（与激活路径解耦）
        eventBus = MutableSharedFlow<MederiEvent>(replay = 1),
        modelContextWindow = null,
        newContextWindowFlag = AtomicBoolean(false),
        skills = skills
    ).LoadSkillTool()

    @Test
    fun emptyName_listsInstalledSkills() = runBlocking {
        val result = loadSkillTool().execute(AgentTools.SkillNameArgs(name = ""))
        assertFalse(result.startsWith("Error:"), "列目录是正常结果，实际: $result")
        assertTrue(result.startsWith("Available skills:\n"), "实际: $result")
        assertTrue(result.contains("- **alpha**: First skill (SKILL.md at `/skills/alpha/SKILL.md`)"), "实际: $result")
        assertTrue(result.contains("- **zeta**: Second skill (SKILL.md at `/skills/zeta/SKILL.md`)"), "实际: $result")
        assertTrue(result.indexOf("alpha") < result.indexOf("zeta"), "清单应按名称排序，实际: $result")
    }

    @Test
    fun questionMark_listsInstalledSkills() = runBlocking {
        val result = loadSkillTool().execute(AgentTools.SkillNameArgs(name = "  ?  "))
        assertFalse(result.startsWith("Error:"), "实际: $result")
        assertTrue(result.contains("- **alpha**: First skill"), "实际: $result")
    }

    @Test
    fun unknownName_stillReportsErrorWithAvailableList() = runBlocking {
        val result = loadSkillTool().execute(AgentTools.SkillNameArgs(name = "missing"))
        assertTrue(result.startsWith("Error: skill not found"), "实际: $result")
        assertTrue(result.contains("Available: [alpha, zeta]"), "实际: $result")
    }
}
