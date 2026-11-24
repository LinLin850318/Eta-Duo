package com.dlam.work.core

import android.app.WallpaperManager
import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 壁纸管理（墨云原生实现，对应参考包中的壁纸类能力）。
 * 通过系统 WallpaperManager 设置桌面 / 锁屏壁纸，仅需 SET_WALLPAPER 权限（普通应用可声明）。
 */
object WallpaperManagerMoyun {

    /** 设置桌面壁纸（锁屏视系统版本与权限而定）。 */
    suspend fun set(ctx: Context, uri: Uri, lockScreen: Boolean = false): OpResult = withContext(Dispatchers.IO) {
        runCatching {
            val mgr = WallpaperManager.getInstance(ctx)
            ctx.contentResolver.openInputStream(uri)?.use { stream ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && lockScreen) {
                    mgr.setStream(stream, null, true, WallpaperManager.FLAG_LOCK)
                } else {
                    mgr.setStream(stream)
                }
            }
            OpResult(true, if (lockScreen) "锁屏壁纸已设置" else "桌面壁纸已设置")
        }.getOrDefault(OpResult(false, "设置壁纸失败（需 SET_WALLPAPER 权限）"))
    }
}
