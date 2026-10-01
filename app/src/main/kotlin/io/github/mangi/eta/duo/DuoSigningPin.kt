package io.github.mangi.eta.duo

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.security.MessageDigest

/**
 * Eta Duo · 签名证书绑定（Certificate Pinning）。
 *
 * 应用以 MoYun (DLAM) 正式签名证书构建发布，其 SHA-256 指纹固化进二进制。
 * 运行期校验：
 *   1. [verifySelfSignature] —— 自完整性 / 防重签篡改（启动时执行）；
 *   2. [verifyApkFileSignature] —— 自动更新安装前签名校验闸门，防中间人替换。
 *
 * 指纹来源：`MoYun.jks`，别名 `MoYun By DLAM`，有效期 2026-09-18 → 2054-02-03。
 * 证书轮换时必须同步更新常量并重新发布。
 */
object DuoSigningPin {

    private const val TAG = "EtaDuoSigningPin"

    /** 正式签名证书 SHA-256 指纹（冒号分隔大写，与 keytool 输出一致） */
    const val PINNED_SIGNING_CERT_SHA256 =
        "CC:CD:3C:6A:FA:1D:81:D8:A4:C8:B2:1D:E5:7C:2B:A3:EC:68:3E:D6:0A:CF:75:27:06:B9:30:32:52:30:E3:3D"

    private fun String.normalizedHex(): String =
        uppercase().replace(":", "").replace("-", "")

    private fun flagsForApi(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    private fun sha256Hex(sig: android.content.pm.Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(sig.toByteArray())
            .joinToString("") { "%02X".format(it) }

    private fun PackageInfo.apkCerts(): Array<out android.content.pm.Signature>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            signatures
        }

    /** 校验当前应用自身 APK 是否由固化证书签署 */
    fun verifySelfSignature(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, flagsForApi())
            ?: return false
        val certs = info.apkCerts() ?: return false
        certs.any { sha256Hex(it) == PINNED_SIGNING_CERT_SHA256.normalizedHex() }
    }.onFailure { Log.w(TAG, "自签名校验异常", it) }.getOrDefault(false)

    /** 校验「待安装 APK 文件」是否由固化证书签署（自动更新安装前闸门） */
    fun verifyApkFileSignature(context: Context, apkPath: String): Boolean = runCatching {
        val info = context.packageManager.getPackageArchiveInfo(apkPath, flagsForApi())
            ?: return false
        val certs = info.apkCerts() ?: return false
        certs.any { sha256Hex(it) == PINNED_SIGNING_CERT_SHA256.normalizedHex() }
    }.onFailure { Log.w(TAG, "APK 文件签名校验异常: $apkPath", it) }.getOrDefault(false)
}
