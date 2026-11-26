package io.github.mangi.eta.duo

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.mangi.eta.R

/**
 * Eta Duo · 网页直聊模型广场。
 *
 * 内置主流模型官方网页入口，直接在应用内 WebView 中打开即可对话，
 * 免去跳系统浏览器、登录态/会话在 App 内持久化（Cookie 由 WebView 自动保存）。
 *
 * - [url]：模型官方对话页 URL；
 * - [desktop]：是否强制桌面端 User-Agent（部分网页桌面版体验更完整）；
 * - [logoRes]：品牌真实 logo 资源（无 tint 渲染），0 时退化为通用 [icon]。
 */
data class WebChatModel(
    val id: String,
    val name: String,
    val vendor: String,
    val url: String,
    val desktop: Boolean = true,
    val icon: ImageVector = Icons.Rounded.SmartToy,
    val logoRes: Int = 0,
    val note: String = "",
)

object WebChatCatalog {

    val models: List<WebChatModel> = listOf(
        WebChatModel("kimi", "Kimi", "月之暗面", "https://kimi.moonshot.cn/chat", icon = Icons.Rounded.Bolt, note = "长上下文对话", logoRes = R.drawable.web_logo_kimi),
        WebChatModel("deepseek", "DeepSeek", "深度求索", "https://chat.deepseek.com/", icon = Icons.Rounded.Psychology, note = "推理 / 代码", logoRes = R.drawable.web_logo_deepseek),
        WebChatModel("doubao", "豆包", "字节跳动", "https://www.doubao.com/chat/", icon = Icons.Rounded.BubbleChart, note = "多模态", logoRes = R.drawable.web_logo_doubao),
        WebChatModel("tongyi", "通义千问", "阿里巴巴", "https://tongyi.aliyun.com/qianwen/", icon = Icons.Rounded.Hub, note = "通义大模型", logoRes = R.drawable.web_logo_tongyi),
        WebChatModel("zhipu", "智谱清言", "智谱AI", "https://chatglm.cn/", icon = Icons.Rounded.AutoAwesome, note = "GLM 系列", logoRes = R.drawable.web_logo_zhipu),
        WebChatModel("yuanbao", "腾讯元宝", "腾讯", "https://yuanbao.tencent.com/chat", icon = Icons.Rounded.Lightbulb, note = "混元大模型", logoRes = R.drawable.web_logo_yuanbao),
        WebChatModel("wenxin", "文心一言", "百度", "https://yiyan.baidu.com/", icon = Icons.Rounded.School, note = "文心大模型", logoRes = R.drawable.web_logo_wenxin),
        WebChatModel("baichuan", "百小应", "百川智能", "https://www.baichuan-ai.com/chat", icon = Icons.Rounded.Bolt, note = "Baichuan 系列", logoRes = R.drawable.web_logo_baichuan),
        WebChatModel("chatgpt", "ChatGPT", "OpenAI", "https://chat.openai.com/", icon = Icons.Rounded.SmartToy, note = "GPT 系列（需国际网络）", logoRes = R.drawable.web_logo_chatgpt),
        WebChatModel("claude", "Claude", "Anthropic", "https://claude.ai/", icon = Icons.AutoMirrored.Rounded.Chat, note = "Claude 系列（需国际网络）", logoRes = R.drawable.web_logo_claude),
        WebChatModel("gemini", "Gemini", "Google", "https://gemini.google.com/app", icon = Icons.Rounded.FastForward, note = "Gemini 系列（需国际网络）", logoRes = R.drawable.web_logo_gemini),
        WebChatModel("grok", "Grok", "xAI", "https://grok.com/", icon = Icons.Rounded.Public, note = "Grok 系列", logoRes = R.drawable.web_logo_grok),
        WebChatModel(
            "xiaoyi", "小艺+", "华为",
            "https://xiaoyi.huawei.com/",
            icon = Icons.Rounded.AutoAwesome, note = "小艺网页版（来自墨云 PaperVault 发行版）",
            desktop = false, logoRes = R.drawable.web_logo_xiaoyi,
        ),
    )

    fun byId(id: String): WebChatModel? = models.firstOrNull { it.id == id }
}
