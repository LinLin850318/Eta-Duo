package com.dlam.work.service

import android.content.Intent
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.dlam.work.core.AppPrefs
import com.dlam.work.core.PermissionStatus

/**
 * 快捷设置磁贴：从通知栏一键开关「帧率监测浮窗」。
 * 对应参考安装包中「快捷设置磁贴」能力（BIND_QUICK_SETTINGS_TILE）的通用化实现。
 * - 状态通过 AppPrefs 与工具页开关保持同步；
 * - 缺少「显示悬浮窗」权限时点击引导去授权，不直接启动浮窗。
 */
class QuickToggleTile : TileService() {

    override fun onStartListening() = refreshTile()

    override fun onClick() {
        val ctx = applicationContext
        if (!PermissionStatus.canDrawOverlays(ctx)) {
            // 未授权：引导去开启悬浮窗权限
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${ctx.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        val next = !AppPrefs.isFpsOverlay(ctx)
        FpsOverlayService.startOrStop(ctx, next)
        AppPrefs.setFpsOverlay(ctx, next)
        refreshTile()
    }

    private fun refreshTile() {
        val ctx = applicationContext
        val on = AppPrefs.isFpsOverlay(ctx) && PermissionStatus.canDrawOverlays(ctx)
        qsTile?.apply {
            label = "帧率浮窗"
            contentDescription = if (on) "帧率浮窗：开" else "帧率浮窗：关"
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
