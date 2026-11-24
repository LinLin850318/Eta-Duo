package com.dlam.work.accessibility

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.util.Log

/**
 * 墨云工具箱无障碍服务。
 * 用于手势模拟、界面元素分析与自动化桥接（如侧键、敲击背面、一键操作等），
 * 并对外提供系统级全局操作（返回 / 桌面 / 最近任务 / 通知栏 / 快捷设置）。
 *
 * 所有事件均在本地处理，不上传任何数据。
 * UI 通过 [instance] 单例下发 [globalAction]，未开启服务时为 null（触发前会自动引导去系统设置开启）。
 */
class WorkboxAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "WorkboxA11y"

        /** 当前已连接的实例；UI 通过它下发全局操作。未开启服务时为 null。 */
        @Volatile
        var instance: WorkboxAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "无障碍服务已连接")
    }

    /**
     * 执行系统级全局操作（返回 / 桌面 / 最近任务 / 通知栏 / 快捷设置等）。
     * 返回是否成功下发。
     */
    fun globalAction(action: Int): Boolean =
        runCatching { performGlobalAction(action) }.getOrDefault(false)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 预留：可在此采集界面结构用于自动化桥接（本地处理）。
        // 当前版本仅作为能力占位，不采集 / 不上传数据。
    }

    override fun onInterrupt() {
        Log.i(TAG, "无障碍服务被中断")
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }
}
