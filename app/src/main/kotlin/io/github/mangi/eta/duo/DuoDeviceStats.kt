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

    /**
     * 上报策略（v0.1.7 起**完全对齐墨云天气 DeviceStats**，修复服务端收不到数据的问题）：
     * - 路径：默认 `POST {base}/api/stats/all`（上报并回全量聚合，服务端最通用主口）；
     *   主口返回 404（服务端版本旧）时，**同一地址**降级改发 `/moyun/stats/collect`（自始存在的纯写口），仅降级一次；
     * - 地址：内网优先（短超时快速失败）→ 外网花生壳（两种拼写各留一路，任一成功即止）；
     *   HTTP 4xx/5xx 是服务端明确拒收，不触发地址回退；只有连接失败/超时才换下一地址；
     * - 用户手动配置 [DuoPrefs.statsEndpoint]（完整 URL）为最高优先级，不做路径降级。
     */
    private data class Candidate(val base: String, val lan: Boolean, val customFullUrl: Boolean = false) {
        fun urlFor(path: String): String = if (customFullUrl) base else base.trimEnd('/') + path
    }

    private val DEFAULT_COLLECT_PATH = "/api/stats/all"
    private val FALLBACK_COLLECT_PATH = "/moyun/stats/collect"
    private val HTTP_NOT_FOUND = 404

    private val CANDIDATE_BASES = listOf(
        Candidate("http://192.168.0.113:8770", lan = true),            // 内网（同局域网高速，短超时）
        Candidate("http://103595991.glam.vicp.fun", lan = false),      // 外网花生壳（对齐墨云天气拼写）
        Candidate("http://103595991glam.vicp.fun", lan = false),       // 外网花生壳（历史拼写，双保险）
    )

    /** 内网快超时：冷启动路径上不能为了一个统计请求拖慢体验 */
    private const val LAN_CONNECT_TIMEOUT_MS = 2500L
    private const val LAN_READ_TIMEOUT_MS = 4000L

    /** 外网经穿透转发，链路更长，给足超时 */
    private const val WAN_CONNECT_TIMEOUT_MS = 6000L
    private const val WAN_READ_TIMEOUT_MS = 8000L

    private val fastClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(LAN_CONNECT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(LAN_READ_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    private val wanClient = okhttp3.OkHttpClient.Builder()
        .connectTimeout(WAN_CONNECT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(WAN_READ_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    private fun clientFor(candidate: Candidate) = if (candidate.lan) fastClient else wanClient

    /**
     * 每次应用启动强制上报设备统计（发射即忘，绝不阻塞/崩溃主流程）。
     * 依次尝试候选地址（用户手动 > 内网 > 外网花生壳），任一成功即止；失败仅记日志。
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
            val candidates = buildList {
                if (manual.isNotBlank()) add(Candidate(manual, lan = manual.contains("192.168."), customFullUrl = true))
                addAll(CANDIDATE_BASES)
            }
            val payload = buildPayload(context)
            val body = runCatching { JSONObject(payload).toString().toRequestBody(MEDIA_JSON) }.getOrNull()
                ?: return@withContext
            for (candidate in candidates) {
                val ok = postWithDowngrade(candidate, body)
                if (ok) return@withContext
            }
            DuoLogger.d(TAG, "所有统计端点上报失败（统计为可选能力，离线/不可达时忽略）")
        }
    }

    /**
     * 向单个候选地址上报：先打主口 /api/stats/all，404 时同地址降级 /moyun/stats/collect 一次。
     * 返回是否拿到「非 404」的服务端响应（拿到即代表链路与端点都打通）。
     */
    private fun postWithDowngrade(candidate: Candidate, body: okhttp3.RequestBody): Boolean {
        // 主口成功即止
        if (post(candidate, DEFAULT_COLLECT_PATH, body)) return true
        // 主口失败：404 说明服务端版本旧没有新口，同地址换纯写口重发一次（仅一次）
        if (!candidate.customFullUrl) {
            DuoLogger.d(TAG, "统计主口不可达，同地址降级重发：base=${candidate.base} fallback=$FALLBACK_COLLECT_PATH")
            if (post(candidate, FALLBACK_COLLECT_PATH, body)) return true
        }
        return false
    }

    /** 单次 POST，返回是否成功（HTTP 2xx） */
    private fun post(candidate: Candidate, path: String, body: okhttp3.RequestBody): Boolean {
        val url = candidate.urlFor(path)
        return runCatching {
            val req = Request.Builder().url(url).post(body).build()
            clientFor(candidate).newCall(req).execute().use { resp ->
                val respBody = runCatching { resp.body?.string() }.getOrNull() ?: ""
                if (resp.isSuccessful) {
                    DuoLogger.i(TAG, "统计上报成功 -> $url | body=${respBody.take(120)}")
                } else {
                    DuoLogger.d(TAG, "统计上报失败 HTTP ${resp.code} -> $url | body=${respBody.take(120)}")
                }
                resp.isSuccessful
            }
        }.onFailure {
            DuoLogger.d(TAG, "统计地址不可达：$url | cause=${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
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
