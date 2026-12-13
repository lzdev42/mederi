package xyz.mederi.project

import xyz.mederi.domain.model.Project

/**
 * 项目管理器。
 *
 * 项目（Project）的唯一真理源。所有项目的读写、目录管理都必须通过 ProjectManager。
 *
 * 核心不变式（单目录模型）：
 * - 每个项目恰好绑定一个目录。
 * - 新建项目时必须给定一个绝对路径。
 */
interface ProjectManager {

    companion object {
        /** settings 键：软件工作目录（绝对路径，持久化于 config.db）。 */
        const val WORKING_DIRECTORY_KEY = "app.workingDirectory"

        /** 隐藏系统项目固定 ID（助理会话宿主；不走 proj_ 随机 ID，幂等靠 ID 查重）。 */
        const val ASSISTANT_PROJECT_ID = "assistant"

        /** 隐藏系统项目目录名：`<工作目录>/assistant/`。 */
        const val ASSISTANT_PROJECT_DIR_NAME = "assistant"
    }

    /**
     * 列出所有项目。
     */
    suspend fun list(): List<Project>

    /**
     * 按 ID 获取项目。找不到返回 null，不兜底。
     */
    suspend fun get(id: String): Project?

    /**
     * 按 ID 获取项目。找不到直接抛异常。
     */
    suspend fun require(id: String): Project

    /**
     * 创建项目。
     *
     * @param name 项目名称。
     * @param directory 项目绑定的绝对路径目录（唯一）。
     * @return 创建后的项目。
     * @throws IllegalArgumentException 如果 directory 为空。
     */
    suspend fun create(name: String, directory: String): Project

    /**
     * 删除项目。
     *
     * 删除项目时会级联删除其下所有 Session（及对应 History）。
     *
     * @param id 项目 ID。
     */
    suspend fun delete(id: String)

    /**
     * 重命名项目。
     */
    suspend fun rename(id: String, name: String): Project

    /**
     * 惰性获取/创建「隐藏系统项目 assistant」（助理会话宿主，ID 固定 = [ASSISTANT_PROJECT_ID]）。
     *
     * 目录 = `<工作目录>/[ASSISTANT_PROJECT_DIR_NAME]/`（工作目录读 settings [WORKING_DIRECTORY_KEY]）。
     * 工作目录未设置时返回 null（不抛、不创建）。已设置则保证目录存在并返回项目（幂等）。
     */
    suspend fun getOrCreateAssistantProject(): Project?

    /**
     * 工作目录变更后重绑既有 assistant 项目的 directory（ID 与会话 projectId 不动）。
     *
     * @param newWorkingDirectory 新的软件工作目录绝对路径。
     * @return 重绑后的项目；assistant 项目行尚不存在时 no-op 返回 null。
     */
    suspend fun rebindAssistantProject(newWorkingDirectory: String): Project?
}
