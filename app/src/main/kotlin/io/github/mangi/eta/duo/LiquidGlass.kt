package io.github.mangi.eta.duo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.duo.liquid.backdrop.Backdrop
import io.github.mangi.eta.duo.LocalIsDark
import io.github.mangi.eta.duo.liquid.backdrop.drawBackdrop
import io.github.mangi.eta.duo.liquid.backdrop.effects.blur
import io.github.mangi.eta.duo.liquid.backdrop.effects.lens
import io.github.mangi.eta.duo.liquid.backdrop.effects.vibrancy
import io.github.mangi.eta.duo.liquid.backdrop.isRenderEffectSupported
import io.github.mangi.eta.duo.liquid.backdrop.isRuntimeShaderSupported
import io.github.mangi.eta.duo.liquid.tabs.LiquidBottomTab
import io.github.mangi.eta.duo.liquid.tabs.LiquidBottomTabs

/**
 * 墨云日志 · 液态玻璃适配层（完整移植 MoYun Weather 的 liquid/backdrop 引擎）。
 *
 * ## 三条铁律（必须遵守，否则玻璃会采样到自己 → 纯色块/递归泛白）
 * 1. `Modifier.layerBackdrop(backdrop)` 只挂在**仅包含页面内容**的 Box 上；
 *    所有玻璃面板都是该 Box 的**兄弟节点**。
 * 2. 玻璃面板必须是**一整个连续 layer**，不可拆块（会产生接缝与模糊跳变）。
 * 3. 圆角/裁剪节点要显式 `CompositingStrategy.Offscreen`。
 *
 * ## API 分档（minSdk 26）
 * - API >= 33：`blur` + `lens`（折射 + **色散 chromatic aberration**）全效果。
 * - API 31/32：有模糊、无折射（Budget-aware 静默降级，属预期行为）。
 * - API < 31：`blur`/`lens` 均静默失效 → 必须回退到 `FALLBACK_OPAQUE_ALPHA` 近不透明底色，
 *   否则页面内容会原样穿透半透明玻璃，与文字糊成一片。
 */
object MoyunGlassTokens {

    /** 顶栏内容区高度（不含状态栏）。 */
    val TOP_BAR_CONTENT_HEIGHT: Dp = 56.dp

    /** 顶栏玻璃总高度 = 状态栏 + 内容区（含底部渐变余量）。 */
    val TOP_BAR_HEIGHT: Dp = 76.dp

    /** 底栏 `LiquidBottomTabs` 外框高度。 */
    val TAB_BAR_OUTER_HEIGHT: Dp = 64.dp

    /** 底栏距底部间距。 */
    val BOTTOM_GAP: Dp = 14.dp

    /** 底栏胶囊最大宽度（横屏/平板不拉成长条）。 */
    val TAB_BAR_MAX_WIDTH: Dp = 640.dp

    /** 默认模糊半径。 */
    val BLUR_RADIUS: Dp = 10.dp

    /** 折射高度（dp），用于 `lens()`。 */
    val REFRACTION_HEIGHT: Dp = 20.dp

    /** 折射强度（dp），用于 `lens()`。 */
    val REFRACTION_AMOUNT: Dp = 16.dp

    /** 是否有 RenderEffect 真·模糊（API >= 31）。 */
    val isGlassBlurAvailable: Boolean get() = isRenderEffectSupported()

    /** 是否有 RuntimeShader 折射/色散（API >= 33）。 */
    val isGlassRefractionAvailable: Boolean get() = isRuntimeShaderSupported()

    /** API < 31 的近不透明回退阈值：**绝对不要**改成半透明。 */
    const val FALLBACK_OPAQUE_ALPHA: Float = 0.96f

    /**
     * 玻璃表面不透明度。API < 31 一律回退 [FALLBACK_OPAQUE_ALPHA]（忽略用户透明度参数）。
     */
    fun glassSurfaceAlpha(isDark: Boolean, alphaOverride: Int = -1): Float {
        if (!isGlassBlurAvailable) return FALLBACK_OPAQUE_ALPHA
        val base = if (isDark) 0.52f else 0.42f
        return if (alphaOverride in 0..100) (alphaOverride / 100f).coerceAtLeast(0.12f) else base
    }
}

/**
 * 液态玻璃顶栏：真实 backdrop 采样 + 模糊 + **折射 + 色散**。
 *
 * [glassProgress] 0f..1f：动态模糊进度（0 = 完全透明，仅浮动标题；1 = 完整玻璃）。
 *
 * 必须在调用方把 `layerBackdrop` 挂在内容 Box 上之后，作为其**兄弟节点**使用。
 */
