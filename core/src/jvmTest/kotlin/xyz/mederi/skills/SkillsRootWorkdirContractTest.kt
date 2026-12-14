package xyz.mederi.skills

import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.config.MederiPaths
import xyz.mederi.debug.DebugLog
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * skill 根目录归属契约：固定落在软件工作目录（`<workingDirectory>/skills`），
 * 运行中经 setWorkingDirectory 切换后立即跟随；不存在自定义根目录入口（过期功能已退役）。
 *
 * 走真实 `Mederi.create` 装配（临时 configDir / 工作目录），观测点是 `skills.list()` 的真实发现结果。
 */
class SkillsRootWorkdirContractTest {

    private fun writeSkill(skillsRoot: File, name: String) {
        val dir = File(skillsRoot, name).apply { mkdirs() }
        File(dir, "SKILL.md").writeText("---\nname: $name\ndescription: desc of $name\n---\n\n# $name\n")
    }

    @Test
    fun skillsLiveUnderWorkingDirectoryAndFollowRuntimeSwitch() = runBlocking {
        val config = Files.createTempDirectory("skills-root-config").toFile()
        val work1 = Files.createTempDirectory("skills-root-work1").toFile()
        val work2 = Files.createTempDirectory("skills-root-work2").toFile()
        val previousLogDirectory = DebugLog.logDirectory
        try {
            val mederi = Mederi.create {
                configDir = config.absolutePath
                workingDirectory = work1.absolutePath
            }
            try {
                // 默认根 = <工作目录>/skills：写进该目录的 skill 必须被发现，而不是去 ~/.mederi/skills
                writeSkill(File(work1, MederiPaths.SKILLS_DIR_NAME), "skill-a")
                assertEquals(listOf("skill-a"), mederi.skills.list().map { it.name })

                // 运行中切换工作目录：不重启即跟随（安装/发现都落到新工作目录的 skills/）
                mederi.setWorkingDirectory(work2.absolutePath)
                writeSkill(File(work2, MederiPaths.SKILLS_DIR_NAME), "skill-b")
                assertEquals(listOf("skill-b"), mederi.skills.list().map { it.name })
            } finally {
                mederi.dataDatabaseManager?.driver?.close()
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
        }
    }
}
