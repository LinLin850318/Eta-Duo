package com.moyun.ui.scaffold

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moyun.ui.liquid.backdrop.Backdrop
import com.moyun.ui.liquid.backdrop.backdrops.layerBackdrop
import com.moyun.ui.liquid.backdrop.backdrops.rememberLayerBackdrop
import com.moyun.ui.liquid.backdrop.drawBackdrop
import com.moyun.ui.liquid.backdrop.effects.blur
import com.moyun.ui.liquid.backdrop.effects.vibrancy
import com.moyun.ui.liquid.tabs.LiquidBottomTab
import com.moyun.ui.liquid.tabs.LiquidBottomTabs
import com.moyun.ui.theme.MoyunDims
import com.moyun.ui.theme.MoyunRadius
import com.moyun.ui.theme.MoyunTheme

/** 底栏条目 */
data class CapsuleTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon
)

/**
 * ColorOS 17 悬浮胶囊底栏。
 *
 * 几何规格取自 COUI：栏高 56dp、条目高 48dp、条目最大宽 70dp、条目间距 8dp、
 * 距屏幕左右 16dp；选中态用液态玻璃「熔球」在条目间迁移，可左右拖动切换。
 */
@Composable
fun MoyunCapsuleBar(
    backdrop: Backdrop,
    tabs: List<CapsuleTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (tabs.isEmpty()) return
    val c = MoyunTheme.colors
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(64.dp),
        contentAlignment = Alignment.Center
    ) {
        LiquidBottomTabs(
            selectedTabIndex = { selectedIndex },
            onTabSelected = onSelect,
            backdrop = backdrop,
            tabsCount = tabs.size,
            containerColor = c.surface.copy(alpha = if (MoyunTheme.isDark) 0.82f else 0.86f),
            accentColor = c.accent,
            isLightTheme = !MoyunTheme.isDark,
            blurRadius = 18.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            tabs.forEachIndexed { index, tab ->
                LiquidBottomTab(
                    onClick = { if (index != selectedIndex) onSelect(index) },
                    selected = index == selectedIndex
                ) {
                    Icon(
                        imageVector = if (index == selectedIndex) tab.selectedIcon else tab.icon,
                        contentDescription = tab.label,
                        tint = if (index == selectedIndex) c.accent else c.labelSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (index == selectedIndex) c.accent else c.labelSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 液态玻璃顶栏：内容从其后滚动时呈现真实背景模糊（非渐变假玻璃）。
 */
@Composable
fun MoyunTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backdrop: Backdrop? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val c = MoyunTheme.colors
    val isDark = MoyunTheme.isDark
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val surface = c.background

    Box(
        modifier
            .fillMaxWidth()
            .height(statusTop + MoyunDims().topBarHeight)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (backdrop != null) {
                        Modifier.drawBackdrop(
                            backdrop = backdrop,
                            shape = { RectangleShape },
                            effects = {
                                vibrancy()
                                blur(20.dp.toPx())
                            },
                            onDrawSurface = {
                                drawRect(surface.copy(alpha = if (isDark) 0.62f else 0.72f))
                            }
                        )
                    } else {
                        Modifier
                    }
                )
        )
        Row(
            Modifier
                .fillMaxSize()
                .padding(top = statusTop, start = 8.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                TextButton(onClick = onBack) {
                    Text("返回", style = MaterialTheme.typography.labelLarge, color = c.accent)
                }
            }
            if (leading != null) leading()
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = c.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/**
 * 墨云统一页面骨架：背景 + 内容（可被玻璃采样）+ 玻璃顶栏 + 胶囊底栏。
 *
 * 页面只需关心 [content]；滚动容器使用 [contentPadding] 让内容从玻璃栏后穿过。
 */
@Composable
fun MoyunScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    tabs: List<CapsuleTab> = emptyList(),
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    topBarActions: @Composable RowScope.() -> Unit = {},
    floating: @Composable BoxScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit
) {
    val c = MoyunTheme.colors
    val backdrop = rememberLayerBackdrop()
    val isDark = MoyunTheme.isDark
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val topInset = statusTop + MoyunDims().topBarHeight + 8.dp
    val bottomInset = if (tabs.isEmpty()) navBottom + 24.dp else navBottom + 88.dp

    Box(
        modifier
            .fillMaxSize()
            .background(c.background)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
        ) {
            content(PaddingValues(top = topInset, bottom = bottomInset))
        }

        MoyunTopBar(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
            backdrop = backdrop,
            actions = topBarActions
        )

        if (tabs.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 6.dp)
            ) {
                MoyunCapsuleBar(
                    backdrop = backdrop,
                    tabs = tabs,
                    selectedIndex = selectedTab,
                    onSelect = onTabSelected
                )
            }
        }

        floating()
    }
}
