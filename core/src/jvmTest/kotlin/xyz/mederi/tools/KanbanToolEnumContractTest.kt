package xyz.mederi.tools

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.store.RequirementStore
import java.io.File

/**
 * ST2 契约：真 [KanbanTools.KanbanTool] 的 status 必填 / 非法拒绝 / NONE 合法。
 *
 * 装配照 [KanbanToolsTest]：内存 RequirementStore + 真 RequirementManager；
 * 三个 case 的观测写 core/build/kanban-tool-enum-observations.json（键值全字符串）。
 */
class KanbanToolEnumContractTest {

    companion object {
        private const val REQUIRES_STATUS = "ST2_ADD_REQUIRES_STATUS"
        private const val BAD_STATUS = "ST2_TOOL_REJECTS_BAD_STATUS"
        private const val NONE_ACCEPTED = "ST2_NONE_ACCEPTED"
        private const val VOIDED_TOOL_ENUM = "voided-kanban-tool-enum"

        private val observationFile = File("build/kanban-tool-enum-observations.json")

        init {
            observationFile.delete()
        }

        private fun record(caseId: String, observed: String) =
            KanbanVoidedObservations.record(caseId, observed)
    }

    private val store = EnumContractRequirementStore()
    private val manager = RequirementManager(store, MutableSharedFlow(extraBufferCapacity = 64))
    private val tools = KanbanTools("proj-kanban-enum", manager)

    private fun call(args: KanbanTools.KanbanToolArgs): String =
        runBlocking { tools.KanbanTool().execute(args) }

    @Test
    fun addWithoutStatusIsRejected() {
        val out = call(KanbanTools.KanbanToolArgs(operation = "add", title = "缺状态卡"))
        assertTrue("add without status must return an error, got: $out", out.startsWith("Error"))
        // 工具面错误提示的枚举集合必须与 core 的 RequirementStatus 一致，含 NONE 与 VOIDED。
        val valid = out.substringAfter("Valid values: ").substringBefore(".").split(", ").toSet()
        assertEquals("tool enum must match core enum", RequirementStatus.entries.map { it.name }.toSet(), valid)
        assertTrue("error must list all eight enums including NONE and VOIDED, got: $out", setOf("NONE", "VOIDED").all { it in valid })
        assertEquals("rejected add must not create a card", 0, store.all().size)
        record(REQUIRES_STATUS, "1")
        record(VOIDED_TOOL_ENUM, "1")
    }

    @Test
    fun addWithInvalidStatusIsRejected() {
        val out = call(
            KanbanTools.KanbanToolArgs(operation = "add", title = "非法状态卡", status = "马上做"),
        )
        assertTrue("invalid status must return an error, got: $out", out.startsWith("Error"))
        assertEquals("rejected add must not create a card", 0, store.all().size)
        record(BAD_STATUS, "1")
    }

    @Test
    fun addWithNoneStatusSucceeds() {
        val out = call(
            KanbanTools.KanbanToolArgs(
                operation = "add", title = "无状态卡", status = "NONE",
                detail = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具",
            ),
        )
        assertTrue("NONE must be accepted, got: $out", !out.startsWith("Error"))
        val id = Json.parseToJsonElement(out).jsonObject["id"]!!.jsonPrimitive.content
        assertEquals(RequirementStatus.NONE, runBlocking { store.get(id) }?.status)
        record(NONE_ACCEPTED, RequirementStatus.NONE.name)
    }
}

/** 多个契约测试类共享观测文件：按 caseId 合并写入，避免相互覆盖。 */
internal object KanbanVoidedObservations {
    private val file = File("build/kanban-tool-enum-observations.json")
    private val json = Json { prettyPrint = true }
    private val data = linkedMapOf<String, String>()

    fun record(caseId: String, observed: String) {
        if (file.exists()) {
            json.parseToJsonElement(file.readText()).jsonObject.forEach { (key, value) ->
                if (key !in data) data[key] = value.jsonPrimitive.content
            }
        }
        data[caseId] = observed
        file.apply { parentFile?.mkdirs() }.writeText(
            json.encodeToString(MapSerializer(String.serializer(), String.serializer()), data.toMap()),
            Charsets.UTF_8,
        )
    }
}

/** 最小内存 Store（与 KanbanToolsTest 的 fake 同契约），仅供真 Manager 读写。 */
private class EnumContractRequirementStore : RequirementStore {
    private val items = linkedMapOf<String, Requirement>()
    private val revisions = linkedMapOf<String, MutableList<RequirementRevision>>()

    fun all(): List<Requirement> = items.values.toList()

    override suspend fun listByProject(projectId: String): List<Requirement> =
        items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }

    override suspend fun listDone(projectId: String, page: Int, pageSize: Int): List<Requirement> {
        require(page >= 1 && pageSize >= 1)
        return listByProject(projectId).filter { it.status == RequirementStatus.DONE }
            .drop((page - 1) * pageSize).take(pageSize)
    }

    override suspend fun get(id: String): Requirement? = items[id]

    override suspend fun insert(requirement: Requirement) {
        items[requirement.id] = requirement
    }

    override suspend fun update(requirement: Requirement) {
        items[requirement.id] = requirement
    }

    override suspend fun delete(id: String) {
        items.remove(id)
        revisions.remove(id)
    }

    override suspend fun deleteByProject(projectId: String) {
        items.keys.filter { items.getValue(it).projectId == projectId }.forEach {
            items.remove(it)
            revisions.remove(it)
        }
    }

    override suspend fun insertRevision(requirementId: String, revision: RequirementRevision) {
        revisions.getOrPut(requirementId) { mutableListOf() }.add(revision)
    }

    override suspend fun listRevisions(requirementId: String): List<RequirementRevision> =
        revisions[requirementId]?.toList() ?: emptyList()
}
