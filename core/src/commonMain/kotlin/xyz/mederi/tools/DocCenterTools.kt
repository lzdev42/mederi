package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.config.MederiPaths
import xyz.mederi.doccenter.ProjectDocStore

/**
 * 文档中心写入工具（write_document）：只写四类物理文档目录，**无删除能力**（删除仅用户在 UI 操作）。
 *
 * projectId 由装配层（ToolFactory）从当前会话隐式注入，不向 AI 暴露。研究型子代理只读不给；
 * 主代理与执行器子代理可用。新建（docId 空）走 [ProjectDocStore.create]，修订（docId 非空）
 * 走 [ProjectDocStore.revise]——修订说明必填，空白直接返回错误说明、不落盘。
 *
 * 执行计划（plans）第五类由 plans/ 注册表投影，不属于本工具写入范围，明确拒绝并指向 write_plan。
 * 返回 docId 与相对落盘路径（不含宿主绝对路径），遵守「目录即真理源」且不泄露宿主路径。
 */
class DocCenterTools(
    private val projectId: String,
    private val store: ProjectDocStore?,
) {

    @Serializable
    data class WriteDocumentArgs(
        @LLMDescription("Document category: guideline (collaboration rules / README), spec (design docs / RFC), deliverable (final deliverable), or log (process notes / review minutes). 'plans' is NOT writable here — execution plans are managed by write_plan.")
        val category: String,
        @LLMDescription("Document title (shown in lists; renaming only changes meta.json, disk id stays stable).")
        val title: String,
        @LLMDescription("One-line description shown in the document list. Optional for new docs, ignored on revise.")
        val description: String? = null,
        @LLMDescription("Full Markdown body of the document (each revision stores a full snapshot).")
        val content: String,
        @LLMDescription("Existing document id from a list/read result. Leave empty to create a new document.")
        val docId: String? = null,
        @LLMDescription("REQUIRED when revising an existing document (docId provided): one sentence stating WHAT changed and WHY. Every revision must leave a record. Not needed when creating a new doc.")
        val revisionNote: String? = null,
    )

    @Serializable
    private data class WriteDocumentOutput(
        val docId: String,
        val path: String,
        val version: Int,
        val created: Boolean,
    )

    inner class WriteDocumentTool : SimpleTool<WriteDocumentArgs>(
        argsType = typeToken<WriteDocumentArgs>(),
        name = ToolName.WRITE_DOCUMENT.value,
        description = "Write a document into the project doc center. Parameters: category " +
            "(guideline|spec|deliverable|log — 'plans' is a read-only projection of the plan registry " +
            "and is rejected here), title, content (Markdown; fully replaces the previous body), " +
            "docId (empty = create new; non-empty = revise existing, which additionally requires " +
            "revisionNote — a blank note is rejected and nothing is written), description (optional). " +
            "Each revision stores a full snapshot and increments the version. Returns JSON " +
            "{docId, path, version, created}. There is no delete — deletion is a user-only UI action."
    ) {
        override suspend fun execute(args: WriteDocumentArgs): String = doWrite(args)
    }

    private suspend fun doWrite(args: WriteDocumentArgs): String {
        val store = store ?: return "Error: document center storage unavailable (no project data root)."
        val category = args.category.trim().lowercase()
        if (category !in ProjectDocStore.PHYSICAL_CATEGORIES) {
            return if (category == "plans") {
                "Error: 'plans' is not writable here — execution plans live in the plan registry. Use write_plan (and query_plans first)."
            } else {
                "Error: invalid category '${args.category}'. Valid: ${ProjectDocStore.PHYSICAL_CATEGORIES.joinToString(", ")}."
            }
        }
        val title = args.title.trim()
        if (title.isEmpty()) return "Error: write_document requires a non-blank title."
        val body = args.content
        if (body.isEmpty()) return "Error: write_document requires non-empty content."
        val docId = args.docId?.trim().orEmpty()

        return runCatching {
            if (docId.isEmpty()) {
                val meta = store.create(
                    projectId = projectId,
                    category = category,
                    title = title,
                    description = args.description.orEmpty(),
                    content = body,
                )
                Json.encodeToString(WriteDocumentOutput(meta.docId, relativePath(category, meta.docId), meta.currentVersion, true))
            } else {
                val note = args.revisionNote
                if (note.isNullOrBlank()) {
                    return "Error: revising document '$docId' requires a non-blank revisionNote — " +
                        "state WHAT changed and WHY. Nothing was written."
                }
                val meta = store.revise(
                    projectId = projectId,
                    docId = docId,
                    newContent = body,
                    revisionNote = note,
                )
                Json.encodeToString(WriteDocumentOutput(meta.docId, relativePath(category, docId), meta.currentVersion, false))
            }
        }.getOrElse { "Error: write_document failed: ${it.message}" }
    }

    /** 相对路径只含注册目录名 + 分类 + docId，不含宿主绝对路径。 */
    private fun relativePath(category: String, docId: String): String =
        "${MederiPaths.DOC_CENTER_DIR_NAME}/$category/$docId"
}