@Composable
fun MoyunLiquidTopBar(
    backdrop: Backdrop,
    title: String,
    modifier: Modifier = Modifier,
    glassProgress: Float = 1f,
    onBack: (() -> Unit)? = null,
    leading: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {}
) {
    val p = glassProgress.coerceIn(0f, 1f)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val glassAlpha = MoyunGlassTokens.glassSurfaceAlpha(LocalIsDark.current)

    Box(
        modifier
            .fillMaxWidth()
            .height(
                WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                    MoyunGlassTokens.TOP_BAR_CONTENT_HEIGHT
            )
    ) {
        // ---- 玻璃层：随滚动进度渐显（ contentAdaptation: 采样的是下方页面像素） ----
        if (p > 0.01f) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        alpha = p
                    }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { RoundedCornerShape(0.dp) },
                        highlight = null,
                        shadow = null,
                        effects = {
                            vibrancy()
                            blur(MoyunGlassTokens.BLUR_RADIUS.toPx())
                            // 折射 + 色散（API >= 33；低版本静默降级为仅模糊）
                            lens(
                                refractionHeight = MoyunGlassTokens.REFRACTION_HEIGHT.toPx(),
                                refractionAmount = MoyunGlassTokens.REFRACTION_AMOUNT.toPx(),
                                depthEffect = true,
                                chromaticAberration = true
                            )
                        },
                        onDrawSurface = {
                            drawRect(surfaceColor.copy(alpha = glassAlpha))
                        }
                    )
            )
        }

        // ---- 内容层（返回 / 标题 / 尾部操作） ----
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(MoyunGlassTokens.TOP_BAR_CONTENT_HEIGHT)
        ) {
            Row(
                Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (onBack != null) {
                        GlassIconButton(icon = Icons.AutoMirrored.Rounded.ArrowBack, desc = "返回", onClick = onBack)
                    } else {
                        leading()
                    }
                }
                Box(Modifier.weight(1.6f), contentAlignment = Alignment.Center) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    trailing()
                }
            }
        }
    }
}

/** 玻璃栏上的圆形图标按钮（统一 38dp 命中区） */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier: Modifier = Modifier
) {
    Box(
        modifier
            .size(38.dp)
            .glassCircleClickable(onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = desc,
            tint = tint,
            modifier = Modifier.size(21.dp)
        )
    }
}

private fun Modifier.glassCircleClickable(onClick: () -> Unit): Modifier =
    this.clip(CircleShape).clickable(onClick = onClick)

/** 底栏导航项（供 Liquid 导航栏使用） */
data class LiquidNavItem(val route: String, val label: String, val icon: ImageVector)

/**
 * 液态玻璃底部导航栏：使用 liquid 引擎的 `LiquidBottomTabs`
 * （指示器为真实折射/色散采样，三层结构缺一不可）。
 */
@Composable
fun MoyunLiquidNavBar(
    backdrop: Backdrop,
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    fab: @Composable RowScope.() -> Unit = {}
) {
    val isDark = LocalIsDark.current
    val containerColor = MaterialTheme.colorScheme.surface.copy(
        alpha = MoyunGlassTokens.glassSurfaceAlpha(isDark)
    )

    Row(
        modifier
            .fillMaxWidth()
            .widthIn(max = MoyunGlassTokens.TAB_BAR_MAX_WIDTH),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiquidBottomTabs(
            selectedTabIndex = { selectedIndex },
            onTabSelected = { idx -> if (idx != selectedIndex) onSelect(idx) },
            backdrop = backdrop,
            tabsCount = items.size,
            containerColor = containerColor,
            accentColor = accentColor,
            // 必须显式传：默认取 isSystemInDarkTheme()，与应用内主题切换不一致。
            isLightTheme = !isDark,
            blurRadius = MoyunGlassTokens.BLUR_RADIUS,
            modifier = Modifier.weight(1f)
        ) {
            items.forEachIndexed { index, item ->
                LiquidBottomTab(
                    onClick = { if (index != selectedIndex) onSelect(index) },
                    selected = selectedIndex == index
                ) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        // 采集 FAB 与药丸栏之间的固定间距：指示药丸滑到最后一个 tab（设置）时
        // 距其右边缘仅 4dp，会与相邻的圆形 FAB 视觉粘连（表现为"记录按钮错位"）。
        Spacer(Modifier.width(10.dp))
        fab()
    }
}

/**
 * 液态玻璃圆形按钮（用于采集 FAB）：同样走 backdrop 采样 + 折射。
 */
@Composable
fun MoyunLiquidGlassCircle(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val isDark = LocalIsDark.current
    val surfaceTint = MaterialTheme.colorScheme.primaryContainer.copy(
        alpha = MoyunGlassTokens.glassSurfaceAlpha(isDark).coerceAtLeast(0.65f)
    )
    Box(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { CircleShape },
                highlight = null,
                shadow = null,
                effects = {
                    vibrancy()
                    blur(MoyunGlassTokens.BLUR_RADIUS.toPx())
                    lens(
                        refractionHeight = 14.dp.toPx(),
                        refractionAmount = 12.dp.toPx(),
                        depthEffect = true,
                        chromaticAberration = true
                    )
                },
                onDrawSurface = { drawRect(surfaceTint) }
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
