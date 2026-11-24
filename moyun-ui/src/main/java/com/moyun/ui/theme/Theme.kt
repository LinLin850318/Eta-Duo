package com.moyun.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 墨云统一设计系统 · 令牌层
 *
 * 取自 ColorOS 17（COUI）语义色板 + ColorOS 流体设计规格：
 *  - 表面采用「液态亚克力」：亮色纯白卡片，暗色 10% 白透明卡片；
 *  - 圆角统一族：8 / 12 / 20 / 24 / 28 / 半高胶囊；
 *  - 动效统一用 response + bounce 表达（见 [MoyunMotion]）。
 *
 * 所有 App（工具箱 / 心流手记 / 墨韵文库 / 安全中心）共用本令牌，
 * 页面代码不得再写死颜色与圆角。
 */

// ------------------------------------------------------------------ 语义色

data class MoyunColors(
    val background: Color,
    val backgroundWithCard: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val card: Color,
    val cardPressed: Color,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val container8: Color,
    val container12: Color,
    val container16: Color,
    val divider: Color,
    val accent: Color,
    val accentContainer: Color,
    val onAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
    /** 顶部「凝光」渐变的两个端点 */
    val auroraStart: Color,
    val auroraEnd: Color
)

private val LightColors = MoyunColors(
    background = Color(0xFFFFFFFF),
    backgroundWithCard = Color(0xFFF0F1F2),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    card = Color(0xFFFFFFFF),
    cardPressed = Color(0xFFF2F3F5),
    labelPrimary = Color(0xE6000000),
    labelSecondary = Color(0x8A000000),
    labelTertiary = Color(0x42000000),
    container8 = Color(0x14000000),
    container12 = Color(0x1F000000),
    container16 = Color(0x29000000),
    divider = Color(0x14000000),
    accent = Color(0xFF0080FF),
    accentContainer = Color(0xFFE5F1FF),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF00990F),
    warning = Color(0xFFEB6E00),
    danger = Color(0xFFDB382C),
    info = Color(0xFF0080FF),
    auroraStart = Color(0xFF3D8BFF),
    auroraEnd = Color(0xFF7B5CFF)
)

private val DarkColors = MoyunColors(
    background = Color(0xFF000000),
    backgroundWithCard = Color(0xFF000000),
    surface = Color(0xFF1E1E1E),
    surfaceElevated = Color(0xFF2A2A2C),
    card = Color(0x14FFFFFF),
    cardPressed = Color(0x24FFFFFF),
    labelPrimary = Color(0xE6FFFFFF),
    labelSecondary = Color(0x8AFFFFFF),
    labelTertiary = Color(0x4DFFFFFF),
    container8 = Color(0x1AFFFFFF),
    container12 = Color(0x24FFFFFF),
    container16 = Color(0x2EFFFFFF),
    divider = Color(0x1FFFFFFF),
    accent = Color(0xFF1A8CFF),
    accentContainer = Color(0xFF10243D),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF24B232),
    warning = Color(0xFFF08222),
    danger = Color(0xFFFF6C61),
    info = Color(0xFF1A8CFF),
    auroraStart = Color(0xFF1F5FCC),
    auroraEnd = Color(0xFF5A3FD0)
)

val LocalMoyunColors = staticCompositionLocalOf { DarkColors }
val LocalIsDark = staticCompositionLocalOf { true }

/** 便捷访问：`MoyunTheme.colors.card` */
object MoyunTheme {
    val colors: MoyunColors
        @Composable get() = LocalMoyunColors.current

    val isDark: Boolean
        @Composable get() = LocalIsDark.current

    val dims: MoyunDims
        @Composable get() = LocalMoyunDims.current
}

// ------------------------------------------------------------------ 形状

object MoyunRadius {
    val chip: Dp = 12.dp
    val card: Dp = 20.dp
    val cardLarge: Dp = 24.dp
    val sheet: Dp = 28.dp
    val dialog: Dp = 24.dp
    val pill: Dp = 999.dp

