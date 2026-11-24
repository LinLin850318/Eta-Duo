package com.dlam.work.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.moyun.ui.component.MoyunBadge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunPillButton
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.theme.MoyunTheme
import org.json.JSONObject

/** 参考安装包能力条目（来自 Speak v1.0.0 发行包解析目录）。 */
data class RefPackage(
    val pkg: String,
    val label: String,
    val version: String,
    val feature: String,
    val status: String,
    val impl: String
)

private fun loadCatalog(context: android.content.Context): List<RefPackage> = runCatching {
    val text = context.assets.open("thirdparty_catalog.json").use { it.readBytes().toString(Charsets.UTF_8) }
    val arr = JSONObject(text).optJSONArray("items") ?: return emptyList()
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        RefPackage(
            pkg = o.optString("package"),
            label = o.optString("label"),
            version = o.optString("version"),
            feature = o.optString("feature"),
            status = o.optString("status"),
            impl = o.optString("impl")
        )
    }
}.getOrDefault(emptyList())

/**
 * 参考安装包能力总览（33 个安装包解析结果 → 26 个独立包）。
 * 已接入项可在对应页面直接使用；参考项说明不移植原因，避免夸大能力。
 */
@Composable
fun ThirdPartyScreen(padding: PaddingValues, onOpenLab: () -> Unit = {}) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val items = remember { loadCatalog(ctx) }
    val integrated = items.filter { it.status.startsWith("已接入") }
    val porting = items.filter { it.status.contains("移植") }
    val rest = items.filter { !it.status.startsWith("已接入") && !it.status.contains("移植") }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding()
        )
    ) {
        item {
            MoyunPillButton(text = "进入工具箱实验室（深移植能力）", onClick = onOpenLab)
            Spacer(Modifier.height(10.dp))
            MoyunCard {
                Text("参考安装包能力", style = MaterialTheme.typography.titleMedium, color = colors.labelPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "来源：Xie-2010/Speak v1.0.0 发行包（已获商业许可）。共解析 ${items.size} 个独立包，" +
                        "已接入 ${integrated.size} 项、移植中 ${porting.size} 项、参考 ${rest.size} 项。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelSecondary
                )
            }
        }
        if (integrated.isNotEmpty()) {
            item { SectionHeader("已接入（可在对应页面使用）") }
            items(integrated) { it -> PackageCard(it) }
        }
        if (porting.isNotEmpty()) {
            item { SectionHeader("移植中") }
            items(porting) { it -> PackageCard(it) }
        }
        if (rest.isNotEmpty()) {
            item { SectionHeader("参考项（未移植原因见说明）") }
            items(rest) { it -> PackageCard(it) }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun PackageCard(item: RefPackage) {
    val colors = MoyunTheme.colors
    val tint = when {
        item.status.startsWith("已接入") -> colors.success
        item.status.contains("移植") -> colors.warning
        else -> colors.labelTertiary
    }
    MoyunCard(contentPadding = PaddingValues(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.label.ifBlank { item.pkg }, style = MaterialTheme.typography.titleSmall, color = colors.labelPrimary)
                Text(item.pkg + if (item.version.isBlank()) "" else " · v${item.version}",
                    style = MaterialTheme.typography.labelSmall, color = colors.labelTertiary)
            }
            MoyunBadge(item.status, color = tint)
        }
        Spacer(Modifier.height(6.dp))
        Text(item.feature, style = MaterialTheme.typography.bodySmall, color = colors.labelPrimary)
        Text("实现：${item.impl}", style = MaterialTheme.typography.labelSmall, color = colors.labelSecondary)
    }
    Spacer(Modifier.height(8.dp))
}
