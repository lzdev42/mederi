package xyz.mederi.ui.aeroui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import xyz.emuci.syntax.theme.LocalCodeTheme

/**
 * Aero UI 主题模式三档：
 * - LIGHT：清透纸感与柔和漫反射 (body[data-theme="light"])
 * - DARK：默认暗色鼠尾草绿，低反射深灰与冷雾磨砂 (body[data-theme="dark"])
 * - BLACK：纯黑（面向 OLED 屏幕与极致省电）(body[data-theme="black"])
 */
enum class ArThemeMode(val isDark: Boolean) {
    LIGHT(isDark = false),
    DARK(isDark = true),
    BLACK(isDark = true)
}

/**
 * Aero UI 专属配色 Token 表
 * 严格对应 HTML 原型设计规范中的色彩体系
 */
@Immutable
data class ArColors(
    // 基础背景体系
    val bgBase: Color,
    val bgSurface: Color,
    val bgSurfaceStrong: Color,
    val bgPanel: Color,
    val bgInput: Color,
    val bgSubtle: Color,
    val bgHover: Color,

    // 边框体系
    val borderSubtle: Color,
    val borderStrong: Color,

    // 文字阶梯
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,

    // 核心强调色（鼠尾草绿）
    val accent: Color,
    val accentStrong: Color,
    val accentSolid: Color,
    val accentTint: Color,

    // 语义辅助色及其柔和浅色背景 (Tint)
    val purple: Color,
    val purpleTint: Color,
    val amber: Color,
    val amberTint: Color,
    val blue: Color,
    val blueTint: Color,
    val red: Color,
    val redTint: Color,

    // 氛围漫反射与微波背景
    val glow1: Color,
    val glow2: Color,
    val wave1: Color,
    val wave2: Color,

    // 药丸分段控件 (Segment Control)
    val segmentTrack: Color,
    val segmentPill: Color,

    // 状态指示色
    val dotIdle: Color,
    /**
     * 「待处理」语义色（看板三列/概览进度条的待处理段共用）。
     * 与 [dotIdle] 分开：dotIdle 是「空闲/无活动」的弱化点（会话列表、顶栏模式点），
     * 待处理是进度里的一段实色，必须过非文字图形 3:1 对比度，不能再借用 textMuted。
     */
    val dotTodo: Color,
    val dotWorking: Color,
    val dotReview: Color,
    val dotDone: Color,
    val dotError: Color,
    val activeDot: Color,

    // 内置引导终端视窗配色
    val terminal: ArTerminalColors,

    val isDark: Boolean,

    // Diff 行级语义色（直接复用于阅读器风格 Diff）
    val diffAddedBg: Color = if (isDark) Color(0x4D22C55E) else Color(0xFFDCFCE7),
    val diffRemovedBg: Color = if (isDark) Color(0x4DEF4444) else Color(0xFFFEE2E2),
    val diffAddedText: Color = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D),
    val diffRemovedText: Color = if (isDark) Color(0xFFF87171) else Color(0xFFB91C1C),

    /**
     * 代码语法色压制系数：0 = 原样使用语法主题色；>0 = 每个语法色向代码块底色混合的比例。
     * 深色模式里语法高亮自带的亮色（OneDark 的黄/绿比正文还亮）压到与正文同一亮度区间。
     */
    val codeTokenDim: Float = 0f,

    // 前景对比与遮罩语义色
    val onAccent: Color = Color.White,
    val scrim: Color = Color.Black.copy(alpha = 0.55f),
    val scrimLight: Color = Color.Black.copy(alpha = 0.34f),
    val panelHairline: Color = if (isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.065f),
    val bannerIconBg: Color = if (isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.7f),

    // 兼容历史别名（便于已有组件无缝迁移）
    val bg: Color = bgBase,
    val surface: Color = bgSurface,
    val paper: Color = bgSurfaceStrong,
    val raised: Color = bgSurfaceStrong,
    val panel: Color = bgPanel,
    val hover: Color = bgHover,
    val soft: Color = bgSubtle,
    val line: Color = borderSubtle,
    val lineStrong: Color = borderStrong,
    val ink: Color = textPrimary,
    val text: Color = textSecondary,
    val muted: Color = textMuted,
    val faint: Color = textMuted,
    val tint: Color = accentTint,
    val warm: Color = purpleTint,
    val segmentBg: Color = segmentTrack,
    val inputBg: Color = bgInput
)

