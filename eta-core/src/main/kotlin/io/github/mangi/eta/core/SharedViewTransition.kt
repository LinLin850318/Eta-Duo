package io.github.mangi.eta.core

import android.app.Activity
import android.app.ActivityOptions
import android.os.Bundle
import android.view.View
import com.itgsa.animation.sharedview.ViewAnimationConfig
import com.itgsa.animation.sharedview.ViewAnimationListener
import com.itgsa.animation.sharedview.ViewAnimationManager

/** 一镜到底动画回调（语义对齐 SharedView Kit Listener）。 */
interface SharedViewListener {
    fun onStart(animMode: Int) {}
    fun onCancel(animMode: Int) {}
    fun onEnd(animMode: Int) {}
}

/**
 * 金标联盟 SharedView Kit（一镜到底/无缝动画）薄封装。
 *
 * 运行时先判断设备是否声明支持；不支持、Kit 类缺失或构造失败时全部回退到普通转场，
 * 不向调用方抛出异常。坐标：`gsai.sdk:sharedview-kit`，公开 Nexus，免鉴权。
 */
object SharedViewTransition {

    /** 当前设备是否声明支持 SharedViewKit（返回值 > 0 为协议版本号）。 */
    fun isSupported(): Boolean = runCatching {
        ViewAnimationManager.isViewAnimationSupported() > 0
    }.getOrDefault(false)

    /**
     * 构造打开详情页的 [ActivityOptions]；不支持时返回 null，调用方走普通 `startActivity`。
     *
     * @param anchor   列表/网格上被点击的锚点 View
     * @param radiusPx 卡片圆角（px），<= 0 表示不设置圆角
     * @param extras   动画附加参数；为 null 时仅用默认配置
     */
    fun makeOpenOptions(
        anchor: View?,
        radiusPx: Float = 0f,
        extras: Bundle? = null,
        listener: SharedViewListener? = null
    ): ActivityOptions? {
        if (!isSupported() || anchor == null) return null
        return runCatching {
            val config = ViewAnimationConfig().apply { if (radiusPx > 0f) setRadius(radiusPx) }
            val bundle = extras ?: config.toBundle()
            val kitListener = listener?.let {
                object : ViewAnimationListener {
                    override fun onAnimationStart(mode: Int) = it.onStart(mode)
                    override fun onAnimationCancel(mode: Int) = it.onCancel(mode)
                    override fun onAnimationEnd(mode: Int) = it.onEnd(mode)
                }
            }
            ViewAnimationManager.makeViewAnimationOptions(anchor, bundle, kitListener)
        }.getOrNull()
    }

    /** 在详情页 `finish` 前调用，应用返回侧无缝动画；不支持时无操作。 */
    fun applyBack(activity: Activity, extras: Bundle? = null) {
        if (!isSupported()) return
        runCatching { ViewAnimationManager.overrideViewAnimationTransition(activity, extras) }
    }

    /** 取消当前进行中的转场动画，返回 Kit 是否报告取消成功。 */
    fun cancel(): Boolean =
        runCatching { ViewAnimationManager.cancelCurrentViewAnimation() }.getOrDefault(false)
}
