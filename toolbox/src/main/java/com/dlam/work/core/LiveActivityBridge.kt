package com.dlam.work.core

import android.content.Context
import com.dlam.work.live.LiveNotificationManager

/**
 * 实况通知兼容门面（并入 Eta Duo 后）。
 *
 * 原实现同时对接外部 IslandSDK 与本地 [LiveNotificationManager]；合并后上岛统一由
 * 宿主 Eta Duo 的 IslandPush 负责，本门面只保留本地灵动岛/常驻通知这一路，
 * 供工具箱内的任务（冻结应用、清理、下载等）闪现状态，不引入第二套外部 SDK 依赖。
 */
object LiveActivityBridge {
    fun init(context: Context) {
        // 本地通道为纯内存 + 通知实现，无需额外初始化；保留签名以兼容既有调用点。
        @Suppress("UNUSED_PARAMETER")
        val app = context.applicationContext
    }

    fun publish(
        title: String,
        text: String,
        capsule: String? = null,
        progress: Int? = null,
        progressMax: Int = 100,
    ) {
        runCatching {
            LiveNotificationManager.publish(
                title = title,
                text = text,
                capsule = capsule,
                progress = progress,
                progressMax = progressMax,
                source = "toolbox",
            )
        }
    }

    fun clear() {
        runCatching { LiveNotificationManager.clear() }
    }
}