@Immutable
data class ArTerminalColors(
    val bg: Color = Color(0xFF141616),
    val headerBg: Color = Color(0xFF1B1E1F),
    val border: Color = Color(0xFF282C2D),
    val text: Color = Color(0xFFE6E8E8),
    val muted: Color = Color(0xFF868E96),
    val success: Color = Color(0xFF51CF66),
    val info: Color = Color(0xFF74C0FC),
    val warn: Color = Color(0xFFFFA94D),
    val gold: Color = Color(0xFFFFD43B),
    val prompt: Color = Color(0xFFFF922B),
    val dotClose: Color = Color(0xFFFF5F56),
    val dotMinimize: Color = Color(0xFFFFBD2E),
    val dotExpand: Color = Color(0xFF27C93F),
)

private val DefaultTerminalColors = ArTerminalColors()
private val ActiveSessionDotColor = Color(0xFF2997FF)

/** 深色（开灯）终端视窗配色：与 ArDarkColors 同一亮度基线。 */
private val ArDarkTerminalColors = ArTerminalColors(
    bg = Color(0xFF141618),
    headerBg = Color(0xFF1B1F21),
    border = Color(0xFF2A2F33),
    text = Color(0xFFACAEAE),
    muted = Color(0xFF7B8289),
    success = Color(0xFF41A952),
    info = Color(0xFF5C9BCC),
    warn = Color(0xFFD48C3E),
    gold = Color(0xFFC4A32B),
    prompt = Color(0xFFE28125),
    dotClose = Color(0xFFDE524A),
    dotMinimize = Color(0xFFB9881E),
    dotExpand = Color(0xFF1A952C),
)

/** 纯黑（关灯）终端视窗配色：亮度再压一档，低照度环境下不刺眼。 */
private val ArBlackTerminalColors = ArTerminalColors(
    bg = Color(0xFF08090A),
    headerBg = Color(0xFF0C0E0F),
    border = Color(0xFF181B1D),
    text = Color(0xFF808181),
    muted = Color(0xFF5C6268),
    success = Color(0xFF2E7F3C),
    info = Color(0xFF44749A),
    warn = Color(0xFFA1692D),
    gold = Color(0xFF93791E),
    prompt = Color(0xFFAD611A),
    dotClose = Color(0xFFB5413B),
    dotMinimize = Color(0xFF976F17),
    dotExpand = Color(0xFF137922),
)

val ArDarkColors = ArColors(
    // 开灯深色：底色略抬离纯黑，前景峰值压到中亮区（看不到 16:1 那种刺白黑对比）
    bgBase = Color(0xFF131618),
    bgSurface = Color(0xFF1B1F22),
    bgSurfaceStrong = Color(0xFF22272B),
    bgPanel = Color(0xFF171A1D),
    bgInput = Color(0xFF1B1F22),
    bgSubtle = Color(0x0BFFFFFF),
    bgHover = Color(0x14FFFFFF),

    borderSubtle = Color(0x0DFFFFFF),
    borderStrong = Color(0x17FFFFFF),

    textPrimary = Color(0xFFB9BCBB),
    textSecondary = Color(0xFF87908C),
    textMuted = Color(0xFF6C7772),

    accent = Color(0xFF7DA593),
    accentStrong = Color(0xFF91B5A6),
    accentSolid = Color(0xFF628E7B),
    accentTint = Color(0x1E7DA593),

    purple = Color(0xFF9C96C7),
    purpleTint = Color(0x1E9C96C7),
    amber = Color(0xFFB99960),
    amberTint = Color(0x1EB99960),
    blue = Color(0xFF7B98B7),
    blueTint = Color(0x1E7B98B7),
    red = Color(0xFFC27B74),
    redTint = Color(0x1EC27B74),

    glow1 = Color(0x2A2D5C4E),
    glow2 = Color(0x0C7DA593),
    wave1 = Color(0x05FFFFFF),
    wave2 = Color(0x08FFFFFF),

    segmentTrack = Color(0x0FFFFFFF),
    segmentPill = Color(0xFF262B2F),

    dotIdle = Color(0xFF6C7772),
    dotTodo = Color(0xFF7B837F),
    dotWorking = Color(0xFF628E7B),
    dotReview = Color(0xFFB99960),
    dotDone = Color(0xFF7DA593),
    dotError = Color(0xFFC27B74),
    activeDot = ActiveSessionDotColor,
    terminal = ArDarkTerminalColors,
    isDark = true,
    diffAddedBg = Color(0x3022C55E),
    diffRemovedBg = Color(0x30EF4444),
    diffAddedText = Color(0xFF3AB366),
    diffRemovedText = Color(0xFFF56F6F),
    codeTokenDim = 0.2f
)

