package xyz.mederi.plan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * VerificationSpec 序列化往返单测：
 * - 旧 JSON 形态（verification 为纯 String）能正确加载
 * - 新 JSON 形态（verification 为 Object）各字段正确
 * - encode → decode 往返一致
 */
class VerificationSpecSerializerTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `legacy string format deserializes to VerificationSpec with command only`() {
        // 旧格式：verification 是纯字符串
        val serialized = json.encodeToString(VerificationSpec.serializer(), VerificationSpec(command = "pytest -x"))
        // 直接用 JsonPrimitive 模拟旧形态
        val legacyJson = JsonPrimitive("pytest -x").toString()
        val result = json.decodeFromString<VerificationSpec>(legacyJson)
        assertEquals("pytest -x", result.command)
        assertNull(result.cwd)
        assertNull(result.timeoutSeconds)
    }

    @Test
    fun `new object format deserializes all fields`() {
        val objJson = """{"command":"pytest","cwd":"sub","timeoutSeconds":30}"""
        val result = json.decodeFromString<VerificationSpec>(objJson)
        assertEquals("pytest", result.command)
        assertEquals("sub", result.cwd)
        assertEquals(30, result.timeoutSeconds)
    }

    @Test
    fun `new object format with only command deserializes`() {
        val objJson = """{"command":"echo hello"}"""
        val result = json.decodeFromString<VerificationSpec>(objJson)
        assertEquals("echo hello", result.command)
        assertNull(result.cwd)
        assertNull(result.timeoutSeconds)
    }

    @Test
    fun `round-trip encode then decode preserves all fields`() {
        val original = VerificationSpec(command = "gradle test", cwd = "/tmp/project", timeoutSeconds = 120)
        val encoded = json.encodeToString(VerificationSpec.serializer(), original)
        val decoded = json.decodeFromString<VerificationSpec>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `round-trip with command only`() {
        val original = VerificationSpec(command = "ls -la")
        val encoded = json.encodeToString(VerificationSpec.serializer(), original)
        val decoded = json.decodeFromString<VerificationSpec>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `legacy Subtask JSON with string verification loads correctly`() {
        // 模拟旧版持久化的 Subtask JSON（verification 为纯字符串）
        val legacySubtaskJson = """
            {"index":0,"name":"t","planDetail":"d","verification":"pytest -x"}
        """.trimIndent()
        val subtask = json.decodeFromString<Subtask>(legacySubtaskJson)
        assertEquals("pytest -x", subtask.verification?.command)
        assertNull(subtask.verification?.cwd)
        assertNull(subtask.verification?.timeoutSeconds)
    }

    @Test
    fun `new Subtask JSON with object verification loads correctly`() {
        val newSubtaskJson = """
            {"index":1,"name":"build","planDetail":"d","verification":{"command":"gradle build","cwd":"sub","timeoutSeconds":60}}
        """.trimIndent()
        val subtask = json.decodeFromString<Subtask>(newSubtaskJson)
        assertEquals("gradle build", subtask.verification?.command)
        assertEquals("sub", subtask.verification?.cwd)
        assertEquals(60, subtask.verification?.timeoutSeconds)
    }

    @Test
    fun `Subtask round-trip with VerificationSpec preserves all fields`() {
        val original = Subtask(
            index = 0,
            name = "test-task",
            planDetail = "run tests",
            verification = VerificationSpec(command = "pytest", cwd = "/tmp", timeoutSeconds = 30),
            executorTouchedFiles = listOf("a.kt", "b.kt"),
            executorProgress = "done"
        )
        val encoded = json.encodeToString(Subtask.serializer(), original)
        val decoded = json.decodeFromString<Subtask>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `old plan fields are ignored and new I O contract fields load`() {
        // 旧 plan.json 含已删除字段（wire 投影 acceptanceCases / acceptanceFiles / overallAcceptance），归档渲染仍可加载。
        val legacy = """
            {"index":0,"name":"old","planDetail":"d","verification":"echo ok",
             "acceptanceCases":[{"id":"V-1","expected":"1"}],"acceptanceFiles":{"a.sh":"digest"},"overallAcceptance":true}
        """.trimIndent()
        val old = json.decodeFromString<Subtask>(legacy)
        assertEquals("echo ok", old.verification?.command)
        assertTrue(old.cases.isEmpty())

        val modern = """
            {"index":1,"name":"new","planDetail":"d",
             "cases":[{"id":"V-2","kind":"DERIVED","input":"i","observationSource":"o",
                       "expected":{"type":"Exact","value":"42"},"detects":"d"}],
             "check":{"command":"collector.sh","timeoutSeconds":30}}
        """.trimIndent()
        val loaded = json.decodeFromString<Subtask>(modern)
        assertEquals("V-2", loaded.cases.single().id)
        assertEquals("42", (loaded.cases.single().expected as Expected.Exact).value)
        assertEquals("collector.sh", loaded.check?.command)
        assertEquals(30, loaded.check?.timeoutSeconds)
        assertNull(loaded.verification)
    }
}
