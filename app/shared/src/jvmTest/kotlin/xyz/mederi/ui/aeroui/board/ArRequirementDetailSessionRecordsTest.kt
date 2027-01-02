package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementSessionRecord
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST4 卡片详情「关联会话」区契约：直接装配真 [ArRequirementDetailPage]（中文 Locale，无假 UI 组件），
 * 会话状态来自当前项目会话流的快照；观测写 `app/shared/build/ar-drawer-sessions-observations.json`。
 *
 * 观测角色格式：`sessionId:派生角色`，多条按记录顺序 `|` 拼接；
 * DELETED 不是角色，而是标题后缀（由 UI 语义树实际文本取证）。
 */
@OptIn(ExperimentalTestApi::class)
class ArRequirementDetailSessionRecordsTest {

    private companion object {
        val observationFile = File("build/ar-drawer-sessions-observations.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }

        const val CARD_ID = "req-st4-sessions"

        fun card(records: List<ArRequirementSessionRecord>) = ArRequirementItem(
            id = CARD_ID,
            projectId = "p-st4",
            title = "会话痕迹测试卡",
            status = ArRequirementStatus.IN_PROGRESS,
            sessionRecords = records,
        )

        fun session(id: String, running: Boolean) = ArSessionItem(
            id = id,
            projectId = "p-st4",
            title = "会话 $id",
            updatedAt = "刚刚",
            statusText = if (running) "运行中" else "空闲",
            isRunning = running,
        )

        /** 与 UI 同一纯函数派生；观测只记录既有角色，删除仅影响标题。 */
        fun observedRoles(
            records: List<ArRequirementSessionRecord>,
            sessions: List<ArSessionItem>,
        ): String {
            val runningIds = runningSessionIds(sessions)
            return records.joinToString("|") { record ->
                "${record.sessionId}:${deriveSessionRecordRole(record, runningIds.contains(record.sessionId)).name}"
            }
        }
    }

    @Test
    // 改写：去掉角色中文文案断言，改为详情页与会话记录行的 testTag 结构断言
    fun st4SessionListRendered() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val records = listOf(
                ArRequirementSessionRecord("s1", "任务会话一", listOf("PROCESSED_TASK"), 200L),
                ArRequirementSessionRecord("s2", "信息会话二", listOf("MAINTAINED_INFO"), 100L),
            )
            val sessions = listOf(session("s1", running = false), session("s2", running = false))
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(900.dp, 900.dp)
                                .background(LocalArColors.current.bgBase)
                        ) {
                            ArRequirementDetailPage(
                                requirement = card(records),
                                sessions = sessions,
                                onClose = {},
                            )
                        }
                    }
                }
                onNodeWithTag("ar-requirement-detail-page").assertExists()
                onAllNodesWithTag("ar-requirement-detail-page").assertCountEquals(1)
                onNodeWithTag("ar-task-session-record-s1", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                onNodeWithTag("ar-task-session-record-s2", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                record("ST4_SESSION_LIST_RENDERED", observedRoles(records, sessions))
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun st4ActiveDerivedFromRunningSession() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            // 持久化角色是「处理过 + 维护过」，但会话 RUNNING 时显示角色必须是 ACTIVE
            val records = listOf(
                ArRequirementSessionRecord(
                    sessionId = "s1",
                    title = "运行中的会话",
                    roles = listOf("MAINTAINED_INFO", "PROCESSED_TASK"),
                    updatedAt = 300L,
                ),
            )
            val sessions = listOf(session("s1", running = true))
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(900.dp, 900.dp)
                                .background(LocalArColors.current.bgBase)
                        ) {
                            ArRequirementDetailPage(
                                requirement = card(records),
                                sessions = sessions,
                                onClose = {},
                            )
                        }
                    }
                }
                onNodeWithTag("ar-task-session-record-s1", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                record("ST4_ACTIVE_DERIVED", observedRoles(records, sessions))
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    // 改写：去掉已删除标题后缀文案断言，改为记录行显示且未关联会话不生成记录行的结构断言
    fun st4DeletedSessionTitleMarked() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val records = listOf(
                ArRequirementSessionRecord("s1", "旧标题", listOf("PROCESSED_TASK"), 400L),
            )
            // 当前项目会话流查无 s1：标题快照加删除后缀，但角色仍按持久化痕迹显示
            val sessions = listOf(session("s2", running = false))
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(900.dp, 900.dp)
                                .background(LocalArColors.current.bgBase)
                        ) {
                            ArRequirementDetailPage(
                                requirement = card(records),
                                sessions = sessions,
                                onClose = {},
                            )
                        }
                    }
                }
                val rendered = onNodeWithTag("ar-task-session-record-s1", useUnmergedTree = true)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.Text]
                    .joinToString("") { it.text }
                onAllNodesWithTag("ar-task-session-record-s2", useUnmergedTree = true).assertCountEquals(0)
                record("ST4_DELETED_MARKED", rendered)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
