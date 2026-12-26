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

val ArDarkColors = ArColors(
    bgBase = Color(0xFF131415),
    bgSurface = Color(0xC7191B1C),          // rgba(25, 27, 28, 0.78)
    bgSurfaceStrong = Color(0xFF1C1E20),
    bgPanel = Color(0xDC131516),            // rgba(19, 21, 22, 0.86)
    bgInput = Color(0xEB161819),            // rgba(22, 24, 25, 0.92)
    bgSubtle = Color(0x0CFFFFFF),           // rgba(255, 255, 255, 0.045)
    bgHover = Color(0x11FFFFFF),            // rgba(255, 255, 255, 0.065)

    borderSubtle = Color(0x14FFFFFF),       // rgba(255, 255, 255, 0.08)
    borderStrong = Color(0x24FFFFFF),       // rgba(255, 255, 255, 0.14)

    textPrimary = Color(0xFFECEEEB),
    textSecondary = Color(0xFF989F9B),
    textMuted = Color(0xFF686F6B),

    accent = Color(0xFF7EA698),
    accentStrong = Color(0xFF9EBDB0),
    accentSolid = Color(0xFF5E8779),
    accentTint = Color(0x247EA698),         // rgba(126, 166, 152, 0.14)

    purple = Color(0xFFA79CD4),
    purpleTint = Color(0x24A79CD4),         // rgba(167, 156, 212, 0.14)
    amber = Color(0xFFD4AE64),
    amberTint = Color(0x26D4AE64),          // rgba(212, 174, 100, 0.15)
    blue = Color(0xFF7EA3CF),
    blueTint = Color(0x267EA3CF),           // rgba(126, 163, 207, 0.15)
    red = Color(0xFFD47E75),
    redTint = Color(0x26D47E75),            // rgba(212, 126, 117, 0.15)

    glow1 = Color(0x572D5C4E),              // rgba(45, 92, 78, 0.34)
    glow2 = Color(0x127EA698),              // rgba(126, 166, 152, 0.07)
    wave1 = Color(0x06FFFFFF),
    wave2 = Color(0x0AFFFFFF),

    segmentTrack = Color(0x0FFFFFFF),       // rgba(255, 255, 255, 0.06)
    segmentPill = Color(0xFF25282A),

    dotIdle = Color(0xFF686F6B),
    dotTodo = Color(0xFF8A938E),
    dotWorking = Color(0xFF5E8779),
    dotReview = Color(0xFFD4AE64),
    dotDone = Color(0xFF7EA698),
    dotError = Color(0xFFD47E75),
    activeDot = ActiveSessionDotColor,
    terminal = DefaultTerminalColors,
    isDark = true
)

val ArLightColors = ArColors(
    bgBase = Color(0xFFF6F7F5),
    bgSurface = Color(0xE0FFFFFF),          // rgba(255, 255, 255, 0.88)
    bgSurfaceStrong = Color(0xFFFFFFFF),
    bgPanel = Color(0xE0FAFBF9),            // rgba(250, 251, 249, 0.88)
    bgInput = Color(0xF5FFFFFF),            // rgba(255, 255, 255, 0.96)
    bgSubtle = Color(0x0B161C19),           // rgba(22, 28, 25, 0.042)
    bgHover = Color(0x11161C19),            // rgba(22, 28, 25, 0.068)

    borderSubtle = Color(0x14161C19),       // rgba(22, 28, 25, 0.08)
    borderStrong = Color(0x26161C19),       // rgba(22, 28, 25, 0.15)

    textPrimary = Color(0xFF171A18),
    textSecondary = Color(0xFF5A635E),
    textMuted = Color(0xFF8A938E),

    accent = Color(0xFF5E8779),
    accentStrong = Color(0xFF43675B),
    accentSolid = Color(0xFF537A6D),
    accentTint = Color(0x1F5E8779),         // rgba(94, 135, 121, 0.12)

    purple = Color(0xFF7D70B5),
    purpleTint = Color(0x1F7D70B5),
    amber = Color(0xFFB3883C),
    amberTint = Color(0x21B3883C),
    blue = Color(0xFF4F79AB),
    blueTint = Color(0x1F4F79AB),
    red = Color(0xFFBE5F54),
    redTint = Color(0x1FBE5F54),

    glow1 = Color(0x387EA698),              // rgba(126, 166, 152, 0.22)
    glow2 = Color(0x177EA698),              // rgba(126, 166, 152, 0.09)
    wave1 = Color(0x0D5E8779),
    wave2 = Color(0x165E8779),

    segmentTrack = Color(0x0F161C19),
    segmentPill = Color(0xFFFFFFFF),

    dotIdle = Color(0xFF8A938E),
    dotTodo = Color(0xFF6F7873),
    dotWorking = Color(0xFF5E8779),
    dotReview = Color(0xFFB3883C),
    dotDone = Color(0xFF43675B),
    dotError = Color(0xFFBE5F54),
    activeDot = ActiveSessionDotColor,
    terminal = DefaultTerminalColors,
    isDark = false
)

val ArBlackColors = ArColors(
    bgBase = Color(0xFF050606),
    bgSurface = Color(0xEB101212),          // rgba(16, 18, 18, 0.92)
    bgSurfaceStrong = Color(0xFF121415),
    bgPanel = Color(0xF50B0D0D),            // rgba(11, 13, 13, 0.96)
    bgInput = Color(0xF5101213),            // rgba(16, 18, 19, 0.96)
    bgSubtle = Color(0x0CFFFFFF),           // rgba(255, 255, 255, 0.045)
    bgHover = Color(0x13FFFFFF),            // rgba(255, 255, 255, 0.075)

    borderSubtle = Color(0x17FFFFFF),       // rgba(255, 255, 255, 0.09)
    borderStrong = Color(0x29FFFFFF),       // rgba(255, 255, 255, 0.16)

    textPrimary = Color(0xFFEEF2EF),
    textSecondary = Color(0xFF8F9994),
    textMuted = Color(0xFF5D6662),

    accent = Color(0xFF7EA698),
    accentStrong = Color(0xFFA7C6BA),
    accentSolid = Color(0xFF5E8779),
    accentTint = Color(0x267EA698),

    purple = Color(0xFFAA10D6),
    purpleTint = Color(0x24AA10D6),
    amber = Color(0xFFD8B46C),
    amberTint = Color(0x26D8B46C),
    blue = Color(0xFF8DB0D8),
    blueTint = Color(0x268DB0D8),
    red = Color(0xFFDC867C),
    redTint = Color(0x26DC867C),

    glow1 = Color(0x2E264C41),
    glow2 = Color(0x087EA698),
    wave1 = Color(0x04FFFFFF),
    wave2 = Color(0x06FFFFFF),

    segmentTrack = Color(0x12FFFFFF),
    segmentPill = Color(0xFF1B1E1F),

    dotIdle = Color(0xFF5D6662),
    dotTodo = Color(0xFF8A938E),
    dotWorking = Color(0xFF7EA698),
    dotReview = Color(0xFFD8B46C),
    dotDone = Color(0xFF76BA9E),
    dotError = Color(0xFFDC867C),
    activeDot = ActiveSessionDotColor,
    terminal = DefaultTerminalColors,
    isDark = true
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
