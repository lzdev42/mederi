package xyz.mederi.skills

import xyz.mederi.config.MederiPaths
import xyz.mederi.project.ProjectManager
import xyz.mederi.store.SettingsStore
import java.io.File

/**
 * skill 根目录解析：settings 的工作目录键是唯一真理源，切换工作目录立即跟随；
 * 键未设置时用装配层给的兜底根（纯内存模式），绝不回落到家目录配置根。
 */
internal class SkillsRoot(
    private val settingsStore: SettingsStore,
    private val fallbackRoot: String,
) {
    suspend fun resolve(): String {
        settingsStore.get(ProjectManager.WORKING_DIRECTORY_KEY)
            ?.takeIf { it.isNotBlank() }
            ?.let { return File(it, MederiPaths.SKILLS_DIR_NAME).absolutePath }
        return fallbackRoot
    }
}
