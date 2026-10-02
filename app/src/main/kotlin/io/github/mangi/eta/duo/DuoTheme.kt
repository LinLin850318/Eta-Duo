package io.github.mangi.eta.duo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * Eta Duo · 液态玻璃主题体系（移植自 MoYunLog / MoYun Weather 视觉）。
 *
 * - 真实背景模糊（haze / RenderEffect，Android 12+ 全效果，低版本降级半透明磨砂）；
 * - 半透明墨云底色 tint + 极细噪点；
 * - 高光渐变描边（上亮下暗），模拟玻璃折射的镜面高光；
 * - 跟随当前 [MaterialTheme] 颜色（由 AgentAppTheme 下发的 Miuix→Material 桥接色板）。
 */
object DuoTheme {
    val Pill = RoundedCornerShape(50)
    val CardLarge = RoundedCornerShape(28.dp)
    val CardMedium = RoundedCornerShape(18.dp)
    val CardSmall = RoundedCornerShape(12.dp)
}

/** 全局共享的 haze 源，由根内容提供；为 null 时降级为半透明纯色 */
val LocalDuoHazeState = staticCompositionLocalOf<HazeState?> { null }

/**
 * 当前生效的深色模式（由 AgentAppTheme 按用户「主题模式」解析后下发）。
 * 不能直接用 [isSystemInDarkTheme]，否则在「强制浅色」但系统为深色时，玻璃仍会取深色。
 */
val LocalDuoDarkMode = staticCompositionLocalOf<Boolean> { false }

val DuoViolet = Color(0xFF5B6BFF)
val DuoCyan = Color(0xFF12C2E9)

/** 液态玻璃修饰符：给任意"玻璃面板"使用（透明度由设置「玻璃透明度」控制） */
@Composable
fun Modifier.duoGlass(state: HazeState? = LocalDuoHazeState.current): Modifier {
    val dark = LocalDuoDarkMode.current
    val opacity = DuoPrefs.state.value.glassOpacity
    val tint = if (dark) Color(0xFF0E1016).copy(alpha = opacity) else Color.White.copy(alpha = opacity)
    val base = if (dark) Color(0xFF000000) else Color(0xFFF4F5F7)
    return if (state == null) {
        // 无 haze 源时的降级底色，必须随明暗取值，否则浅色模式下整面板变黑、文字看不清。
        val fallback = if (dark) Color(0xF0101116).copy(alpha = 0.94f) else Color(0xF4F6F8FA).copy(alpha = 0.97f)
        this.background(fallback)
    } else {
        this.hazeEffect(state = state) {
            blurRadius = 26.dp
            noiseFactor = 0.12f
            tints = listOf(HazeTint(tint))
            fallbackTint = HazeTint(tint)
            backgroundColor = base
        }
    }
}

/** 玻璃面板的镜面高光描边（上亮下暗渐变），叠加在 duoGlass 之上 */
@Composable
fun Modifier.duoGlassSpecular(shape: Shape = DuoTheme.Pill): Modifier {
    val dark = LocalDuoDarkMode.current
    val top = if (dark) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.95f)
    val bottom = if (dark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.06f)
    return this.border(width = 1.dp, brush = Brush.verticalGradient(listOf(top, bottom)), shape = shape)
}

/**
 * 边缘质感光效：环绕边缘的极光渐变描边（紫→青 sweep 渐变 + 内侧柔光），
 * 应用于底栏/卡片/弹窗等玻璃面板边缘，营造高级质感。
 */
@Composable
fun Modifier.duoEdgeGlow(shape: Shape = DuoTheme.CardLarge, intensity: Float = 0.55f): Modifier {
    val brush = Brush.sweepGradient(
        0f to DuoViolet.copy(alpha = intensity),
        0.25f to DuoCyan.copy(alpha = intensity * 0.7f),
        0.5f to Color.White.copy(alpha = intensity * 0.35f),
        0.75f to DuoCyan.copy(alpha = intensity * 0.7f),
        1f to DuoViolet.copy(alpha = intensity),
    )
    return this
        .border(width = 1.5.dp, brush = brush, shape = shape)
        .border(width = 0.5.dp, color = Color.White.copy(alpha = intensity * 0.5f), shape = shape)
}

