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
import android.view.Choreographer
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import com.dlam.work.R
import com.moyun.ui.core.overlay.OverlayComposeHost
import com.moyun.ui.core.overlay.createOverlayComposeView
import com.moyun.ui.core.overlay.safeAddOverlay
import com.moyun.ui.core.overlay.safeRemoveOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob

/**
 * 帧率监测浮窗：以 TYPE_APPLICATION_OVERLAY 在屏幕底部绘制实时 FPS（基于 Choreographer 帧回调）。
 * 依赖「显示悬浮窗」权限；无权限时不显示，由调用方负责引导授权。
 */
class FpsOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var composeView: android.view.View? = null
    private var overlayHost: OverlayComposeHost? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val channelId = "moyun_fps_overlay"
    private val fpsState = mutableStateOf(0)
    private val frameTimes = ArrayDeque<Long>()
    private val choreographer = Choreographer.getInstance()
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val now = System.currentTimeMillis()
            frameTimes.addLast(now)
            while (frameTimes.size > 60) frameTimes.removeFirst()
            if (frameTimes.size >= 2) {
                val span = frameTimes.last() - frameTimes.first()
                fpsState.value = if (span > 0) ((frameTimes.size - 1) * 1000 / span).toInt() else 0
            }
            choreographer.postFrameCallback(this)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        runCatching { startForeground(2002, buildNotification()) }.onFailure {
            // Android 14+ 某些 ROM 会拒绝 specialUse 前台服务：直接停止，不闪退
            stopSelf(); return
        }
        showOverlay()
        choreographer.postFrameCallback(frameCallback)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "墨云帧率浮窗",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "实时帧率监测悬浮窗" }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, channelId)
            .setContentTitle("墨云工具箱")
            .setContentText("帧率监测浮窗运行中")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

    private fun showOverlay() {
        // 未授予「显示悬浮窗」权限时不绘制（避免 SecurityException），仅依赖常驻通知回退
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }
        val (view, host) = createOverlayComposeView(this) { FpsPill(fpsState.value) }
        overlayHost = host
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.density * 48).toInt()
        }
        val added = safeAddOverlay(windowManager, view, params)
        if (!added) {
            host.destroy(); overlayHost = null
            Toast.makeText(this, "浮窗被系统拒绝（检查悬浮窗权限）", Toast.LENGTH_SHORT).show()
            stopSelf()
        } else composeView = view
    }

    override fun onDestroy() {
        choreographer.removeFrameCallback(frameCallback)
        safeRemoveOverlay(windowManager, composeView)
        composeView = null
        overlayHost?.destroy()
        overlayHost = null
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        fun startOrStop(context: Context, running: Boolean) {
            if (running && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "帧率浮窗需要「显示悬浮窗」权限", Toast.LENGTH_SHORT).show()
                return
            }
            runCatching {
                if (running) {
                    context.startForegroundService(Intent(context, FpsOverlayService::class.java))
                } else {
                    context.stopService(Intent(context, FpsOverlayService::class.java))
                }
            }
        }
    }
}

@Composable
private fun FpsPill(fps: Int) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xCC0B2A4A))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "FPS $fps",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
