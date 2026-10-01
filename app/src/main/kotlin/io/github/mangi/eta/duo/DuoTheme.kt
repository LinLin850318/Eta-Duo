package io.github.mangi.eta.duo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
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

val DuoViolet = Color(0xFF5B6BFF)
val DuoCyan = Color(0xFF12C2E9)

/** 液态玻璃修饰符：给任意"玻璃面板"使用 */
@Composable
fun Modifier.duoGlass(state: HazeState? = LocalDuoHazeState.current): Modifier {
    val dark = isSystemInDarkTheme()
    val tint = if (dark) Color(0xFF0E1016).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.60f)
    val base = if (dark) Color(0xFF000000) else Color(0xFFF4F5F7)
    return if (state == null) {
        this.background(Color(0xF0101116).copy(alpha = 0.94f))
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
    val dark = isSystemInDarkTheme()
    val top = if (dark) Color.White.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.95f)
    val bottom = if (dark) Color.White.copy(alpha = 0.05f) else Color.Black.copy(alpha = 0.06f)
    return this.border(width = 1.dp, brush = Brush.verticalGradient(listOf(top, bottom)), shape = shape)
}

