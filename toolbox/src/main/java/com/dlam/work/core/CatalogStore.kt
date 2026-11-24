package com.dlam.work.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 参考包目录仓库（离线逆向产物）。
 *
 * 数据来源：对 Gitee Xie-2010/Speak v1.0.0 release 内全部 35 个 APK（含压缩包内嵌的
 * scene / shizuku）与 7 个字体文件逐个 apktool 解码 + manifest/资源/特征扫描所得，
 * 落盘于 [app/src/main/assets/reference_catalog.json]。
 *
 * 本类在运行时从 assets 读取并解析为 Kotlin 数据类，供「参考」页浏览与检索。
 * 全程 runCatching，解析失败返回空目录，不阻塞主流程。
 */
object CatalogStore {

    data class FontInfo(val name: String, val size: Long)

    data class ReferencePkg(
        val file: String,
        val pkg: String,
        val label: String,
        val versionName: String,
        val versionCode: String,
        val minSdk: String,
        val targetSdk: String,
        val size: Long,
        val activities: Int,
        val services: Int,
        val receivers: Int,
        val providers: Int,
        val permCount: Int,
        val permissions: List<String>,
        val activityList: List<String>,
        val serviceList: List<String>,
        val receiverList: List<String>,
        val providerList: List<String>,
        val categories: List<String>,
        val feature: String,
        val mapsTo: List<String>,
        val embedded: List<String>,
        val magisk: Boolean,
        val xposed: Boolean,
        val kotlin: Boolean,
    )

    data class Catalog(
        val source: String,
        val totalApks: Int,
        val fonts: List<FontInfo>,
        val packages: List<ReferencePkg>,
    ) {
        /** 去重后的分类列表，供筛选 chips 使用。 */
        val categories: List<String>
            get() = packages.flatMap { it.categories }.distinct().sorted()
    }

    private const val ASSET = "reference_catalog.json"

    fun load(context: Context): Catalog = runCatching {
        val raw = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        parse(JSONObject(raw))
    }.getOrDefault(Catalog("", 0, emptyList(), emptyList()))

    /** 列举 assets/fonts 下的参考字体文件名（下载/安装入口）。 */
    fun listAssetFonts(context: Context): List<String> = runCatching {
        context.assets.list("fonts")?.toList().orEmpty()
    }.getOrDefault(emptyList())

    internal fun parse(root: JSONObject): Catalog {
        val pkgs = root.optJSONArray("packages") ?: JSONArray()
        val packages = (0 until pkgs.length()).mapNotNull { i ->
            runCatching { parsePkg(pkgs.getJSONObject(i)) }.getOrNull()
        }
        val fontsArr = root.optJSONArray("fonts") ?: JSONArray()
        val fonts = (0 until fontsArr.length()).mapNotNull { i ->
            runCatching {
                val o = fontsArr.getJSONObject(i)
                FontInfo(o.optString("name"), o.optLong("size"))
            }.getOrNull()
        }
        return Catalog(
            source = root.optString("source"),
            totalApks = root.optInt("totalApks", packages.size),
            fonts = fonts,
            packages = packages,
        )
    }

    private fun parsePkg(o: JSONObject): ReferencePkg = ReferencePkg(
        file = o.optString("file"),
        pkg = o.optString("pkg"),
        label = o.optString("label"),
        versionName = o.optString("versionName"),
        versionCode = o.optString("versionCode"),
        minSdk = o.optString("minSdk"),
        targetSdk = o.optString("targetSdk"),
        size = o.optLong("size"),
        activities = o.optInt("activities"),
        services = o.optInt("services"),
        receivers = o.optInt("receivers"),
        providers = o.optInt("providers"),
        permCount = o.optInt("permCount"),
        permissions = strList(o.optJSONArray("permissions")),
        activityList = strList(o.optJSONArray("activityList")),
        serviceList = strList(o.optJSONArray("serviceList")),
        receiverList = strList(o.optJSONArray("receiverList")),
        providerList = strList(o.optJSONArray("providerList")),
        categories = strList(o.optJSONArray("categories")),
        feature = o.optString("feature"),
        mapsTo = strList(o.optJSONArray("mapsTo")),
        embedded = strList(o.optJSONArray("embedded")),
        magisk = o.optBoolean("magisk"),
        xposed = o.optBoolean("xposed"),
        kotlin = o.optBoolean("kotlin"),
    )

    private fun strList(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until a.length()) out.add(a.optString(i))
        return out
    }
}
