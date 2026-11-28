package io.github.mangi.eta.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShortText
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import io.github.mangi.eta.R
import io.github.mangi.eta.duo.DuoBottomBar
import io.github.mangi.eta.ui.adaptive.EtaNavigationRail
import io.github.mangi.eta.ui.adaptive.EtaTabletopDock
import io.github.mangi.eta.ui.adaptive.HingeDivider
import io.github.mangi.eta.ui.adaptive.LocalEtaFormFactor
import io.github.mangi.eta.ui.music.MusicMiniBar
import io.github.mangi.eta.duo.DuoTopLevelRoutes
import io.github.mangi.eta.duo.LocalDuoDarkMode
import io.github.mangi.eta.duo.LocalIsDark
import io.github.mangi.eta.duo.MoyunGlassTokens
import io.github.mangi.eta.duo.duoScrollGlass
import io.github.mangi.eta.duo.liquid.backdrop.backdrops.LayerBackdrop
import io.github.mangi.eta.duo.liquid.backdrop.backdrops.rememberLayerBackdrop
import io.github.mangi.eta.duo.liquid.backdrop.drawBackdrop
import io.github.mangi.eta.duo.liquid.backdrop.effects.blur
import io.github.mangi.eta.duo.liquid.backdrop.effects.lens
import io.github.mangi.eta.duo.liquid.backdrop.effects.vibrancy
import io.github.mangi.eta.duo.liquid.backdrop.backdrops.layerBackdrop
import io.github.mangi.eta.duo.rememberDuoScrollGlassState
import io.github.mangi.eta.duo.LocalDuoHazeState
import io.github.mangi.eta.ui.components.AdaptiveTopAppBar
import io.github.mangi.eta.ui.components.ConversationSidePaneScaffold
import io.github.mangi.eta.ui.components.MiuixBackButton
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.window.WindowListPopup

/**
 * Agent App 统一壳层。
 *
 * - 负责全局 Scaffold、状态栏/横向安全边距、顶层工具栏。
 * - 首页工具栏只保留历史入口与溢出菜单（新建对话、终端、浏览器），保持聊天舞台干净。
 * - 非首页子路由统一提供返回按钮与标题，避免每个页面各自像独立设置页。
 * - Settings 由标准二级页骨架自己提供 TopAppBar，壳层在此路由不重复绘制。
 *
 * ## Eta Duo · MoYunLog 液态玻璃
 * 顶栏与底栏均复用 MoYunLog 的 liquid 引擎：内容 Box 挂 [layerBackdrop] 采样，
 * 玻璃面板（顶栏玻璃层 / 底栏）作为它的兄弟节点用 [drawBackdrop] 折射采样，
 * 保留选中紫 [io.github.mangi.eta.duo.DuoViolet] 与「果冻」阻尼拖拽动效。
 */
