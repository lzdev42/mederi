package xyz.mederi.ui.aeroui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.core.contract.models.RequirementItemDto
import xyz.mederi.core.contract.models.RequirementRevisionDto
import xyz.mederi.core.contract.models.RequirementSummaryDto
import xyz.mederi.core.contract.models.UpdateRequirementInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [ArCoreRepository] 看板域（D06）投影单测：验证 DTO ↔ [ArRequirementItem] 映射
 * （type/status 枚举名 ↔ 枚举、修订记录映射、观察流概要不带修订）、入参映射（枚举 → 枚举名 + revisionNote 透传）、
 * 以及失败不吞（error 传播）。AiCore 侧复用 [MockAiCore] 按需覆写 7 个看板契约方法。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArCoreRepositoryKanbanTest {

    private val t0 = 1_700_000_000_000L

    private fun summary(
        id: String,
        title: String,
        type: String = "REQUIREMENT",
        status: String = "BACKLOG",
        createdAt: Long = t0,
        updatedAt: Long = t0,
    ) = RequirementSummaryDto(
        id = id,
        projectId = "ws",
        type = type,
        title = title,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun item(
        id: String,
        title: String,
        type: String = "BUG",
        status: String = "IN_PROGRESS",
        summary: String = "一行摘要",
        detail: String = "长文详情",
        revisions: List<RequirementRevisionDto> = emptyList(),
    ) = RequirementItemDto(
        id = id,
        projectId = "ws",
        type = type,
        title = title,
        summary = summary,
        detail = detail,
        status = status,
        createdAt = t0,
        updatedAt = t0 + 1000,
        revisions = revisions,
    )

    // ─────────────────────────── 观察流：DTO → ArRequirementItem ───────────────────────────

    @Test
    fun observeRequirementsProjectsTypeStatusAndDropsRevisions() = runTest {
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override fun observeProjectRequirements(projectId: String): Flow<List<RequirementSummaryDto>> =
                flow {
                    assertEquals("ws", projectId)
                    emit(
                        listOf(
                            summary("r1", "需求甲", type = "REQUIREMENT", status = "BACKLOG"),
                            summary("r2", "缺陷乙", type = "BUG", status = "IN_REVIEW"),
                        )
                    )
                }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        val items = repository.observeRequirements("ws").first()
        assertEquals(listOf("r1", "r2"), items.map { it.id })
        assertEquals(ArRequirementType.REQUIREMENT, items[0].type)
        assertEquals(ArRequirementStatus.BACKLOG, items[0].status)
        assertEquals(ArRequirementType.BUG, items[1].type)
        assertEquals(ArRequirementStatus.IN_REVIEW, items[1].status)
        // 观察流是概要：不携带修订记录（也不含长文 detail / summary）
        assertTrue(items.all { it.revisions.isEmpty() }, "观察流概要不携带修订记录")
    }

    // ─────────────────────────── 详情：DTO → ArRequirementItem（含修订记录映射） ───────────────────────────

    @Test
    fun getRequirementDetailMapsRevisionsAndLongText() = runTest {
        val revisions = listOf(
            RequirementRevisionDto("r1", "创建条目：需求甲", t0, listOf("title")),
            RequirementRevisionDto("r1", "补充验收口径", t0 + 60_000, listOf("summary", "detail")),
        )
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> {
                assertEquals("r1", requirementId)
                return Result.success(item("r1", "需求甲", type = "REQUIREMENT", status = "IN_PROGRESS", revisions = revisions))
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        val loaded = repository.getRequirementDetail("r1").getOrThrow()
        assertEquals("需求甲", loaded.title)
        assertEquals("一行摘要", loaded.summary, "详情携带长文摘要")
        assertEquals("长文详情", loaded.detail, "详情携带长文 detail")
        assertEquals(ArRequirementStatus.IN_PROGRESS, loaded.status)
        assertEquals(2, loaded.revisions.size)
        assertEquals(listOf("创建条目：需求甲", "补充验收口径"), loaded.revisions.map { it.revisionNote })
        assertEquals(listOf(listOf("title"), listOf("summary", "detail")), loaded.revisions.map { it.changedFields })
    }

    // ─────────────────────────── 新建：ArRequirementItem → AddRequirementInput ───────────────────────────

    @Test
    fun addRequirementMapsEnumsToNames() = runTest {
        var captured: AddRequirementInput? = null
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun addRequirement(projectId: String, input: AddRequirementInput): Result<RequirementItemDto> {
                assertEquals("ws", projectId)
                captured = input
                return Result.success(item(input.title, input.title, type = input.type, status = input.status))
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        val created = repository.addRequirement(
            workspaceId = "ws",
            title = "新缺陷",
            summary = "白屏",
            detail = "冷启动白屏",
            status = ArRequirementStatus.IN_PROGRESS,
            type = ArRequirementType.BUG,
        ).getOrThrow()

        val input = captured!!
        assertEquals("BUG", input.type, "类型枚举 → 枚举名")
        assertEquals("IN_PROGRESS", input.status, "状态枚举 → 枚举名")
        assertEquals("新缺陷", input.title)
        assertEquals("白屏", input.summary)
        assertEquals(ArRequirementType.BUG, created.type, "返回值 DTO → ArRequirementItem 反向映射")
    }

    // ─────────────────────────── 更新：ArRequirementItem + revisionNote → UpdateRequirementInput ───────────────────────────

    @Test
    fun updateRequirementPassesFullFieldsAndRevisionNote() = runTest {
        var id: String? = null
        var capturedInput: UpdateRequirementInput? = null
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun updateRequirement(requirementId: String, input: UpdateRequirementInput): Result<Unit> {
                id = requirementId
                capturedInput = input
                return Result.success(Unit)
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())
        val requirement = ArRequirementItem(
            id = "r9",
            projectId = "ws",
            type = ArRequirementType.REQUIREMENT,
            title = "标题",
            summary = "摘要",
            detail = "详情",
            status = ArRequirementStatus.IN_PROGRESS,
            createdAt = t0,
            updatedAt = t0,
            createdAtLabel = "",
            updatedAtLabel = "",
        )

        val result = repository.updateRequirement(requirement, "补充验收口径")
        assertTrue(result.isSuccess)
        assertEquals("r9", id)
        val sent = capturedInput!!
        assertEquals("REQUIREMENT", sent.type)
        assertEquals("IN_PROGRESS", sent.status)
        assertEquals("标题", sent.title)
        assertEquals("摘要", sent.summary)
        assertEquals("详情", sent.detail)
        assertEquals("补充验收口径", sent.revisionNote, "revisionNote 透传（必填门禁）")
    }

    // ─────────────────────────── 状态迁移：枚举 → 枚举名 + revisionNote ───────────────────────────

    @Test
    fun updateRequirementStatusMapsEnumToNameAndNote() = runTest {
        var captured: Triple<String, String, String>? = null
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun updateRequirementStatus(
                requirementId: String,
                newStatus: String,
                revisionNote: String,
            ): Result<Unit> {
                captured = Triple(requirementId, newStatus, revisionNote)
                return Result.success(Unit)
            }
        }
        val repository = ArCoreRepository(core, FakePreferences())

        repository.updateRequirementStatus("r7", ArRequirementStatus.DONE, "验收通过").getOrThrow()
        assertEquals(Triple("r7", "DONE", "验收通过"), captured)
    }

    // ─────────────────────────── 删除 + 失败不吞 ───────────────────────────

    @Test
    fun deleteRequirementPassesThroughAndErrorsAreNotSwallowed() = runTest {
        var deletedId: String? = null
        val core = object : AiCore by MockAiCore(UnconfinedTestDispatcher(testScheduler)) {
            override suspend fun deleteRequirement(requirementId: String): Result<Unit> {
                deletedId = requirementId
                return Result.success(Unit)
            }

            override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> =
                Result.failure(IllegalStateException("detail boom"))
        }
        val repository = ArCoreRepository(core, FakePreferences())

        repository.deleteRequirement("r3").getOrThrow()
        assertEquals("r3", deletedId)

        // 详情失败：error 透传（不吞、不伪装成功）
        val failure = repository.getRequirementDetail("nope")
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IllegalStateException)
    }
}

/** 设备级偏好测试替身（主题 / 语言 / 减弱动效 / 上次项目）。 */
private class FakePreferences : ArAppPreferencesSource {
    override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
    override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
    override val reducedMotion: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
    private val _lastProjectId = MutableStateFlow<String?>(null)
    override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
    override suspend fun setTheme(theme: ArThemeMode) {}
    override suspend fun setLanguage(language: String) {}
    override suspend fun setReducedMotion(enabled: Boolean) {}
    override suspend fun setLastProjectId(projectId: String?) {
        _lastProjectId.value = projectId
    }
}