val ArLightColors = ArColors(
    bgBase = Color(0xFFF4F5F3),
    bgSurface = Color(0xFFFFFFFF),
    bgSurfaceStrong = Color(0xFFFFFFFF),
    bgPanel = Color(0xFFFBFBFA),
    bgInput = Color(0xFFFFFFFF),
    bgSubtle = Color(0x09000000),
    bgHover = Color(0x0E000000),

    borderSubtle = Color(0x12000000),
    borderStrong = Color(0x1F000000),

    textPrimary = Color(0xFF1C2022),
    textSecondary = Color(0xFF58625D),
    textMuted = Color(0xFF7C8681),

    accent = Color(0xFF3F7A63),
    accentStrong = Color(0xFF2F6A54),
    accentSolid = Color(0xFF3F7A63),
    accentTint = Color(0x1A3F7A63),

    purple = Color(0xFF5F5A99),
    purpleTint = Color(0x1A5F5A99),
    amber = Color(0xFF8A6420),
    amberTint = Color(0x1F8A6420),
    blue = Color(0xFF3F78A8),
    blueTint = Color(0x1F3F78A8),
    red = Color(0xFFB04A40),
    redTint = Color(0x1FB04A40),

    glow1 = Color(0x2E3F7A63),
    glow2 = Color(0x143F7A63),
    wave1 = Color(0x0B3F7A63),
    wave2 = Color(0x123F7A63),

    segmentTrack = Color(0x0F000000),
    segmentPill = Color(0xFFFFFFFF),

    dotIdle = Color(0xFF7C8681),
    dotTodo = Color(0xFF6E7873),
    dotWorking = Color(0xFF3F7A63),
    dotReview = Color(0xFF8A6420),
    dotDone = Color(0xFF2F6A54),
    dotError = Color(0xFFB04A40),
    activeDot = ActiveSessionDotColor,
    terminal = DefaultTerminalColors,
    isDark = false
)

val ArBlackColors = ArColors(
    // 关灯纯黑：底色贴黑、前景整体压到低亮区（暗适应眼睛下不刺）
    bgBase = Color(0xFF040506),
    bgSurface = Color(0xFF0A0C0D),
    bgSurfaceStrong = Color(0xFF0F1213),
    bgPanel = Color(0xFF060708),
    bgInput = Color(0xFF0A0C0D),
    bgSubtle = Color(0x0BFFFFFF),
    bgHover = Color(0x14FFFFFF),

    borderSubtle = Color(0x0EFFFFFF),
    borderStrong = Color(0x18FFFFFF),

    textPrimary = Color(0xFF8A8C8B),
    textSecondary = Color(0xFF676E6A),
    textMuted = Color(0xFF535B57),

    accent = Color(0xFF608071),
    accentStrong = Color(0xFF708D80),
    accentSolid = Color(0xFF4F7464),
    accentTint = Color(0x1C608071),

    purple = Color(0xFF78739A),
    purpleTint = Color(0x1C78739A),
    amber = Color(0xFF907649),
    amberTint = Color(0x1C907649),
    blue = Color(0xFF617891),
    blueTint = Color(0x1C617891),
    red = Color(0xFF975F59),
    redTint = Color(0x1C975F59),

    glow1 = Color(0x1E2D5C4E),
    glow2 = Color(0x08608071),
    wave1 = Color(0x04FFFFFF),
    wave2 = Color(0x06FFFFFF),

    segmentTrack = Color(0x12FFFFFF),
    segmentPill = Color(0xFF121618),

    dotIdle = Color(0xFF535B57),
    dotTodo = Color(0xFF676E6A),
    dotWorking = Color(0xFF4F7464),
    dotReview = Color(0xFF907649),
    dotDone = Color(0xFF658677),
    dotError = Color(0xFF975F59),
    activeDot = Color(0xFF1F78CC),
    terminal = ArBlackTerminalColors,
    isDark = true,
    diffAddedBg = Color(0x2422C55E),
    diffRemovedBg = Color(0x24EF4444),
    diffAddedText = Color(0xFF309956),
    diffRemovedText = Color(0xFFD86161),
    codeTokenDim = 0.55f
)