@Composable
fun AgentAppShell(
    currentRoute: AppRoute?,
    isCurrentRoute: Boolean,
    conversationPaneState: ConversationPaneUiState?,
    isConversationPaneOpen: Boolean,
    onBack: () -> Unit,
    onOpenConversationPane: () -> Unit,
    onDismissConversationPane: () -> Unit,
    onSearchConversations: (String) -> Unit,
    onNewConversation: () -> Unit,
    onOpenTerminal: () -> Unit,
    onLaunchKimiWeb: () -> Unit,
    kimiWebLabel: String,
    canStopKimiWeb: Boolean,
    onStopKimiWeb: () -> Unit,
    onRefreshKimiWeb: () -> Unit,
    onOpenBrowser: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onConversationRename: (ConversationSummaryUi) -> Unit,
    onConversationExport: (ConversationSummaryUi) -> Unit,
    onConversationDelete: (ConversationSummaryUi) -> Unit,
    onOpenTools: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenCharacters: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModelProviders: () -> Unit,
    onNavigate: (AppRoute) -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    // MoYunLog 液态玻璃采样器：只挂在内容层，玻璃面板（顶栏玻璃 / 底栏）是它的兄弟节点
    val backdrop: LayerBackdrop = rememberLayerBackdrop()
    // Eta Duo：液态玻璃 haze 源 + 滚动感知动态模糊
    val duoHaze = remember { dev.chrisbanes.haze.HazeState() }
    val duoScrollGlass = rememberDuoScrollGlassState()
    // 滚动感知玻璃进度（0=未滚动仅浮动标题 1=完全展开模糊）
    val glassProgress = duoScrollGlass.progress.value
    val surfaceColor = MaterialTheme.colorScheme.surface
    val glassAlpha = MoyunGlassTokens.glassSurfaceAlpha(LocalDuoDarkMode.current)
    // 这些页面自带全屏头部（含状态栏内边距），壳层不再重复绘制顶栏。
    val ownsHeader = currentRoute in DuoFullScreenHeaderRoutes
    val pageContent: @Composable () -> Unit = {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            // 自带全屏头部的页面由页面自己处理状态栏内边距，壳层不再重复加 Top 内边距（避免双内边距）
            contentWindowInsets = if (ownsHeader) {
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            } else {
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            },
            topBar = {
                if (!ownsHeader) {
                    Box {
                        // ---- MoYunLog 液态玻璃顶栏层（随滚动进度渐显，折射 + 色散「光效」）----
                        if (glassProgress > 0.01f) {
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.Offscreen
                                        alpha = glassProgress
                                    }
                                    .drawBackdrop(
                                        backdrop = backdrop,
                                        shape = { RoundedCornerShape(0.dp) },
                                        highlight = null,
                                        shadow = null,
                                        effects = {
                                            vibrancy()
                                            blur(MoyunGlassTokens.BLUR_RADIUS.toPx())
                                            // 折射 + 色散（API >= 33；低版本静默降级为仅模糊）
                                            lens(
                                                refractionHeight = MoyunGlassTokens.REFRACTION_HEIGHT.toPx(),
                                                refractionAmount = MoyunGlassTokens.REFRACTION_AMOUNT.toPx(),
                                                depthEffect = true,
                                                chromaticAberration = true,
                                            )
                                        },
                                        onDrawSurface = {
                                            drawRect(surfaceColor.copy(alpha = glassAlpha))
                                        },
                                    ),
                            )
                        }
                        // ---- 顶栏内容（返回 / 标题 / 尾部操作），透明底让玻璃透出 ----
                        AgentTopBar(
                            route = currentRoute,
                            scrollBehavior = scrollBehavior,
                            color = Color.Transparent,
                            onBack = onBack,
                            onOpenConversationPane = onOpenConversationPane,
                            onNewConversation = onNewConversation,
                            onOpenTerminal = onOpenTerminal,
                            onLaunchKimiWeb = onLaunchKimiWeb,
                            kimiWebLabel = kimiWebLabel,
                            canStopKimiWeb = canStopKimiWeb,
                            onStopKimiWeb = onStopKimiWeb,
                            onRefreshKimiWeb = onRefreshKimiWeb,
                            onOpenBrowser = onOpenBrowser,
                            onOpenSkills = onOpenSkills,
                        )
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // 内容层挂液态玻璃采样器（玻璃面板的采样源）
                    .layerBackdrop(backdrop)
                    .hazeSource(duoHaze)
                    .duoScrollGlass(duoScrollGlass)
                    // 顶栏折叠手势链只在「有顶栏」的页面挂接；
                    // 一级全屏页（关于/模型/推理/日志等）不挂，避免折叠行为消费垂直滚动导致页面滚不动
                    .then(
                        if (!ownsHeader) {
                            Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                content(padding)
            }
        }
    }

    CompositionLocalProvider(
        LocalDuoHazeState provides duoHaze,
        // MoYunLog liquid 引擎依赖 LocalIsDark 决定玻璃透明度/明暗，与应用内主题切换对齐
        LocalIsDark provides LocalDuoDarkMode.current,
    ) {
        val formFactor = LocalEtaFormFactor.current
        Box(modifier = modifier.fillMaxSize()) {
            val paneHost: @Composable () -> Unit = {
                if (conversationPaneState != null && currentRoute is AppRoute.Home) {
                    ConversationSidePaneScaffold(
                        state = conversationPaneState,
                        visible = isConversationPaneOpen,
                        backHandlerEnabled = isCurrentRoute,
                        onOpen = onOpenConversationPane,
                        onDismiss = onDismissConversationPane,
                        onSearchChange = onSearchConversations,
                        onConversationSelected = onSelectConversation,
                        onConversationRename = onConversationRename,
                        onConversationExport = onConversationExport,
                        onConversationDelete = onConversationDelete,
                        onOpenSettings = onOpenSettings,
                        onOpenModelProviders = onOpenModelProviders,
                        onOpenTools = onOpenTools,
                        onOpenSkills = onOpenSkills,
                        onOpenCharacters = onOpenCharacters,
                        onOpenPermissions = onOpenPermissions,
                    ) {
                        pageContent()
                    }
                } else {
                    pageContent()
                }
            }

            when {
                // 桌面形态（折叠屏横向半折叠 / 支架）：内容在上半屏，操作条在下半屏，跨铰链不渲染正文
                formFactor.useTabletopSplit -> Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) { paneHost() }
                    HingeDivider(horizontal = true, thickness = formFactor.hingeThicknessDp)
                    EtaTabletopDock(currentRoute = currentRoute, onNavigate = onNavigate)
                }

                // 平板 / 阔折叠 / 双折叠·三折叠展开 / 双屏 / 2-in-1：侧边导航 + 单栏内容
                formFactor.useNavigationRail -> Row(modifier = Modifier.fillMaxSize()) {
                    EtaNavigationRail(
                        currentRoute = currentRoute,
                        onNavigate = onNavigate,
                        formFactor = formFactor,
                    )
                    if (formFactor.hingeThicknessDp > 0) {
                        HingeDivider(horizontal = false, thickness = formFactor.hingeThicknessDp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) { paneHost() }
                }

                // 手机 / 小折叠合盖外屏：保持液态玻璃底栏单栏形态
                else -> {
                    paneHost()
                    DuoBottomBar(
                        backdrop = backdrop,
                        currentRoute = currentRoute,
                        onNavigate = onNavigate,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }

            // 音乐湖：任意页面有播放中的歌曲时，底部常驻迷你播放条
            MusicMiniBar(
                onOpenPlayer = { onNavigate(AppRoute.MusicPlayer) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (formFactor.useNavigationRail || formFactor.useTabletopSplit) 12.dp else 104.dp),
            )
        }
    }
}

/**
 * 自带全屏头部的一级页面集合：壳层不绘制顶栏，由页面自己处理状态栏与标题。
 */
private val DuoFullScreenHeaderRoutes: Set<AppRoute> = setOf(
    AppRoute.Settings,
    AppRoute.WebChat,
    AppRoute.ModelHub,
    AppRoute.LocalModels,
    AppRoute.DshRemote,
    AppRoute.Logs,
    AppRoute.About,
)

@Composable
private fun AgentTopBar(
    route: AppRoute?,
    scrollBehavior: ScrollBehavior,
    color: Color,
    onBack: () -> Unit,
    onOpenConversationPane: () -> Unit,
    onNewConversation: () -> Unit,
    onOpenTerminal: () -> Unit,
    onLaunchKimiWeb: () -> Unit,
    kimiWebLabel: String,
    canStopKimiWeb: Boolean,
    onStopKimiWeb: () -> Unit,
    onRefreshKimiWeb: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenSkills: () -> Unit,
) {
    val isHome = route is AppRoute.Home
    val isTopLevelTab = route in DuoTopLevelRoutes
    val navigationIcon: @Composable () -> Unit = {
        when {
            isHome -> {
                IconButton(onClick = onOpenConversationPane) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ShortText,
                        modifier = Modifier.size(24.dp),
                        contentDescription = stringResource(R.string.action_conversation_history),
                    )
                }
            }
            // 一级页面（如对话）不再显示返回箭头；仅二级页面显示返回。
            isTopLevelTab -> Unit
            else -> {
                MiuixBackButton(onClick = onBack)
            }
        }
    }
    val actions: @Composable RowScope.() -> Unit = {
        if (isHome) {
            // 右上角 Skills 入口：打开 Skills 列表（支持从 Gitee 发行版下载，应用内解析）
            IconButton(onClick = onOpenSkills) {
                Icon(
                    imageVector = Icons.Rounded.Extension,
                    modifier = Modifier.size(22.dp),
                    contentDescription = stringResource(R.string.route_skills),
                )
            }
            TopBarOverflowMenu(
                onNewConversation = onNewConversation,
                onOpenTerminal = onOpenTerminal,
                onLaunchKimiWeb = onLaunchKimiWeb,
                kimiWebLabel = kimiWebLabel,
                canStopKimiWeb = canStopKimiWeb,
                onStopKimiWeb = onStopKimiWeb,
                onRefreshKimiWeb = onRefreshKimiWeb,
                onOpenBrowser = onOpenBrowser,
            )
        }
    }

    if (isHome) {
        // 首页聊天舞台保持紧凑；二级内容页统一使用可折叠大标题。
        SmallTopAppBar(
            title = titleForRoute(route),
            color = color,
            scrollBehavior = scrollBehavior,
            navigationIcon = navigationIcon,
            actions = actions,
        )
    } else {
        AdaptiveTopAppBar(
            title = titleForRoute(route),
            color = color,
            scrollBehavior = scrollBehavior,
            navigationIcon = navigationIcon,
            actions = actions,
        )
    }
}

