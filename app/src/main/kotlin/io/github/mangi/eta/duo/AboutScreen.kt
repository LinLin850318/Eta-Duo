package io.github.mangi.eta.duo

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Eta Duo · 关于页（底栏一级入口，替代原「设置」）。
 *
 * 版式参考墨云天气（MoYun Weather）关于页 / LLPower 风格：
 * 渐变头部卡（图标 + 名称 + 版本胶囊）→ 基本信息卡 → 可点击行（更新与声明 / 开源许可 / 赞助作者 / 设置）。
 */
@Composable
fun AboutScreen(
    onOpenSettings: () -> Unit,
    onOpenDshRemote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dockBottomSpace = rememberDuoDockBottomSpace()
    var showChangelog by remember { mutableStateOf(false) }
    var showOss by remember { mutableStateOf(false) }
    var showSponsor by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        DuoPageHeader(title = "关于", subtitle = "Eta Duo · 全能 AI 助手")

        // ---- 头部卡片（LLPower 风格渐变 + 图标 + 版本胶囊）----
        AboutHeaderCard()

        Spacer(Modifier.height(14.dp))

        // ---- 基本信息 ----
        AboutCard {
            AboutBadgeTitle(icon = Icons.Rounded.Info, title = "基本信息")
            AboutDivider()
            AboutInfoRow("应用名称", "Eta Duo")
            AboutInfoRow("作者", "Xie-2010（DLAM）")
            AboutInfoRow("版本", "v${BuildConfig.VERSION_NAME}")
            AboutInfoRow("内部版本号", BuildConfig.VERSION_CODE.toString())
        }

        Spacer(Modifier.height(14.dp))

        // ---- 可点击行 ----
        AboutCard {
            AboutActionRow(title = "更新与声明", subtitle = "版本日志 · 免责声明") { showChangelog = true }
            AboutDivider()
            AboutActionRow(title = "开源许可", subtitle = "本应用使用的开源组件") { showOss = true }
            AboutDivider()
            AboutActionRow(title = "赞助作者", subtitle = "支付宝付款码 · 可保存到相册") { showSponsor = true }
            AboutDivider()
            AboutActionRow(title = "远程主机（SSH）", subtitle = "连接电脑 / 服务器上的 DSH 引擎", onClick = onOpenDshRemote)
            AboutActionRow(title = "设置", subtitle = "模型 · 外观 · 语音 · 数据备份", onClick = onOpenSettings)
        }

        Spacer(Modifier.height(18.dp))
        Text(
            text = "Eta Duo\n液态玻璃 UI 引擎移植自 MoYun-Log / MoYun Weather\nBy DLAM 2026",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = dockBottomSpace)
                .padding(horizontal = 8.dp),
        )
    }

    if (showChangelog) {
        AlertDialog(
            onDismissRequest = { showChangelog = false },
            title = { Text("更新与声明") },
            text = {
                Text(
                    "v0.1.5-beta\n" +
                        "· 「赞助作者」支持查看/保存支付宝付款码\n" +
                        "· 修复关于等一级页面无法滚动、被底栏遮挡的问题\n" +
                        "· 模型改存公共目录 Download/EtaDuo/models（文件管理器可见可用）\n" +
                        "· 模型页右上角新增「已下载模型」入口，支持删除\n" +
                        "· 已下载模型显示对号，防重复下载\n\n" +
                        "v0.1.1 ~ v0.1.4\n" +
                        "· 新增关于页 / 底栏果冻弹性 / 默认按钮错位与闪退修复\n" +
                        "· 修复模型下载 403、更新检测失灵、关于页崩溃\n\n" +
                        "本应用为免费软件，模型数据来自用户自行配置的开放仓库，\n" +
                        "版权归原仓库/原作者所有。",
                )
            },
            confirmButton = {
                TextButton(onClick = { showChangelog = false }) { Text("知道了") }
            },
        )
    }
    if (showOss) {
        AlertDialog(
            onDismissRequest = { showOss = false },
            title = { Text("开源许可") },
            text = {
                Text(
                    "Jetpack Compose · Apache 2.0\n" +
                        "Kotlin Coroutines · Apache 2.0\n" +
                        "OkHttp 4.x · Apache 2.0\n" +
                        "miuix (kmp) · Apache 2.0\n" +
                        "Haze (dev.chrisbanes.haze) · Apache 2.0\n" +
                        "AndroidX / Material Components · Apache 2.0\n\n" +
                        "液态玻璃引擎（liquid backdrop / 底栏果冻动效）\n" +
                        "移植自 MoYun-Log（Xie-2010），Apache 2.0。",
                )
            },
            confirmButton = {
                TextButton(onClick = { showOss = false }) { Text("知道了") }
            },
        )
    }
    if (showSponsor) {
        AlertDialog(
            onDismissRequest = { showSponsor = false },
            title = { Text("赞助作者") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(R.drawable.sponsor_alipay_qr),
                        contentDescription = "支付宝付款码",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp)),
                    )
                    Text(
                        text = "打开支付宝「扫一扫」即可发电支持；\n也可先保存图片到相册，再在支付宝里识别扫码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val msg = saveSponsorQrToGallery(context)
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) { Text("保存到相册") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://gitee.com/Xie-2010/Eta-Duo")),
                                )
                            }
                        },
                    ) { Text("开源仓库") }
                    TextButton(onClick = { showSponsor = false }) { Text("关闭") }
                }
            },
        )
    }
}

/**
 * 把赞助付款码图片保存到公共相册 Pictures/EtaDuo（MediaStore.Images，无需存储权限）。
 * 返回给用户看的 Toast 文案；绝不抛异常。
 */
private fun saveSponsorQrToGallery(context: Context): String = runCatching {
    val options = BitmapFactory.Options().apply { inScaled = false }
    val bitmap = BitmapFactory.decodeResource(context.resources, R.drawable.sponsor_alipay_qr, options)
        ?: error("图片解码失败")
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "EtaDuo_Sponsor_Alipay_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/EtaDuo")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error("相册不可用")
    context.contentResolver.openOutputStream(uri)?.use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
    } ?: error("无法写入相册")
    context.contentResolver.update(
        uri,
        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
        null,
        null,
    )
    bitmap.recycle()
    "已保存到相册 Pictures/EtaDuo"
}.getOrElse { "保存失败：${it.message}" }

@Composable
private fun AboutHeaderCard() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        Color(0xFFD9E4FF),
                        Color(0xFFEAF0FF),
                    ),
                ),
            )
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(46.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                text = "Eta Duo",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1E3A8A),
            )
            Text(
                text = "风在耳边，交给我去完成",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFF1E3A8A).copy(alpha = 0.65f),
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AboutChip(text = "Version ${BuildConfig.VERSION_NAME}")
                AboutChip(text = "Release", icon = Icons.Rounded.Verified)
            }
        }
    }
}

@Composable
private fun AboutChip(text: String, icon: ImageVector? = null) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.75f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = Color(0xFF3B62E3), modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF1E3A8A),
        )
    }
}

@Composable
private fun AboutCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        content()
    }
}

@Composable
private fun AboutBadgeTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 11.dp),
        )
    }
}

@Composable
private fun AboutDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
    )
}

@Composable
private fun AboutInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AboutActionRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
        )
    }
}
