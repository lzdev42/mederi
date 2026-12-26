package xyz.mederi.ui.aeroui.board

import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.interaction.ArInteractionKey

/**
 * 项目中心第四栏仪表盘的纯派生快照（只读，无 IO / 无依赖注入，可直接单测）。
 *
 * 「待你处理」回答「现在需要你做什么」：[pendingActions] 由失败 / 受阻 / 待验收卡、待批准计划、
 * 挂起提问三类真值投影，每项携带点击直达目标；「执行中」为非终态且非待批的计划。
 * 本文件永不读系统时钟，也不伪造数据——没有真值就是空列表，由 UI 给诚实空态。
 */

/** 待处理项种类决定行文案与直达目标（UI 按 kind 选 i18n 串）。 */
enum class ArProjectCenterActionKind {
    PLAN_APPROVAL,
    ASK_QUESTION,
    FAILED,
    BLOCKED,
    IN_REVIEW,
}

/** 点击直达目标：计划详情 / 需求详情 / 提问所在会话。 */
sealed interface ArProjectCenterActionTarget {
    data class Plan(val planId: String) : ArProjectCenterActionTarget
    data class Requirement(val requirementId: String) : ArProjectCenterActionTarget
    data class Question(val conversationId: String, val requestId: String) : ArProjectCenterActionTarget
}

data class ArProjectCenterAction(
    val id: String,
    val title: String,
    val kind: ArProjectCenterActionKind,
    val target: ArProjectCenterActionTarget,
)

/** 一条挂起提问（ask_user pending）的 UI 投影：key 定位会话，title 取首个提问 prompt。 */
data class ArProjectCenterPendingQuestion(
    val key: ArInteractionKey,
    val title: String,
)

data class ArProjectCenterDashboard(
    val pendingActions: List<ArProjectCenterAction>,
    val activePlans: List<ProjectPlanItem>,
)

private val TERMINAL_PLAN_STATUSES = setOf("COMPLETED", "VOIDED")
private const val PLAN_STATUS_PENDING_APPROVAL = "PENDING_APPROVAL"

/**
 * 从当前 uiState 切片纯派生仪表盘数据。
 *
 * - requirements：FAILED / BLOCKED / IN_REVIEW 卡进「待你处理」，点击直达需求详情；
 * - projectPlans：PENDING_APPROVAL 进「待你处理」（打开计划详情），其余非终态进「执行中」；
 * - pendingQuestions：会话里未答复的 ask_user 进「待你处理」（回到提问所在会话）。
 */
fun computeProjectCenterDashboard(
    requirements: List<ArRequirementItem>,
    projectPlans: List<ProjectPlanItem>,
    pendingQuestions: List<ArProjectCenterPendingQuestion> = emptyList(),
): ArProjectCenterDashboard {
    val requirementActions = requirements.mapNotNull { requirement ->
        val kind = when (requirement.status) {
            ArRequirementStatus.FAILED -> ArProjectCenterActionKind.FAILED
            ArRequirementStatus.BLOCKED -> ArProjectCenterActionKind.BLOCKED
            ArRequirementStatus.IN_REVIEW -> ArProjectCenterActionKind.IN_REVIEW
            else -> return@mapNotNull null
        }
        ArProjectCenterAction(
            id = "req-${requirement.id}",
            title = requirement.title,
            kind = kind,
            target = ArProjectCenterActionTarget.Requirement(requirement.id),
        )
    }
    val planActions = projectPlans
        .filter { it.status.equals(PLAN_STATUS_PENDING_APPROVAL, ignoreCase = true) }
        .map { plan ->
            ArProjectCenterAction(
                id = "plan-${plan.id}",
                title = plan.title,
                kind = ArProjectCenterActionKind.PLAN_APPROVAL,
                target = ArProjectCenterActionTarget.Plan(plan.id),
            )
        }
    val questionActions = pendingQuestions.map { question ->
        ArProjectCenterAction(
            id = "ask-${question.key.requestId}",
            title = question.title,
            kind = ArProjectCenterActionKind.ASK_QUESTION,
            target = ArProjectCenterActionTarget.Question(
                conversationId = question.key.conversationId,
                requestId = question.key.requestId,
            ),
        )
    }
    val activePlans = projectPlans.filter { plan ->
        val status = plan.status.uppercase()
        status != PLAN_STATUS_PENDING_APPROVAL && status !in TERMINAL_PLAN_STATUSES
    }
    return ArProjectCenterDashboard(
        pendingActions = requirementActions + planActions + questionActions,
        activePlans = activePlans,
    )
}
