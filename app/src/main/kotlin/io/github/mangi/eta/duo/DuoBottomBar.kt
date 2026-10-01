package io.github.mangi.eta.duo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlin.math.abs

/**
 * Eta Duo · MoYunLog 同款液态玻璃底栏 + 滚动感知动态模糊（v0.0.2）。
 *
 * - 底栏：悬浮玻璃 Dock（duoGlass 采样内容层），一级页面常驻；
 * - 动态模糊：NestedScrollConnection 累积滑动距离得 glassProgress(0~1)，
 *   达到阈值后顶栏玻璃层渐显（同 MoYunNavHost 的滚动感知方案）。
 */

/** 底栏显示的一级路由集合 */
val DuoTopLevelRoutes = setOf(
    AppRoute.Home,
    AppRoute.Chat,
    AppRoute.Tools,
    AppRoute.Skills,
    AppRoute.Characters,
    AppRoute.Permissions,
    AppRoute.SystemEnhance,
    AppRoute.Settings,
    AppRoute.LocalModels,
)

/** 滚动感知玻璃进度（0=未滚动 1=完全展开模糊），72.dp 阈值同 MoYunLog */
@Stable
class DuoScrollGlassState internal constructor() {
    var progress: androidx.compose.runtime.MutableState<Float> =
        androidx.compose.runtime.mutableFloatStateOf(0f)

    internal val connection = object : NestedScrollConnection {
        // 上滑（dy<0）增大模糊，下滑（dy>0）还原 —— 同 MoYunNavHost glassProgress 公式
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

/** 顶栏动态模糊层：进度 > 0.01 时渐显玻璃（挂在 topBar 容器 matchParentSize） */
@Composable
fun Modifier.duoDynamicGlassScrim(
    state: DuoScrollGlassState,
    modifier: Modifier = Modifier,
): Modifier {
    val p = state.progress.value
    if (p <= 0.01f) return this
    return this
        .graphicsLayer { alpha = p.coerceIn(0f, 1f) }
        .duoGlass()
        .then(modifier)
}

private data class DuoTab(
    val route: AppRoute?,
    val label: String,
    val icon: ImageVector,
    val onOpenLogs: Boolean = false,
)

/**
 * MoYunLog 同款液态玻璃底栏：悬浮玻璃 Dock，一级页面常驻。
 */
@Composable
fun DuoBottomBar(
    currentRoute: AppRoute?,
    onNavigate: (AppRoute) -> Unit,
    onOpenLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        DuoTab(AppRoute.Chat, "对话", Icons.AutoMirrored.Rounded.Chat),
        DuoTab(AppRoute.WebChat, "直聊", Icons.Rounded.Language),
        DuoTab(AppRoute.ModelHub, "模型", Icons.Rounded.Inventory2),
        DuoTab(AppRoute.LocalModels, "推理", Icons.Rounded.Memory),
        DuoTab(null, "日志", Icons.Rounded.Description, onOpenLogs = true),
        DuoTab(AppRoute.Settings, "设置", Icons.Rounded.Settings),
    )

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
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(62.dp)
                    .clip(DuoTheme.Pill)
                    .duoGlass()
                    .duoGlassSpecular(DuoTheme.Pill)
                    .duoEdgeGlow(DuoTheme.Pill, intensity = 0.5f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                tabs.forEach { tab ->
                    val selected = !tab.onOpenLogs && tab.route == currentRoute
                    val tint = if (selected) DuoViolet else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .size(width = 64.dp, height = 54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                if (tab.onOpenLogs) onOpenLogs() else tab.route?.let(onNavigate)
                            },
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = tint,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = tint,
                        )
                    }
                }
            }
        }
    }
}
