package com.eta.workbox

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.layout.Scaffold
import com.itos.coui.navigation.CouiNavigationItem
import com.itos.coui.navigation.NavigationBar
import com.itos.coui.text.CouiTextKind
import com.itos.coui.theme.CouiTheme
import com.itos.coui.text.Text as CouiText
import io.github.mangi.eta.ui.MainActivity

/**
 * AI工具箱 · 新应用壳。
 *
 * 结构与旧 Eta Duo 完全分开：本 Activity 只负责新应用的身份、COUI-Kit 底栏与新工作台首页，
 * 全部能力（对话 / 模型 / 终端 / 设备提权 / 语音 / 工具集）由 :eta-core、:toolbox 库提供，
 * 通过统一入口拉起，不在壳内重复实现业务。
 */
class WorkboxActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { WorkboxHome() }
    }
}

private data class Capability(
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val target: () -> Unit,
)

private val WorkboxTabs = listOf(
    CouiNavigationItem("工作台", Icons.Rounded.Home, Icons.Rounded.Home),
    CouiNavigationItem("对话", Icons.Rounded.Chat, Icons.Rounded.Chat),
    CouiNavigationItem("工具", Icons.Rounded.Build, Icons.Rounded.Build),
    CouiNavigationItem("我的", Icons.Rounded.Person, Icons.Rounded.Person),
)

@Composable
private fun WorkboxHome() {
    val context = LocalContext.current
    val renderer = remember { runCatching { CouiFloatingRenderer() }.getOrNull() }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val capabilities = remember(context) {
        listOf(
            Capability("AI 对话", "DeepSeek V4 在线 · 本地蒸馏离线 · 流式输出", Icons.Rounded.Chat) { context.openMain() },
            Capability("工具集", "灵动岛、屏幕录制、快捷指令等工具箱能力", Icons.Rounded.Build) { context.openToolbox() },
            Capability("模型中心", "在线下载 GGUF / 模型提供方配置", Icons.Rounded.Memory) { context.openMain() },
            Capability("设备与提权", "设备信息 · 无线调试 / Shizuku · Root", Icons.Rounded.Smartphone) { context.openMain() },
            Capability("终端", "Linux 环境 · 原生 shell · 远程主机", Icons.Rounded.Terminal) { context.openMain() },
            Capability("安装与更新", "本地包校验 · 静默安装 · 版本升级", Icons.Rounded.InstallMobile) { context.openMain() },
        )
    }

    CouiTheme {
        val backdrop = rememberCouiBackdrop()
        val colors = CouiTheme.colorScheme
        Scaffold(
            containerColor = colors.background,
            bottomBar = {
                if (renderer != null) {
                    NavigationBar(
                        backdrop = backdrop,
                        renderer = renderer,
                        items = WorkboxTabs,
                        selectedIndex = selectedIndex,
                        onSelection = { index ->
                            selectedIndex = index
                            when (index) {
                                1 -> context.openMain()
                                2 -> context.openToolbox()
                                3 -> context.openMain()
                            }
                        },
                    )
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .couiBackdrop(backdrop)
                    .padding(padding)
                    .padding(horizontal = 20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(Modifier.size(12.dp))
                CouiText(text = "AI工具箱", kind = CouiTextKind.PageTitle)
                CouiText(
                    text = "对话 · 工具集 · 模型 · 设备提权，能力内置一体",
                    kind = CouiTextKind.PreferenceSummary,
                    color = colors.onSurfaceVariant,
                )
                Spacer(Modifier.size(4.dp))
                capabilities.forEach { capability ->
                    CapabilityRow(
                        capability = capability,
                        containerColor = colors.card,
                        titleColor = colors.onSurface,
                        summaryColor = colors.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun CapabilityRow(
    capability: Capability,
    containerColor: androidx.compose.ui.graphics.Color,
    titleColor: androidx.compose.ui.graphics.Color,
    summaryColor: androidx.compose.ui.graphics.Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { capability.target() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            imageVector = capability.icon,
            contentDescription = null,
            tint = titleColor,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            CouiText(text = capability.title, kind = CouiTextKind.PreferenceTitle, color = titleColor)
            CouiText(text = capability.summary, kind = CouiTextKind.PreferenceSummary, color = summaryColor)
        }
        CouiText(text = "›", kind = CouiTextKind.Stepper, color = summaryColor)
    }
}

private fun Context.openMain() {
    startActivity(
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

private fun Context.openToolbox() {
    val intent = Intent().setClassName(packageName, "com.dlam.work.MainActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { startActivity(intent) }
}
