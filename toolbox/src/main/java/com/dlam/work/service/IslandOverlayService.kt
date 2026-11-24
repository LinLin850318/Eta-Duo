package com.dlam.work.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import com.dlam.work.R
import com.moyun.ui.core.overlay.OverlayComposeHost
import com.moyun.ui.core.overlay.createOverlayComposeView
import com.moyun.ui.core.overlay.safeAddOverlay
import com.moyun.ui.core.overlay.safeRemoveOverlay
import com.dlam.work.live.LiveContent
import com.dlam.work.live.LiveNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 灵动岛 / 实况通知 前台服务（原生实现，不依赖任何外部宿主）。
 *
 * 以 TYPE_APPLICATION_OVERLAY 在状态栏附近绘制一个 Compose 胶囊，展示实况信息；
 * 同时挂一条常驻「实况通知」，胶囊与通知内容均订阅 [LiveNotificationManager.content]，
 * 实现真实实时刷新。
 *
 * - 未授予「显示悬浮窗」权限时，胶囊不显示，但常驻实况通知仍生效（状态栏实况回退）；
 * - 应用内任务（冻结 / 清理 / 更新下载）与通知采集都会经 [LiveNotificationManager] 闪现实况。
 */
class IslandOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var composeView: android.view.View? = null
    private var overlayHost: OverlayComposeHost? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val channelId = "moyun_island_overlay"

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createChannel()
        runCatching { startForeground(2001, buildNotification(LiveNotificationManager.content.value)) }.onFailure {
            stopSelf(); return
        }
        showPill()
        // 实况内容变化即刷新常驻通知（胶囊由 Compose 自行订阅，无需此处处理）
        scope.launch {
            LiveNotificationManager.content.collectLatest { content ->
                runCatching {
                    (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                        .notify(2001, buildNotification(content))
                }
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "墨云灵动岛",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "灵动岛悬浮窗 / 实况通知常驻" }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(ch)
        }
    }

    private fun buildNotification(content: LiveContent?): Notification {
        val (title, text) = if (content != null) {
            content.title to content.text
        } else {
            "墨云工具箱" to "灵动岛 / 实况通知运行中"
        }
        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
        if (content?.progress != null) {
            val max = content.progressMax.coerceAtLeast(1)
            builder.setProgress(max, content.progress.coerceIn(0, max), false)
        }
        return builder.build()
    }

    private fun showPill() {
        // 未授予「显示悬浮窗」权限时，仅保留常驻实况通知（状态栏回退），不绘制胶囊
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }
        val ctx = this
        val (view, host) = createOverlayComposeView(ctx) { IslandPill() }
        overlayHost = host
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.density * 56).toInt()
        }
        val added = safeAddOverlay(windowManager, view, params)
        if (!added) {
            host.destroy(); overlayHost = null
            stopSelf()
        } else composeView = view
    }

    override fun onDestroy() {
        safeRemoveOverlay(windowManager, composeView)
        composeView = null
        overlayHost?.destroy()
        overlayHost = null
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        fun startOrStop(context: Context, running: Boolean) {
            runCatching {
                if (running) {
                    context.startForegroundService(Intent(context, IslandOverlayService::class.java))
                } else {
                    context.stopService(Intent(context, IslandOverlayService::class.java))
                }
            }.onFailure {
                Toast.makeText(context, "灵动岛需要「显示悬浮窗」权限", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
private fun IslandPill() {
    val tick = remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            tick.value++
            delay(1000)
        }
    }
    val live = com.dlam.work.live.LiveNotificationManager.content.collectAsState().value

    val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    Row(
        modifier = Modifier
            .clip(if (com.dlam.work.core.AppPrefs.islandCornerDp >= 900) RoundedCornerShape(999.dp) else RoundedCornerShape(com.dlam.work.core.AppPrefs.islandCornerDp.dp))
            .background(if (live != null) Color(0xEE0B2A4A) else Color(0xE60B2A4A))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
        if (live != null) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    text = live.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = live.text,
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (live.progress != null) {
                LinearProgressIndicator(
                    progress = { live.progress!!.toFloat() / live.progressMax.coerceAtLeast(1) },
                    modifier = Modifier.size(width = 56.dp, height = 4.dp),
                    color = Color(0xFF4FC3F7),
                    trackColor = Color.White.copy(alpha = 0.25f),
                )
            }
        } else {
            Text(
                text = "墨云 · $now",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
