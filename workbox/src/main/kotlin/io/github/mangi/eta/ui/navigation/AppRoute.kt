package io.github.mangi.eta.ui.navigation

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    data object Home : AppRoute

    @Serializable
    data object Chat : AppRoute

    @Serializable
    data object Browser : AppRoute

    @Serializable
    data object Terminal : AppRoute

    @Serializable
    data object Tools : AppRoute

    @Serializable
    data object Skills : AppRoute

    @Serializable
    data object Characters : AppRoute

    @Serializable
    data class CharacterDetail(val characterId: String) : AppRoute

    @Serializable
    data class CharacterEditor(val characterId: String? = null) : AppRoute

    @Serializable
    data object CharacterPersona : AppRoute

    @Serializable
    data class CharacterMemory(val characterId: String) : AppRoute

    @Serializable
    data object Permissions : AppRoute

    // Eta Duo：设备信息与提权能力面板（Root / Shizuku / 无线调试 shell）
    @Serializable
    data object DeviceCapability : AppRoute

    @Serializable
    data object SystemEnhance : AppRoute

    /** 系统实验室：工具箱 APK 功能页 + FreeShift 能力目录 */
    data object SystemLab : AppRoute

    @Serializable
    data object Settings : AppRoute

    // Eta Duo 新增功能入口
    @Serializable
    data object WebChat : AppRoute

    @Serializable
    data object ModelHub : AppRoute

    // Eta Duo：GGUF 本地推理
    @Serializable
    data object LocalModels : AppRoute

    // Eta Duo：远程主机（SSH，dsh-Go 远程连接能力移植）
    @Serializable
    data object DshRemote : AppRoute

    // Eta Duo：运行日志（一级页面）
    @Serializable
    data object Logs : AppRoute

    // Eta Duo：关于（一级页面，替代底栏原「设置」入口；设置改为从关于页进入）
    @Serializable
    data object About : AppRoute

    @Serializable
    data object AppearanceSettings : AppRoute

    @Serializable
    data object SpeechSettings : AppRoute

    @Serializable
    data object SpeechRecognition : AppRoute

    @Serializable
    data object SpeechSynthesis : AppRoute

    @Serializable
    data object SpeechOss : AppRoute

    @Serializable
    data object DataBackup : AppRoute

    @Serializable
    data object Memory : AppRoute

    @Serializable
    data object LinuxEnvironment : AppRoute

    @Serializable
    data object SharedFolders : AppRoute

    @Serializable
    data object Workspace : AppRoute

    @Serializable
    data class LinuxFiles(val distribution: String) : AppRoute

    @Serializable
    data object ModelProviders : AppRoute

    @Serializable
    data object CommunityCatalog : AppRoute

    @Serializable
    data class CommunityCatalogProvider(val catalogId: String) : AppRoute

    @Serializable
    data object McpServers : AppRoute

    @Serializable
    data class McpServerDetail(val serverId: String) : AppRoute

    @Serializable
    data class ModelProviderDetail(val providerId: String) : AppRoute

    @Serializable
    data class ModelProviderNew(val providerType: NewProviderType) : AppRoute

    // 音乐湖（MusicLake 能力原生移植）：首页 / 搜索 / 歌单·榜单详情 / 播放页
    @Serializable
    data object Music : AppRoute

    @Serializable
    data object MusicSearch : AppRoute

    @Serializable
    data class MusicPlaylistRoute(val playlistId: Long, val name: String = "") : AppRoute

    @Serializable
    data object MusicPlayer : AppRoute
}

@Serializable
enum class NewProviderType { OpenAiCompatible, Anthropic }

// Eta Duo：供菜单/路由识别的入口类型
val DuoRoutes: Set<NavKey> = setOf(
    AppRoute.WebChat,
    AppRoute.ModelHub,
)
