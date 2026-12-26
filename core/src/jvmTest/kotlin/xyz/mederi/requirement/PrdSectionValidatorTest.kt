package xyz.mederi.requirement

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.runBlocking
import xyz.mederi.api.exception.MederiValidationException
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementRevision
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.store.RequirementStore
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * PRD 五章校验：纯函数多值判别力 + 真实 RequirementManager 拒绝/放行路径。
 *
 * 临时 home / 诊断目录（照 ArRealHostTestSupport：不落真实 home），真 Manager + 内存 Store，
 * 从 add/update 入口直调并原样打印真实异常消息。
 */
class PrdSectionValidatorTest {

    private lateinit var root: File
    private var previousHome: String? = null
    private var previousLogDirectory: File? = null
    private lateinit var store: PrdCardStore
    private lateinit var manager: RequirementManager

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("prd-section-validator-").toFile()
        previousHome = System.getProperty("user.home")
        System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
        previousLogDirectory = DebugLog.logDirectory
        DebugLog.logDirectory = File(root, "debug")
        store = PrdCardStore()
        manager = RequirementManager(store, MutableSharedFlow(extraBufferCapacity = 32), clock = { 1_700_000_000_000L })
    }

    @AfterTest
    fun tearDown() {
        DebugLog.logDirectory = previousLogDirectory
        if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome!!)
        root.deleteRecursively()
    }

    // ==================== 纯函数：多值判别力 ====================

    @Test
    fun `null blank and plain text miss all five sections`() {
        val all = PrdSectionValidator.REQUIRED_SECTIONS
        assertEquals(all, PrdSectionValidator.missingSections(null))
        assertEquals(all, PrdSectionValidator.missingSections(""))
        assertEquals(all, PrdSectionValidator.missingSections("   \n\t  "))
        assertEquals(all, PrdSectionValidator.missingSections("问题定义 范围边界 需求与场景 规则模型 验收标准（无标题行）"))
        println("PRD_ALL_MISSING=${PrdSectionValidator.missingSections(null)}")
    }

    @Test
    fun `all five level one headings pass`() {
        assertTrue(PrdSectionValidator.missingSections(allHeadings("#")).isEmpty())
    }

    @Test
    fun `fourth level headings are equivalent to first level`() {
        assertTrue(PrdSectionValidator.missingSections(allHeadings("####")).isEmpty())
    }

    @Test
    fun `all third level headings pass`() {
        assertTrue(PrdSectionValidator.missingSections(allHeadings("###")).isEmpty())
    }

    @Test
    fun `missing one section returns exactly that one`() {
        val detail = allHeadings("##").lines().filterNot { it == "## 验收标准" }.joinToString("\n")
        assertEquals(listOf("验收标准"), PrdSectionValidator.missingSections(detail))
        println("PRD_MISSING_ONE=${PrdSectionValidator.missingSections(detail)}")
    }

    @Test
    fun `multiple missing sections return exactly the missing set in canonical order`() {
        val detail = "## 问题定义\n## 规则模型"
        assertEquals(
            listOf("范围边界", "需求与场景", "验收标准"),
            PrdSectionValidator.missingSections(detail),
        )
        println("PRD_MISSING_THREE=${PrdSectionValidator.missingSections(detail)}")
    }

    @Test
    fun `aliased and seventh level headings do not count`() {
        val aliased = "## 问题定义（草案）\n## 范围边界\n## 需求与场景\n## 规则模型\n## 验收标准"
        assertEquals(listOf("问题定义"), PrdSectionValidator.missingSections(aliased))

        val levelSeven = "####### 问题定义\n## 范围边界\n## 需求与场景\n## 规则模型\n## 验收标准"
        assertEquals(listOf("问题定义"), PrdSectionValidator.missingSections(levelSeven))
        println("PRD_ALIAS_MISSING=${PrdSectionValidator.missingSections(aliased)}")
    }

    @Test
    fun `heading text is trimmed before exact match`() {
        // `^` 锚定行首：标题标记前不得有缩进；标记后空白与标题文本尾随空白都 trim。
        val detail = "##    问题定义   \n## 范围边界\n## 需求与场景\n## 规则模型\n## 验收标准"
        assertTrue(PrdSectionValidator.missingSections(detail).isEmpty())
        assertEquals(
            listOf("问题定义"),
            PrdSectionValidator.missingSections("  ## 问题定义\n## 范围边界\n## 需求与场景\n## 规则模型\n## 验收标准"),
        )
    }

    // ==================== 真实 Manager API：拒绝与放行 ====================

    @Test
    fun `GATE05 add rejects requirement missing chapters and prints raw message`() = runBlocking {
        val failure = assertFailsWith<MederiValidationException> {
            manager.create(PROJECT, RequirementType.REQUIREMENT, "缺章需求", "s", "只有正文没有章节", RequirementStatus.BACKLOG, "")
        }
        println("GATE05_RAW_MESSAGE=${failure.message}")
        record("GATE-05", failure.message.orEmpty())
        assertEquals(
            "PRD 章节不完整，缺少：问题定义、范围边界、需求与场景、规则模型、验收标准。加载 prd-writing 技能后按规范补写。",
            failure.message,
        )
        assertEquals(0, store.items.size, "拒绝路径零落库")
    }

    @Test
    fun `GATE06 add allows requirement with all five chapters`() = runBlocking {
        val card = manager.create(PROJECT, RequirementType.REQUIREMENT, "完整需求", "s", fullDetail(), RequirementStatus.BACKLOG, "")
        assertNotNull(store.get(card.id))
        assertEquals(fullDetail(), store.get(card.id)?.detail)
        println("GATE06_ACCEPTED=${card.id}")
        record("GATE-06", "NO_THROW")
    }

    @Test
    fun `GATE07 bug card is exempt from PRD chapters`() = runBlocking {
        val card = manager.create(PROJECT, RequirementType.BUG, "登录报错", "复现步骤", "点登录按钮 500", RequirementStatus.BACKLOG, "")
        assertNotNull(store.get(card.id))
        println("GATE07_BUG_ACCEPTED=${card.id}")
        record("GATE-07", "NO_THROW")
    }

    @Test
    fun `update rejects detail regressing to missing chapters without any write`() = runBlocking {
        val card = manager.create(PROJECT, RequirementType.REQUIREMENT, "完整需求", "s", fullDetail(), RequirementStatus.BACKLOG, "")
        val revisionsBefore = store.revisionList(card.id).size
        val failure = assertFailsWith<MederiValidationException> {
            manager.update(card.copy(detail = "## 问题定义"), "把五章砍成一章", "")
        }
        println("UPDATE_REJECT_RAW_MESSAGE=${failure.message}")
        assertEquals(fullDetail(), store.get(card.id)?.detail, "拒绝后 detail 不得变更")
        assertEquals(revisionsBefore, store.revisionList(card.id).size, "拒绝后不得落修订行")
    }

    @Test
    fun `title only and status only updates skip PRD validation`() = runBlocking {
        val card = manager.create(PROJECT, RequirementType.REQUIREMENT, "完整需求", "s", fullDetail(), RequirementStatus.BACKLOG, "")
        val renamed = manager.update(card.copy(title = "改名不碰 detail"), "只改标题", "")
        assertEquals("改名不碰 detail", renamed.title)
        val advanced = manager.updateStatus(card.id, RequirementStatus.IN_PROGRESS, "只推状态", "")
        assertEquals(RequirementStatus.IN_PROGRESS, advanced.status)
        println("TITLE_STATUS_SKIP=ok")
    }

    @Test
    fun `blank detail on add misses all five with guidance`() = runBlocking {
        val failure = assertFailsWith<MederiValidationException> {
            manager.create(PROJECT, RequirementType.REQUIREMENT, "空 detail", "s", "", RequirementStatus.BACKLOG, "")
        }
        println("BLANK_DETAIL_RAW_MESSAGE=${failure.message}")
        assertTrue(failure.message!!.contains("加载 prd-writing 技能后按规范补写"))
        assertEquals(0, store.items.size)
    }

    private fun allHeadings(level: String) =
        PrdSectionValidator.REQUIRED_SECTIONS.joinToString("\n") { "$level $it" }

    private fun fullDetail() = allHeadings("##")

    private companion object {
        const val PROJECT = "prd-proj"
        private val json = Json
        private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        private val observationFile = File("build/prd-section-observations.json")

        /** 观测写独立文件（不依赖 test-results XML——会被并行测试运行清掉）。 */
        fun record(caseId: String, observed: String) {
            val merged = runCatching {
                json.decodeFromString(mapSerializer, observationFile.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf<String, String>())
            merged[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
        }
    }

    /** 内存 Store（与仓库其它 Manager 测试同契约），只服务真实 Manager API 调用。 */
    private class PrdCardStore : RequirementStore {
        val items = linkedMapOf<String, Requirement>()
        private val revisions = linkedMapOf<String, MutableList<RequirementRevision>>()

        override suspend fun listByProject(projectId: String) =
            items.values.filter { it.projectId == projectId }.sortedByDescending { it.updatedAt }
        override suspend fun listDone(projectId: String, page: Int, pageSize: Int) =
            listByProject(projectId).filter { it.status == RequirementStatus.DONE }
                .drop((page - 1) * pageSize).take(pageSize)
        override suspend fun get(id: String) = items[id]
        override suspend fun insert(requirement: Requirement) { items[requirement.id] = requirement }
        override suspend fun update(requirement: Requirement) { items[requirement.id] = requirement }
        override suspend fun delete(id: String) { items.remove(id); revisions.remove(id) }
        override suspend fun deleteByProject(projectId: String) {
            items.keys.filter { items.getValue(it).projectId == projectId }
                .forEach { id -> items.remove(id); revisions.remove(id) }
        }
        override suspend fun insertRevision(requirementId: String, revision: RequirementRevision) {
            revisions.getOrPut(requirementId) { mutableListOf() }.add(revision)
        }
        override suspend fun listRevisions(requirementId: String) = revisions[requirementId]?.toList() ?: emptyList()
        fun revisionList(id: String) = revisions[id]?.toList() ?: emptyList()
    }
}
