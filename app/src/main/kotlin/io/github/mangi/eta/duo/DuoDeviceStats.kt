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
 * - 默认每日最多上报一次（按本地日期去重），[reportDaily] 为发射即忘，绝不阻塞/崩溃主流程；
 * - 字段对齐墨云统计服务 **v2 契约**（2026-10-05 强制）：一级必填 app/installId/version/model，
 *   二级建议 deviceName/osRelease/osBuild/abi，app 须为注册表规范 key `eta-duo`；
 *   端点路径约定（见 MoYun-UpdateService/stats/README）：`POST {endpoint}/moyun/stats/collect`，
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
            val local = prefs.state.value.statsEndpoint.trim()
            val remote = prefs.state.value.remoteStatsEndpoint.trim()
            val endpoint = if (local.isNotBlank()) local else remote
            if (endpoint.isBlank()) {
                DuoLogger.d(TAG, "未配置统计端点（本地与远程均为空），跳过上报")
                return@withContext
            }
            if (local.isBlank() && remote.isNotBlank()) {
                DuoLogger.d(TAG, "使用远程下发的统计端点：$endpoint")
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
                        // 契约要求端侧必须读取 4xx 响应体，区分「被拒收」与「地址不可达」
                        val body = runCatching { resp.body?.string() }.getOrNull() ?: ""
                        DuoLogger.w(TAG, "统计上报失败 HTTP ${resp.code} -> $endpoint | body=$body")
                    }
                }
            }.onFailure {
                DuoLogger.w(TAG, "统计上报异常：${it.message}")
            }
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
