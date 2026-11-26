package xyz.mederi.ui.aeroui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Aero UI 全局通用尺寸与人体工学常量定义（静态单例）
 *
 * 集中管理内容宽度、面板尺寸、输入框比例、圆角、内边距等核心视觉 Token。
 * 页面与组件统一引用此处常量，修改一处即可全局联动生效。
 */
object ArDimens {
    // -------------------------------------------------------------
    // 1. 内容区最大宽度 (Content Max Widths)
    // -------------------------------------------------------------
    /** 首页居中内容区（输入框/卡片区）最大宽度（人体工学黄金跨度，避免宽屏无限拉伸） */
    val ContentMaxWidth: Dp = 780.dp

    /** 工作台中间对话流（消息气泡与底部输入框）最大宽度（对齐最佳阅读行宽） */
    val ChatMaxWidth: Dp = 780.dp

    /** 需求看板大屏内容区最大宽度 */
    val BoardMaxWidth: Dp = 1440.dp

    /** 模态弹窗（如项目选择浮层）最大宽度 */
    val ModalMaxWidth: Dp = 640.dp

    // -------------------------------------------------------------
    // 2. 栏与侧面板宽度 (Pane & Drawer Widths)
    // -------------------------------------------------------------
    /** macOS 系统原生标题栏占用高度（透明通顶时预留给系统红黄绿按钮的安全高度） */
    val MacTitleBarInset: Dp = 28.dp

    /** 全局顶栏高度 */
    val TopBarHeight: Dp = 56.dp

    /** 左侧项目导航面板宽度 (Project Pane) */
    val ProjectPaneWidth: Dp = 280.dp

    /** 右侧会话概览手风琴面板宽度 (Session Overview) */
    val SessionOverviewWidth: Dp = 300.dp

    /** 文档详情抽屉宽度 (Doc Drawer) */
    val DocDrawerWidth: Dp = 460.dp

    /** 需求任务详情抽屉宽度 (Task Drawer) */
    val TaskDrawerWidth: Dp = 400.dp

    /** 需求看板单列泳道最小宽度 */
    val BoardColumnMinWidth: Dp = 240.dp

    // -------------------------------------------------------------
    // 3. 输入框人体工学规格 (Composer Dimensions)
    // -------------------------------------------------------------
    /** 首页中央大输入框默认初始高度（原 124dp 的三分之二） */
    val ComposerHomeMinHeight: Dp = 82.dp

    /** 工作台底部输入框默认初始高度（原 84dp 的三分之二） */
    val ComposerChatMinHeight: Dp = 56.dp

    /** 单行/双行文本输入区的基准起始高度（供动态向上自适应撑开） */
    val ComposerInputMinHeight: Dp = 36.dp

    /** 伴随对话/侧栏小型输入框默认初始高度 */
    val ComposerCompactMinHeight: Dp = 52.dp

    /** 输入框随多行内容自适应展开的最大高度上限 */
    val ComposerMaxHeight: Dp = 200.dp

    // -------------------------------------------------------------
    // 4. 圆角规范 (Corner Radii)
    // -------------------------------------------------------------
    /** 极小圆角（状态点、标签微标等） */
    val RadiusXs: Dp = 4.dp

    /** 小圆角（药丸胶囊、徽标 Chip、筛选条等） */
    val RadiusSm: Dp = 8.dp

    /** 中圆角（常规按钮、列表项、输入微槽等） */
    val RadiusMd: Dp = 10.dp

    /** 大圆角（卡片 Card、下拉菜单 Dropdown 等） */
    val RadiusLg: Dp = 14.dp

    /** 超大圆角（Composer 输入框、大面板等） */
    val RadiusXl: Dp = 20.dp

    /** 弹窗圆角（模态弹窗 Modal、浮层等） */
    val RadiusModal: Dp = 22.dp

    // -------------------------------------------------------------
    // 5. 间距与内边距 (Spacings)
    // -------------------------------------------------------------
    val SpacingXs: Dp = 4.dp
    val SpacingSm: Dp = 8.dp
    val SpacingMd: Dp = 12.dp
    val SpacingLg: Dp = 16.dp
    val SpacingXl: Dp = 20.dp
    val SpacingXxl: Dp = 24.dp
    val SpacingSection: Dp = 36.dp

    // -------------------------------------------------------------
    // 6. 边框与分割线 (Borders & Dividers)
    // -------------------------------------------------------------
    val BorderThin: Dp = 1.dp
    val BorderStrong: Dp = 1.5.dp
}
