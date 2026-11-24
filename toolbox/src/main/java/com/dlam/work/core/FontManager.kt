package com.dlam.work.core

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 字体管理（墨云原生实现，对应参考包中的字体类能力）。
 * - 列出系统已装字体与应用自带字体；
 * - 安装字体到系统字体目录（需 提权通道（无线调试 / Root）：remount + 拷贝）；
 * - 无 提权通道 时仅提供「预览」，并引导用户前往授权。
 * 全程 runCatching，任何失败都不影响主流程。
 */
object FontManager {

    data class FontInfo(val name: String, val path: String, val system: Boolean)

    /** 枚举系统字体目录下的 ttf/otf。 */
    suspend fun listSystemFonts(): List<FontInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File("/system/fonts")
            if (dir.isDirectory) {
                dir.listFiles { f -> f.extension.lowercase() in setOf("ttf", "otf", "ttc") }
                    ?.map { FontInfo(it.name, it.absolutePath, true) }
                    ?.sortedBy { it.name } ?: emptyList()
            } else emptyList()
        }.getOrDefault(emptyList())
    }

    /** 从 Uri 拷贝字体到本应用私有目录并预览（无需任何权限）。 */
    suspend fun previewFromUri(ctx: Context, uri: Uri): Typeface? = withContext(Dispatchers.IO) {
        runCatching {
            val dst = File(ctx.cacheDir, "preview_font.ttf")
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                dst.outputStream().use { out -> input.copyTo(out) }
            }
            Typeface.createFromFile(dst)
        }.getOrNull()
    }

    /**
     * 安装字体到系统字体目录（需 提权通道）。
     * 步骤：remount /system 可读写 → 拷贝 → 修正权限/安全上下文。
     */
    suspend fun install(ctx: Context, uri: Uri, fontName: String): OpResult = withContext(Dispatchers.IO) {
        val safe = fontName.replace(Regex("[^A-Za-z0-9._-]"), "_").let { if (it.lowercase().endsWith(".ttf")) it else "$it.ttf" }
        val tmp = File(ctx.cacheDir, safe)
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        }.onFailure { return@withContext OpResult(false, "读取字体文件失败：${it.message}") }

        val dest = "/system/fonts/$safe"
        val cmds = listOf(
            "mount -o remount,rw /system",
            "cp ${tmp.absolutePath} $dest",
            "chmod 644 $dest",
            "chcon u:object_r:system_file:s0 $dest",
            "mount -o remount,ro /system",
        )
        val r = PermissionBridge.runShell(cmds.joinToString(" ; "))
        if (r.code == 0) OpResult(true, "字体已安装：$dest", r.out)
        else OpResult(false, "安装失败（需 无线调试提权 / Root）", r.err.ifBlank { r.out })
    }
}
