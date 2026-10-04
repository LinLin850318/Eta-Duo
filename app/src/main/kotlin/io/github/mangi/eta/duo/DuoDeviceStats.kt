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
 * - 服务端端点 [DuoPrefs.statsEndpoint] 可配（默认空 = 不外发），开关 [DuoPrefs.statsEnabled]；
 * - 默认每日最多上报一次（按本地日期去重），[reportDaily] 为发射即忘，绝不阻塞/崩溃主流程；
 * - 端点约定（见 MoYun-UpdateService/stats/README）：`POST {endpoint}`，JSON 字段见下方，
 *   服务端可选 `X-Stats-Token` 校验（部署时配置）。
 */
object DuoDeviceStats {

    private const val TAG = "DuoDeviceStats"
    private const val KEY_LAST_REPORT = "duo_stats_last_report_date"
    private val MEDIA_JSON = "application/json; charset=utf-8".toMediaType()

    private val client = okhttp3.OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    /**
     * 每日最多上报一次。应在 IO 协程中调用（如 [EtaApp] 的 applicationScope）。
     * 任何失败都仅记录日志，不影响应用。
     */
    suspend fun reportDaily(context: Context) {
        withContext(Dispatchers.IO) {
            runCatching { DuoPrefs.init(context) }
            val prefs = DuoPrefs
            if (!prefs.state.value.statsEnabled) {
                DuoLogger.d(TAG, "统计已关闭，跳过上报")
                return@withContext
            }
            val endpoint = prefs.state.value.statsEndpoint.trim()
            if (endpoint.isBlank()) {
                DuoLogger.d(TAG, "未配置统计端点，跳过上报")
                return@withContext
            }
            // 每日限频：以本地日期为键
            val today = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
            val sp = context.getSharedPreferences("eta_duo_stats", Context.MODE_PRIVATE)
            val last = sp.getString(KEY_LAST_REPORT, "") ?: ""
            if (last == today) {
                DuoLogger.d(TAG, "今日已上报，跳过")
                return@withContext
            }

            val payload = buildPayload(context)
            runCatching {
                val body = JSONObject(payload).toString().toRequestBody(MEDIA_JSON)
                val req = Request.Builder().url(endpoint).post(body).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        sp.edit().putString(KEY_LAST_REPORT, today).apply()
                        DuoLogger.i(TAG, "统计上报成功 -> $endpoint")
                    } else {
                        DuoLogger.w(TAG, "统计上报失败 HTTP ${resp.code} -> $endpoint")
                    }
                }
            }.onFailure {
                DuoLogger.w(TAG, "统计上报异常：${it.message}")
            }
        }
    }

    private fun buildPayload(context: Context): Map<String, Any> {
        val (romName, romVersion) = detectRom()
        return mapOf(
            "installId" to DuoPrefs.installId(),
            "guid" to deviceGuid(context),
            "app" to "EtaDuo",
            "pkg" to (context.packageName ?: "com.eta.duo.dlam"),
            "versionName" to BuildConfig.VERSION_NAME,
            "versionCode" to BuildConfig.VERSION_CODE,
            "channel" to "dlam",
            "brand" to (Build.BRAND ?: ""),
            "manufacturer" to (Build.MANUFACTURER ?: ""),
            "model" to (Build.MODEL ?: ""),
            "device" to (Build.DEVICE ?: ""),
            "androidRelease" to (Build.VERSION.RELEASE ?: ""),
            "sdkInt" to Build.VERSION.SDK_INT,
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
