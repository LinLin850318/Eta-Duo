package com.dlam.work.ui.screen

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dlam.work.BuildConfig
import com.dlam.work.core.ThemeState
import com.dlam.work.ui.ECOSYSTEM
import com.dlam.work.ui.EcoApp
import com.dlam.work.ui.MOYUN_QQ_GROUP_URL
import com.moyun.ui.component.MoyunBadge
import com.moyun.ui.component.MoyunCard
import com.moyun.ui.component.MoyunListItem
import com.moyun.ui.component.SectionHeader
import com.moyun.ui.core.MoyunFormat
import com.moyun.ui.core.MoyunUpdate
import com.moyun.ui.theme.MoyunTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「关于」页（本轮重做）：
 * - 应用信息 / 外观 / 检查更新（应用内直链下载，不跳浏览器）
 * - 「墨云生态」其它 App 卡片：安装状态 + 已安装版本 + 云端最新版本 + 更新日志 + 一键下载
 * - 应用日志二级入口（原「日志」Tab）
 * - 问题反馈（QQ 群）
 */
@Composable
fun AboutScreen(
    padding: PaddingValues,
    onOpenLogs: () -> Unit,
    onOpenThirdParty: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val scope = rememberCoroutineScope()

    var themeMode by remember { mutableStateOf(ThemeState.mode) }
    var showUpdate by remember { mutableStateOf(false) }
    var updaterChecking by remember { mutableStateOf(false) }
    var updaterResult by remember { mutableStateOf<String?>(null) }
    var latestOfSelf by remember { mutableStateOf<MoyunUpdate.Release?>(null) }
    var detailApp by remember { mutableStateOf<EcoApp?>(null) }

    fun openUrl(url: String) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(ctx, "无法打开链接", Toast.LENGTH_SHORT).show() }
    }

    fun checkSelfUpdate() {
        if (updaterChecking) return
        updaterChecking = true
        updaterResult = null
        scope.launch {
            when (val r = MoyunUpdate.check("MoYunWorkbox", BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)) {
                is MoyunUpdate.CheckResult.Available -> {
                    latestOfSelf = r.release
                    showUpdate = true
                }
                is MoyunUpdate.CheckResult.UpToDate -> updaterResult = "已是最新版本"
                is MoyunUpdate.CheckResult.Failed -> updaterResult = "检查失败：${r.message}"
            }
            updaterChecking = false
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding()
        )
    ) {
        // ---------------- 应用信息 ----------------
        item {
            MoyunCard(contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppGlyph(
                        text = "墨",
                        color = colors.accent,
                        size = 56
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("墨云工具箱", style = MaterialTheme.typography.headlineSmall, color = colors.labelPrimary)
                        Text(
                            "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${ctx.packageName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.labelSecondary
                        )
                    }
                    MoyunBadge("MOYUN 签名", color = colors.success)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MoyunBadge("Android ${android.os.Build.VERSION.RELEASE}")
                    MoyunBadge("V1+V2+V3")
                }
            }
        }

        // ---------------- 外观 ----------------
        item {
            SectionHeader("外观")
            MoyunCard {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ThemeState.FOLLOW_SYSTEM to "跟随系统",
                        ThemeState.LIGHT to "浅色",
                        ThemeState.DARK to "深色"
                    ).forEach { (mode, label) ->
                        val selected = themeMode == mode
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.onAccent else colors.labelPrimary,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) colors.accent else colors.container8)
                                .clickable {
                                    themeMode = mode
                                    ThemeState.set(ctx, mode)   // 立即可观察 → 全树重组
                                }
                                .padding(vertical = 10.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
                Text(
                    "切换后立即生效（无需重启）。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.labelTertiary
                )
            }
        }

        // ---------------- 墨云生态 ----------------
        item {
            SectionHeader("墨云生态", subtitle = "共 ${ECOSYSTEM.size} 款 · 点击查看安装状态、版本与更新日志")
        }
        items(ECOSYSTEM.size) { index ->
            val app = ECOSYSTEM[index]
            EcoAppCard(app = app, onClick = { detailApp = app })
            Spacer(Modifier.height(10.dp))
        }

        // ---------------- 下载资源 ----------------
        item {
            SectionHeader("下载资源", subtitle = "官方发行与更新配置（均在 Gitee）")
            MoyunCard {
                MoyunListItem(
                    title = "MoYun-Releases 发行版",
                    subtitle = "gitee.com/Xie-2010/MoYun-Releases",
                    icon = Icons.Rounded.Info,
                    onClick = { openUrl("https://gitee.com/Xie-2010/MoYun-Releases/releases") }
                )
                MoyunListItem(
                    title = "MoYun-UpdateService 更新配置",
                    subtitle = "gitee.com/Xie-2010/MoYun-UpdateService",
                    icon = Icons.Rounded.Info,
                    onClick = { openUrl("https://gitee.com/Xie-2010/MoYun-UpdateService") }
                )
            }
        }

        // ---------------- 支持 ----------------
        item {
            SectionHeader("关于与支持")
            MoyunCard {
                MoyunListItem(
                    title = "应用日志",
                    subtitle = "查看本应用运行 / 崩溃日志（二级页面）",
                    icon = Icons.Rounded.Article,
                    onClick = onOpenLogs
                )
                MoyunListItem(
                    title = "参考安装包能力",
                    subtitle = "Speak v1.0.0 解析 · 已接入 / 移植中 / 参考（33 个安装包）",
                    icon = Icons.Rounded.Layers,
                    onClick = onOpenThirdParty
                )
                MoyunListItem(
                    title = "问题反馈",
                    subtitle = "加入墨云 QQ 交流群（扫码/点击直达）",
                    icon = Icons.Rounded.VerifiedUser,
                    onClick = { openUrl(MOYUN_QQ_GROUP_URL) }
                )
                MoyunListItem(
                    title = "检查更新",
                    subtitle = when {
                        updaterChecking -> "正在检查……"
                        updaterResult != null -> updaterResult!!
                        else -> "主源 MoYun-Releases + 兜底 MoYun-UpdateService"
                    },
                    icon = Icons.Rounded.SystemUpdate,
                    onClick = { checkSelfUpdate() }
                )
                MoyunListItem(
                    title = "更新渠道",
                    subtitle = "应用内直链下载并调用系统安装器，不跳转浏览器",
                    icon = Icons.Rounded.Info
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "本应用仅用于个人设备管理与效率增强，所有数据本地处理；" +
                    "签名证书 MOYUN（CN=MOYUN），非官方渠道二次打包将拒绝运行。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.labelTertiary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showUpdate) {
        val release = latestOfSelf
        UpdateSheet(
            release = release,
            onDismiss = { showUpdate = false; latestOfSelf = null }
        )
    }

    detailApp?.let { app ->
        EcoAppDialog(app = app, onDismiss = { detailApp = null })
    }
}

/** 生态卡片：渐变图标 + 名称 + 简介 + 角标 */
@Composable
private fun EcoAppCard(app: EcoApp, onClick: () -> Unit) {
    val colors = MoyunTheme.colors
    val ctx = LocalContext.current
    val installedVersion = remember(app.packageName) { installedVersionOf(ctx, app.packageName) }

    MoyunCard(onClick = onClick, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            EcoIcon(app = app, size = 48)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(app.name, style = MaterialTheme.typography.titleMedium, color = colors.labelPrimary)
                Text(app.desc, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (installedVersion != null) "已安装 v$installedVersion" else "未安装",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (installedVersion != null) colors.success else colors.labelTertiary
                )
            }
            Text(
                "›",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.labelTertiary
            )
        }
    }
}

