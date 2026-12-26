package xyz.mederi.core.contract

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.ui.aeroui.withArRealHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST2 DTO 契约：真 [MederiAiCore] 写卡（真会话 s1 改卡片）→ getRequirement detail
 * 返回的 [xyz.mederi.core.contract.models.RequirementItemDto] 必须带会话痕迹。
 *
 * 装配照 [xyz.mederi.ui.aeroui.ArRealHostTestSupport]：临时 user.home / configDir / workingDirectory；
 * 观测写 app/shared/build/kanban-dto-records-observations.json。
 */
class KanbanDtoRecordsContractTest {

    private companion object {
        const val CASE_ID = "ST2_DTO_HAS_RECORDS"
        val observationFile = File("build/kanban-dto-records-observations.json")
        val json = Json { prettyPrint = true }

        fun record(observed: String) {
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(
                    MapSerializer(String.serializer(), String.serializer()),
                    mapOf(CASE_ID to observed),
                ),
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun detailCarriesSessionRecords() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("DtoRecords")
            val sessionId = host.createConversation(projectId)
            val created = host.core.addRequirement(
                projectId,
                AddRequirementInput(
                    type = "REQUIREMENT",
                    title = "原始卡",
                    summary = "摘要",
                    // REQUIREMENT 卡走 PRD 五章门禁，夹具须齐备五章。
                    detail = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具",
                    status = "BACKLOG",
                ),
            ).getOrThrow()

            // 真 core 的看板 Manager（经真 AiCore 私有字段取得同一实例）：按真会话 id 改卡片。
            // 契约 addRequirement 固定 sessionId=""（无人会话上下文），造痕迹必须走带会话的 core 写路径。
            val mederiField = MederiAiCore::class.java.getDeclaredField("mederi").apply { isAccessible = true }
            val manager = (mederiField.get(host.core) as Mederi).kanban
                ?: error("真 core 看板 Manager 不可用")
            val existing = manager.getDetail(created.id) ?: error("刚创建的卡读不到")
            manager.update(existing.copy(title = "s1 改后"), "s1 改标题", sessionId)

            val detail = host.core.getRequirementDetail(created.id).getOrThrow()
            val sessionRecord = detail.sessionRecords.singleOrNull { it.sessionId == sessionId }
            assertTrue(
                sessionRecord != null,
                "detail must carry sessionRecords for session $sessionId, got: ${detail.sessionRecords}",
            )
            assertEquals("s1 改后", detail.title)
            assertTrue(
                sessionRecord?.roles?.contains("MAINTAINED_INFO") == true,
                "roles must include MAINTAINED_INFO, got: ${sessionRecord?.roles}",
            )
            record("1")
        }
    }
}
