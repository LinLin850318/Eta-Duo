package com.dlam.work.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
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
 * 液态水印浮窗：以 TYPE_APPLICATION_OVERLAY 在屏幕全区域绘制半透明重复水印文字。
 * 依赖「显示悬浮窗」权限；浮窗设为不可触摸（FLAG_NOT_TOUCHABLE），不拦截底层应用操作。
 */
class WatermarkOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var composeView: android.view.View? = null
    private var overlayHost: OverlayComposeHost? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val channelId = "moyun_watermark_overlay"

    override fun onBind(intent: Intent?) = null

    /** 水印正文：真实厂商/机型 + 日期（用户要求「获取实际机型」）。 */
    private fun watermarkText(): String {
        val brand = android.os.Build.BRAND?.takeIf { it.isNotBlank() } ?: android.os.Build.MANUFACTURER
        val model = android.os.Build.MODEL.orEmpty()
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
        return "$brand $model · 墨云工具箱 · $date"
    }


    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        runCatching { startForeground(2003, buildNotification()) }.onFailure {
            stopSelf(); return
        }
        showOverlay()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                channelId,
                "墨云水印浮窗",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "屏幕液态水印悬浮窗" }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, channelId)
            .setContentTitle("墨云工具箱")
            .setContentText("屏幕水印浮窗运行中")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

    private fun showOverlay() {
        // 未授予「显示悬浮窗」权限时不绘制（避免 SecurityException），仅依赖常驻通知回退
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            return
        }
        val (view, host) = createOverlayComposeView(this) { WatermarkSurface(watermarkText()) }
        overlayHost = host
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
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
            if (running && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "水印浮窗需要「显示悬浮窗」权限", Toast.LENGTH_SHORT).show()
                return
            }
            runCatching {
                if (running) {
                    context.startForegroundService(Intent(context, WatermarkOverlayService::class.java))
                } else {
                    context.stopService(Intent(context, WatermarkOverlayService::class.java))
                }
            }
        }
    }
}

@Composable
private fun WatermarkSurface(text: String) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val paint = Paint().apply {
            color = android.graphics.Color.WHITE
            alpha = 40
            textSize = 26.dp.toPx()
            textAlign = Paint.Align.CENTER
        }
        val step = 220.dp.toPx()
        val native = drawContext.canvas.nativeCanvas
        var y = -size.height
        while (y < size.height * 2f) {
            var x = -size.width
            while (x < size.width * 2f) {
                native.save()
                native.rotate(-25f, x, y)
                native.drawText(text, x, y, paint)
                native.restore()
                x += step
            }
            y += step
        }
    }
}
