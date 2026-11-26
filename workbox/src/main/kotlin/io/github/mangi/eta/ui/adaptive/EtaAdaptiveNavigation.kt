package io.github.mangi.eta.ui.adaptive

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.navigation.AppRoute

/** 侧边导航项（大步导航与底栏共用同一套目标路由）。 */
internal data class RailEntry(val route: AppRoute, val label: String, val icon: ImageVector)

internal val EtaRailEntries: List<RailEntry> = listOf(
    RailEntry(AppRoute.Chat, "对话", Icons.AutoMirrored.Rounded.Chat),
    RailEntry(AppRoute.WebChat, "直聊", Icons.Rounded.Language),
    RailEntry(AppRoute.Music, "音乐", Icons.Rounded.LibraryMusic),
    RailEntry(AppRoute.Tools, "工具", Icons.Rounded.Widgets),
    RailEntry(AppRoute.Terminal, "终端", Icons.Rounded.Terminal),
    RailEntry(AppRoute.ModelHub, "模型", Icons.Rounded.Inventory2),
    RailEntry(AppRoute.LocalModels, "推理", Icons.Rounded.Memory),
    RailEntry(AppRoute.Logs, "日志", Icons.Rounded.Description),
    RailEntry(AppRoute.Settings, "设置", Icons.Rounded.Settings),
    RailEntry(AppRoute.About, "关于", Icons.Rounded.Info),
)

/**
 * 侧边导航栏：平板 / 阔折叠 / 双折叠 / 三折叠展开 / 2-in-1 使用。
 *
 * 与手机底栏是同一套路由集合的不同投影；选中态跟随当前路由。
 */
@Composable
fun EtaNavigationRail(
    currentRoute: AppRoute?,
    onNavigate: (AppRoute) -> Unit,
    formFactor: EtaFormFactor,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .width(if (formFactor.widthClass == WidthClass.Expanded) 96.dp else 80.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical))
                .padding(vertical = 12.dp, horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EtaRailEntries.forEach { entry ->
                RailItem(
                    entry = entry,
                    selected = currentRoute == entry.route,
                    onNavigate = onNavigate,
                )
            }
        }
    }
}

@Composable
private fun RailItem(
    entry: RailEntry,
    selected: Boolean,
    onNavigate: (AppRoute) -> Unit,
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "rail-content",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else androidx.compose.ui.graphics.Color.Transparent
            )
            // 2-in-1 / 平板接鼠标时给出可点击反馈
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable { onNavigate(entry.route) },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = entry.icon,
                contentDescription = entry.label,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = entry.label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 桌面形态（折叠屏横向半折叠 / 平板支架）的底部操作条：
 * 上半屏保留内容，下半屏只放最常用的四个入口，避免内容跨铰链渲染。
 */
@Composable
fun EtaTabletopDock(
    currentRoute: AppRoute?,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val quick: List<RailEntry> = listOf(
        EtaRailEntries[0], // 对话
        EtaRailEntries[1], // 音乐
        EtaRailEntries[3], // 工具
        EtaRailEntries[8], // 设置
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        quick.forEach { entry ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (currentRoute == entry.route) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                modifier = Modifier
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onNavigate(entry.route) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = entry.icon,
                        contentDescription = entry.label,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(entry.label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** 铰链视觉分隔：只画一条极窄的分割带，内容不跨缝。 */
@Composable
fun HingeDivider(horizontal: Boolean, thickness: Int) {
    val size = thickness.coerceAtLeast(8).dp
    Box(
        modifier = if (horizontal) {
            Modifier.fillMaxWidth().height(size)
        } else {
            Modifier.fillMaxHeight().width(size)
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = if (horizontal) {
                Modifier.fillMaxWidth().height(1.dp)
            } else {
                Modifier.fillMaxHeight().width(1.dp)
            }.background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        )
    }
}
