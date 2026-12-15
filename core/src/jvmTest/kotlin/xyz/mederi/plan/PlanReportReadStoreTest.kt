package xyz.mederi.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import xyz.mederi.domain.model.AgentMode
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * plan-report-read-store 观测：项目级汇报已读表的容错读 / 幂等写 / 持久化 / 归档可标记。
 *
 * 断言后写入 `core/build/plan-report-read-store-observations.json`（UTF-8、键值全字符串），
 * 供采集器 scripts/plan_report_read_acceptance.py 按固定键采集。
 */
class PlanReportReadStoreTest {

    @Test
    fun `plan report read store observations`() {
        val workRoot = Files.createTempDirectory("plan-report-read-store").toFile()
        try {
            val plansRoot = testProjectPlansRoot(workRoot)
            val store = testPlanStore(workRoot)
            val reportsReadFile = File(plansRoot, "plans-reports-read.json")

            // 全新空目录：读表默认空集。
            val readEmptyDefault = store.readPlanReports().size.toString()

            // 标记后换实例从同一目录读：表确实落盘，不是内存态。
            store.markPlanReportRead("plan_x")
            val freshStore = testPlanStore(workRoot)
            val readMarkPersist = if (freshStore.readPlanReports().contains("plan_x")) "1" else "0"

            // 同一实例连续标记两次：幂等，不产生重复条目。
            store.markPlanReportRead("plan_x")
            val readIdempotent = store.readPlanReports().size.toString()

            // 损坏读表按空表处理且不抛异常。
            reportsReadFile.writeText("{not-json", Charsets.UTF_8)
            val readCorruptTolerated = try {
                "${store.readPlanReports().size},1"
            } catch (ignored: Throwable) {
                "?,0"
            }

            // 归档计划也能标记，且不碰 plan.json 的字节。
            val plan = Plan(
                id = "plan_report_read_archived",
                projectId = "test-proj",
                title = "report read archived plan",
                sessionId = "sess_report_read",
                subtasks = emptyList(),
                createdAt = "2026-12-14T00:00:00Z",
                agentMode = AgentMode.APPROVAL,
            )
            store.save(plan)
            store.archive(plan.id)
            val archivedPlanJson = File(plansRoot, "plans-done/${plan.id}/plan.json")
            val planHashBefore = sha256(archivedPlanJson.readBytes())
            store.markPlanReportRead(plan.id)
            val planHashAfter = sha256(archivedPlanJson.readBytes())
            val readArchivedPlan = if (testPlanStore(workRoot).readPlanReports().contains(plan.id)) "1" else "0"
            val readKeepsPlanFile = if (planHashBefore == planHashAfter) "1" else "0"

            // 守护断言（不入观测）：非法 id 不写表、不进集合。
            val invalidId = "bad id!"
            assertFalse(store.markPlanReportRead(invalidId).contains(invalidId))

            val observations = buildJsonObject {
                put("READ_EMPTY_DEFAULT", JsonPrimitive(readEmptyDefault))
                put("READ_MARK_PERSIST", JsonPrimitive(readMarkPersist))
                put("READ_IDEMPOTENT", JsonPrimitive(readIdempotent))
                put("READ_CORRUPT_TOLERATED", JsonPrimitive(readCorruptTolerated))
                put("READ_ARCHIVED_PLAN", JsonPrimitive(readArchivedPlan))
                put("READ_KEEPS_PLAN_FILE", JsonPrimitive(readKeepsPlanFile))
            }
            File("build/plan-report-read-store-observations.json").apply { parentFile?.mkdirs() }
                .writeText(Json.encodeToString(JsonObject.serializer(), observations), Charsets.UTF_8)

            assertEquals("0", readEmptyDefault)
            assertEquals("1", readMarkPersist)
            assertEquals("1", readIdempotent)
            assertEquals("0,1", readCorruptTolerated)
            assertEquals("1", readArchivedPlan)
            assertEquals("1", readKeepsPlanFile)
        } finally {
            workRoot.deleteRecursively()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
