package io.github.mangi.eta.ui.adaptive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo

/**
 * 窗口宽度分级（对齐 Material 3 window size class 阈值）。
 *
 * - Compact  < 600dp   手机竖屏 / 小折叠合盖（外屏）
 * - Medium   600–839dp 手机横屏 / 小折叠展开 / 平板竖屏
 * - Expanded >= 840dp  平板横屏 / 阔折叠 / 双折叠展开 / 三折叠 / 2-in-1 自由窗口
 */
enum class WidthClass { Compact, Medium, Expanded }

/** 折叠形态（由 [FoldingFeature] 推导，非折叠设备恒为 [Flat]）。 */
enum class FoldMode {
    /** 不可折叠 / 完全展开且无分隔铰链 */
    Flat,

    /** 半折叠、铰链水平：桌面形态（上半屏内容，下半屏操作） */
    Tabletop,

    /** 半折叠、铰链垂直：书本形态（左右分屏） */
    Book,

    /** 完全展开但铰链仍分隔屏幕：双屏形态（沿铰链左右分屏） */
    DualScreen,
}

/**
 * 一次窗口布局快照：所有自适应决策只看这一个对象。
 */
@Stable
data class EtaFormFactor(
    val widthDp: Int = 360,
    val heightDp: Int = 780,
    val widthClass: WidthClass = WidthClass.Compact,
    val foldMode: FoldMode = FoldMode.Flat,
    /** 铰链在窗口内的竖向起点（dp），Book / DualScreen 用于分栏位置 */
    val hingeStartDp: Int = 0,
    /** 铰链厚度（dp），无铰链为 0 */
    val hingeThicknessDp: Int = 0,
    /** 2-in-1（PC 形态：ChromeOS / Windows 子系统 / 桌面模式） */
    val isTwoInOne: Boolean = false,
) {
    /** 使用侧边导航栏（平板 / 展开折叠 / 2-in-1 / 双屏） */
    val useNavigationRail: Boolean
        get() = widthClass == WidthClass.Expanded || foldMode == FoldMode.DualScreen

    /** 上下分屏（桌面形态） */
    val useTabletopSplit: Boolean
        get() = foldMode == FoldMode.Tabletop

    companion object {
        fun of(widthDp: Int, heightDp: Int, fold: FoldSpec, isTwoInOne: Boolean): EtaFormFactor {
            val widthClass = when {
                widthDp >= 840 -> WidthClass.Expanded
                widthDp >= 600 -> WidthClass.Medium
                else -> WidthClass.Compact
            }
            return EtaFormFactor(
                widthDp = widthDp,
                heightDp = heightDp,
                widthClass = widthClass,
                foldMode = fold.mode,
                hingeStartDp = fold.hingeStartDp,
                hingeThicknessDp = fold.hingeThicknessDp,
                isTwoInOne = isTwoInOne,
            )
        }
    }
}

/** 折叠特征的精简投影（与 Android 类型解耦，便于测试与默认值）。 */
data class FoldSpec(
    val mode: FoldMode = FoldMode.Flat,
    val hingeStartDp: Int = 0,
    val hingeThicknessDp: Int = 0,
)

val LocalEtaFormFactor = staticCompositionLocalOf { EtaFormFactor() }

/**
 * 注入当前窗口形态。[EtaFormFactor] 通过 WindowInfoTracker 跟随窗口尺寸 / 折叠姿态变化。
 */
@Composable
fun ProvideEtaFormFactor(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val activity = remember(context) { context.findActivity() }
    var layoutInfo by remember { mutableStateOf<WindowLayoutInfo?>(null) }

    LaunchedEffect(activity) {
        val host = activity ?: return@LaunchedEffect
        runCatching {
            WindowInfoTracker.getOrCreate(host)
                .windowLayoutInfo(host)
                .collect { layoutInfo = it }
        }
    }

    val twoInOne = remember(context) {
        runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PC)
        }.getOrDefault(false)
    }

    val fold = layoutInfo.toFoldSpec(density.density)
    val formFactor = EtaFormFactor.of(
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp,
        fold = fold,
        isTwoInOne = twoInOne,
    )

    androidx.compose.runtime.CompositionLocalProvider(
        LocalEtaFormFactor provides formFactor,
        content = content,
    )
}

private fun WindowLayoutInfo?.toFoldSpec(density: Float): FoldSpec {
    val feature = this?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull()
        ?: return FoldSpec()
    val thicknessDp = (feature.bounds.height().takeIf { feature.orientation == FoldingFeature.Orientation.HORIZONTAL }
        ?: feature.bounds.width()).let { (it / density).toInt() }
    val startDp = if (feature.orientation == FoldingFeature.Orientation.HORIZONTAL) {
        (feature.bounds.top / density).toInt()
    } else {
        (feature.bounds.left / density).toInt()
    }
    val mode = when {
        feature.state == FoldingFeature.State.HALF_OPENED &&
            feature.orientation == FoldingFeature.Orientation.HORIZONTAL -> FoldMode.Tabletop
        feature.state == FoldingFeature.State.HALF_OPENED -> FoldMode.Book
        feature.isSeparating -> FoldMode.DualScreen
        else -> FoldMode.Flat
    }
    return FoldSpec(mode = mode, hingeStartDp = startDp, hingeThicknessDp = thicknessDp)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
