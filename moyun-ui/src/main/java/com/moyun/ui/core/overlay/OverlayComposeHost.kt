package com.moyun.ui.core.overlay

import android.content.Context
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * 悬浮窗里的 Compose 宿主。
 *
 * 直接把 `ComposeView` 加进 `WindowManager` 而不设置 ViewTree 各类 Owner 时，
 * Compose 在首次组合时会抛 `IllegalStateException: ViewTreeLifecycleOwner not found`，
 * 表现就是「一开浮窗就闪退」。这里提供一个最小可用的 Owner 组合（Lifecycle +
 * SavedState + ViewModelStore），并封装 add/remove，任何异常都被捕获并回调，
 * 不让浮窗失败拖垮整个进程。
 */
class OverlayComposeHost(context: Context) :
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    /** 只能在主线程创建；内部已把 owner 置为 RESUMED，可直接组合。 */
    init {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun destroy() {
        runCatching { lifecycleRegistry.currentState = Lifecycle.State.DESTROYED }
        runCatching { store.clear() }
    }
}

/**
 * 创建一个已经挂好 ViewTree Owner 的 ComposeView。
 *
 * @param content Compose 内容
 * @return (view, host)，调用方负责在移除时调用 host.destroy()
 */
fun createOverlayComposeView(
    context: Context,
    content: @androidx.compose.runtime.Composable () -> Unit
): Pair<ComposeView, OverlayComposeHost> {
    val host = OverlayComposeHost(context)
    val view = ComposeView(context).apply {
        setViewTreeLifecycleOwner(host)
        setViewTreeSavedStateRegistryOwner(host)
        setViewTreeViewModelStoreOwner(host)
        setContent(content)
    }
    return view to host
}

/**
 * 安全添加浮窗。返回 false 表示系统拒绝（权限/厂商限制），调用方应关闭服务而不是崩溃。
 */
fun safeAddOverlay(
    windowManager: WindowManager,
    view: View,
    params: WindowManager.LayoutParams,
    onError: (Throwable) -> Unit = {}
): Boolean = try {
    windowManager.addView(view, params)
    true
} catch (t: Throwable) {
    runCatching { windowManager.removeView(view) }
    onError(t)
    false
}

/** 安全移除浮窗（重复移除/视图已 detach 均不抛异常）。 */
fun safeRemoveOverlay(windowManager: WindowManager, view: View?) {
    if (view == null) return
    runCatching { windowManager.removeViewImmediate(view) }
}
