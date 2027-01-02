package xyz.mederi.ui.aeroui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Aero UI 全局通用尺寸与人体工学常量定义（静态单例）
 *
 * 集中管理内容宽度、面板尺寸、输入框比例、圆角、内边距等核心视觉 Token。
 * 页面与组件统一引用此处常量，修改一处即可全局联动生效。
 */
object ArDimens {
    /** 滚动跟随贴底判定容差：firstVisibleItemScrollOffset ≤ 此像素值视为已贴底（reverseLayout 下 index 0 = 底部） */
    const val BottomFollowTolerancePx: Int = 12

    // -------------------------------------------------------------
    // 1. 内容区最大宽度 (Content Max Widths)
    // -------------------------------------------------------------
    /** 首页居中内容区（输入框/卡片区）最大宽度（人体工学黄金跨度，避免宽屏无限拉伸） */
    val ContentMaxWidth: Dp = 780.dp

    /**
     * 工作台中间对话流（消息气泡与底部输入框）最大宽度。
     * 文字列 768dp（Claude 对话列 `--transcript-width` 48rem = 768px，Codex 线程列同为 48rem）
     * + 两侧各 20dp 留白（[SpacingXl]）= 808dp。
     */
    val ChatMaxWidth: Dp = 808.dp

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

    /** 左侧项目导航面板宽度 (Project Pane)；360dp：会话标题 + 时间能放下且有余量（288 太窄，标题被截） */
    val ProjectPaneWidth: Dp = 360.dp

    /** 右侧会话概览手风琴面板宽度 (Session Overview) */
    val SessionOverviewWidth: Dp = 336.dp

    /** 文档详情抽屉宽度 (Doc Drawer) */
    val DocDrawerWidth: Dp = 460.dp

    /** 需求任务详情抽屉宽度 (Task Drawer) */
    val TaskDrawerWidth: Dp = 400.dp

    /** 需求看板单列泳道最小宽度 */
    val BoardColumnMinWidth: Dp = 240.dp

    /** 需求看板单列泳道固定宽度（横向滚动布局；伴聊面板已移除，列宽取原 236dp 的 1.5 倍填满宽屏，小屏横向滚动） */
    val BoardColumnWidth: Dp = 354.dp

    /** 需求看板第四栏（项目知识库 + 仪表盘）固定宽度；三列泳道宽度不受影响。 */
    val BoardSidePaneWidth: Dp = 300.dp

    /**
     * 显示看板第四栏所需的最小容器宽度。
     * 推导：3 × BoardColumnWidth(354) + 2 × 12（泳道间距）+ 12（第四栏间距）
     *       + BoardSidePaneWidth(300) + 2 × 20（页面 padding）= 1438dp，
     * 再留约 42dp 给左右栏/边框预留 → 取整 1480dp。窄于此值仅显示三列并横向滚动。
     */
    val BoardSidePaneMinContainerWidth: Dp = 1480.dp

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
    val RadiusMd: Dp = 9.dp

    /** 大圆角（卡片 Card、下拉菜单 Dropdown 等） */
    val RadiusLg: Dp = 14.dp

    /** 超大圆角（Composer 输入框、大面板等） */
    val RadiusXl: Dp = 16.dp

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

/**
 * 右面板拖拽宽度量化：目标宽度按 [step] 网格取整并 clamp 到 [min]/[max]（max 优先于 min）。
 *
 * 拖拽每帧 delta 通常小于一个步进，量化到网格后大部分帧宽度零变化（零写入零重排），
 * 只在跨步进时变化一次，消除拖拽期间的每帧重排开销。
 * 退化区间（min > max）时 [max] 优先，直接返回 [max]，避免 [Dp.coerceIn] 抛异常。
 */
fun quantizeDockWidth(currentWidth: Dp, delta: Dp, min: Dp, max: Dp, step: Dp = 4.dp): Dp {
    if (min > max) return max
    val target = (currentWidth + delta).value
    val steps = (target / step.value).roundToInt()
    return (steps * step.value).dp.coerceIn(min, max)
}

/**
 * 拖拽期宽度推进：严格 1:1 跟随指针（只做边界钳制，**不量化**）。
 *
 * 量化若在拖拽期逐帧做，小于一个步进的 delta 会被丢弃（或跨步时一次跳多格），
 * 拖得越久手柄/边缘与指针偏离越大——用户感知就是「不跟手、飘逸」。
 * 规则：拖动期用本函数推进原始宽度，松手时才 [quantizeDockWidth] 一次并落库。
 */
fun advanceDragWidth(currentWidth: Dp, delta: Dp, min: Dp, max: Dp): Dp {
    if (min > max) return max
    return (currentWidth + delta).coerceIn(min, max)
}
