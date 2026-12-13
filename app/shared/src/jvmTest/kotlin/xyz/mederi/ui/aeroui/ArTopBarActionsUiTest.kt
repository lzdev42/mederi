package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.components.ArSessionDropdownPopup
import xyz.mederi.ui.aeroui.components.ArItemActionKind
import xyz.mederi.ui.aeroui.components.ArItemActionModals
import xyz.mederi.ui.aeroui.components.ArWorkspaceDropdownPopup
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 顶栏项目/会话下拉行 ⋮ 入口验收：
 * - 每行末尾都有更多操作入口，菜单顺序为「删除 → 改名」；
 * - 删除弹二次确认，取消不删、确认回传目标 ID；
 * - 已选中行不再渲染对号图标；
 * - 改名草稿 trim 后非空才提交。
 */
@OptIn(ExperimentalTestApi::class)
class ArTopBarActionsUiTest {

    @Test
    fun `workspace dropdown row exposes ordered actions and confirms deletion`() = withChineseLocale {
        var deletedId: String? = null
        var renamed: Pair<String, String>? = null
        val workspaceOpen = mutableStateOf(true)
        val pending = mutableStateOf<Pair<ArWorkspaceItem, ArItemActionKind>?>(null)
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                ArTheme(mode = ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase),
                    ) {
                        ArWorkspaceDropdownPopup(
                            isOpen = workspaceOpen.value,
                            workspaces = listOf(
                                ArWorkspaceItem(id = "ws-1", name = "Alpha", path = "/tmp/alpha"),
                                ArWorkspaceItem(id = "ws-2", name = "Beta", path = "/tmp/beta"),
                            ),
                            currentWorkspaceId = "ws-1",
                            onSelectWorkspace = {},
                            onActionRequest = { ws, kind -> pending.value = ws to kind },
                            onClose = { workspaceOpen.value = false },
                        )
                        val target = pending.value?.first
                        ArItemActionModals(
                            action = pending.value?.second,
                            currentName = target?.name.orEmpty(),
                            deleteTitle = "删除项目",
                            deleteMessage = target?.let { "确定删除项目「${it.name}」吗？" }.orEmpty(),
                            renameTitle = "重命名",
                            onDelete = { target?.let { deletedId = it.id } },
                            onRename = { name -> target?.let { renamed = it.id to name } },
                            onClose = { pending.value = null },
                        )
                    }
                }
            }
            // 选中态靠颜色/字重区分：行尾不再有对号图标
            assertEquals(0, onAllNodesWithContentDescription("当前选择").fetchSemanticsNodes().size)
            assertEquals(2, onAllNodesWithContentDescription("更多操作").fetchSemanticsNodes().size)

            onAllNodesWithContentDescription("更多操作")[0].performClick()
            val deleteTop = onNodeWithText("删除").fetchSemanticsNode().boundsInRoot.top
            val renameTop = onNodeWithText("改名").fetchSemanticsNode().boundsInRoot.top
            assertTrue(deleteTop < renameTop, "菜单顺序必须是删除 → 改名")

            onNodeWithText("删除").performClick()
            onNodeWithText("删除项目").assertExists()
            onNodeWithText("确定删除项目「Alpha」吗？", substring = true).assertExists()
            onNodeWithText("取消").performClick()
            assertEquals(null, deletedId, "取消不应删除")
            onNodeWithText("删除项目").assertDoesNotExist()

            // 改名：trim 后提交，空名不提交
            runOnIdle { workspaceOpen.value = true }
            onAllNodesWithContentDescription("更多操作")[0].performClick()
            onNodeWithText("改名").performClick()
            onNodeWithTag("ar-rename-input").performTextReplacement("   ")
            onNodeWithText("完成").assertIsNotEnabled()
            onNodeWithTag("ar-rename-input").performTextReplacement("  New Alpha  ")
            onNodeWithText("完成").performClick()
            assertEquals("ws-1" to "New Alpha", renamed)

            // 二次确认后确认删除才回传 ID
            runOnIdle { workspaceOpen.value = true }
            onAllNodesWithContentDescription("更多操作")[0].performClick()
            onNodeWithText("删除").performClick()
            onAllNodesWithText("删除")[1].performClick()
            assertEquals("ws-1", deletedId)
        }
    }

    @Test
    fun `session dropdown row exposes ordered actions and confirms deletion`() = withChineseLocale {
        var deletedId: String? = null
        var renamed: Pair<String, String>? = null
        val sessionOpen = mutableStateOf(true)
        val pending = mutableStateOf<Pair<ArSessionItem, ArItemActionKind>?>(null)
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                ArTheme(mode = ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase),
                    ) {
                        ArSessionDropdownPopup(
                            isOpen = sessionOpen.value,
                            sessions = listOf(
                                ArSessionItem(
                                    id = "s-1",
                                    projectId = "ws-1",
                                    title = "会话 A",
                                    updatedAt = "刚刚",
                                ),
                                ArSessionItem(
                                    id = "s-2",
                                    projectId = "ws-1",
                                    title = "会话 B",
                                    updatedAt = "刚刚",
                                ),
                            ),
                            currentSessionId = "s-1",
                            onSelectSession = {},
                            onNewSession = {},
                            onActionRequest = { s, kind -> pending.value = s to kind },
                            onClose = { sessionOpen.value = false },
                        )
                        val target = pending.value?.first
                        ArItemActionModals(
                            action = pending.value?.second,
                            currentName = target?.title.orEmpty(),
                            deleteTitle = "删除会话",
                            deleteMessage = target?.let { "确定删除会话「${it.title}」吗？" }.orEmpty(),
                            renameTitle = "重命名会话",
                            onDelete = { target?.let { deletedId = it.id } },
                            onRename = { title -> target?.let { renamed = it.id to title } },
                            onClose = { pending.value = null },
                        )
                    }
                }
            }
            assertEquals(0, onAllNodesWithContentDescription("当前选择").fetchSemanticsNodes().size)
            assertEquals(2, onAllNodesWithContentDescription("更多操作").fetchSemanticsNodes().size)

            onAllNodesWithContentDescription("更多操作")[0].performClick()
            val deleteTop = onNodeWithText("删除").fetchSemanticsNode().boundsInRoot.top
            val renameTop = onNodeWithText("改名").fetchSemanticsNode().boundsInRoot.top
            assertTrue(deleteTop < renameTop, "菜单顺序必须是删除 → 改名")

            onNodeWithText("删除").performClick()
            onNodeWithText("删除会话").assertExists()
            onNodeWithText("确定删除会话「会话 A」吗？", substring = true).assertExists()
            onAllNodesWithText("删除")[1].performClick()
            assertEquals("s-1", deletedId)

            runOnIdle { sessionOpen.value = true }
            onAllNodesWithContentDescription("更多操作")[0].performClick()
            onNodeWithText("改名").performClick()
            onNodeWithTag("ar-rename-input").performTextReplacement("会话 A2")
            onNodeWithText("完成").performClick()
            assertEquals("s-1" to "会话 A2", renamed)
        }
    }

    /** 菜单与删除确认的实际渲染截图，供交付验收查看。 */
    @Test
    fun `workspace action menu and delete confirmation render`() = withChineseLocale {
        val pending = mutableStateOf<Pair<ArWorkspaceItem, ArItemActionKind>?>(null)
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                ArTheme(mode = ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase),
                    ) {
                        ArWorkspaceDropdownPopup(
                            isOpen = true,
                            workspaces = listOf(
                                ArWorkspaceItem(id = "ws-1", name = "Alpha", path = "/tmp/alpha"),
                                ArWorkspaceItem(id = "ws-2", name = "Beta", path = "/tmp/beta"),
                            ),
                            currentWorkspaceId = "ws-1",
                            onSelectWorkspace = {},
                            onActionRequest = { ws, kind -> pending.value = ws to kind },
                            onClose = {},
                        )
                        val target = pending.value?.first
                        ArItemActionModals(
                            action = pending.value?.second,
                            currentName = target?.name.orEmpty(),
                            deleteTitle = "删除项目",
                            deleteMessage = target?.let { "确定删除项目「${it.name}」吗？" }.orEmpty(),
                            renameTitle = "重命名",
                            onDelete = {},
                            onRename = {},
                            onClose = { pending.value = null },
                        )
                    }
                }
            }
            val outputDir = File("build/reports/arui-item-actions").apply { mkdirs() }
            onAllNodesWithContentDescription("更多操作")[0].performClick()
            // 下拉弹层是独立 Compose 根窗口，onRoot() 会命中多根；按真实节点抓渲染结果
            ImageIO.write(
                onNodeWithText("删除").captureToImage().toAwtImage(),
                "PNG",
                File(outputDir, "workspace-actions-menu-delete.png"),
            )
            onNodeWithText("删除").performClick()
            ImageIO.write(
                onNodeWithText("删除项目").captureToImage().toAwtImage(),
                "PNG",
                File(outputDir, "workspace-delete-confirm-title.png"),
            )
        }
    }

    private inline fun withChineseLocale(block: () -> Unit) {
        val locale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(locale)
        }
    }
}
