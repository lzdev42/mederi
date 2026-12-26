package xyz.mederi.ui.aeroui

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.components.buildMetaLine
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ArUI 助理气泡 footer 的 skill 显示契约：FOOT-01~04。
 *
 * 观测写独立文件 app/shared/build/ar-skill-footer-observations.json（Gradle Test cwd = app/shared/），
 * 不依赖 test-results XML——并行 gradle 运行会清掉它。同一 JVM 内多 case 累积写，与
 * core 侧 CdnSkillSyncTest / app 侧其它契约测试的观测模式一致。
 */
class ArSkillFooterTest {

    private companion object {
        val json = Json
        val mapSerializer = MapSerializer(String.serializer(), String.serializer())
        val observationFile = File("build/ar-skill-footer-observations.json")

        fun emit(caseId: String, vararg observed: Pair<String, String>) {
            val line = linkedMapOf("case" to caseId) + observed.toMap()
            val merged = runCatching {
                json.decodeFromString(mapSerializer, observationFile.readText()).toMutableMap()
            }.getOrDefault(linkedMapOf())
            val value = observed.firstNotNullOfOrNull { it.second }
            merged[caseId] = value ?: ""
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(mapSerializer, merged), Charsets.UTF_8,
            )
            println(json.encodeToString(mapSerializer, line))
        }
    }

    @Test
    fun foot01EmptySkillsRendersNoSkillSegment() {
        val metaLine = buildMetaLine("供应商", "模型", "10:24", emptyList())

        assertEquals("供应商 · 模型 · 10:24", metaLine)
        assertTrue(listOf("prd-writing", "plan-writing").none { metaLine.contains(it) })
        emit(
            "FOOT-01",
            "hasSkillSegment" to "false",
            "metaLine" to metaLine,
        )
    }

    @Test
    fun foot02SingleSkillAppendsAfterTimestamp() {
        val metaLine = buildMetaLine("供应商", "模型", "10:24", listOf("prd-writing"))

        assertTrue(metaLine.contains("prd-writing"))
        assertTrue(metaLine.indexOf("prd-writing") > metaLine.indexOf("10:24"))
        emit(
            "FOOT-02",
            "hasSkillSegment" to "true",
            "metaLine" to metaLine,
            "skillAfterTimestamp" to "true",
        )
    }

    @Test
    fun foot03LegacyHistoryWithoutSkillsKeepsMetaLineUnchanged() {
        val metaLine = buildMetaLine("供应商", "模型", "10:24", emptyList())

        assertEquals("供应商 · 模型 · 10:24", metaLine)
        emit(
            "FOOT-03",
            "metaLineUnchanged" to "UNCHANGED",
            "metaLine" to metaLine,
        )
    }

    @Test
    fun foot04MultipleSkillsKeepInjectionOrder() {
        val metaLine = buildMetaLine(
            "供应商", "模型", "10:24", listOf("prd-writing", "plan-writing"),
        )

        assertTrue(metaLine.indexOf("prd-writing") < metaLine.indexOf("plan-writing"))
        assertTrue(metaLine.indexOf("plan-writing") > metaLine.indexOf("10:24"))
        emit(
            "FOOT-04",
            "orderPreserved" to "true",
            "metaLine" to metaLine,
        )
    }
}
