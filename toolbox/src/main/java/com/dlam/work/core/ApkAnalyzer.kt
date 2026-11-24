package com.dlam.work.core

import android.content.Context
import android.content.pm.PackageManager
import java.io.File

/**
 * 实时 APK 解析引擎（重功能 · 设备端）。
 *
 * 对标离线逆向中对 35 个参考包的 apktool 解包：在工具箱内对任意 APK（已安装应用 / 外部文件）
 * 即时解析其清单，输出包名、版本、min/target SDK、权限、四大组件、签名证书 SHA-256。
 *
 * 实现复用 Android 原生 [PackageManager.getPackageArchiveInfo]，无需打包 apktool；
 * 解析失败（非 APK / 损坏）时返回 null，由 UI 给出提示。
 */
object ApkAnalyzer {

    data class ApkAnalysis(
        val path: String,
        val pkg: String?,
        val label: String?,
        val versionName: String?,
        val versionCode: Long?,
        val minSdk: Int?,
        val targetSdk: Int?,
        val permissions: List<String>,
        val activities: List<String>,
        val services: List<String>,
        val receivers: List<String>,
        val providers: List<String>,
        val certSha256: String?,
    )

    private val FLAGS = PackageManager.GET_PERMISSIONS or
        PackageManager.GET_ACTIVITIES or
        PackageManager.GET_SERVICES or
        PackageManager.GET_RECEIVERS or
        PackageManager.GET_PROVIDERS or
        PackageManager.GET_SIGNING_CERTIFICATES

    fun analyze(context: Context, apk: File): ApkAnalysis? = runCatching {
        val pm = context.packageManager
        val info = pm.getPackageArchiveInfo(apk.absolutePath, FLAGS) ?: return null
        info.applicationInfo?.let { ai ->
            ai.sourceDir = apk.absolutePath
            ai.publicSourceDir = apk.absolutePath
        }
        @Suppress("DEPRECATION")
        val acts = info.activities?.mapNotNull { it.name } ?: emptyList()
        @Suppress("DEPRECATION")
        val servs = info.services?.mapNotNull { it.name } ?: emptyList()
        @Suppress("DEPRECATION")
        val recvs = info.receivers?.mapNotNull { it.name } ?: emptyList()
        @Suppress("DEPRECATION")
        val provs = info.providers?.mapNotNull { it.name } ?: emptyList()

        ApkAnalysis(
            path = apk.absolutePath,
            pkg = info.packageName,
            label = info.applicationInfo?.loadLabel(pm)?.toString(),
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            minSdk = info.applicationInfo?.minSdkVersion,
            targetSdk = info.applicationInfo?.targetSdkVersion,
            permissions = info.requestedPermissions?.toList() ?: emptyList(),
            activities = acts,
            services = servs,
            receivers = recvs,
            providers = provs,
            certSha256 = SignatureVerifier.apkFileCertSha256(context, apk),
        )
    }.getOrNull()
}
