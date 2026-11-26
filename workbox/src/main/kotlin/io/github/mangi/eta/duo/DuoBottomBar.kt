package io.github.mangi.eta.duo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.duo.liquid.backdrop.Backdrop
import kotlin.math.abs

/**
 * Eta Duo · 底栏：直接复用 MoYunLog 的液态玻璃底栏 [MoyunLiquidNavBar]
 * （[LiquidBottomTabs] 阻尼拖拽「果冻」动效 + 折射/色散/高光「光效」），保留选中紫。
 *
 * - 底栏：悬浮玻璃 Dock，一级页面常驻；
 * - 滚动感知：NestedScrollConnection 累积滑动距离得 glassProgress(0~1)，
 *   达到阈值后顶栏玻璃层渐显（同 MoYunLog）。
 */

/**
 * 底栏停靠的一级路由集合。
 * 经 Eta Duo 调整：「网页直聊 / 模型下载 / 本地推理 / 运行日志 / 关于」均为**一级页面**，
 * 切到这些页面时底栏保持可见（设置改为从关于页进入的二级页面，不再常驻底栏）。
 */
val DuoTopLevelRoutes = setOf(
    AppRoute.Home,
    AppRoute.Chat,
    AppRoute.WebChat,
    AppRoute.ModelHub,
    AppRoute.LocalModels,
    AppRoute.Logs,
    AppRoute.About,
)

/**
 * 悬浮 Dock 尺寸常量（统一来源，避免各页面用魔法数字对齐）。
 * [Reserve] 是 Dock 在「导航栏基线之上」占据的纵向空间，供页面内容 / 输入框预留，
 * 彻底消除悬浮底栏遮挡最后一项与输入区的问题。
 */
object DuoDockDims {
    val Height = 76.dp
    val BottomMargin = 14.dp
    val Gap = 8.dp
    val Reserve = Height + BottomMargin + Gap   // 98.dp
}

/** 滚动感知玻璃进度（0=未滚动 1=完全展开模糊），72.dp 阈值同 MoYunLog */
@Stable
class DuoScrollGlassState internal constructor() {
    var progress: androidx.compose.runtime.MutableState<Float> =
        androidx.compose.runtime.mutableFloatStateOf(0f)

    internal val connection = object : NestedScrollConnection {
        // 上滑（dy<0）增大模糊，下滑（dy>0）还原 —— 同 MoYunLog glassProgress 公式
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val dy = available.y
            if (dy != 0f) {
                progress.value = (progress.value - dy / THRESHOLD_PX).coerceIn(0f, 1f)
            }
            return Offset.Zero
        }
    }

    companion object {
        const val THRESHOLD_PX = 216f // ≈ 72.dp * 3 密度桶，按像素近似
    }
}

@Composable
fun rememberDuoScrollGlassState(): DuoScrollGlassState = remember { DuoScrollGlassState() }

/** 内容层挂接：接入嵌套滚动链，驱动玻璃进度 */
fun Modifier.duoScrollGlass(state: DuoScrollGlassState): Modifier =
    this.nestedScroll(state.connection)

/**
 * Eta Duo · 应用 MoYunLog 同款液态玻璃底栏（[MoyunLiquidNavBar]）。
 *
 * @param backdrop 共享的液态玻璃采样器（由壳层挂在内容层，玻璃面板为其兄弟节点）。
 */
@Composable
fun DuoBottomBar(
    backdrop: Backdrop,
    currentRoute: AppRoute?,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        LiquidNavItem("chat", "对话", Icons.AutoMirrored.Rounded.Chat),
        LiquidNavItem("webchat", "直聊", Icons.Rounded.Language),
        LiquidNavItem("music", "音乐", Icons.Rounded.LibraryMusic),
        LiquidNavItem("modelhub", "模型", Icons.Rounded.Inventory2),
        LiquidNavItem("localmodels", "推理", Icons.Rounded.Memory),
        LiquidNavItem("logs", "日志", Icons.Rounded.Description),
        LiquidNavItem("about", "关于", Icons.Rounded.Info),
    )
    val selectedIndex = tabs.indexOfFirst { it.route == routeKey(currentRoute) }.coerceAtLeast(-1)

    AnimatedVisibility(
        visible = currentRoute in DuoTopLevelRoutes,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = DuoDockDims.BottomMargin),
            contentAlignment = Alignment.Center,
        ) {
            MoyunLiquidNavBar(
                backdrop = backdrop,
                items = tabs,
                selectedIndex = selectedIndex,
                onSelect = { idx -> onNavigate(routeOfKey(tabs[idx].route)) },
                accentColor = DuoViolet,
            )
        }
    }
}

/**
 * 一级路由的稳定键（供底栏选中匹配）。
 *
 * 注意 [AppRoute.Home] 必须映射到 "chat"：首页即对话舞台，若落到 else 返回空串，
 * selectedIndex 会变成 -1，指示药丸将定位到第一个 tab 左侧一个槽位（屏幕外），
 * 表现为「默认按钮错位 / 左下角出现圆形残影」。
 */
private fun routeKey(route: AppRoute?): String = when (route) {
    is AppRoute.Home, is AppRoute.Chat -> "chat"
    is AppRoute.WebChat -> "webchat"
    is AppRoute.Music, is AppRoute.MusicSearch, is AppRoute.MusicPlaylistRoute, is AppRoute.MusicPlayer -> "music"
    is AppRoute.ModelHub -> "modelhub"
    is AppRoute.LocalModels -> "localmodels"
    is AppRoute.Logs -> "logs"
    is AppRoute.About -> "about"
    else -> ""
}

/** 将底栏键映射回 [AppRoute]，供点击导航。 */
private fun routeOfKey(key: String): AppRoute = when (key) {
    "chat" -> AppRoute.Chat
    "webchat" -> AppRoute.WebChat
    "music" -> AppRoute.Music
    "modelhub" -> AppRoute.ModelHub
    "localmodels" -> AppRoute.LocalModels
    "logs" -> AppRoute.Logs
    "about" -> AppRoute.About
    else -> AppRoute.Home
}