private val TopBarMenuIconSize = 20.dp

/**
 * 首页顶栏溢出菜单。WindowListPopup 以父布局为锚点，因此与触发按钮包在同一个 Box 中，
 * 弹层从按钮下方右对齐展开。
 */
@Composable
private fun TopBarOverflowMenu(
    onNewConversation: () -> Unit,
    onOpenTerminal: () -> Unit,
    onLaunchKimiWeb: () -> Unit,
    kimiWebLabel: String,
    canStopKimiWeb: Boolean,
    onStopKimiWeb: () -> Unit,
    onRefreshKimiWeb: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { onRefreshKimiWeb(); showMenu = true }) {
            Icon(
                imageVector = Icons.Outlined.MoreHoriz,
                modifier = Modifier.size(24.dp),
                contentDescription = stringResource(R.string.action_more),
            )
        }
        WindowListPopup(
            show = showMenu,
            alignment = PopupPositionProvider.Align.End,
            onDismissRequest = { showMenu = false },
        ) {
            val newConversationText = stringResource(R.string.action_new_conversation)
            val openTerminalText = stringResource(R.string.action_open_terminal)
            val launchKimiWebText = kimiWebLabel
            val stopKimiWebText = stringResource(R.string.capability_kimi_stop)
            val openBrowserText = stringResource(R.string.action_open_browser)
            val menuItems = remember(
                newConversationText,
                openTerminalText,
                launchKimiWebText,
                openBrowserText,
                stopKimiWebText,
                canStopKimiWeb,
            ) {
                listOf(
                    DropdownItem(
                        text = newConversationText,
                        icon = { modifier ->
                            Icon(
                                imageVector = Icons.Rounded.AddComment,
                                contentDescription = null,
                                modifier = modifier.size(TopBarMenuIconSize),
                            )
                        },
                    ),
                    DropdownItem(
                        text = openTerminalText,
                        icon = { modifier ->
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                modifier = modifier.size(TopBarMenuIconSize),
                            )
                        },
                    ),
                    DropdownItem(
                        text = launchKimiWebText,
                        icon = { modifier ->
                            Icon(
                                painter = painterResource(R.drawable.ic_kimi_code),
                                contentDescription = null,
                                modifier = modifier.size(TopBarMenuIconSize),
                            )
                        },
                    ),
                    DropdownItem(
                        text = openBrowserText,
                        icon = { modifier ->
                            Icon(
                                imageVector = Icons.Rounded.Language,
                                contentDescription = null,
                                modifier = modifier.size(TopBarMenuIconSize),
                            )
                        },
                    ),
                ) + if (canStopKimiWeb) listOf(DropdownItem(text = stopKimiWebText)) else emptyList()
            }
            ListPopupColumn {
                menuItems.forEachIndexed { index, item ->
                    DropdownImpl(
                        item = item,
                        optionSize = menuItems.size,
                        isSelected = false,
                        index = index,
                        onSelectedIndexChange = {
                            showMenu = false
                            when (index) {
                                0 -> onNewConversation()
                                1 -> onOpenTerminal()
                                2 -> onLaunchKimiWeb()
                                3 -> onOpenBrowser()
                                4 -> onStopKimiWeb()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun titleForRoute(route: AppRoute?): String = when (route) {
    is AppRoute.Home -> ""
    is AppRoute.Chat -> stringResource(R.string.route_chat)
    is AppRoute.Browser -> stringResource(R.string.route_browser)
    is AppRoute.Terminal -> stringResource(R.string.route_terminal)
    is AppRoute.Tools -> stringResource(R.string.route_tools)
    is AppRoute.Music, is AppRoute.MusicSearch -> "音乐湖"
    is AppRoute.MusicPlaylistRoute -> "歌单"
    is AppRoute.MusicPlayer -> "正在播放"
    is AppRoute.Skills -> stringResource(R.string.route_skills)
    is AppRoute.Characters -> "角色"
    is AppRoute.CharacterDetail -> "角色详情"
    is AppRoute.CharacterEditor -> "编辑角色"
    is AppRoute.CharacterPersona -> "我的人设"
    is AppRoute.CharacterMemory -> "剧情记忆"
    is AppRoute.Permissions -> stringResource(R.string.route_permissions)
    is AppRoute.DeviceCapability -> "设备与提权"
    is AppRoute.SystemEnhance -> stringResource(R.string.route_system_enhancements)
    is AppRoute.SystemLab -> "系统实验室"
    is AppRoute.Settings -> stringResource(R.string.route_settings)
    is AppRoute.SpeechSettings -> stringResource(R.string.speech_settings_title)
    is AppRoute.SpeechRecognition -> stringResource(R.string.speech_recognition_title)
    is AppRoute.SpeechSynthesis -> stringResource(R.string.speech_synthesis_title)
    is AppRoute.SpeechOss -> stringResource(R.string.speech_oss_title)
    is AppRoute.AppearanceSettings -> stringResource(R.string.appearance_title)
    is AppRoute.DataBackup -> stringResource(R.string.data_backup_title)
    is AppRoute.Memory -> stringResource(R.string.route_memory)
    is AppRoute.LinuxEnvironment -> stringResource(R.string.route_linux_environment)
    is AppRoute.Workspace -> stringResource(R.string.capability_workspace)
    is AppRoute.SharedFolders -> stringResource(R.string.route_shared_folders)
    is AppRoute.LinuxFiles -> stringResource(R.string.route_linux_files)
    is AppRoute.ModelProviders -> stringResource(R.string.route_model_providers)
    is AppRoute.CommunityCatalog -> "从目录添加"
    is AppRoute.CommunityCatalogProvider -> "选择模型"
    is AppRoute.McpServers -> stringResource(R.string.route_mcp_servers)
    is AppRoute.McpServerDetail -> stringResource(R.string.route_mcp_server_detail)
    is AppRoute.ModelProviderDetail -> stringResource(R.string.route_provider_details)
    is AppRoute.ModelProviderNew -> stringResource(R.string.route_new_provider)
    is AppRoute.WebChat -> "网页直聊"
    is AppRoute.ModelHub -> "模型下载"
    is AppRoute.LocalModels -> "本地推理"
    is AppRoute.DshRemote -> "远程主机"
    is AppRoute.Logs -> "运行日志"
    is AppRoute.About -> "关于"
    null -> stringResource(R.string.app_name)
}
