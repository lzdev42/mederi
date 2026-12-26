package xyz.mederi.artifact

/**
 * 项目文档列表的只读概要：由 [StoredDocument] 投影，显式排除正文与内部 path/contentHash。
 *
 * core 侧投影类型；对外 AiCore 契约同名 DTO 在 app:shared `contract/models/StatisticsModels.kt`，
 * 由 MederiAiCore 桥层从本类型映射（core → app:shared 单向依赖，不得反向 import）。
 */
data class ProjectDocumentSummary(
    val docId: String,
    val title: String,
    val status: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lineCount: Long,
    val charCount: Long,
    val createdAt: String,
)