    val cardShape = RoundedCornerShape(card)
    val largeShape = RoundedCornerShape(cardLarge)
    val chipShape = RoundedCornerShape(chip)
    val sheetShape = RoundedCornerShape(topStart = sheet, topEnd = sheet)
    val dialogShape = RoundedCornerShape(dialog)
}

// ------------------------------------------------------------------ 尺寸

data class MoyunDims(
    val gutter: Dp = 16.dp,
    val screenGutter: Dp = 20.dp,
    val topBarHeight: Dp = 56.dp,
    val navBarHeight: Dp = 56.dp,
    val navBarSideMargin: Dp = 16.dp,
    val navBarBottomMargin: Dp = 10.dp,
    val navItemHeight: Dp = 48.dp,
    val navItemMaxWidth: Dp = 70.dp,
    val navItemGap: Dp = 8.dp,
    val cardPadding: Dp = 16.dp,
    val listRowHeight: Dp = 58.dp,
    val iconBadge: Dp = 40.dp,
    val fabSize: Dp = 56.dp,
    /** 内容底部留白：底栏 + 安全区，列表最后一项不被胶囊栏遮挡 */
    val contentBottomInset: Dp = 96.dp
)

val LocalMoyunDims = staticCompositionLocalOf { MoyunDims() }

// ------------------------------------------------------------------ 动效

/**
 * ColorOS 用 response（秒）+ bounce 描述弹簧，绝大多数过渡 bounce = 0（临界阻尼）。
 */
object MoyunMotion {
    const val RESPONSE_FAST = 0.20f
    const val RESPONSE_NORMAL = 0.30f
    const val RESPONSE_SLOW = 0.40f
    const val BOUNCE_NONE = 0f
    const val BOUNCE_SOFT = 0.15f
}

// ------------------------------------------------------------------ 字阶

private val MoyunTypography = Typography(
    displaySmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 32.sp, letterSpacing = (-0.6).sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.4).sp, lineHeight = 32.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 21.sp, letterSpacing = (-0.2).sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 23.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.2.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.5.sp, letterSpacing = 0.3.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.5.sp, letterSpacing = 0.4.sp)
)

val MoyunMono = FontFamily.Monospace

// ------------------------------------------------------------------ 主题

private val Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * 墨云主题入口。
 *
 * @param darkTheme 是否暗色；默认跟随系统
 * @param content 页面内容
 */
@Composable
fun MoyunTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val c = if (darkTheme) DarkColors else LightColors
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            primaryContainer = c.accentContainer,
            onPrimaryContainer = c.accent,
            secondary = c.info,
            background = c.background,
            onBackground = c.labelPrimary,
            surface = c.background,
            onSurface = c.labelPrimary,
            surfaceVariant = c.card,
            onSurfaceVariant = c.labelSecondary,
            surfaceContainer = c.card,
            surfaceContainerHigh = c.surface,
            surfaceContainerHighest = c.surfaceElevated,
            outline = c.labelTertiary,
            outlineVariant = c.divider,
            error = c.danger
        )
    } else {
        lightColorScheme(
            primary = c.accent,
            onPrimary = c.onAccent,
            primaryContainer = c.accentContainer,
            onPrimaryContainer = c.accent,
            secondary = c.info,
            background = c.background,
            onBackground = c.labelPrimary,
            surface = c.background,
            onSurface = c.labelPrimary,
            surfaceVariant = c.card,
            onSurfaceVariant = c.labelSecondary,
            surfaceContainer = c.card,
            surfaceContainerHigh = c.surface,
            surfaceContainerHighest = c.surfaceElevated,
            outline = c.labelTertiary,
            outlineVariant = c.divider,
            error = c.danger
        )
    }

    CompositionLocalProvider(
        LocalMoyunColors provides c,
        LocalIsDark provides darkTheme,
        LocalMoyunDims provides MoyunDims(),
        androidx.compose.material3.LocalContentColor provides c.labelPrimary
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MoyunTypography,
            shapes = Shapes,
            content = content
        )
    }
}
