package xyz.mederi.api

import xyz.mederi.domain.model.Project

/**
 * Project API。
 */
interface ProjectApi {

    suspend fun list(): List<Project>

    suspend fun create(request: CreateProjectRequest): Project

    suspend fun get(id: String): Project

    suspend fun delete(id: String)

    suspend fun rename(id: String, request: RenameProjectRequest): Project

    /**
     * 惰性获取/创建「隐藏系统项目 assistant」（助理会话宿主，ID 固定 = "assistant"）。
     * 工作目录未设置时返回 null（不抛、不创建）。
     */
    suspend fun getOrCreateAssistantProject(): Project?
}

/**
 * 创建项目请求。
 */
data class CreateProjectRequest(
    val name: String,
    val directory: String
)

/**
 * 重命名项目请求。
 */
data class RenameProjectRequest(
    val name: String
)
