package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import kotlinx.serialization.Serializable
import xyz.mederi.plan.PlanStore

/**
 * 项目级计划只读查询（跨会话可见性两件套之一）。
 *
 * projectId 由 ToolFactory 从当前会话隐式注入，不暴露给模型；扫描 plans/、plans-done/、
 * plans-voided/ 三个目录，含 COMPLETED/VOIDED 归档。只读、无副作用，不做重复检查——
 * 设计已裁定尾部注入 + 本查询工具足以覆盖写计划前的自查需求。
 */
class QueryPlansTool(
    private val projectId: String,
    private val planStore: PlanStore,
) : SimpleTool<QueryPlansTool.QueryPlansArgs>(
    argsType = typeToken<QueryPlansArgs>(),
    name = ToolName.QUERY_PLANS.value,
    description = "Read-only. List all plans of the current project, including active (PENDING_APPROVAL/APPROVED/IN_PROGRESS), completed and voided. Returns one line per plan: #id | title | status | vN | one-line summary. Call this before writing a new plan to check whether a related plan already exists.",
) {

    @Serializable
    class QueryPlansArgs

    override suspend fun execute(args: QueryPlansArgs): String {
        val plans = planStore.allPlansIncludingArchived().sortedByDescending { it.createdAt }
        if (plans.isEmpty()) return "No plans found for project $projectId."
        return buildString {
            appendLine("Plans for project $projectId (${plans.size}):")
            plans.forEach { plan ->
                appendLine(
                    "#${plan.id} | ${oneLine(plan.title, "(no title)")} | ${plan.status} | " +
                        "v${plan.version} | ${oneLine(plan.summary, "(no summary recorded)")}"
                )
            }
        }.trimEnd()
    }

    private fun oneLine(value: String, fallback: String): String =
        value.replace('\r', ' ').replace('\n', ' ').trim().ifBlank { fallback }
}
