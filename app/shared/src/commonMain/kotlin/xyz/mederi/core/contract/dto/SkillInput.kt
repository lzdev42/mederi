package xyz.mederi.core.contract.dto

import kotlinx.serialization.Serializable

// ==========================================
// Skill 管理请求/响应 DTO（遥控 REST 层）
// ==========================================

/** 安装 skill：核心下载 zip → 解压 → 移入根目录。 */
@Serializable
data class InstallSkillInput(val url: String)

/** 启用/禁用 skill。 */
@Serializable
data class SetSkillEnabledInput(val enabled: Boolean)