/** 生态应用详情弹窗：安装状态 / 版本 / 更新日志 / 直接下载 */
@Composable
private fun EcoAppDialog(app: EcoApp, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val scope = rememberCoroutineScope()
    val installedVersion = remember(app.packageName) { installedVersionOf(ctx, app.packageName) }
    var loading by remember { mutableStateOf(true) }
    var latest by remember { mutableStateOf<MoyunUpdate.Release?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(app.key) {
        loading = true
        MoyunUpdate.fetchLatest(app.key)
            .onSuccess { latest = it; error = null }
            .onFailure { error = it.message ?: "无法获取云端版本" }
        loading = false
    }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = colors.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EcoIcon(app = app, size = 36)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(app.name, style = MaterialTheme.typography.titleLarge, color = colors.labelPrimary)
                    Text(
                        "包名 ${app.packageName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.labelTertiary
                    )
                }
            }
        },
        text = {
            Column {
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("正在获取云端版本……", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    InfoRow("安装状态", if (installedVersion != null) "已安装" else "未安装")
                    InfoRow("当前版本", installedVersion?.let { "v$it" } ?: "—")
                    InfoRow(
                        "最新版本",
                        latest?.let { "v${it.versionName} (${it.versionCode})" } ?: "未知"
                    )
                    latest?.let { r ->
                        InfoRow("安装包", MoyunFormat.bytes(r.size))
                        InfoRow("更新来源", r.source)
                    }
                    error?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("更新日志", style = MaterialTheme.typography.labelLarge, color = colors.labelSecondary)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        latest?.notes?.ifBlank { "暂无更新说明" } ?: "暂无更新说明",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.labelPrimary,
                        maxLines = 8,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                if (downloading) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.container8
                    )
                }
                status?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = colors.labelSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = latest != null && !downloading,
                onClick = {
                    val release = latest ?: return@TextButton
                    downloading = true
                    status = null
                    scope.launch {
                        val resolved = withContext(Dispatchers.IO) {
                            runCatching { MoyunUpdate.resolveDirectUrl(release.url) }.getOrDefault(release.url)
                        }
                        val r = release.copy(url = resolved)
                        MoyunUpdate.download(ctx, r) { read, total ->
                            progress = if (total > 0) read.toFloat() / total else 0f
                        }.onSuccess { file ->
                            downloading = false
                            status = "已下载 ${MoyunFormat.bytes(file.length())}，正在拉起安装器"
                            MoyunUpdate.install(ctx, file)
                            Toast.makeText(ctx, "已下载完成，请按系统提示安装", Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            downloading = false
                            status = "下载失败：${it.message}"
                        }
                    }
                }
            ) {
                Text(
                    when {
                        downloading -> "下载中…"
                        latest == null -> "暂不可下载"
                        else -> "下载 / 更新"
                    },
                    color = if (latest != null) colors.accent else colors.labelTertiary
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !downloading) {
                Text("关闭", color = colors.labelSecondary)
            }
        }
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    val colors = MoyunTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.labelSecondary)
        Text(value, style = MaterialTheme.typography.bodySmall, color = colors.labelPrimary)
    }
}

