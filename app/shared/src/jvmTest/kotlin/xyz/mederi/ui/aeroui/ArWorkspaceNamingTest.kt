package xyz.mederi.ui.aeroui

import xyz.mederi.ui.aeroui.workspace.defaultWorkspaceName
import xyz.mederi.ui.aeroui.workspace.directoryBasename
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 桌面端新建工作区的默认命名纯函数验证：
 * 取所选目录的末级目录名；重名时依次 `目录名 (1)`、`目录名 (2)` …（括号前带空格）。
 */
class ArWorkspaceNamingTest {

    @Test
    fun basenameTakesLastPathSegment() {
        assertEquals("demo", directoryBasename("/Users/liuzhe/Projects/demo"))
        // 末尾分隔符不影响结果
        assertEquals("demo", directoryBasename("/Users/liuzhe/Projects/demo/"))
        // Windows 反斜杠分隔
        assertEquals("demo", directoryBasename("C:\\Users\\liuzhe\\demo"))
        // 根路径回落为去空白后的原串，保证非空
        assertEquals("/", directoryBasename("/"))
    }

    @Test
    fun defaultNameIsDirectoryNameWhenFree() {
        assertEquals(
            "demo",
            defaultWorkspaceName("/Users/liuzhe/Projects/demo", listOf("other", "work"))
        )
    }

    @Test
    fun defaultNameAppendsSpaceParenthesizedSequenceOnConflict() {
        val existing = listOf("demo", "demo (1)")
        // 跳过已占用的 demo 与 demo (1)，取 demo (2)
        assertEquals(
            "demo (2)",
            defaultWorkspaceName("/Users/liuzhe/Projects/demo", existing)
        )
        // 只有 demo 占用时取 demo (1)
        assertEquals(
            "demo (1)",
            defaultWorkspaceName("/Users/liuzhe/Projects/demo", listOf("demo"))
        )
    }
}
