package xyz.mederi.skills

import xyz.mederi.skills.domain.SkillInfo

/**
 * Skill 管理（唯一真理源）。
 *
 * 职责边界：
 * - 扫描 / 发现：包装 Koog `discoverSkills()`（扫描根目录下的 SKILL.md，自动发现即安装）
 * - 根目录：固定 = 当前软件工作目录下的 `skills/`（settings `app.workingDirectory` 是唯一真理源，
 *   切目录立即跟随）。不再提供自定义根目录（过期功能已移除，UI 也没有该入口）
 * - 安装：下载 zip 包 → 解压 → 移入根目录（Koog 下次扫描自动发现）
 * - 卸载：删除 skill 所在目录
 *
 * 与管理/引擎的耦合为零：本接口只操作文件系统 + 调 Koog skills 模块，
 * 不感知 AIAgent / 提示词 / 会话。
 */
interface SkillManager {

    /**
     * 扫描根目录，返回已发现 skill（name + description 等摘要，附 enabled/builtin 标记）。
     *
     * 默认返回全部（含禁用项），供 UI 管理/恢复；[onlyEnabled] = true 供提示词目录与
     * load_skill 发现通道使用，只返回启用项。
     */
    suspend fun list(onlyEnabled: Boolean = false): List<SkillInfo>

    /** 设备级启用/禁用：写 settings，全工作目录统一生效（不是每个 skills 目录一份）。 */
    suspend fun setEnabled(name: String, enabled: Boolean)

    /**
     * 安装 skill：从 [url] 下载 zip 包 → 解压 → 移入根目录。
     * 已存在同名 skill 时先删除再装（install 幂等）。
     *
     * @return 安装后发现的 skill 信息。
     * @throws xyz.mederi.api.exception.MederiValidationException 压缩包内没有有效 SKILL.md / 下载失败。
     */
    suspend fun install(url: String): SkillInfo

    /** 卸载 skill：删除其在根目录下的整个目录。不存在抛 [xyz.mederi.api.exception.MederiNotFoundException]。 */
    suspend fun uninstall(name: String)

    /**
     * 读取指定 skill 的 SKILL.md 全文（供 TurnExecutor 注入系统提示词）。
     *
     * @param skill name（= 父目录名）。
     * @return SKILL.md 全文。
     * @throws xyz.mederi.api.exception.MederiNotFoundException skill 不存在。
     */
    suspend fun loadFullText(name: String): String
}
