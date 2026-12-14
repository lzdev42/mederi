package xyz.mederi.ui.aeroui.board

import androidx.compose.ui.graphics.Color
import xyz.mederi.ui.aeroui.ArRequirementSessionRecord
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.theme.ArColors

/**
 * 卡片「关联会话」条目的**显示角色**（不是持久化字段）。
 *
 * 只有三种：正在处理 / 处理过任务 / 维护过信息。会话被删除不是角色，而是标题后缀。
 * 「正在处理」完全由当前项目会话流的 RUNNING 状态实时派生，绝不写回 sessionRecords。
 */
enum class ArSessionRecordRole {
    ACTIVE,
    PROCESSED_TASK,
    MAINTAINED_INFO,
}

/**
 * 显示角色唯一派生入口。
 *
 * 优先级：会话 RUNNING（正在处理） > 记录含 PROCESSED_TASK（处理过任务） >
 * 仅 MAINTAINED_INFO（维护过信息）。会话不存在时 [running] = false，按持久化角色显示。
 */
fun deriveSessionRecordRole(record: ArRequirementSessionRecord, running: Boolean): ArSessionRecordRole =
    when {
        running -> ArSessionRecordRole.ACTIVE
        record.roles.any { it.equals("PROCESSED_TASK", ignoreCase = true) } -> ArSessionRecordRole.PROCESSED_TASK
        else -> ArSessionRecordRole.MAINTAINED_INFO
    }

/** 当前项目会话流中正在运行（RUNNING / Working）的会话 ID；实时派生，不落库。 */
fun runningSessionIds(sessions: List<ArSessionItem>): Set<String> =
    sessions.filter { it.isRunning }.mapTo(LinkedHashSet()) { it.id }

/** 当前项目会话流中仍存在的会话 ID；查不到的痕迹才标「已删除」。 */
fun existingSessionIds(sessions: List<ArSessionItem>): Set<String> =
    sessions.mapTo(LinkedHashSet()) { it.id }

/** 标题快照 + 删除后缀的纯拼装；[deletedSuffix] 由 i18n 资源传入，测试与 UI 同源。 */
fun sessionRecordTitle(
    record: ArRequirementSessionRecord,
    sessionExists: Boolean,
    deletedSuffix: String,
): String = if (sessionExists) record.title else record.title + deletedSuffix

/** 痕迹按最近操作时间从新到旧展示（不修改上游数据，只做只读排序）。 */
fun sortedSessionRecords(records: List<ArRequirementSessionRecord>): List<ArRequirementSessionRecord> =
    records.sortedByDescending { it.updatedAt }

/** 图例色点与列表条目共用一份配色；改色只改这里，杜绝图例与实际着色漂移。 */
data class ArSessionRecordPalette(val marker: Color, val background: Color)

/** 显示角色 → 主题色：蓝=正在处理、橙=处理过任务、中性灰=维护过信息。 */
fun ArSessionRecordRole.palette(colors: ArColors): ArSessionRecordPalette = when (this) {
    ArSessionRecordRole.ACTIVE -> ArSessionRecordPalette(colors.blue, colors.blueTint)
    ArSessionRecordRole.PROCESSED_TASK -> ArSessionRecordPalette(colors.amber, colors.amberTint)
    ArSessionRecordRole.MAINTAINED_INFO -> ArSessionRecordPalette(colors.textMuted, colors.bgSubtle)
}
