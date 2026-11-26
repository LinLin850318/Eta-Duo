package io.github.mangi.eta

import android.content.Context
import android.util.Log
import com.spark.noticeflow.sdk.NoticeFlowClient
import com.spark.noticeflow.sdk.SdkPostRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 实况通知（NoticeFlow）对外 SDK 上岛桥接。
 *
 * 依赖宿主 App「实况通知」(com.spark.noticeflow) 已安装，并在其「对外 SDK 管理」中
 * 放行本应用包名；宿主未装/未放行时静默失败，绝不崩溃。
 */
object IslandPush {
    private const val TAG = "IslandPush"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 把一段实况内容推到系统岛（Live Update / 超级岛 / vivo 原子岛，由宿主按机型分流）。 */
    fun push(context: Context, sessionId: String, title: String, text: String) {
        val app = context.applicationContext
        scope.launch {
            val result = runCatching {
                NoticeFlowClient.get(app).postCustom(
                    SdkPostRequest(sessionId = sessionId, title = title, text = text),
                )
            }.getOrNull()
            if (result == null) {
                Log.w(TAG, "island post failed (host installed & whitelisted?)")
            }
        }
    }

    /** 撤下本应用此前推的岛。 */
    fun dismiss(context: Context, sessionId: String) {
        val app = context.applicationContext
        scope.launch { runCatching { NoticeFlowClient.get(app).dismiss(sessionId) } }
    }
}
