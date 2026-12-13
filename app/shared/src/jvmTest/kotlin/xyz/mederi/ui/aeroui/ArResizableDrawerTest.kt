package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 通用可拖拽抽屉容器（ArResizableDrawer）验收测试。
 *
 * 共 6 个 @Test（计数由 scripts/arui_resizable_drawer_acceptance.py st0 采集，期望 6）：
 * 1. drawer_visible_renders_content_when_open —— visible=true 渲染内容；
 * 2. drawer_invisible_hides_content —— visible=false 时内容不存在；
 * 3. drawer_scrim_click_closes —— 点遮罩左上区触发 onClose；
 * 4. drawer_end_side_drag_widens_panel —— END 侧真实手势向左拖手柄变宽（bounds 左缘左移）；
 * 5. drawer_start_side_drag_widens_panel —— START 侧真实手势向右拖手柄变宽（手柄 bounds 右缘右移）；
 * 6. drawer_respects_hosted_width —— hostedWidth=250.dp（minWidth=240.dp）时抽屉宽 ≈ 250dp（±2dp）。
 *
 * 注：测试经真实拖拽手柄（ArDockResizeHandle 的 draggable）以触摸手势 swipe 验收，
 * 与 ArWorkspaceDockTest 既有拖拽断言同一方式，未用键盘降级路径。
 * runComposeUiTest 默认 density=1（dp→px 一比一），bounds 以 px 换算 dp 断言。
 */
@OptIn(ExperimentalTestApi::class)
class ArResizableDrawerTest {

    /** 手柄定位用 testTag（容器回传）；内容以文本节点定位并读其根 bounds。 */
    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.contentBounds(text: String) =
        onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.screenshot(tag: String) {
        val dir = File("build/reports/arui-resizable-drawer").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$tag.png"),
        )
    }

    @Test
    fun drawer_visible_renders_content_when_open() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-visible-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容")
                            }
                        }
                    }
                }
                onNodeWithText("容器内容").assertIsDisplayed()
                runCatching { screenshot("ar-resizable-drawer-visible-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_invisible_hides_content() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-hidden-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = false,
                                onClose = {},
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容")
                            }
                        }
                    }
                }
                onNodeWithText("容器内容").assertDoesNotExist()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_scrim_click_closes() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            var closed = false
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-scrim-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = { closed = true },
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容")
                            }
                        }
                    }
                }
                // 点左上 (20,20)：远离 END 抽屉区，只命中遮罩 clickable。
                onNodeWithTag("ar-resizable-drawer-scrim-preview")
                    .performTouchInput { click(Offset(20f, 20f)) }
                assertTrue(closed, "点击遮罩应触发 onClose")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_end_side_drag_widens_panel() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-end-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                side = ArDrawerSide.END,
                                initialWidth = 300.dp,
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容")
                            }
                        }
                    }
                }
                onNodeWithText("容器内容").assertIsDisplayed()
                val before = contentBounds("容器内容")
                // END 侧：手柄在左缘（CenterStart），向左拖 = 变宽。
                // 断言对象：手柄左缘 bounds（与 ArWorkspaceDockTest 同法）——
                // 宽度增大时手柄左移；「容器内容」文本仅贴抽屉左缘（contentPadding 内），
                // 文本右缘贴着宿主右缘 900 不动（文本宽小于盒宽），不可据此断言。
                val handleBefore = onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .performTouchInput { swipe(center, center - Offset(110f, 0f)) }
                waitForIdle()
                val handleAfter = onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(
                    handleAfter.left < handleBefore.left - 40f,
                    "END 侧向左拖手柄应变宽：手柄左缘 ${handleBefore.left} → ${handleAfter.left}",
                )
                // 抽屉整宽（手柄左缘到宿主右缘 900）应较拖前增大
                assertTrue(
                    (900f - handleAfter.left) > 300f + 40f,
                    "END 侧抽屉宽 ${900f - handleAfter.left} 应大于初始 300+40",
                )
                runCatching { screenshot("ar-resizable-drawer-end-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_start_side_drag_widens_panel() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-start-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                side = ArDrawerSide.START,
                                initialWidth = 300.dp,
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容")
                            }
                        }
                    }
                }
                onNodeWithText("容器内容").assertIsDisplayed()
                // START 侧变宽时左缘与文本位置不变（锚左），以手柄（右缘 CenterEnd）bounds 右移为变宽证据。
                val handleBefore = onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                // START 侧：手柄在右缘（CenterEnd），向右拖 = 变宽，手柄右缘右移。
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .performTouchInput { swipe(center, center + Offset(110f, 0f)) }
                waitForIdle()
                val handleAfter = onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(
                    handleAfter.right > handleBefore.right + 40f,
                    "START 侧向右拖手柄应变宽：手柄右缘 ${handleBefore.right} → ${handleAfter.right}",
                )
                runCatching { screenshot("ar-resizable-drawer-start-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_respects_hosted_width() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-hosted-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                hostedWidth = 250.dp,
                                // 默认派生 minWidth=320 会钳制 250 < min，故显式降 min 验收托管宽通道本身。
                                minWidth = 240.dp,
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                // fillMaxSize 子盒使文本节点测宽退化，文本仍贴左；宽断言用手柄 bounds + 内容右缘推算整盒宽。
                                Text("容器内容")
                            }
                        }
                    }
                }
                onNodeWithText("容器内容").assertIsDisplayed()
                // END 侧整盒右缘贴宿主右缘（900px，density=1）：内容盒宽 = 900 - 手柄左缘。
                val handleBounds = onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot
                val drawerWidthPx = 900f - handleBounds.left
                assertTrue(
                    abs(drawerWidthPx - 250f) <= 2f,
                    "hostedWidth=250.dp 时抽屉宽应 ≈250px（±2），实际 $drawerWidthPx（手柄左缘 ${handleBounds.left}）",
                )
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
