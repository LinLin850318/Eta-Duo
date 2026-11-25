package io.github.mangi.eta.duo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 网页直聊主屏幕：模型广场网格 + 进入后 WebView 对话。
 * - 列表态：展示 [WebChatCatalog.models]，点击进入对话；
 * - 对话态：内置 WebView 打开模型网页，桌面 UA、Cookie 持久、后退按钮接管返回栈。
 */
@Composable
fun WebChatScreen() {
    // 只保存可序列化的模型 id：WebChatModel 含 ImageVector 等不可保存字段，
    // 直接 rememberSaveable 整个对象会让 Miuix NavDisplay 条目在离组时
    // performSave() 抛异常，导致列表页与对话页反复重建闪屏（v0.1.29 修复）。
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val current = selectedId?.let { WebChatCatalog.byId(it) }
    if (current == null) {
        WebChatPicker(
            onPick = { selectedId = it.id },
        )
    } else {
        WebChatConversation(
            model = current,
            onBack = { selectedId = null },
        )
    }
}

@Composable
private fun WebChatPicker(onPick: (WebChatModel) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        DuoPageHeader(title = "网页直聊")
        Text(
            text = "直接使用各模型官方网页对话，登录态由 WebView 自动保存",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        val dockBottomSpace = rememberDuoDockBottomSpace()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 12.dp,
                end = 16.dp,
                bottom = dockBottomSpace,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(WebChatCatalog.models) { model ->
                ModelCard(model = model, onClick = { onPick(model) })
            }
        }
    }
}

@Composable
private fun ModelCard(model: WebChatModel, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 品牌 logo：无 tint、中性浅底，保证品牌色不被重染；缺失时退化为通用图标
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (model.logoRes != 0) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (model.logoRes != 0) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(model.logoRes),
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                )
            } else {
                Icon(model.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${model.vendor} · ${model.note}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = "进入",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebChatConversation(model: WebChatModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    var webError by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = true) {
        val wv = webViewRef.value
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    val wv = webViewRef.value
                    if (wv != null && wv.canGoBack()) wv.goBack() else onBack()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onSurface)
                }
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { webViewRef.value?.reload() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        runCatching {
                            createWebView(ctx, model, onLoadingChange = { loading = it }).also {
                                webViewRef.value = it
                                it.loadUrl(model.url)
                            }
                        }.getOrElse { t ->
                            webError = t.message ?: t.javaClass.simpleName
                            android.widget.TextView(ctx).apply {
                                text = "网页直聊初始化失败：${t.javaClass.simpleName}\n$webError"
                                setPadding(48, 96, 48, 48)
                            }
                        }
                    },
                    onRelease = { view ->
                        webViewRef.value = null
                        runCatching { (view as? WebView)?.stopLoading() }
                        runCatching { (view as? WebView)?.destroy() }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (webError != null) {
                    // 提供系统浏览器兜底，避免初始化失败后整页不可用
                    androidx.compose.material3.Button(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(model.url)
                                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
                    ) { Text("用浏览器打开") }
                }
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center).size(32.dp),
                        strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createWebView(
    context: Context,
    model: WebChatModel,
    onLoadingChange: (Boolean) -> Unit = {},
): WebView {
    val webView = WebView(context)
    webView.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        allowFileAccess = true
        allowContentAccess = true
        mediaPlaybackRequiresUserGesture = false
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        displayZoomControls = false
        cacheMode = WebSettings.LOAD_DEFAULT
        // 强制桌面端体验：部分模型网页桌面版功能更完整
        if (model.desktop) {
            userAgentString = userAgentString.replace("; wv", "").let { ua ->
                "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            }
        }
    }
    // 与 Compose 容器同色，消除 WebView 首帧白底与页面深色之间反复切换造成的整屏闪白。
    webView.setBackgroundColor(Color.TRANSPARENT)
    webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    webView.overScrollMode = View.OVER_SCROLL_NEVER
    webView.isVerticalScrollBarEnabled = false

    webView.webViewClient = object : WebViewClient() {
        private var loadSeq = 0

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            // 不跳系统浏览器，全部在 WebView 内承载
            return false
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            // 重定向/登录跳转会连续触发 onPageStarted；延迟 350ms 再显示进度圈，
            // 避免每次跳转都闪一下，页面稳定时不再出现整屏明暗跳变。
            val seq = ++loadSeq
            view?.postDelayed({
                if (seq == loadSeq) onLoadingChange(true)
            }, 350)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            super.onPageCommitVisible(view, url)
            loadSeq++
            onLoadingChange(false)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            // 加载完成必须收起加载圈；此前永置 true 导致进度弧常驻遮挡页面
            loadSeq++
            onLoadingChange(false)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: android.webkit.WebResourceError?,
        ) {
            super.onReceivedError(view, request, error)
            loadSeq++
            onLoadingChange(false)
        }
    }
    webView.webChromeClient = WebChromeClient()
    // Cookie 持久化：登录态在 WebView 内自动保存
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
    return webView
}

