package xyz.mederi.prompt

import xyz.mederi.debug.DebugLog
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore

/**
 * 跨会话可见性：项目内非终态计划的动态提示词段。
 *
 * 每 turn 从磁盘重读（不缓存），故新会话/新 worktree 也能看到别处写下的活跃计划；
 * 纯内存模式（无项目数据根）返回空串，动态段照常跳过。
 */
object ActivePlansSuffix {

    private val ACTIVE_STATUSES = setOf(
        PlanStatus.PENDING_APPROVAL,
        PlanStatus.APPROVED,
        PlanStatus.IN_PROGRESS,
    )

    fun forProject(planStore: PlanStore?): String {
        if (planStore == null) return ""
        val plans = runCatching { planStore.allPlans() }
            .onFailure { e ->
                DebugLog.error("ActivePlansSuffix", "读取项目活跃计划失败（不阻塞 turn）: ${e.message}", e)
            }
            .getOrDefault(emptyList())
            .filter { it.status in ACTIVE_STATUSES }
            .sortedByDescending { it.createdAt }
        return SystemPrompts.activePlansSuffix(plans.map(::formatLine))
    }

    private fun formatLine(plan: Plan): String =
        "${oneLine(plan.title, "(no title)")} (#${plan.id}) | ${plan.status} | " +
            oneLine(plan.summary, "(no summary recorded)")

    private fun oneLine(value: String, fallback: String): String =
        value.replace('\r', ' ').replace('\n', ' ').trim().ifBlank { fallback }
}