/** 生态应用图标：从对应 App 仓库拉取真实图标，失败时回退为字形底色。 */
@Composable
private fun EcoIcon(app: EcoApp, size: Int) {
    var bmp by remember(app.key) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(app.key) {
        if (app.iconUrl.isNotBlank()) {
            bmp = withContext(Dispatchers.IO) { loadRemoteBitmap(app.iconUrl) }
        }
    }
    val loaded = bmp
    if (loaded != null) {
        androidx.compose.foundation.Image(
            bitmap = loaded,
            contentDescription = app.name,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier
                .size(size.dp)
                .clip(RoundedCornerShape((size * 0.3f).dp))
        )
    } else {
        AppGlyph(app.glyph, app.color, size)
    }
}

/** 轻量网络位图加载（无需引入图片库）。 */
private fun loadRemoteBitmap(url: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 8000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0")
    }
    val bytes = conn.inputStream.use { it.readBytes() }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        ?.asImageBitmap()
}.getOrNull()
@Composable
private fun AppGlyph(text: String, color: Color, size: Int) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size * 0.3f).dp))
            .background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.65f)))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White
        )
    }
}

private fun installedVersionOf(context: android.content.Context, pkg: String): String? = runCatching {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(pkg, 0)?.versionName
}.getOrNull()

/** 简化版更新弹窗（复用统一下载/校验/安装链路） */
@Composable
private fun UpdateSheet(release: MoyunUpdate.Release?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val colors = MoyunTheme.colors
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    if (release == null) return

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        containerColor = colors.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("发现新版本 ${release.versionName}", color = colors.labelPrimary) },
        text = {
            Column {
                Text(
                    release.notes.ifBlank { "本次更新包含体验与稳定性优化。" },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.labelPrimary,
                    maxLines = 10,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                if (downloading) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                        trackColor = colors.container8
                    )
                }
                message?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = colors.labelSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !downloading,
                onClick = {
                    downloading = true
                    scope.launch {
                        val resolved = withContext(Dispatchers.IO) {
                            runCatching { MoyunUpdate.resolveDirectUrl(release.url) }.getOrDefault(release.url)
                        }
                        MoyunUpdate.download(ctx, release.copy(url = resolved)) { read, total ->
                            progress = if (total > 0) read.toFloat() / total else 0f
                        }.onSuccess {
                            downloading = false
                            message = "下载完成，正在拉起安装器"
                            MoyunUpdate.install(ctx, it)
                        }.onFailure {
                            downloading = false
                            message = "下载失败：${it.message}"
                        }
                    }
                }
            ) { Text(if (downloading) "下载中…" else "下载并安装", color = colors.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !downloading) {
                Text("稍后", color = colors.labelSecondary)
            }
        }
    )
}
