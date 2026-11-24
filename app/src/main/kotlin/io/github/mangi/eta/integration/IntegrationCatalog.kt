package io.github.mangi.eta.integration

import android.content.Context
import org.json.JSONObject

/**
 * 上游开源生态目录。
 *
 * 数据来自随包分发的 assets/integrations/manifest.json，与仓库根目录的
 * integrations/manifest.json 保持同源；每个条目对应一个以 git submodule 形式
 * 完整引入的上游仓库（DSH / Voyager / Operit 生态）。
 */
data class IntegrationEntry(
    val id: String,
    val repo: String,
    val path: String,
    val stack: String,
    val capability: String,
    val licenses: List<String>,
    val commit: String,
) {
    val shortCommit: String get() = commit.take(7)
}

object IntegrationCatalog {
    private const val ASSET = "integrations/manifest.json"

    fun load(context: Context): List<IntegrationEntry> = runCatching {
        val text = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        parse(text)
    }.getOrDefault(emptyList())

    fun parse(json: String): List<IntegrationEntry> {
        val root = JSONObject(json)
        val items = root.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                val licArray = o.optJSONArray("license")
                val licenses = if (licArray != null) {
                    buildList { for (j in 0 until licArray.length()) add(licArray.getString(j)) }
                } else {
                    listOfNotNull(o.optString("license").takeIf { it.isNotBlank() })
                }
                add(
                    IntegrationEntry(
                        id = o.optString("id"),
                        repo = o.optString("repo"),
                        path = o.optString("path"),
                        stack = o.optString("stack"),
                        capability = o.optString("capability"),
                        licenses = licenses,
                        commit = o.optString("commit"),
                    ),
                )
            }
        }
    }
}
