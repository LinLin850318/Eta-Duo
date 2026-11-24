package com.dlam.work.core

import android.content.Context
import android.os.Environment
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 存储与清理（墨云原生实现，对应参考包中的存储类能力）。
 * - 读取内部 / 外部存储容量（StatFs，无需权限）；
 * - 清理本应用缓存、触发系统缓存修剪（trim-caches，需 提权通道）；
 * - 清理指定用户应用缓存目录（需 提权通道）。
 */
object StorageManager {

    data class StorageInfo(
        val label: String,
        val totalMb: Long,
        val freeMb: Long,
        val usedMb: Long,
        val path: String,
    )

    suspend fun snapshot(): List<StorageInfo> = withContext(Dispatchers.IO) {
        val list = mutableListOf<StorageInfo>()
        fun add(label: String, f: File) {
            runCatching {
                val fs = StatFs(f.absolutePath)
                val block = fs.blockSizeLong
                val total = fs.blockCountLong * block / (1024 * 1024)
                val avail = fs.availableBlocksLong * block / (1024 * 1024)
                list.add(StorageInfo(label, total, avail, (total - avail).coerceAtLeast(0), f.absolutePath))
            }
        }
        add("内部存储", Environment.getDataDirectory())
        val ext = Environment.getExternalStorageDirectory()
        if (ext != null) add("外部存储", ext)
        list
    }

    /** 清理本应用自身缓存（无需权限）。 */
    suspend fun clearOwnCache(ctx: Context): OpResult = withContext(Dispatchers.IO) {
        runCatching {
            ctx.cacheDir.deleteRecursively()
            ctx.externalCacheDir?.deleteRecursively()
            OpResult(true, "本应用缓存已清理")
        }.getOrDefault(OpResult(false, "清理失败"))
    }

    /** 触发系统缓存修剪（pm trim-caches，需 提权通道）。 */
    suspend fun trimSystemCaches(): OpResult {
        val r = PermissionBridge.runShell("pm trim-caches 9999999")
        return if (r.code == 0) OpResult(true, "已请求系统修剪缓存", r.out)
        else OpResult(false, "需 无线调试提权 / Root 才能修剪系统缓存", r.err.ifBlank { r.out })
    }

    /** 清理指定应用缓存目录（需 提权通道）。 */
    suspend fun clearAppCache(pkg: String): OpResult {
        val r = PermissionBridge.runShell("rm -rf /data/data/$pkg/cache/*")
        return if (r.code == 0) OpResult(true, "已清理 $pkg 缓存", r.out)
        else OpResult(false, "需 无线调试提权 / Root 才能清理 $pkg 缓存", r.err.ifBlank { r.out })
    }
}
