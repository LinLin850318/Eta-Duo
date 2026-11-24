package com.dlam.work.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 安装器（墨云原生实现，对应参考包中的安装组件类能力）。
 * 经 FileProvider 暴露 APK 并拉起系统安装器（需 REQUEST_INSTALL_PACKAGES 权限，已声明）。
 */
object InstallerHelper {

    /** 安装本地 APK 文件。 */
    suspend fun install(ctx: Context, apk: File): OpResult = withContext(Dispatchers.IO) {
        runCatching {
            val uri: Uri = FileProvider.getUriForFile(
                ctx,
                ctx.packageName + ".fileprovider",
                apk,
            )
            val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                // 旧版本需显式授权读取 URI
                ctx.grantUriPermission(ctx.packageManager.getPackageInstaller()?.javaClass?.name, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(intent)
            OpResult(true, "已拉起系统安装器：${apk.name}")
        }.getOrDefault(OpResult(false, "拉起安装器失败"))
    }
}
