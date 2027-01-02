package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.components.ArWorkspaceModal
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import androidx.compose.ui.test.onAllNodesWithTag

/**
 * 工作区弹窗「新建工作区」原生目录选择流程（桌面端）：
 * 点击即调目录选择框；选中后预填目录与默认名称（目录名 / 重名去重 `目录名 (n)`），确认才创建；取消不出表单。
 */
@OptIn(ExperimentalTestApi::class)
class ArWorkspaceModalPickerTest {

    private val workspaces = listOf(
        ArWorkspaceItem(id = "w1", name = "demo", path = "/Users/t/demo"),
        ArWorkspaceItem(id = "w2", name = "demo (1)", path = "/Users/t/demo1"),
    )

    private fun ComposeUiTest.setModal(
        pickDirectory: suspend (String) -> String?,
        onCreateWorkspace: (String, String) -> Unit = { _, _ -> },
    ) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArWorkspaceModal(
                    isOpen = true,
                    workspaces = workspaces,
                    currentWorkspaceId = "w1",
                    onSelectWorkspace = {},
                    onClose = {},
                    onCreateWorkspace = onCreateWorkspace,
                    pickDirectory = pickDirectory,
                )
            }
        }
    }

    @Test
    // 改写：去掉按钮文案与预填文案断言，改为输入 tag 结构、目录选择次数与创建结果断言
    fun desktopPickPrefillsDirectoryNameAndDedupedNameThenCreates() = runComposeUiTest {
        var pickerCalls = 0
        var created: Pair<String, String>? = null
        setModal(
            pickDirectory = { pickerCalls++; "/Users/t/other/demo" },
            onCreateWorkspace = { name, dir -> created = name to dir },
        )

        newWorkspaceButton().performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag("ar-workspace-name-input").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, pickerCalls)
        // 目录与名称都按选中目录预填；已有 demo 与 demo (1)，默认名跳过占用取 demo (2)
        onNodeWithTag("ar-workspace-dir-input").assertExists()
        onNodeWithTag("ar-workspace-name-input").assertExists()

        submitCreateButton().performClick()
        waitUntil(timeoutMillis = 5_000) { created != null }
        assertEquals("demo (2)" to "/Users/t/other/demo", created)
    }

    @Test
    // 改写：去掉按钮与表单文案断言，改为取消选择后无输入 tag 结构与目录选择次数断言
    fun desktopPickCancelShowsNoCreateForm() = runComposeUiTest {
        var pickerCalls = 0
        setModal(pickDirectory = { pickerCalls++; null })

        newWorkspaceButton().performClick()
        waitUntil(timeoutMillis = 5_000) { pickerCalls == 1 }
        waitForIdle()
        // 取消选择：不出现创建表单，也不预填任何内容
        onAllNodesWithTag("ar-workspace-name-input").assertCountEquals(0)
        onAllNodesWithTag("ar-workspace-dir-input").assertCountEquals(0)
    }

    private val anyText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    private val clickableText = hasClickAction() and anyText

    private fun ComposeUiTest.newWorkspaceButton(): SemanticsNodeInteraction =
        onNode(SemanticsMatcher("newWorkspaceButton") { node ->
            val children = node.parent?.children ?: return@SemanticsMatcher false
            val idx = children.indexOfFirst { it.id == node.id }
            clickableText.matches(node) && node.children.isEmpty() &&
                children.drop(idx + 1).any { clickableText.matches(it) && it.children.isNotEmpty() }
        })

    private fun ComposeUiTest.submitCreateButton(): SemanticsNodeInteraction =
        onNode(SemanticsMatcher("submitCreateButton") { node ->
            val children = node.parent?.children ?: return@SemanticsMatcher false
            val idx = children.indexOfFirst { it.id == node.id }
            clickableText.matches(node) && node.children.isEmpty() &&
                idx > 0 && clickableText.matches(children[idx - 1]) && children[idx - 1].children.isEmpty()
        })
}
