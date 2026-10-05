package io.github.mangi.eta.duo

import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R

/**
 * Eta Duo · 关于页（底栏一级入口，替代原「设置」）。
 *
 * 版式参考墨云天气（MoYun Weather）关于页 / LLPower 风格：
 * 渐变头部卡（图标 + 名称 + 版本胶囊）→ 基本信息卡 → 可点击行（更新与声明 / 开源许可 / 赞助作者 / 设置）。
 */
@Composable
fun AboutScreen(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dockBottomSpace = rememberDuoDockBottomSpace()
    var showChangelog by remember { mutableStateOf(false) }
    var showOss by remember { mutableStateOf(false) }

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
            AboutActionRow(title = "赞助作者", subtitle = "发电支持 · 访问开源仓库") {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://gitee.com/Xie-2010/Eta-Duo")),
                    )
                }
            }
            AboutDivider()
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
                    "v0.1.1-beta\n" +
                        "· 底栏新增「关于」页（参考墨云天气设计）\n" +
                        "· 修复首页默认按钮指示错位\n" +
                        "· 修复一级页面按返回直接退出的问题\n" +
                        "· 底栏切换加入果冻弹性动效\n" +
                        "· 修复模型下载 403（过滤门控仓库并给出友好提示）\n" +
                        "· 修复启动日志版本号错误\n\n" +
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
}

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
