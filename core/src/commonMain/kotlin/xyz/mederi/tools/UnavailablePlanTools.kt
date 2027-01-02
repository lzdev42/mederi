package xyz.mederi.tools

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.agents.core.tools.ToolBase
import ai.koog.serialization.typeToken
import xyz.mederi.plan.PLAN_STORAGE_UNAVAILABLE_MESSAGE

/**
 * 纯内存模式（planStore == null）下的计划工具替身：保留工具名与参数 schema，
 * 调用只返回统一错误结果，不创建计划、不写盘、不假成功。
 */
internal fun unavailablePlanToolMap(): Map<ToolName, () -> ToolBase<*, *>> = mapOf(
    ToolName.WRITE_PLAN to { UnavailableWritePlanTool() },
    ToolName.GENERATE_SPEC to { UnavailableGenerateSpecTool() },
    ToolName.WRITE_LOG to { UnavailableWriteLogTool() },
    ToolName.CONVERGE_PLAN to { UnavailableConvergePlanTool() },
    ToolName.VOID_PLAN to { UnavailableVoidPlanTool() },
)

internal fun unavailableVerifyToolMap(): Map<ToolName, () -> ToolBase<*, *>> = mapOf(
    ToolName.VERIFY_SUBTASK to { UnavailableVerifySubtaskTool() },
)

private fun planUnavailableError(): String = "Error: $PLAN_STORAGE_UNAVAILABLE_MESSAGE"

private const val UNAVAILABLE_DESCRIPTION =
    "Plan persistence is not available in this run mode (no project data root); calling this tool returns an error."

private class UnavailableWritePlanTool : SimpleTool<PlanTools.WritePlanArgs>(
    argsType = typeToken<PlanTools.WritePlanArgs>(),
    name = ToolName.WRITE_PLAN.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: PlanTools.WritePlanArgs): String = planUnavailableError()
}

private class UnavailableGenerateSpecTool : SimpleTool<PlanTools.GenerateSpecArgs>(
    argsType = typeToken<PlanTools.GenerateSpecArgs>(),
    name = ToolName.GENERATE_SPEC.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: PlanTools.GenerateSpecArgs): String = planUnavailableError()
}

private class UnavailableWriteLogTool : SimpleTool<PlanTools.WriteLogArgs>(
    argsType = typeToken<PlanTools.WriteLogArgs>(),
    name = ToolName.WRITE_LOG.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: PlanTools.WriteLogArgs): String = planUnavailableError()
}

private class UnavailableConvergePlanTool : SimpleTool<PlanTools.ConvergePlanArgs>(
    argsType = typeToken<PlanTools.ConvergePlanArgs>(),
    name = ToolName.CONVERGE_PLAN.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: PlanTools.ConvergePlanArgs): String = planUnavailableError()
}

private class UnavailableVoidPlanTool : SimpleTool<PlanTools.VoidPlanArgs>(
    argsType = typeToken<PlanTools.VoidPlanArgs>(),
    name = ToolName.VOID_PLAN.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: PlanTools.VoidPlanArgs): String = planUnavailableError()
}

private class UnavailableVerifySubtaskTool : SimpleTool<VerifyTools.VerifySubtaskArgs>(
    argsType = typeToken<VerifyTools.VerifySubtaskArgs>(),
    name = ToolName.VERIFY_SUBTASK.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: VerifyTools.VerifySubtaskArgs): String = planUnavailableError()
}

/** 只读计划查询在内存模式同样报统一诚实错误，绝不返回空列表冒充"项目没有计划"。 */
internal class UnavailableQueryPlansTool : SimpleTool<QueryPlansTool.QueryPlansArgs>(
    argsType = typeToken<QueryPlansTool.QueryPlansArgs>(),
    name = ToolName.QUERY_PLANS.value,
    description = UNAVAILABLE_DESCRIPTION,
) {
    override suspend fun execute(args: QueryPlansTool.QueryPlansArgs): String = planUnavailableError()
}
