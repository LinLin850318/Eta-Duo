package io.github.mangi.eta.duo

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import io.github.mangi.eta.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Eta Duo · 匿名设备统计上报（接入墨云统计服务）。
 *
 * - 对齐墨云天气 / 心流手记：上报厂商 brand / 厂商 manufacturer / 型号 model / 设备 device /
 *   安卓版本 androidRelease / SDK sdkInt / 厂商 ROM 名称与版本（romName/romVersion）/
 *   App 包名与版本 / 设备级 GUID（Android ID）/ 随机安装 ID（installId）；
 * - 服务端端点优先级：[DuoPrefs.statsEndpoint]（用户手动配置）> [DuoPrefs.remoteStatsEndpoint]
 *   （更新检测时从 MoYun-UpdateService 配置下发的规范端点，默认空 = 不外发），开关 [DuoPrefs.statsEnabled]；
 * - **每次应用启动强制上报**（不再限频），[reportOnLaunch] 为发射即忘，绝不阻塞/崩溃主流程；
 * - 端点候选：用户手动配置（[DuoPrefs.statsEndpoint]）> 外网花生壳 > 内网；任一成功即止；
 *   路径约定（对齐墨云统计服务查看端点前缀）：`POST {endpoint}/api/stats/collect`；
 * - 字段对齐墨云统计服务 **v2 契约**（2026-10-05 强制）：一级必填 app/installId/version/model，
 *   二级建议 deviceName/osRelease/osBuild/abi，app 须为注册表规范 key `eta-duo`；
 *   服务端可选 `X-Stats-Token` 校验（部署时配置）。
 */
object DuoDeviceStats {

    private const val TAG = "DuoDeviceStats"
    private val MEDIA_JSON = "application/json; charset=utf-8".toMediaType()

