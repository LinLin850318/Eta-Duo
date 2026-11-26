package io.github.mangi.eta.music.player

import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 前台播放服务：MediaSessionService 自动接管通知栏/锁屏控件，
 * 播放内核仍是进程内唯一的 [MusicPlayerCore]。
 */
class MusicPlaybackService : MediaSessionService() {
    override fun onCreate() {
        super.onCreate()
        MusicPlayerCore.ensureSession(this)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        MusicPlayerCore.sessionOrNull()

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // 与 MusicLake 一致：任务被划掉时停止播放，避免后台常驻耗电
        MusicPlayerCore.stop()
        stopSelf()
    }
}
