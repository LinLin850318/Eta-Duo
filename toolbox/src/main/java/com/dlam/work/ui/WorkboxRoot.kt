package com.dlam.work.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.dlam.work.ui.screen.AboutScreen
import com.dlam.work.ui.screen.AppsScreen
import com.dlam.work.ui.screen.DevToolsScreen
import com.dlam.work.ui.screen.HomeScreen
import com.dlam.work.ui.screen.LabScreen
import com.dlam.work.ui.screen.LogScreen
import com.dlam.work.ui.screen.ThirdPartyScreen
import com.dlam.work.ui.screen.MoreToolsScreen
import com.dlam.work.ui.screen.ToolsScreen
import com.moyun.ui.scaffold.CapsuleTab
import com.moyun.ui.scaffold.MoyunScaffold

private val TABS = listOf(
    CapsuleTab("首页", Icons.Rounded.Home),
    CapsuleTab("应用", Icons.Rounded.Apps),
    CapsuleTab("工具", Icons.Rounded.Build),
    CapsuleTab("关于", Icons.Rounded.Info)
)

private val TITLES = listOf("墨云工具箱", "应用管理", "工具与监测", "关于与生态")

/** 二级路由：日志页（从「关于」进入） */
private const val ROUTE_LOGS = 100
private const val ROUTE_MORE_TOOLS = 101
private const val ROUTE_THIRD_PARTY = 102
private const val ROUTE_LAB = 103
private const val ROUTE_DEV_TOOLS = 104

/**
 * 根容器：单 Activity + 状态驱动路由。
 * 一级：四个 Tab；二级：应用日志（About → 应用日志）。
 */
@Composable
fun WorkboxRoot() {
    var route by rememberSaveable { mutableIntStateOf(0) }

    if (route == ROUTE_LAB) {
        MoyunScaffold(
            title = "工具箱实验室",
            subtitle = "游戏空间 · 调度信息 · 岛样式 · 安装包分析 · OEM 信息",
            onBack = { route = 3 }
        ) { padding ->
            LabScreen(padding)
        }
        return
    }

    if (route == ROUTE_THIRD_PARTY) {
        MoyunScaffold(
            title = "参考安装包能力",
            subtitle = "Speak v1.0.0 解析 · 已接入 / 移植中 / 参考",
            onBack = { route = 3 }
        ) { padding ->
            ThirdPartyScreen(padding, onOpenLab = { route = ROUTE_LAB })
        }
        return
    }

    if (route == ROUTE_MORE_TOOLS) {
        MoyunScaffold(
            title = "能力中心",
            subtitle = "后台待机 · 电池健康 · 账户 · 自动记账 · 壁纸 · 网络",
            onBack = { route = 2 }
        ) { padding ->
            MoreToolsScreen(padding, onOpenDevTools = { route = ROUTE_DEV_TOOLS })
        }
        return
    }

    if (route == ROUTE_DEV_TOOLS) {
        MoyunScaffold(
            title = "开发者工具",
            subtitle = "Base64 · 哈希 · JSON · 时间戳 · 进制",
            onBack = { route = ROUTE_MORE_TOOLS }
        ) { padding ->
            DevToolsScreen(padding)
        }
        return
    }

    if (route == ROUTE_LOGS) {
        MoyunScaffold(
            title = "应用日志",
            subtitle = "本应用运行 / 崩溃日志 · 仅本地保存",
            onBack = { route = 3 }
        ) { padding ->
            LogScreen(padding)
        }
        return
    }

    MoyunScaffold(
        title = TITLES[route.coerceIn(0, TITLES.lastIndex)],
        tabs = TABS,
        selectedTab = route,
        onTabSelected = { index -> if (index != route) route = index }
    ) { padding ->
        when (route) {
            0 -> HomeScreen(padding)
            1 -> AppsScreen(padding)
            2 -> ToolsScreen(padding, onOpenMore = { route = ROUTE_MORE_TOOLS })
            else -> AboutScreen(padding, onOpenLogs = { route = ROUTE_LOGS }, onOpenThirdParty = { route = ROUTE_THIRD_PARTY })
        }
    }
}
