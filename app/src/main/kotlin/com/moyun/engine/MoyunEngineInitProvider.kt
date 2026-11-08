package com.moyun.engine

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import com.moyun.live.MoyunLiveEngine

/**
 * 启动初始化提供者：不写各 App 的 Application，也能在进程启动时完成引擎安装。
 *
 * 各 App 在 AndroidManifest 中声明该 Provider（authorities 按包名区分），
 * 系统在 Application.onCreate 之前调用 [onCreate]，随后 [install] 完成注册。
 * 两个引擎共用同一个 Provider，避免重复声明。
 */
class MoyunEngineInitProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        runCatching {
            val key = ctx.packageName.let { pkg ->
                when {
                    pkg.contains("work") -> "workbox"
                    pkg.contains("notebook") -> "notebook"
                    pkg.contains("literature") -> "literature"
                    pkg.contains("weather") -> "weather"
                    pkg.contains("log") -> "log"
                    pkg.contains("console") -> "console"
                    pkg.contains("eta") -> "eta"
                    pkg.contains("noticeflow") -> "noticeflow"
                    else -> "unknown"
                }
            }
            MoyunServiceEngine.install(ctx, key)
            MoyunLiveEngine.install(ctx, key)
            MoyunServiceEngine.audit("provider.init", "pkg=${ctx.packageName} key=$key")
        }
        // 永远返回 true，初始化失败也不能拖垮 App 启动
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
