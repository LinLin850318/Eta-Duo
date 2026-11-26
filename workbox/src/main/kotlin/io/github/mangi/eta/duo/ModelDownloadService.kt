package io.github.mangi.eta.duo

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Eta Duo · 模型下载前台服务。
 *
 * 启动时进入 dataSync 前台类型，下发实时活动通知（上岛卡片 + 自绘进度卡片）；
 * 订阅 [ModelDownloadManager] 的任务流，任一任务在运行即持续刷新通知，
 * 全部完成或取消后停止前台并自动退出。
 */
class ModelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var manager: ModelDownloadManager

    override fun onCreate() {
        super.onCreate()
        manager = DuoAppHolder.duoDownloadManager
            ?: ModelDownloadManager(applicationContext).also { DuoAppHolder.bind(this, it) }
        startForegroundCompat()
        scope.launch {
            // 卡片/通知刷新速率由用户设置控制（DuoPrefs.notifyRefreshMs）
            var lastAlertedId: String? = null
            while (isActive) {
                val snapshot = manager.tasks.value
                val running = snapshot.values.firstOrNull {
                    it.status == ModelDownloadManager.DownloadTask.Status.RUNNING
                }
                if (running != null) {
                    val n = DuoNotifications.buildLiveUpdate(
                        this@ModelDownloadService,
                        title = "正在下载 ${running.fileName}",
                        text = DuoNotifications.formatBytes(running.downloadedBytes),
                        current = running.downloadedBytes,
                        total = running.totalBytes,
                    )
                    DuoNotifications.notify(this@ModelDownloadService, DuoNotifications.ID_LIVE, n)
                } else {
                    val done = snapshot.values.firstOrNull {
                        it.status == ModelDownloadManager.DownloadTask.Status.COMPLETED
                    }
                    if (done != null && done.id != lastAlertedId) {
                        lastAlertedId = done.id
                        DuoLogger.i("Download", "下载完成：${done.fileName}")
                        val n = DuoNotifications.buildAlert(
                            this@ModelDownloadService,
                            "下载完成",
                            "${done.fileName} 已保存到 ${manager.modelFile(done.fileName).parentFile?.absolutePath ?: "models/"}",
                        )
                        DuoNotifications.notify(this@ModelDownloadService, DuoNotifications.ID_ALERT, n)
                        // 完成后仅清理任务记录，绝不能删除已下载的模型文件
                        manager.dismissCompleted(done.id)
                    }
                    if (snapshot.values.none {
                            it.status == ModelDownloadManager.DownloadTask.Status.RUNNING ||
                                it.status == ModelDownloadManager.DownloadTask.Status.QUEUED
                        }
                    ) {
                        stopForegroundCompat()
                        stopSelf()
                        break
                    }
                }
                kotlinx.coroutines.delay(
                    DuoPrefs.state.value.notifyRefreshMs.coerceIn(200L, 10_000L),
                )
            }
        }
    }

    private fun startForegroundCompat() {
        val n = DuoNotifications.buildLiveUpdate(
            this, "Eta Duo 下载服务", "准备中…", 0, 0,
        )
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        runCatching {
            ServiceCompat.startForeground(this, DuoNotifications.ID_LIVE, n, type)
        }
    }

    private fun stopForegroundCompat() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        DuoNotifications.cancel(this, DuoNotifications.ID_LIVE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        stopForegroundCompat()
    }
}

/** 跨组件共享 [ModelDownloadManager] 单例，避免服务侧与 UI 侧各建一份 */
object DuoAppHolder {
    @Volatile private var instance: ModelDownloadManager? = null

    /** 应用级绑定：由 EtaApp.onCreate 调用，先于任何 UI/服务创建 */
    fun bindSingle(manager: ModelDownloadManager) {
        if (instance == null) instance = manager
    }

    /** 服务侧兜底绑定（仅当应用级未绑定时生效） */
    fun bind(service: ModelDownloadService, manager: ModelDownloadManager) {
        if (instance == null) instance = manager
    }

    val duoDownloadManager: ModelDownloadManager?
        get() = instance
}