@Immutable
data class ArDimensions(
    val contentMaxWidth: Dp = ArDimens.ContentMaxWidth,
    val chatMaxWidth: Dp = ArDimens.ChatMaxWidth,
    val topBarHeight: Dp = ArDimens.TopBarHeight,
    val projectPaneWidth: Dp = ArDimens.ProjectPaneWidth,
    val sessionOverviewWidth: Dp = ArDimens.SessionOverviewWidth,
    val docDrawerWidth: Dp = ArDimens.DocDrawerWidth,
    val taskDrawerWidth: Dp = ArDimens.TaskDrawerWidth,
    val radiusButton: Dp = ArDimens.RadiusMd,
    val radiusCard: Dp = ArDimens.RadiusLg,
    val radiusComposer: Dp = ArDimens.RadiusXl,
    val radiusPill: Dp = ArDimens.RadiusSm,
    val radiusModal: Dp = ArDimens.RadiusModal
)

val LocalArColors = staticCompositionLocalOf { ArDarkColors }
val LocalArDimensions = staticCompositionLocalOf { ArDimensions() }

private fun arMaterialColorScheme(colors: ArColors): ColorScheme {
    return if (colors.isDark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.bgBase,
            primaryContainer = colors.accentTint,
            onPrimaryContainer = colors.accentStrong,
            secondary = colors.purple,
            onSecondary = colors.bgBase,
            secondaryContainer = colors.purpleTint,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.blue,
            onTertiary = colors.bgBase,
            tertiaryContainer = colors.blueTint,
            onTertiaryContainer = colors.textPrimary,
            background = colors.bgBase,
            onBackground = colors.textPrimary,
            surface = colors.bgSurfaceStrong,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.bgSurface,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.borderStrong,
            outlineVariant = colors.borderSubtle,
            error = colors.red,
            onError = colors.bgBase,
            errorContainer = colors.redTint,
            onErrorContainer = colors.red,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.bgSurfaceStrong,
            primaryContainer = colors.accentTint,
            onPrimaryContainer = colors.accentStrong,
            secondary = colors.purple,
            onSecondary = colors.bgSurfaceStrong,
            secondaryContainer = colors.purpleTint,
            onSecondaryContainer = colors.textPrimary,
            tertiary = colors.blue,
            onTertiary = colors.bgSurfaceStrong,
            tertiaryContainer = colors.blueTint,
            onTertiaryContainer = colors.textPrimary,
            background = colors.bgBase,
            onBackground = colors.textPrimary,
            surface = colors.bgSurfaceStrong,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.bgSurface,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.borderStrong,
            outlineVariant = colors.borderSubtle,
            error = colors.red,
            onError = colors.bgSurfaceStrong,
            errorContainer = colors.redTint,
            onErrorContainer = colors.red,
        )
    }
}

@Composable
fun ArTheme(
    mode: ArThemeMode = ArThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val colors = remember(mode) {
        when (mode) {
            ArThemeMode.LIGHT -> ArLightColors
            ArThemeMode.DARK -> ArDarkColors
            ArThemeMode.BLACK -> ArBlackColors
        }
    }
    val colorScheme = remember(colors) { arMaterialColorScheme(colors) }
    val codeTheme = remember(colors) { colors.toCodeTheme() }
    val dimensions = remember { ArDimensions() }

    MaterialTheme(colorScheme = colorScheme) {
        CompositionLocalProvider(
            LocalArColors provides colors,
            LocalArDimensions provides dimensions,
            LocalCodeTheme provides codeTheme,
            content = content
        )
    }
}
