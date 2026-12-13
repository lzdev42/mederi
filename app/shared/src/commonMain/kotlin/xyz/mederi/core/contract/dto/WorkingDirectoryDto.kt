package xyz.mederi.core.contract.dto

import kotlinx.serialization.Serializable

// ==========================================
// 软件工作目录请求/响应 DTO（遥控 REST 层，对齐 skill root 的设置路由对）
// ==========================================

/** 设置软件工作目录。 */
@Serializable
data class SetWorkingDirectoryInput(val path: String)

/** GET /v1/working-directory 响应包装（String 直出 JSON 会带引号，包一层类型安全）。 */
@Serializable
data class WorkingDirectoryResponse(val path: String?)
