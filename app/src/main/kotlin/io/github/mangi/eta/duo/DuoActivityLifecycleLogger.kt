package io.github.mangi.eta.duo

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Activity 生命周期日志记录器（对齐 MoYun Weather 的 ActivityLifecycleLogger）。
 *
 * 之前只记录功能事件，缺少页面生命周期 / 导航日志，导致「无法切换页面或返回」类问题
 * 难以从日志定位。这里统一把每个 Activity 的生命周期事件写入 [DuoLogger]。
 */
internal class DuoActivityLifecycleLogger : Application.ActivityLifecycleCallbacks {

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        log(activity, "onCreate")
    }

    override fun onActivityStarted(activity: Activity) {
        log(activity, "onStart")
    }

    override fun onActivityResumed(activity: Activity) {
        log(activity, "onResume")
    }

    override fun onActivityPaused(activity: Activity) {
        log(activity, "onPause")
    }

    override fun onActivityStopped(activity: Activity) {
        log(activity, "onStop")
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {
        log(activity, "onSaveInstanceState")
    }

    override fun onActivityDestroyed(activity: Activity) {
        log(activity, "onDestroy")
    }

    private fun log(activity: Activity, event: String) {
        DuoLogger.i("Lifecycle", "${activity.javaClass.simpleName}.$event")
    }
}
