package xyz.mederi.core.contract.models

import kotlinx.serialization.Serializable

/**
 * 项目文档中心列表项（最新版元数据投影）。
 *
 * [unread] = 已读时间早于最新版更新时间（已读状态落 data.db，不进 meta.json）；
 * [readOnly] = 用户散置 Markdown（原文件只读展示）。plans 分类由 plans/ 注册表投影，
 * 不在文档中心 Store 物理目录范围（UI 层另行投影）。
 */
@Serializable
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

/** 一条修订记录（版本号 / 时间 epoch 毫秒 / 作者字符串快照 / 修订说明）。 */
@Serializable
data class ProjectDocRevision(
    val version: Int,
    val time: Long,
    val author: String,
    val note: String,
)

/** 打开文档：最新版正文 + meta（含修订记录，展示层拼接），与 [ProjectDocCenterItem] 同源。 */
@Serializable
data class ProjectDocCenterDoc(
    val docId: String,
    val title: String,
    val category: String,
    val description: String,
    val version: Int,
    val updatedAt: Long,
    val author: String,
    val content: String,
    val revisions: List<ProjectDocRevision> = emptyList(),
    val readOnly: Boolean = false,
)
