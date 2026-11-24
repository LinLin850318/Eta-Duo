package com.dlam.work.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 证书绑定校检（签名证书绑定校验）。
 *
 * 两类场景：
 *  1. 自检：运行中的 App 是否由官方 MOYUN 证书签名——防二次打包/篡改版本运行；
 *  2. 更新前校验：待安装的更新 APK 是否由官方 MOYUN 证书签名——防恶意更新静默替换。
 *
 * 官方证书：MoYun.jks，别名 "moyun by dlam"，CN=MOYUN，RSA 2048 / SHA256withRSA。
 */
object SignatureVerifier {

    /** 官方 MOYUN 证书 SHA-256（大写无分隔符，与 keytool 输出的 CC:CD:3C:6A:... 对应）。 */
    const val MOYUN_CERT_SHA256 =
        "CCCD3C6AFA1D81D8A4C8B21DE57C2BA3EC683ED60ACF752706B930325230E33D"

    /** 当前运行 App 的签名证书是否与官方一致。 */
    fun verifySelf(context: Context): Boolean =
        currentCertSha256(context) == MOYUN_CERT_SHA256

    /** 待安装 APK 文件的签名证书是否与官方一致（安装前调用）。 */
    fun verifyApkFile(context: Context, apk: File): Boolean =
        apkFileCertSha256(context, apk) == MOYUN_CERT_SHA256

    /** 取当前运行 App 的签名证书 SHA-256；失败返回 null。 */
    fun currentCertSha256(context: Context): String? = try {
        val pm = context.packageManager
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            ).signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES,
            ).signatures
        }
        certs?.firstOrNull()?.toByteArray()?.sha256Hex()
    } catch (_: Exception) {
        null
    }

    /** 取 APK 文件的签名证书 SHA-256；失败或无法解析返回 null。 */
    fun apkFileCertSha256(context: Context, apk: File): String? = try {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(
            apk.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return null
        info.applicationInfo?.let { ai ->
            ai.sourceDir = apk.absolutePath
            ai.publicSourceDir = apk.absolutePath
        }
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        certs?.firstOrNull()?.toByteArray()?.sha256Hex()
    } catch (_: Exception) {
        null
    }

    private fun ByteArray.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(this)
            .joinToString("") { "%02X".format(it) }
}
