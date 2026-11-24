package com.dlam.work.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Security
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 墨云生态应用注册表（用于「关于」页的生态卡片）。
 *
 * 注意：不含墨云服务台（MoYunConsole）。
 */
data class EcoApp(
    val key: String,
    val name: String,
    val packageName: String,
    val desc: String,
    val icon: ImageVector,
    val color: Color,
    val glyph: String,
    val iconUrl: String = ""
)

val ECOSYSTEM: List<EcoApp> = listOf(
    EcoApp(
        key = "XinLiuPhone",
        name = "心流手记",
        packageName = "com.notebook.dlam",
        desc = "文档 / 笔记 / 待办 / 专注 / 扫描",
        icon = Icons.Rounded.EditNote,
        color = Color(0xFF4C8DFF),
        glyph = "心",
        iconUrl = "https://gitee.com/Xie-2010/xin-liu-notebook/raw/main/docs/icon.png"
    ),
    EcoApp(
        key = "MoYunLiterature",
        name = "墨韵文库",
        packageName = "com.moyun.literature",
        desc = "学术文献检索 · 收藏 · 阅读",
        icon = Icons.Rounded.MenuBook,
        color = Color(0xFF7B5CFF),
        glyph = "文",
        iconUrl = "https://gitee.com/Xie-2010/MoYun-literature-database/raw/master/docs/icon.png"
    ),
    EcoApp(
        key = "MyLog",
        name = "墨云日志",
        packageName = "com.moyun.log.dlam",
        desc = "本地日志 / 崩溃捕获 / 实况上岛",
        icon = Icons.Rounded.Article,
        color = Color(0xFF3AA76D),
        glyph = "志",
        iconUrl = "https://gitee.com/Xie-2010/MoYun-Log/raw/master/docs/icon.png"
    ),
    EcoApp(
        key = "MoYun-Safety-PC",
        name = "MoYun Safety PC",
        packageName = "com.moyun.safety.pc",
        desc = "Windows / Linux 全能安全中心",
        icon = Icons.Rounded.Security,
        color = Color(0xFF00A3A3),
        glyph = "安",
        iconUrl = "https://gitee.com/Xie-2010/MoYun-SafetyPC/raw/main/docs/icon.png"
    )
)

/** 墨云 QQ 交流群（问题反馈入口） */
const val MOYUN_QQ_GROUP_URL =
    "https://qun.qq.com/universal-share/share?ac=1&authKey=u%2FbG5IK4Qu%2FW586bNSHiuVyEwVx73XxQLASifu%2Bgo76dT1OOQx1mx5hpH58cJMY8" +
        "&busi_data=eyJncm91cENvZGUiOiI3OTI5NjI4NDkiLCJ0b2tlbiI6IkE0WG1ZdHBwNHJKbVBlellmdEZSaHVJakFadStlUDZoZC9GZzlYai9TVW03dTcvNERnaThZRUNuV3lsQjhTR0oiLCJ1aW4iOiI0ODI3NjI2MTcifQ==" +
        "&data=Q3e01GoHpT9vujcE7Pi7xcr7upa1zgKe_DJvAFvPdTZotP6mcVXDU93wlxtLoTrzBEHsrL9BeZmOVcZyBMTqFjWY_VrdllW1CMeVcUtg_04" +
        "&svctype=5&tempid=h5_group_info"
