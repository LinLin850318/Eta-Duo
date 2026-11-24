package com.dlam.work.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import android.app.PendingIntent
import com.dlam.work.R
import com.dlam.work.live.LiveContent
import com.dlam.work.live.LiveNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 实时活动通知前台服务（与灵动岛悬浮窗完全解耦）。
 * 以 MediaSession + 常驻通知呈现「实时活动」，仅依赖 POST_NOTIFICATIONS 权限。
 */
class LiveActivityService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var session: MediaSession? = null
    private val NOTIF_ID = 3001
    private val CHANNEL_ID = "moyun_live_activity"

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, build(LiveContent("墨云工具箱", "实时活动通知待命中")))
        scope.launch {
            LiveNotificationManager.content.collect { c ->
                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (c == null) stopSelf() else mgr.notify(NOTIF_ID, build(c))
            }
        }
        return START_STICKY
    }

    private fun build(c: LiveContent): Notification {
        if (session == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            session = MediaSession(this, "MoYunLiveActivity").apply {
                setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
                setCallback(object : MediaSession.Callback() {})
            }
        }
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val pi = intent?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }

        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, c.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, c.text)
                .build(),
        )
        session?.setPlaybackState(
            if (c.progress != null) {
                PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, (c.progress * 1000L), 1f)
                    .setActions(PlaybackState.ACTION_SEEK_TO).build()
            } else {
                PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build()
            },
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setShowWhen(false)
        if (c.capsule != null) builder.setSubText(c.capsule)
        if (c.progress != null) {
            val max = c.progressMax.coerceAtLeast(1)
            builder.setProgress(max, c.progress.coerceIn(0, max), false)
        }
        session?.sessionToken?.let { token ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                builder.setStyle(Notification.MediaStyle().setMediaSession(token))
            }
        }
        return builder.build()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) =
            runCatching { ctx.startForegroundService(Intent(ctx, LiveActivityService::class.java)) }

        fun stop(ctx: Context) =
            runCatching { ctx.stopService(Intent(ctx, LiveActivityService::class.java)) }
    }
}