    /** 统计上报端点候选（路径前缀对齐墨云统计服务 /api/stats/）：外网花生壳（生产）优先，内网同局域网兜底 */
    private val CANDIDATE_ENDPOINTS = listOf(
        "http://103595991glam.vicp.fun/api/stats/collect", // 外网（花生壳穿透）
        "http://192.168.0.113:8770/api/stats/collect",      // 内网（同局域网高速）
    )

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    /**
     * 每次应用启动强制上报设备统计（发射即忘，绝不阻塞/崩溃主流程）。
     * 依次尝试候选端点（用户手动 > 外网花生壳 > 内网），任一成功即止；失败仅记日志。
     */
    suspend fun reportOnLaunch(context: Context) {
        withContext(Dispatchers.IO) {
            runCatching { DuoPrefs.init(context) }
            val prefs = DuoPrefs
            if (!prefs.state.value.statsEnabled) {
                DuoLogger.d(TAG, "统计已关闭，跳过上报")
                return@withContext
            }
            val manual = prefs.state.value.statsEndpoint.trim()
            val endpoints = buildList {
                if (manual.isNotBlank()) add(manual)
                addAll(CANDIDATE_ENDPOINTS)
            }
            val payload = buildPayload(context)
            val body = runCatching { JSONObject(payload).toString().toRequestBody(MEDIA_JSON) }.getOrNull()
                ?: return@withContext
            for (endpoint in endpoints) {
                val ok = runCatching {
                    val req = Request.Builder().url(endpoint).post(body).build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            DuoLogger.i(TAG, "统计上报成功 -> $endpoint")
                            true
                        } else {
                            val b = runCatching { resp.body?.string() }.getOrNull() ?: ""
                            DuoLogger.w(TAG, "统计上报失败 HTTP ${resp.code} -> $endpoint | body=$b")
                            false
                        }
                    }
                }.getOrDefault(false)
                if (ok) return@withContext
            }
            DuoLogger.w(TAG, "所有统计端点上报失败（可能离线或地址不可达）")
        }
    }

    private fun buildPayload(context: Context): Map<String, Any> {
        val (romName, romVersion) = detectRom()
        val abi = runCatching { Build.SUPPORTED_ABIS.firstOrNull() }.getOrNull() ?: ""
        return mapOf(
            // —— v2 一级硬必填（缺则服务端 400 拒收）——
            "app" to "eta-duo",                         // 注册表规范 key（非别名写法）
            "installId" to DuoPrefs.installId(),         // 去重主键
            "version" to BuildConfig.VERSION_NAME,       // 规范名（versionName 为兼容别名）
            "model" to (Build.MODEL ?: ""),
            // —— v2 二级建议（缺失仅告警，不影响入库）——
            "deviceName" to (Build.DEVICE ?: ""),
            "osRelease" to (Build.VERSION.RELEASE ?: ""),
            "osBuild" to (Build.DISPLAY ?: ""),
            "abi" to abi,
            // —— 三级可选 + 向后兼容字段 ——
            "pkg" to (context.packageName ?: "com.eta.duo.dlam"),
            "versionName" to BuildConfig.VERSION_NAME,
            "versionCode" to BuildConfig.VERSION_CODE,
            "sdkInt" to Build.VERSION.SDK_INT,
            "sdkName" to (Build.VERSION.CODENAME ?: ""),
            "brand" to (Build.BRAND ?: ""),
            "manufacturer" to (Build.MANUFACTURER ?: ""),
            "channel" to "dlam",
            "deviceId" to deviceGuid(context),           // 对齐 v2 device_id（Android ID）
            "guid" to deviceGuid(context),               // 旧列兼容
            "romName" to romName,
            "romVersion" to romVersion,
        )
    }

    /** 设备级 GUID：优先 Android ID（恢复出厂会变），匿名且非敏感 */
    @SuppressLint("HardwareIds")
    private fun deviceGuid(context: Context): String {
        return runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?: DuoPrefs.installId()
        }.getOrDefault(DuoPrefs.installId())
    }

    /**
     * 探测厂商 ROM 名称与版本（best-effort）。
     * 通过 @hide 的 [android.os.SystemProperties] 读取厂商构建属性，
     * 解析失败回退到 Build.VERSION.RELEASE。
     */
    private fun detectRom(): Pair<String, String> {
        val inc = Build.VERSION.INCREMENTAL.orEmpty()
        val display = Build.DISPLAY.orEmpty()

        // 小米：HyperOS / MIUI
        sysProp("ro.miui.ui.version.name")?.takeIf { it.isNotBlank() }?.let { return "MIUI" to it }
        if (inc.contains("HyperOS", true) || display.contains("HyperOS", true)) return "HyperOS" to inc
        if (inc.contains("MIUI", true) || display.contains("MIUI", true)) return "MIUI" to inc

        // 华为 / 荣耀：EMUI / MagicOS
        sysProp("ro.build.version.emui")?.takeIf { it.isNotBlank() }?.let { return "EMUI" to it }
        sysProp("ro.magic.version")?.takeIf { it.isNotBlank() }?.let { return "MagicOS" to it }

        // OPPO / realme：ColorOS
        sysProp("ro.build.version.opporom")?.takeIf { it.isNotBlank() }?.let { return "ColorOS" to it }
        if (display.contains("ColorOS", true) || inc.contains("ColorOS", true)) {
            return "ColorOS" to display.ifBlank { inc }
        }

        // vivo：OriginOS / Funtouch
        sysProp("ro.vivo.os.version")?.takeIf { it.isNotBlank() }?.let { return "OriginOS" to it }
        sysProp("ro.vivo.rom.version")?.takeIf { it.isNotBlank() }?.let { return "FuntouchOS" to it }

        // 一加：OxygenOS / HydrogenOS
        sysProp("ro.oxygen.version")?.takeIf { it.isNotBlank() }?.let { return "OxygenOS" to it }

        // 三星：One UI
        sysProp("ro.build.version.oneui")?.takeIf { it.isNotBlank() }?.let { return "One UI" to it }

        // realme：realme UI
        sysProp("ro.realme.version")?.takeIf { it.isNotBlank() }?.let { return "realmeUI" to it }

        // 回退：Android 原生 + 版本号
        return "Android" to (Build.VERSION.RELEASE ?: inc)
    }

    @Suppress("PrivateApi", "DiscouragedPrivateApi")
    private fun sysProp(key: String): String? = runCatching {
        val c = Class.forName("android.os.SystemProperties")
        c.getMethod("get", String::class.java).invoke(null, key) as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
