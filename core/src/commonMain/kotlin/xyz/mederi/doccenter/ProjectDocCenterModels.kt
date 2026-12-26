package xyz.mederi.doccenter

/**
 * 文档中心跨层投影 DTO（core → MederiAiCore → contract DTO）。
 *
 * 已读状态不进 meta.json（消费状态落 data.db），[unread] 由 `read_at` 与最新版 `updatedAt`
 * 比较投影得出；[readOnly] 标记用户散置 Markdown（原文件只读展示）。
 */
data class ProjectDocCenterItem(
    val docId: String,
    val title: String,
    val category: String,
    val version: Int,
    val updatedAt: Long,
    val author: String,
    val description: String,
    val unread: Boolean,
    val readOnly: Boolean = false,
)

/** 打开文档：最新版正文 + meta 修订记录（展示层拼接），与 [ProjectDocCenterItem] 同源。 */
data class ProjectDocCenterDoc(
    val docId: String,
    val title: String,
    val category: String,
    val description: String,
    val version: Int,
    val updatedAt: Long,
    val author: String,
    val content: String,
    val readOnly: Boolean = false,
    val revisions: List<ProjectDocStore.ProjectDocRevision> = emptyList(),
)
